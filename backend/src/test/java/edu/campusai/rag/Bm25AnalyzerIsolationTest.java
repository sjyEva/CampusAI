package edu.campusai.rag;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Bm25AnalyzerIsolationTest {
    private final Bm25Engine engine = new Bm25Engine(0.5);

    @Test
    void analysisReusePreservesDocumentBoundariesAndEmptyDocumentStatistics() {
        var documents = List.of(
                doc("chinese", "软件测试通过测试用例发现程序缺陷。"),
                doc("latin", "Tests discover program defects."),
                doc("identifier", "C++20 支持概念和范围库。"),
                doc("unrelated", "数据库事务必须保持原子性。"));
        var withEmptyDocuments = new ArrayList<Bm25Engine.Document>();
        for (int index = 0; index < documents.size(); index++) {
            withEmptyDocuments.add(doc("empty-" + index, index % 2 == 0 ? "  " : "什么 如何 ？！！"));
            withEmptyDocuments.add(documents.get(index));
        }
        var reversed = new ArrayList<>(withEmptyDocuments);
        Collections.reverse(reversed);

        for (String query : List.of("软件测试 程序缺陷", "How does testing discover defects?", "Ｃ＋＋２０ 范围库")) {
            var expected = engine.search(documents, query, 10);
            assertThat(expected).as("Fixture has a positive match: %s", query).isNotEmpty();
            // Record equality checks IDs, ordering, exact scores and coverage.
            assertThat(engine.search(withEmptyDocuments, query, 10)).as(query).isEqualTo(expected);
            assertThat(engine.search(reversed, query, 10)).as(query).isEqualTo(expected);
        }
    }

    @Test
    void failedSearchAndReplacementTextDoNotContaminateLaterRequests() {
        var before = List.of(doc("same-id", "alpha alpha"));
        assertThat(engine.search(before, "alpha", 3)).hasSize(1);
        assertThatThrownBy(() -> engine.search(List.of(doc("duplicate", "alpha"),
                doc("duplicate", "beta")), "alpha", 3))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("唯一编号");

        var after = List.of(doc("same-id", "beta beta"));
        assertThat(engine.search(after, "alpha", 3)).isEmpty();
        assertThat(engine.search(after, "beta", 3)).hasSize(1);
        assertThat(engine.search(List.of(), "beta", 3)).isEmpty();
        assertThat(engine.tokenize("ＢＥＴＡ beta")).containsExactly("beta", "beta");
        assertThat(engine.tokenize(null)).isEmpty();
    }

    @Test
    void concurrentSearchAndStandaloneTokenizationMatchSequentialResults() throws Exception {
        var fixtures = List.of(
                new QueryFixture(List.of(doc("same-id", "软件测试发现程序缺陷。")), "软件测试", "软件测试 软件测试"),
                new QueryFixture(List.of(doc("same-id", "数据库事务保证原子性。")), "数据库事务", "数据库事务"),
                new QueryFixture(List.of(doc("same-id", "Tests discover program defects.")),
                        "How does testing discover defects?", "ＴＥＳＴＳ testing"),
                new QueryFixture(List.of(doc("same-id", "C++20 支持概念和范围库。")), "C++20 范围库", "Ｃ＋＋２０ 范围库"),
                new QueryFixture(List.of(doc("same-id", "Java 17 提供密封类。")), "Java21 虚拟线程", "Java 17"),
                new QueryFixture(List.of(doc("same-id", "什么 如何 ？！")), "软件测试", "什么 如何 ？！"));
        var expectedHits = fixtures.stream().map(fixture ->
                engine.search(fixture.documents(), fixture.query(), 3)).toList();
        var expectedTokens = fixtures.stream().map(fixture -> engine.tokenize(fixture.text())).toList();

        int workers = fixtures.size();
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> tasks = new ArrayList<>();
        try {
            for (int worker = 0; worker < workers; worker++) {
                int offset = worker;
                tasks.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("Concurrent start timed out");
                    for (int iteration = 0; iteration < 12; iteration++) {
                        int index = (offset + iteration) % fixtures.size();
                        QueryFixture fixture = fixtures.get(index);
                        assertThat(engine.search(fixture.documents(), fixture.query(), 3))
                                .as("worker %s query %s", offset, fixture.query()).isEqualTo(expectedHits.get(index));
                        assertThat(engine.tokenize(fixture.text())).isEqualTo(expectedTokens.get(index));
                    }
                    return null;
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("All workers reached the start gate").isTrue();
            start.countDown();
            for (Future<?> task : tasks) task.get(30, TimeUnit.SECONDS);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).as("Workers terminated").isTrue();
        }
    }

    private static Bm25Engine.Document doc(String id, String text) {
        return new Bm25Engine.Document(id, text);
    }

    private record QueryFixture(List<Bm25Engine.Document> documents, String query, String text) {
    }
}
