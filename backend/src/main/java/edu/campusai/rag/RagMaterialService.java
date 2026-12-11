package edu.campusai.rag;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.course.CourseManagement;
import edu.campusai.rag.RagRepository.StoredMaterial;
import edu.campusai.rag.RagTypes.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Isolation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class RagMaterialService {
    public static final String PARSER_VERSION = "office-v2-smartcn-v1";
    private final RagAccess access;
    private final RagRepository repository;
    private final DocumentParser parser;
    private final Bm25Engine engine;
    private final RagChapterLinks chapters;
    private final CourseManagement courses;
    private final TransactionTemplate uploadTransaction;

    public RagMaterialService(RagAccess access, RagRepository repository, DocumentParser parser, Bm25Engine engine,
                              RagChapterLinks chapters, CourseManagement courses,
                              PlatformTransactionManager transactionManager) {
        this.access = access;
        this.repository = repository;
        this.parser = parser;
        this.engine = engine;
        this.chapters = chapters;
        this.courses = courses;
        this.uploadTransaction = new TransactionTemplate(transactionManager);
        this.uploadTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public List<Material> list(Account account, long courseId) {
        return list(account, courseId, null);
    }

    public List<Material> list(Account account, long courseId, Long chapterId) {
        access.read(account, courseId);
        chapters.requireChapter(courseId, chapterId);
        return repository.list(courseId, !account.role().equals("student"), chapterId);
    }

    public Material detail(Account account, long courseId, String id) {
        access.read(account, courseId);
        Material material = repository.material(courseId, id);
        if (account.role().equals("student") && (!material.published() || !material.parseStatus().equals("READY"))) {
            throw new RagException(404, "资料不存在或尚未发布");
        }
        return material;
    }

    public Material upload(Account account, long courseId, String filename, byte[] content) {
        return upload(account, courseId, filename, content, null);
    }

    public Material upload(Account account, long courseId, String filename, byte[] content, Long chapterId) {
        return uploadFrom(account, courseId, filename, () -> content, chapterId);
    }

    Material uploadFrom(Account account, long courseId, String filename, Supplier<byte[]> readContent, Long chapterId) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Material upload must start outside a database transaction");
        }
        access.manage(account, courseId);
        byte[] content = readContent.get();
        chapters.requireChapter(courseId, chapterId);
        validateUpload(filename, content);
        String digest = sha(content);
        ParsedMaterial parsed = parse(filename, content);

        String id = UUID.randomUUID().toString();
        int version = 1;
        return uploadTransaction.execute(transaction -> {
            // The course lock orders this commit against concurrent course deletion.
            courses.managedForUpdate(account, courseId);
            chapters.requireChapterForWrite(courseId, chapterId);
            repository.create(id, courseId, filename, content, digest, version, PARSER_VERSION,
                    parsed.status(), parsed.errorMessage());
            chapters.assign(id, chapterId);
            insertChunks(id, version, parsed.chunks());
            return repository.material(courseId, id);
        });
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Material assignChapter(Account account, long courseId, String id, Long chapterId, int expectedVersion) {
        access.manage(account, courseId);
        checkVersion(repository.stored(courseId, id, true), expectedVersion);
        chapters.requireChapterForWrite(courseId, chapterId);
        chapters.assign(id, chapterId);
        return repository.material(courseId, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Material replace(Account account, long courseId, String id, String filename, byte[] content) {
        return replace(account, courseId, id, filename, content, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Material replace(Account account, long courseId, String id, String filename, byte[] content, Integer expectedVersion) {
        access.manage(account, courseId);
        validateUpload(filename, content);
        StoredMaterial stored = repository.stored(courseId, id, true);
        checkVersion(stored, expectedVersion);
        return process(stored, filename, content);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Material reprocess(Account account, long courseId, String id) {
        return reprocess(account, courseId, id, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Material reprocess(Account account, long courseId, String id, Integer expectedVersion) {
        access.manage(account, courseId);
        StoredMaterial stored = repository.stored(courseId, id, true);
        checkVersion(stored, expectedVersion);
        return process(stored, stored.filename(), stored.content());
    }

    private Material process(StoredMaterial previous, String filename, byte[] bytes) {
        String digest = sha(bytes);
        if (previous.parseStatus().equals("READY") && previous.sha256().equals(digest)
                && previous.filename().equals(filename) && previous.parserVersion().equals(PARSER_VERSION)) {
            return repository.material(previous.courseId(), previous.id());
        }
        int version = previous.version() + 1;
        repository.begin(previous.id(), filename, bytes, digest, version, PARSER_VERSION);
        ParsedMaterial parsed = parse(filename, bytes);
        insertChunks(previous.id(), version, parsed.chunks());
        repository.finish(previous.id(), parsed.status(), parsed.errorMessage());
        return repository.material(previous.courseId(), previous.id());
    }

    private ParsedMaterial parse(String filename, byte[] content) {
        try {
            List<DocumentParser.ParsedChunk> chunks = parser.parse(filename, content);
            if (chunks.stream().allMatch(chunk -> engine.tokenize(chunk.text()).isEmpty())) {
                throw new DocumentParser.ParsingException("资料没有可用于检索的文本词项");
            }
            return new ParsedMaterial("READY", chunks, null);
        } catch (DocumentParser.ParsingException ex) {
            return new ParsedMaterial("FAILED", List.of(), ex.getMessage());
        }
    }

    private void insertChunks(String materialId, int version, List<DocumentParser.ParsedChunk> chunks) {
        for (int i = 0; i < chunks.size(); i++) {
            String key = materialId + ":" + version + ":" + i;
            String chunkId = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
            repository.insertChunk(chunkId, materialId, version, i + 1, chunks.get(i));
        }
    }

    private record ParsedMaterial(String status, List<DocumentParser.ParsedChunk> chunks, String errorMessage) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Material publish(Account account, long courseId, String id, boolean published) {
        return publish(account, courseId, id, published, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Material publish(Account account, long courseId, String id, boolean published, Integer expectedVersion) {
        access.manage(account, courseId);
        StoredMaterial stored = repository.stored(courseId, id, true);
        checkVersion(stored, expectedVersion);
        if (published && !stored.parseStatus().equals("READY")) {
            throw new RagException(409, "资料解析失败或尚未就绪，不能发布");
        }
        repository.publish(id, published);
        return repository.material(courseId, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Account account, long courseId, String id) {
        delete(account, courseId, id, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Account account, long courseId, String id, Integer expectedVersion) {
        access.manage(account, courseId);
        checkVersion(repository.stored(courseId, id, true), expectedVersion);
        repository.delete(id);
    }

    public FileData file(Account account, long courseId, String id) {
        return file(account, courseId, id, null);
    }

    public FileData file(Account account, long courseId, String id, Integer expectedVersion) {
        access.read(account, courseId);
        // Read eligibility and bytes together; never resolve a client-supplied filesystem path.
        StoredMaterial material = repository.stored(courseId, id, false);
        if (account.role().equals("student") && (!material.published() || !material.parseStatus().equals("READY"))) {
            throw new RagException(404, "资料不存在或尚未发布");
        }
        checkVersion(material, expectedVersion);
        return new FileData(material.filename(), material.content(), material.version());
    }

    private static void checkVersion(StoredMaterial material, Integer expectedVersion) {
        checkVersion(material.version(), expectedVersion);
    }

    static void checkVersion(int version, Integer expectedVersion) {
        if (expectedVersion != null && expectedVersion < 1) throw new RagException(400, "资料版本必须是正整数");
        if (expectedVersion != null && version != expectedVersion) {
            throw new RagException(409, "资料已更新，请刷新并核对新版本后重试");
        }
    }

    private static void validateUpload(String filename, byte[] content) {
        if (filename == null || filename.isBlank() || filename.length() > 180
                || filename.contains("/") || filename.contains("\\") || filename.chars().anyMatch(Character::isISOControl)) {
            throw new RagException(400, "文件名为空、过长或含非法字符");
        }
        if (content == null || content.length == 0 || content.length > DocumentParser.MAX_FILE_BYTES) {
            throw new RagException(400, "请选择不超过 10MB 的非空资料文件");
        }
    }

    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
}
