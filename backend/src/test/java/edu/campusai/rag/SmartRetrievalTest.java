package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.campusai.rag.RagTypes.SearchResult;
import edu.campusai.rag.RagTypes.Source;
import edu.campusai.rag.SmartRetrieval.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SmartRetrievalTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<Source> PASSAGES = List.of(source("a", "风险评估。"),
            source("b", "风险评估需要同时关注发生可能性和影响程度。"));
    private static final Query RISK = new Query("风险评估", List.of());
    private final Bm25Engine engine = new Bm25Engine(0.5);
    private final AtomicInteger calls = new AtomicInteger();
    private volatile JsonNode input;
    private volatile String reply = "{}";
    private volatile CountDownLatch delay;
    private HttpServer provider;
    private StudyModel model;
    private SmartRetrieval retrieval;

    @BeforeEach
    void start() throws IOException {
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/chat/completions", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                input = JSON.readTree(JSON.readTree(exchange.getRequestBody()).at("/messages/1/content").asText());
                CountDownLatch gate = delay;
                if (gate != null) {
                    try {
                        if (!gate.await(6, TimeUnit.SECONDS)) return;
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                byte[] body = JSON.writeValueAsBytes(Map.of("choices", List.of(Map.of(
                        "finish_reason", "stop", "message", Map.of("content", reply)))));
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        provider.start();
        String url = "http://127.0.0.1:" + provider.getAddress().getPort();
        model = new StudyModel(new ModelGateway(url, "", "stub", 3, JSON), JSON, 3);
        retrieval = new SmartRetrieval(engine, model, true);
    }

    @AfterEach
    void stop() { provider.stop(0); }

    @Test
    void rewritesAnUnfamiliarAcronymOnceAndSearchesTheOriginalSources() {
        var source = source("build", "持续集成构建成功并不代表软件没有缺陷。");
        Query query = new Query("CI 构建成功是否意味着软件没有缺陷？", List.of());
        assertTrue(new SmartRetrieval(engine, model, false)
                .search(query, List.of(source), 3, ignored -> true).hits().isEmpty());
        reply = "{\"query\":\"持续集成构建成功是否意味着软件没有缺陷？\"}";
        var result = retrieval.search(query, List.of(source), 3, ignored -> true);
        assertEquals(1, calls.get());
        assertEquals(query.question(), input.path("question").asText());
        assertFalse(input.has("passages"));
        assertEquals("ok", result.status());
        assertSame(source, result.hits().get(0).source());
    }

    @Test
    void refusesToLoseTechnicalIdentifiersDefaultSettingsOrMeasurements() {
        reply = "{\"query\":\"风险评估\"}";
        for (String question : List.of("MC/DC 如何计算？", "TCP/IP是什么", "C++如何编译",
                "CPU有何作用", "BM25是什么", "Java 21版本", "主频为3GHz的CPU", "缓存默认设置是什么",
                "本学期缓存实测命中率是多少", "火星殖民地人口")) {
            assertEquals("no_evidence", retrieval.search(new Query(question, List.of()),
                    PASSAGES, 3, ignored -> true).status(), question);
        }
    }

    @Test
    void aFollowUpMustNotEraseTheNumberOfRequestedParts() {
        Query question = new Query("软件由哪三部分组成？", List.of("软件是什么？"));
        var incomplete = source("two", "软件由程序和文档组成。");
        var complete = source("three", "软件由程序、数据和文档组成。");
        reply = "{\"query\":\"软件\"}";
        for (boolean smart : List.of(false, true)) {
            var search = new SmartRetrieval(engine, model, smart);
            assertTrue(search.search(question, List.of(incomplete), 3, ignored -> true).hits().isEmpty());
            SearchResult result = search.search(question, List.of(incomplete, complete), 3, ignored -> true);
            assertEquals(List.of(complete), result.hits().stream().map(hit -> hit.source()).toList());
        }
        assertEquals(0, calls.get());
    }

    @Test
    void aPriorCoverageQuestionMustNotWeakenTheCurrentRequestForADefaultValue() {
        Query query = new Query("缓存默认设置是什么？", List.of("资料有没有提及缓存设置？"));
        var definition = source("concept", "资料提及缓存设置，介绍了缓存默认设置的概念。");
        reply = "{\"query\":\"缓存设置\"}";
        for (boolean smart : List.of(false, true)) {
            var search = new SmartRetrieval(engine, model, smart);
            assertEquals("no_evidence", search.search(query, List.of(definition), 3, ignored -> true).status());
        }
        assertEquals(0, calls.get());
    }

    @Test
    void aRewriteCannotTurnAnOmittedMethodIntoEvidenceOrReplaceTheQuestionTopic() {
        var omission = source("scope", "本章不介绍软件风险评估的具体步骤。");
        var topic = source("topic", "软件风险评估。");
        reply = "{\"query\":\"软件风险评估\"}";
        assertAll(
                () -> assertMissing("如何评估软件风险？", omission),
                () -> assertMissing("软件项目自动化构建发布流水线", topic),
                () -> assertMissing("CI 是什么？", topic),
                () -> assertMissing("CI 软件风险评估中不包含哪些步骤？", topic));
    }

    private void assertMissing(String question, Source source) {
        var query = new Query(question, List.of());
        var sources = List.of(source);
        var baseline = new SmartRetrieval(engine, model, false).search(query, sources, 3, ignored -> true);
        assertEquals("no_evidence", baseline.status(), question + " baseline");
        assertEquals(baseline, retrieval.search(query, sources, 3, ignored -> true), question);
    }

    @Test
    void malformedRewritesAndSourceWithdrawalCannotCreateOrExposeNewEvidence() {
        var source = source("build", "持续集成构建成功并不代表软件没有缺陷。");
        Query query = new Query("CI 构建成功是否意味着软件没有缺陷？", List.of());
        String proposed = "持续集成构建成功是否意味着软件没有缺陷？";
        for (String invalid : List.of("{\"query\":false}", "{\"query\":null}", "{\"query\":[\"fake\"]}",
                "{\"query\":\"fake\",\"query\":\"" + proposed + "\"}",
                "{\"query\":\"" + proposed + "\"} {}",
                "{\"query\":\"" + proposed + "\",\"answer\":\"fake\"}")) {
            reply = invalid;
            assertEquals("no_evidence", retrieval.search(query, List.of(source), 1, ignored -> true).status());
        }
        reply = "{\"query\":\"" + proposed + "\"}";
        var checks = new AtomicInteger();
        SearchResult changed = retrieval.search(query, List.of(source), 1, candidates -> {
            if (checks.incrementAndGet() == 1) return true;
            assertEquals(List.of(source), candidates);
            return false;
        });
        assertEquals(2, checks.get());
        assertEquals("sources_changed", changed.status());
        assertTrue(changed.hits().isEmpty());
    }

    @Test
    void delayedProviderCannotHoldTheRequestOpenOrReplaceTheFallbackRanking() {
        String url = "http://127.0.0.1:" + provider.getAddress().getPort();
        var bounded = new StudyModel(new ModelGateway(url, "", "stub", 1, JSON), JSON, 1);
        SearchResult baseline = new SmartRetrieval(engine, model, false).search(RISK, PASSAGES, 2, ignored -> true);
        reply = "{\"order\":[2,1]}";
        delay = new CountDownLatch(1);
        try {
            assertTimeout(java.time.Duration.ofSeconds(4), () -> {
                SearchResult result = new SmartRetrieval(engine, bounded, true)
                        .search(RISK, PASSAGES, 2, ignored -> true);
                assertEquals(baseline, result);
                assertEquals(1, calls.get());
            });
        } finally {
            delay.countDown();
        }
    }

    @Test
    void reranksBeforeTopKWithoutTrustingModelTextOrChangingLexicalScores() {
        var baseline = new SmartRetrieval(engine, model, false).search(RISK, PASSAGES, 2, ignored -> true);
        assertEquals("a", baseline.hits().get(0).source().chunkId());
        reply = "{\"order\":[2,1]}";
        var result = retrieval.search(RISK, PASSAGES, 1, ignored -> true);
        assertEquals(List.of(baseline.hits().get(1)), result.hits());
        assertEquals(1, calls.get());
        assertEquals(2, input.path("passages").size());
        assertFalse(input.toString().contains("private-name"));
        assertFalse(input.toString().contains("chunkId"));
        assertFalse(input.toString().contains("score"));
    }

    @Test
    void invalidRankingsOrUnavailableProviderRetainTheExactBaseline() {
        SearchResult baseline = new SmartRetrieval(engine, model, false).search(RISK, PASSAGES, 2, ignored -> true);
        for (String invalid : List.of("not json", "{\"order\":[2]}", "{\"order\":[2,2]}",
                "{\"order\":[2,3]}", "{\"order\":[\"2\",1]}", "{\"order\":[2,1],\"answer\":\"fake\"}")) {
            reply = invalid;
            assertEquals(baseline, retrieval.search(RISK, PASSAGES, 2, ignored -> true));
        }
        provider.stop(0);
        assertEquals(baseline, retrieval.search(RISK, PASSAGES, 2, ignored -> true));
    }

    @Test
    void avoidsModelCallsWhenNotNeededAndChecksEveryCandidateBeforeAndAfterRerank() {
        var offline = new StudyModel(new ModelGateway("", "", "", 3, JSON), JSON, 3);
        var plain = new SmartRetrieval(engine, model, false);
        assertEquals(plain.search(RISK, PASSAGES, 2, ignored -> true),
                new SmartRetrieval(engine, offline, true).search(RISK, PASSAGES, 2, ignored -> true));
        retrieval.search(RISK, List.of(), 3, ignored -> true);
        retrieval.search(RISK, List.of(PASSAGES.get(0)), 3, ignored -> true);
        assertEquals("sources_changed", retrieval.search(RISK, PASSAGES, 1, ignored -> false).status());
        assertEquals(0, calls.get());
        var checks = new AtomicInteger();
        reply = "{\"order\":[2,1]}";
        var result = retrieval.search(RISK, PASSAGES, 1, candidates -> {
            assertEquals(2, candidates.size());
            return checks.incrementAndGet() == 1;
        });
        assertEquals(1, calls.get());
        assertEquals(2, checks.get());
        assertEquals("sources_changed", result.status());
        assertTrue(result.hits().isEmpty());
    }

    @Test
    void contextualizesShortFollowUpsAndFallsBackToLexicalContextOnInvalidRewrite() {
        var follow = new Query("为什么呢", List.of("风险评估"));
        reply = "{\"query\":\"" + "超".repeat(501) + "\"}";
        var result = retrieval.search(follow, PASSAGES, 3, ignored -> true);
        assertEquals("ok", result.status());
        assertEquals(1, calls.get());
        assertEquals("风险评估", input.at("/previous/0").asText());
        assertTrue(follow.generationQuestion().contains("风险评估"));
        assertTrue(follow.generationQuestion().endsWith("为什么呢"));
    }

    private static Source source(String id, String text) {
        return new Source(id, "material", 1, 1, "private-name.txt", text, null, 1, 1, null);
    }
}
