package edu.campusai.rag;

import edu.campusai.rag.RagTypes.Source;
import edu.campusai.rag.TermExtractor.Term;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TermMatchesTest {
    private static final Term CI = new Term("CI", "持续集成", "Continuous Integration");
    private static final Source EXAMPLE = source("a", "持续集成能缩短反馈周期。");
    private static final Bm25Engine ENGINE = new Bm25Engine(0.5);

    private static Source source(String file, String text) {
        return new Source("chunk-" + file, file, 1, 1, file + ".txt", text, null, 1, 1, null);
    }

    @Test void neverPropagatesToAnUnrelatedFileOrMatchesPartialIdentifiers() {
        var dictionary = new TermMatches(Map.of("a", List.of(CI)));
        var docs = dictionary.documents(List.of(EXAMPLE, source("b", EXAMPLE.text())), "CI");
        assertEquals(List.of("chunk-a"), ENGINE.search(docs, "CI", 5).stream().map(Bm25Engine.Hit::id).toList());
        for (String query : List.of("CI/CD", "CI2", "CI-v2", "ACID", "CICD", "集成")) {
            assertEquals(EXAMPLE.text(), dictionary.documents(List.of(EXAMPLE), query).get(0).text());
        }
        assertEquals("CI/CD 和 CI2", dictionary.documents(List.of(source("a", "CI/CD 和 CI2")), "持续集成").get(0).text());
    }

    @Test void sharedAbbreviationsAreSuppressedWithoutLosingExactMatches() {
        Term stats = new Term("CI", "置信区间", "Confidence Interval");
        var dictionary = new TermMatches(Map.of("a", List.of(CI), "b", List.of(stats)));
        var sources = List.of(EXAMPLE, source("b", "估计置信区间"), source("c", "CI 的定义"));
        var docs = dictionary.documents(sources, "CI");
        assertEquals(List.of("chunk-c"), ENGINE.search(docs, "CI", 5).stream().map(Bm25Engine.Hit::id).toList());
        assertEquals(EXAMPLE.text(), docs.get(0).text());
    }

    @Test void fullNameQueriesFindAnAcronymWhileTheSourceStaysUnchanged() {
        var dictionary = new TermMatches(Map.of("a", List.of(CI)));
        var slide = source("a", "CI 缩短反馈周期。");
        for (String query : List.of("持续集成", "continuous integration", "Continuous-Integration")) {
            assertEquals(1, ENGINE.search(dictionary.documents(List.of(slide), query), query, 3).size(), query);
        }
        assertEquals("CI 缩短反馈周期。", slide.text());
    }
}
