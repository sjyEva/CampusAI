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
