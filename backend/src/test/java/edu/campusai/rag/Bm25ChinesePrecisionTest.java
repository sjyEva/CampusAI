package edu.campusai.rag;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Bm25ChinesePrecisionTest {
    private final Bm25Engine engine = new Bm25Engine(0.5);

    @Test
    void suffixAloneCannotSupportATopicEvenAtLowCoverage() {
        var unrelated = List.of(new Bm25Engine.Document("a", "软件模型化、虚拟化与可视化。"));
        for (var query : List.of("光栅化", "什么是光栅化？")) {
            assertThat(engine.search(unrelated, query, 3)).as(query).isEmpty();
            assertThat(new Bm25Engine(0.1).search(unrelated, query, 3)).as(query).isEmpty();
        }
    }

    @Test
    void preservesRealTopicPartialCoverageAndStandaloneTerms() {
        var docs = List.of(new Bm25Engine.Document("core", "光栅图像"),
                new Bm25Engine.Document("full", "光栅化"), new Bm25Engine.Document("other", "可视化"));
        assertThat(engine.search(docs, "光栅化", 3)).extracting(Bm25Engine.Hit::id)
                .containsExactly("full", "core");
        assertThat(new Bm25Engine(1).search(docs, "光栅化", 3)).extracting(Bm25Engine.Hit::id)
                .containsExactly("full");
        for (String word : List.of("化", "栈", "锁", "图")) {
            assertThat(engine.search(List.of(new Bm25Engine.Document("id", word)), word, 1)).hasSize(1);
        }
    }

    @Test
    void oneExplicitCompoundMustSurviveBeforeTopKEvenAcrossSlideLineWraps() {
        var fragments = List.of(new Bm25Engine.Document("a", "模式 函数 模式 函数"),
                new Bm25Engine.Document("b", "设计模式和映射函数"),
                new Bm25Engine.Document("c", "数据库设计中的关系模\n式"),
                new Bm25Engine.Document("d", "数据库设计中的函数依赖"));
        for (String query : List.of("关系模式 函数依赖", "关系模式　函数依赖", "关系模式   函数依赖",
                "关系模式 函数依赖？", "关系模式，函数依赖", "关系模式、函数依赖")) {
            assertThat(engine.search(fragments, query, 4)).as(query).extracting(Bm25Engine.Hit::id)
                    .containsExactlyInAnyOrder("c", "d");
            assertThat(engine.search(fragments, query, 1)).as(query).extracting(Bm25Engine.Hit::id)
                    .hasSize(1).doesNotContain("a", "b");
        }
    }

    @Test
    void fullCoverageAllowsParaphrasesWithoutLiteralCompounds() {
        var docs = List.of(new Bm25Engine.Document("paraphrase", "软件的测试涉及需求的分析。"));
        assertThat(engine.search(docs, "软件测试 需求分析", 1))
                .extracting(Bm25Engine.Hit::coverage).containsExactly(1.0);
    }

    @Test
    void repeatingAKeywordDoesNotIntroduceAPhraseRequirement() {
        var doc = List.of(new Bm25Engine.Document("one", "性能的测试方法"));
        assertThat(engine.search(doc, "性能测试 性能测试", 1))
                .hasSize(1).isEqualTo(engine.search(doc, "性能测试", 1));
    }

    @Test
    void singleKeywordsAndQuestionsRetainOrdinaryCoverage() {
        var doc = List.of(new Bm25Engine.Document("one", "模式与函数"));
        assertThat(engine.search(doc, "模式 函数", 3)).hasSize(1);
        assertThat(engine.search(doc, "关系模式 函数是什么？", 3)).hasSize(1);
    }
}
