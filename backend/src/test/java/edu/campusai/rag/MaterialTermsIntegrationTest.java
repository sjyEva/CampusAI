package edu.campusai.rag;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.rag.RagTypes.Material;
import edu.campusai.rag.TermExtractor.Term;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:material_terms;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "campusai.dev-password=Material-Terms-Test", "campusai.rag.auto-terms=true",
        "campusai.rag.smart-retrieval=false", "campusai.rag.model.base-url=",
        "campusai.rag.model.name=", "campusai.rag.model.api-key="
})
class MaterialTermsIntegrationTest {
    private static final Account TEACHER = new Account(2, "teacher", "教师", "teacher");
    private static final Account STUDENT = new Account(3, "student", "学生", "student");
    private static final Account OTHER = new Account(4, "student2", "另一门课的学生", "student");
    private static final Term CNN = new Term("CNN", "卷积神经网络", "Convolutional Neural Network");
    private static final Term RNN = new Term("RNN", "循环神经网络", "Recurrent Neural Network");
    private static final String TEXT = "卷积神经网络可以识别图像中的局部特征。";

    @Autowired RagMaterialService materials;
    @Autowired RagService rag;
    @Autowired JdbcClient jdbc;
    @Autowired FakeExtractor extractor;
    @Autowired MaterialTerms terms;

    @TestConfiguration(proxyBeanMethods = false)
    static class LocalConfiguration {
        @Bean @Primary FakeExtractor fakeExtractor(StudyModel model) { return new FakeExtractor(model); }
    }

    static class FakeExtractor extends TermExtractor {
        volatile boolean enabled;
        volatile Function<List<String>, List<Term>> respond;
        FakeExtractor(StudyModel model) { super(model); }

        @Override boolean configured() { return enabled; }
        @Override List<Term> extract(List<String> chunks) { return enabled ? respond.apply(chunks) : List.of(); }
    }

    @BeforeEach
    void reset() {
        jdbc.sql("DELETE FROM rag_material").update();
        extractor.enabled = true;
        extractor.respond = chunks -> List.of(CNN);
    }

    @Test
    void termsRespectVisibilityCourseAndOriginalCitation() throws Exception {
        Material draft = upload(1);
        awaitTerm(draft, CNN);
        assertTrue(rag.search(STUDENT, 1, "CNN", 3).hits().isEmpty());
        materials.publish(TEACHER, 1, draft.id(), true, 1);
        var original = rag.search(STUDENT, 1, CNN.chinese(), 3).hits().get(0).source();
        assertEquals(TEXT, original.text());
        assertEquals(draft.id(), original.materialId());
        assertEquals(1, original.paragraphStart());
        for (String query : List.of("CNN", CNN.english())) {
            var hits = rag.search(STUDENT, 1, query, 3).hits();
            assertEquals(1, hits.size(), query);
            assertEquals(original, hits.get(0).source());
        }
        assertEquals(original, rag.source(STUDENT, 1, original.chunkId()));
        assertEquals(404, assertThrows(RagException.class, () -> rag.search(OTHER, 1, "CNN", 3)).code());

        // Identical text in another course, without its own aliases, must not inherit this mapping.
        CountDownLatch called = new CountDownLatch(1);
        extractor.respond = chunks -> {
            called.countDown();
            return List.of();
        };
        Material other = upload(2);
        materials.publish(TEACHER, 2, other.id(), true, 1);
        assertTrue(called.await(5, SECONDS));
        await().atMost(5, SECONDS).until(() -> terms.describe(other).status().equals("empty"));
        assertEquals(1, rag.search(OTHER, 2, CNN.chinese(), 3).hits().size());
        assertTrue(rag.search(OTHER, 2, "CNN", 3).hits().isEmpty());
        assertTrue(rows(other).isEmpty());

        materials.publish(TEACHER, 1, draft.id(), false, 1);
        assertTrue(rag.search(STUDENT, 1, "CNN", 3).hits().isEmpty());
        assertEquals(404, assertThrows(RagException.class, () -> rag.source(STUDENT, 1, original.chunkId())).code());
        materials.delete(TEACHER, 1, draft.id(), 1);
        assertEquals(0, jdbc.sql("SELECT COUNT(*) FROM rag_material_terms").query(Integer.class).single());
    }

    @Test
    void reprocessingAReadyMaterialBackfillsTermsWithoutChangingItsVersionOrPublication() {
        extractor.enabled = false;
        Material original = upload(1);
        assertEquals("unconfigured", terms.describe(original).status());
        materials.publish(TEACHER, 1, original.id(), true, 1);
        var before = rag.search(STUDENT, 1, CNN.chinese(), 3).hits().get(0).source();
        assertTrue(rows(original).isEmpty());
        assertTrue(rag.search(STUDENT, 1, "CNN", 3).hits().isEmpty());

        extractor.enabled = true;
        var unchanged = materials.reprocess(TEACHER, 1, original.id(), 1);
        assertEquals(1, unchanged.version());
        assertTrue(unchanged.published());
        awaitTerm(unchanged, CNN);
        assertEquals(before, rag.search(STUDENT, 1, "CNN", 3).hits().get(0).source());

        extractor.respond = chunks -> List.of(RNN);
        var replacement = replace(unchanged);
        assertTrue(rows(original).isEmpty());
        awaitTerm(replacement, RNN);
        assertFalse(replacement.published());
        assertTrue(rag.search(STUDENT, 1, "RNN", 3).hits().isEmpty());
        assertEquals(404, assertThrows(RagException.class, () -> rag.source(STUDENT, 1, before.chunkId())).code());
    }

    @Test
    void delayedFirstVersionCannotOverwriteReplacement() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean committed = new AtomicBoolean();
        extractor.respond = chunks -> {
            if (!chunks.contains(TEXT)) return List.of(RNN);
            committed.set(!TransactionSynchronizationManager.isActualTransactionActive()
                    && jdbc.sql("SELECT COUNT(*) FROM rag_chunk WHERE text=?").param(TEXT).query(Integer.class).single() == 1);
            started.countDown();
            try {
                if (!release.await(10, SECONDS)) throw new IllegalStateException("Test gate timed out");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return List.of();
            }
            return List.of(CNN);
        };
        Material next;
        try {
            Material old = upload(1);
            assertTrue(started.await(5, SECONDS));
            assertTrue(committed.get());
            assertEquals("pending", terms.describe(old).status());
            materials.publish(TEACHER, 1, old.id(), true, 1);
            assertEquals(TEXT, rag.search(STUDENT, 1, CNN.chinese(), 3).hits().get(0).source().text());
            next = replace(old);
            assertEquals(2, next.version());
            materials.publish(TEACHER, 1, next.id(), true, 2);
        } finally {
            release.countDown();
        }

        awaitTerm(next, RNN);
        assertEquals(1, jdbc.sql("SELECT COUNT(*) FROM rag_material_terms").query(Integer.class).single());
        assertFalse(rows(next).get(0).contains(CNN.abbreviation()));
        assertTrue(rag.search(STUDENT, 1, "CNN", 3).hits().isEmpty());
        assertEquals(2, rag.search(STUDENT, 1, "RNN", 3).hits().get(0).source().version());
    }

    private Material upload(long course) {
        return materials.upload(TEACHER, course, "讲义.txt", TEXT.getBytes(UTF_8));
    }

    private Material replace(Material current) {
        return materials.replace(TEACHER, 1, current.id(), "讲义.txt",
                "循环神经网络可以处理序列。".getBytes(UTF_8), current.version());
    }

    private List<String> rows(Material material) {
        return jdbc.sql("""
                SELECT t.terms_json FROM rag_material_terms t JOIN rag_chunk c ON c.id=t.first_chunk_id
                WHERE c.material_id=? AND c.version=? AND c.ordinal=1
                """).params(material.id(), material.version()).query(String.class).list();
    }

    private void awaitTerm(Material material, Term term) {
        await().atMost(5, SECONDS).pollInterval(25, MILLISECONDS).untilAsserted(() -> {
            List<String> rows = rows(material);
            assertEquals(1, rows.size());
            assertTrue(rows.get(0).contains(term.abbreviation()));
            assertEquals(List.of(term), terms.describe(material).terms());
        });
    }
}
