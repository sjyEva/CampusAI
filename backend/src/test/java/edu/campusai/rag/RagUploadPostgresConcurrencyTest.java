package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.LinkedMultiValueMap;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named = "campusai.test.postgres.port", matches = "[1-9][0-9]{3,4}")
@ActiveProfiles("postgresql")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:${campusai.test.postgres.port}/postgres",
        "spring.datasource.username=campusai_backend",
        "spring.datasource.password=",
        "spring.sql.init.mode=always"
})
class RagUploadPostgresConcurrencyTest {
    private static final byte[] TEXT = "Uploaded concurrency test material.".getBytes(StandardCharsets.UTF_8);
    private static final Duration HTTP_DEADLINE = Duration.ofSeconds(5);

    @Autowired private TestRestTemplate http;
    @Autowired private JdbcClient jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private GatedParser parser;
    @Autowired private WriteHooks writes;
    @Value("${campusai.dev-password}") private String password;

    private final ExecutorService workers = Executors.newFixedThreadPool(3);

    @AfterEach
    void releaseTestHooks() throws InterruptedException {
        if (parser.gate != null) parser.gate.release.countDown();
        if (writes.gate != null) writes.gate.release.countDown();
        if (writes.fileReadGate != null) writes.fileReadGate.release.countDown();
        workers.shutdown();
        try {
            assertThat(workers.awaitTermination(10, TimeUnit.SECONDS))
                    .as("test HTTP requests finished after releasing their gates").isTrue();
        } finally {
            workers.shutdownNow();
            parser.gate = null;
            writes.gate = null;
            writes.fileReadGate = null;
            writes.failChunkWrite = false;
        }
    }

    @Test
    void parsingLeavesTheCourseAndConnectionFreeForChapterCreationAndStudentEntry() throws Exception {
        long course = 26121101;
        seed(course);
        String teacher = login("teacher");
        String student = login("student");
        Gate parsing = new Gate();
        parser.gate = parsing;
        var upload = CompletableFuture.supplyAsync(() -> upload(course, teacher, "parallel.txt", TEXT), workers);
        try {
            parsing.awaitEntry();
            int active = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections();
            long started = System.nanoTime();
            var chapter = CompletableFuture.supplyAsync(() -> request(HttpMethod.POST, coursePath(course) + "/chapters",
                    teacher, Map.of("title", "Second chapter", "sortOrder", 2)), workers);
            var visit = CompletableFuture.supplyAsync(() -> request(HttpMethod.PUT, coursePath(course) + "/visits/parallel",
                    student, null), workers);
            try {
                CompletableFuture.allOf(chapter, visit).get(HTTP_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException ex) {
                throw new AssertionError("Chapter creation and student entry waited during parsing. PostgreSQL lock waiters: "
                        + lockWaiters(), ex);
            }
            long elapsed = Duration.ofNanos(System.nanoTime() - started).toMillis();
            assertCode(chapter.join(), 200);
            assertCode(visit.join(), 200);
            assertThat(http.getForEntity("/readyz", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(parsing.transactionActive).isFalse();
            assertThat(active).isZero();
            System.out.printf("Paused parser: %d pool connections in use, %d lock waiters, chapter and visit completed in %d ms%n",
                    active, lockWaiters(), elapsed);
        } finally {
            parsing.release.countDown();
            assertCode(upload.get(10, TimeUnit.SECONDS), 200);
        }
        JsonNode material = upload.join().path("data");
        assertThat(material.path("parseStatus").asText()).isEqualTo("READY");
        assertThat(material.path("version").asInt()).isEqualTo(1);
        assertThat(material.path("published").asBoolean()).isFalse();
        assertThat(material.path("chapterId").asLong()).isEqualTo(course);
    }

    @Test
    void courseDeletionCanWinWhileUploadIsParsing() throws Exception {
        long course = 26121102;
        seed(course);
        String teacher = login("teacher");
        Gate parsing = new Gate();
        parser.gate = parsing;
        var upload = CompletableFuture.supplyAsync(() -> upload(course, teacher, "delete-first.txt", TEXT), workers);
        try {
            parsing.awaitEntry();
            var deletion = CompletableFuture.supplyAsync(() -> request(HttpMethod.DELETE, coursePath(course), teacher, null), workers);
            assertCode(deletion.get(HTTP_DEADLINE.toMillis(), TimeUnit.MILLISECONDS), 200);
        } finally {
            parsing.release.countDown();
        }
        assertCode(upload.get(10, TimeUnit.SECONDS), 404);
        assertCourseDeleted(course);
        assertThat(count("SELECT count(*) FROM rag_material WHERE filename = ?", "delete-first.txt")).isZero();
    }

    @Test
    void courseDeletionWaitsForUploadCommitThenRemovesTheNewMaterialAndItsChildren() throws Exception {
        long course = 26121103;
        seed(course);
        String teacher = login("teacher");
        byte[] workbook = OfficeSampleFiles.create("xlsx");
        Gate writing = new Gate();
        writes.gate = writing;
        var upload = CompletableFuture.supplyAsync(() -> upload(course, teacher, "upload-first.xlsx", workbook), workers);
        CompletableFuture<JsonNode> deletion;
        try {
            writing.awaitEntry();
            assertThat(writing.transactionActive).isTrue();
            assertThat(writes.firstLocationChunk).isNotBlank();
            deletion = CompletableFuture.supplyAsync(() -> request(HttpMethod.DELETE, coursePath(course), teacher, null), workers);
            long until = System.nanoTime() + HTTP_DEADLINE.toNanos();
            int waiters = lockWaiters();
            while (waiters == 0 && !deletion.isDone() && System.nanoTime() < until) {
                Thread.sleep(25);
                waiters = lockWaiters();
            }
            assertThat(waiters).as("course deletion must wait for the upload transaction").isPositive();
            assertThat(deletion).isNotDone();
            System.out.printf("Paused upload write: %d PostgreSQL lock waiter(s) before commit%n", waiters);
        } finally {
            writing.release.countDown();
        }
        JsonNode uploaded = upload.get(10, TimeUnit.SECONDS);
        assertCode(uploaded, 200);
        assertCode(deletion.get(10, TimeUnit.SECONDS), 200);
        assertCourseDeleted(course);
        assertMaterialRemoved(uploaded.path("data").path("id").asText(), writes.firstLocationChunk);
    }

    @Test
    void parseFailureCanBeRetriedAndWriteFailureLeavesNoPartialMaterial() {
        long course = 26121104;
        seed(course);
        String teacher = login("teacher");
        var failed = upload(course, teacher, "broken.pdf", "%PDF-1.7\nbroken".getBytes(StandardCharsets.UTF_8));
        assertCode(failed, 200);
        JsonNode material = failed.path("data");
        assertThat(material.path("parseStatus").asText()).isEqualTo("FAILED");
        assertThat(material.path("errorMessage").asText()).isNotBlank();
        assertThat(material.path("version").asInt()).isEqualTo(1);
        assertThat(material.path("chunkCount").asInt()).isZero();
        String failedId = material.path("id").asText();
        assertThat(count("SELECT count(*) FROM rag_material WHERE id = ? AND octet_length(content) > 0", failedId)).isOne();
        assertCode(request(HttpMethod.POST, coursePath(course) + "/rag/materials/" + failedId + "/reprocess",
                teacher, null), 200);
        assertThat(count("SELECT count(*) FROM rag_material WHERE id = ? AND version = 2 AND parse_status = 'FAILED'",
                failedId)).isOne();

        writes.failChunkWrite = true;
        try {
            assertCode(upload(course, teacher, "rollback.txt", TEXT), 500);
        } finally {
            writes.failChunkWrite = false;
        }
        assertMaterialRemoved(writes.failedMaterial, writes.failedChunk);
        assertThat(count("SELECT count(*) FROM rag_material WHERE course_id = ? AND filename = 'rollback.txt'", course))
                .isZero();
        var recovered = upload(course, teacher, "rollback.txt", TEXT);
        assertCode(recovered, 200);
        assertThat(recovered.path("data").path("parseStatus").asText()).isEqualTo("READY");
    }

    @Test
    void managementChecksVersionsWithoutReadingExistingFileContent() {
        long course = 26121105;
        seed(course);
        long newChapter = course + 100;
        jdbc.sql("INSERT INTO campus_course_chapter(id, course_id, title, sort_order) VALUES(?,?,?,?)")
                .params(newChapter, course, "New chapter", 2).update();
        String teacher = login("teacher");
        JsonNode uploaded = upload(course, teacher, "management-metadata.txt", TEXT);
        assertCode(uploaded, 200);
        String material = uploaded.path("data").path("id").asText();
        String path = coursePath(course) + "/rag/materials/" + material;
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        String metadataColumns = "(id, course_id, filename, sha256, parse_status, published, version, parser_version, "
                + "error_message, created_at, updated_at)";
        jdbc.sql("REVOKE SELECT ON rag_material FROM campusai_backend").update();
        try {
            jdbc.sql("GRANT SELECT " + metadataColumns + " ON rag_material TO campusai_backend").update();
            assertThat(jdbc.sql("SELECT has_column_privilege(current_user, 'rag_material', 'content', 'SELECT')")
                    .query(Boolean.class).single()).as("the application role cannot read the file column").isFalse();

            var published = request(HttpMethod.PATCH, path + "/publication", teacher,
                    Map.of("published", true, "expectedVersion", 1));
            assertCode(published, 200);
            assertThat(published.path("data").path("published").asBoolean()).isTrue();

            var unpublished = request(HttpMethod.PATCH, path + "/publication", teacher,
                    Map.of("published", false, "expectedVersion", 1));
            assertCode(unpublished, 200);
            assertThat(unpublished.path("data").path("published").asBoolean()).isFalse();

            var assigned = request(HttpMethod.PATCH, path + "/chapter", teacher,
                    Map.of("chapterId", newChapter, "expectedVersion", 1));
            assertCode(assigned, 200);
            assertThat(assigned.path("data").path("chapterId").asLong()).isEqualTo(newChapter);

            var replaced = writeMaterialFile(HttpMethod.PUT, path + "?version=1", teacher, "replacement.txt",
                    "Replaced using the new file bytes.".getBytes(StandardCharsets.UTF_8), null);
            assertCode(replaced, 200);
            assertThat(replaced.path("data").path("parseStatus").asText()).isEqualTo("READY");
            assertThat(replaced.path("data").path("version").asInt()).isEqualTo(2);
            assertThat(replaced.path("data").path("chapterId").asLong()).isEqualTo(newChapter);

            assertCode(request(HttpMethod.PATCH, path + "/publication", teacher,
                    Map.of("published", true, "expectedVersion", 1)), 409);
            assertCode(request(HttpMethod.DELETE, path + "?version=1", teacher, null), 409);
            assertThat(count("SELECT count(id) FROM rag_material WHERE id = ?", material)).isOne();
            assertCode(request(HttpMethod.DELETE, path + "?version=2", teacher, null), 200);
            assertCode(request(HttpMethod.DELETE, path + "?version=2", teacher, null), 404);
            assertThat(count("SELECT count(*) FROM rag_material_chapter WHERE material_id = ?", material)).isZero();
            assertThat(count("SELECT count(*) FROM rag_chunk WHERE material_id = ?", material)).isZero();
        } finally {
            jdbc.sql("GRANT SELECT ON rag_material TO campusai_backend").update();
            jdbc.sql("REVOKE SELECT " + metadataColumns + " ON rag_material FROM campusai_backend").update();
        }
    }

    @Test
    void largeFileDownloadPreservesBytesAndRejectsReplacementDuringRead() throws Exception {
        long course = 26121106;
        seed(course);
        String teacher = login("teacher");
        byte[] original = ("PostgreSQL stores the original file bytes.\n" + " ".repeat(550 * 1024)
                + "\nEnd of the original file.").getBytes(StandardCharsets.UTF_8);
        JsonNode uploaded = upload(course, teacher, "large.txt", original);
        assertCode(uploaded, 200);
        String material = uploaded.path("data").path("id").asText();
        String path = coursePath(course) + "/rag/materials/" + material;
        String filePath = path + "/file";
        var headers = new HttpHeaders();
        headers.setBearerAuth(teacher);

        var downloaded = http.exchange(filePath + "?version=1", HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
        assertThat(downloaded.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(downloaded.getHeaders().getFirst("X-Material-Version")).isEqualTo("1");
        assertThat(downloaded.getBody()).containsExactly(original);
        assertCode(request(HttpMethod.GET, filePath + "?version=2", teacher, null), 409);

        Gate reading = new Gate();
        writes.fileReadMaterial = material;
        writes.fileReadGate = reading;
        var oldFile = CompletableFuture.supplyAsync(
                () -> request(HttpMethod.GET, filePath + "?version=1", teacher, null), workers);
        try {
            reading.awaitEntry();
            assertThat(reading.transactionActive).isFalse();
            var replacement = CompletableFuture.supplyAsync(() -> writeMaterialFile(HttpMethod.PUT, path + "?version=1",
                    teacher, "new.txt", "A new file version.".getBytes(StandardCharsets.UTF_8), null), workers);
            JsonNode replaced = replacement.get(HTTP_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
            assertCode(replaced, 200);
            assertThat(replaced.path("data").path("version").asInt()).isEqualTo(2);
        } finally {
            reading.release.countDown();
        }
        assertCode(oldFile.get(HTTP_DEADLINE.toMillis(), TimeUnit.MILLISECONDS), 409);
    }

    @Test
    void studentRangeReadRechecksPublicationBeforeReturningBytes() throws Exception {
        long course = 26121201;
        seed(course);
        String teacher = login("teacher");
        String student = login("student");
        byte[] source = ("Course reading.\n" + " ".repeat(300 * 1024)).getBytes(StandardCharsets.UTF_8);
        JsonNode uploaded = upload(course, teacher, "ranges.txt", source);
        assertCode(uploaded, 200);
        String material = uploaded.path("data").path("id").asText();
        String path = coursePath(course) + "/rag/materials/" + material;
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        assertCode(request(HttpMethod.PATCH, path + "/publication", teacher,
                Map.of("published", true, "expectedVersion", 1)), 200);

        var headers = new HttpHeaders();
        headers.setBearerAuth(student);
        headers.set(HttpHeaders.RANGE, "bytes=262144-262159");
        var fileRequest = new HttpEntity<Void>(headers);
        String filePath = path + "/file?version=1";
        var first = http.exchange(filePath, HttpMethod.GET, fileRequest, byte[].class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.PARTIAL_CONTENT);
        assertThat(first.getBody()).isEqualTo(java.util.Arrays.copyOfRange(source, 262144, 262160));

        Gate reading = new Gate();
        writes.fileReadMaterial = material;
        writes.fileReadGate = reading;
        var pending = CompletableFuture.supplyAsync(
                () -> http.exchange(filePath, HttpMethod.GET, fileRequest, JsonNode.class), workers);
        try {
            reading.awaitEntry();
            assertThat(reading.transactionActive).isFalse();
            assertCode(request(HttpMethod.PATCH, path + "/publication", teacher,
                    Map.of("published", false, "expectedVersion", 1)), 200);
        } finally {
            reading.release.countDown();
        }
        var refused = pending.get(HTTP_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(refused.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE)).isNull();
        assertCode(refused.getBody(), 404);
    }

    @Test
    void unversionedReplacementUsesSubmittedBytesEvenIfInitiallyIdentical() throws Exception {
        long course = 26121107;
        seed(course);
        String teacher = login("teacher");
        JsonNode uploaded = upload(course, teacher, "original.txt", TEXT);
        assertCode(uploaded, 200);
        String material = uploaded.path("data").path("id").asText();
        String path = coursePath(course) + "/rag/materials/" + material;

        Gate locking = new Gate();
        writes.nextMaterialLock.set(locking);
        var legacy = CompletableFuture.supplyAsync(
                () -> writeMaterialFile(HttpMethod.PUT, path, teacher, "original.txt", TEXT, null), workers);
        try {
            locking.awaitEntry();
            JsonNode other = writeMaterialFile(HttpMethod.PUT, path + "?version=1", teacher,
                    "other.txt", "A competing edit.".getBytes(StandardCharsets.UTF_8), null);
            assertCode(other, 200);
            assertThat(other.path("data").path("version").asInt()).isEqualTo(2);
        } finally {
            locking.release.countDown();
            writes.nextMaterialLock.set(null);
        }
        JsonNode result = legacy.get(HTTP_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
        assertCode(result, 200);
        assertThat(result.path("data").path("version").asInt()).isEqualTo(3);
        assertThat(jdbc.sql("SELECT content FROM rag_material WHERE id=?").param(material)
                .query(byte[].class).single()).containsExactly(TEXT);
    }

    @Test
    void unversionedReprocessingDiscardsParsedChunksWhenSourceChanges() throws Exception {
        long course = 26121108;
        seed(course);
        String teacher = login("teacher");
        JsonNode uploaded = upload(course, teacher, "original.txt", TEXT);
        assertCode(uploaded, 200);
        String material = uploaded.path("data").path("id").asText();
        String path = coursePath(course) + "/rag/materials/" + material;
        String replacement = "A different text to index.";
        jdbc.sql("UPDATE rag_material SET parser_version='old-parser' WHERE id=?").param(material).update();

        Gate parsing = new Gate();
        parser.gate = parsing;
        var legacy = CompletableFuture.supplyAsync(
                () -> request(HttpMethod.POST, path + "/reprocess", teacher, null), workers);
        try {
            parsing.awaitEntry();
            assertThat(parsing.transactionActive).isFalse();
            parser.gate = null;
            JsonNode other = writeMaterialFile(HttpMethod.PUT, path + "?version=1", teacher, "new.txt",
                    replacement.getBytes(StandardCharsets.UTF_8), null);
            assertCode(other, 200);
            assertThat(other.path("data").path("version").asInt()).isEqualTo(2);
            jdbc.sql("UPDATE rag_material SET parser_version='old-parser' WHERE id=?").param(material).update();
        } finally {
            parsing.release.countDown();
        }
        JsonNode result = legacy.get(HTTP_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
        assertCode(result, 200);
        assertThat(result.path("data").path("version").asInt()).isEqualTo(3);
        assertThat(jdbc.sql("SELECT text FROM rag_chunk WHERE material_id=? AND version=3").param(material)
                .query(String.class).single()).isEqualTo(replacement);
        assertCode(request(HttpMethod.POST, path + "/reprocess?version=1", teacher, null), 409);
    }

    private void seed(long course) {
        jdbc.sql("INSERT INTO campus_course(id, course_code, name, description, teacher_username) VALUES(?,?,?,?,?)")
                .params(course, "PG-" + course, "PostgreSQL concurrency", "", "teacher").update();
        jdbc.sql("INSERT INTO campus_course_chapter(id, course_id, title, sort_order) VALUES(?,?,?,?)")
                .params(course, course, "Fixture chapter", 1).update();
        jdbc.sql("INSERT INTO campus_course_enrollment(course_id, student_username) VALUES(?,?)")
                .params(course, "student").update();
    }

    private void assertCourseDeleted(long course) {
        assertThat(count("SELECT count(*) FROM campus_course WHERE id = ?", course)).isZero();
        assertThat(count("SELECT count(*) FROM campus_course_chapter WHERE course_id = ?", course)).isZero();
        assertThat(count("SELECT count(*) FROM rag_material WHERE course_id = ?", course)).isZero();
    }

    private void assertMaterialRemoved(String material, String chunk) {
        assertThat(material).isNotBlank();
        assertThat(chunk).isNotBlank();
        assertThat(count("SELECT count(*) FROM rag_material WHERE id = ?", material)).isZero();
        assertThat(count("SELECT count(*) FROM rag_material_chapter WHERE material_id = ?", material)).isZero();
        assertThat(count("SELECT count(*) FROM rag_chunk WHERE material_id = ?", material)).isZero();
        assertThat(count("SELECT count(*) FROM rag_chunk_location WHERE chunk_id = ?", chunk)).isZero();
    }

    private int count(String sql, Object param) {
        return jdbc.sql(sql).param(param).query(Integer.class).single();
    }

    private int lockWaiters() {
        return jdbc.sql("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname = current_database() AND cardinality(pg_blocking_pids(pid)) > 0
                """).query(Integer.class).single();
    }

    private String login(String username) {
        var result = request(HttpMethod.POST, "/login", null, Map.of("username", username, "password", password));
        assertThat(result.path("code").asInt()).isEqualTo(200);
        return result.path("token").asText();
    }

    private JsonNode upload(long course, String teacher, String filename, byte[] content) {
        return writeMaterialFile(HttpMethod.POST, coursePath(course) + "/rag/materials", teacher, filename, content, course);
    }

    private JsonNode writeMaterialFile(HttpMethod method, String path, String teacher, String filename, byte[] content,
                                       Long chapterId) {
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("file", new ByteArrayResource(content) {
            @Override public String getFilename() { return filename; }
        });
        if (chapterId != null) body.add("chapterId", chapterId.toString());
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(teacher);
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class).getBody();
    }

    private JsonNode request(HttpMethod method, String path, String token, Object body) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        if (body != null) headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class).getBody();
    }

    private static void assertCode(JsonNode result, int code) {
        assertThat(result).isNotNull();
        assertThat(result.path("code").asInt()).as("response %s", result).isEqualTo(code);
    }

    private static String coursePath(long course) {
        return "/campusai/courses/" + course;
    }

    private static final class Gate {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        volatile boolean transactionActive;

        void pause() {
            transactionActive = TransactionSynchronizationManager.isActualTransactionActive();
            entered.countDown();
            try {
                if (!release.await(20, TimeUnit.SECONDS)) throw new AssertionError("Test did not release the request");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Test request was interrupted", ex);
            }
        }

        void awaitEntry() throws InterruptedException {
            assertThat(entered.await(HTTP_DEADLINE.toMillis(), TimeUnit.MILLISECONDS))
                    .as("request reached the controlled pause").isTrue();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Hooks {
        @Bean @Primary GatedParser gatedParser() { return new GatedParser(); }

        @Bean WriteHooks writeHooks() { return new WriteHooks(); }

        @Bean @Primary GatedRepository gatedRepository(JdbcClient jdbc, WriteHooks writes) {
            return new GatedRepository(jdbc, writes);
        }
    }

    static class GatedParser extends DocumentParser {
        volatile Gate gate;

        @Override
        public List<ParsedChunk> parse(String filename, byte[] content) {
            var current = gate;
            if (current != null) current.pause();
            return super.parse(filename, content);
        }
    }

    static class WriteHooks {
        final AtomicReference<Gate> nextMaterialLock = new AtomicReference<>();
        volatile Gate gate;
        volatile Gate fileReadGate;
        volatile boolean failChunkWrite;
        volatile String firstLocationChunk;
        volatile String failedMaterial;
        volatile String failedChunk;
        volatile String fileReadMaterial;
    }

    static class GatedRepository extends RagRepository {
        private final WriteHooks writes;

        GatedRepository(JdbcClient jdbc, WriteHooks writes) {
            super(jdbc);
            this.writes = writes;
        }

        @Override
        public MaterialState materialState(long courseId, String id, boolean lock) {
            if (lock) {
                Gate beforeLock = writes.nextMaterialLock.getAndSet(null);
                if (beforeLock != null) beforeLock.pause();
            }
            return super.materialState(courseId, id, lock);
        }

        @Override
        public Optional<byte[]> filePart(long courseId, String id, int version, boolean student, int offset, int length) {
            var part = super.filePart(courseId, id, version, student, offset, length);
            var current = writes.fileReadGate;
            if (current != null && id.equals(writes.fileReadMaterial) && offset == 256 * 1024) current.pause();
            return part;
        }

        @Override
        public void insertChunk(String id, String materialId, int version, int ordinal,
                                DocumentParser.ParsedChunk chunk) {
            super.insertChunk(id, materialId, version, ordinal, chunk);
            var current = writes.gate;
            if (current != null && writes.firstLocationChunk == null && chunk.sheetName() != null) {
                writes.firstLocationChunk = id;
                current.pause();
            }
            if (writes.failChunkWrite) {
                writes.failedMaterial = materialId;
                writes.failedChunk = id;
                throw new DataAccessResourceFailureException("Test failure after writing a chunk");
            }
        }
    }
}
