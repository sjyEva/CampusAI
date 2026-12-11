package edu.campusai.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Independent contrastive fixtures; no sealed acceptance questions or answers. */
class CandidateEvidenceConstraintsTest {
    private final Bm25Engine engine = new Bm25Engine(0.5);

    private CandidateEvidenceConstraints.Requirement query(String question) {
        return CandidateEvidenceConstraints.forQuery(question, engine::tokenize);
    }

    @Test
    void requiresADefaultFactForTheRequestedSubject() {
        var rule = query("连接池的默认最大连接数是多少？");
        assertThat(rule.active()).isTrue();
        assertThat(rule.evaluate("连接池最大连接数限制同时建立的连接数量。").accepted()).isFalse();
        assertThat(rule.evaluate("连接池默认最大连接数为 24。").accepted()).isTrue();
        assertThat(rule.evaluate("连接池缺省最大连接数为 24。").accepted()).isTrue();
        assertThat(rule.evaluate("连接池最大连接数可配置。线程池默认最大线程数为 24。").accepted()).isFalse();
        assertThat(rule.evaluate("连接池最大连接数可配置，线程池默认最大线程数为 24。").accepted()).isFalse();
        assertThat(rule.evaluate("连接池最大连接数依赖配置而线程池默认最大线程数为 24。").accepted()).isFalse();
    }

    @Test
    void rejectsNegatedHypotheticalAndUnknownDefaults() {
        var rule = query("连接池的默认最大连接数是多少？");
        for (String text : List.of(
                "不能把连接池最大连接数 24 当成默认设置。",
                "连接池默认最大连接数不是 24。",
                "假设连接池默认最大连接数为 24。",
                "示例中连接池默认最大连接数为 24。",
                "连接池默认最大连接数为未知。",
                "连接池默认最大连接数是可配置的参数。",
                "连接池默认最大连接数由部署配置决定。")) {
            assertThat(rule.evaluate(text).accepted()).as(text).isFalse();
        }
        assertThat(rule.evaluate("连接池默认最大连接数为 24。其他示例配置另行说明。").accepted()).isTrue();
    }

    @Test
    void acceptsAnExplicitDisabledDefaultInsteadOfTreatingAllNegationAsMissing() {
        var rule = query("压缩功能的默认设置是什么？");
        assertThat(rule.evaluate("压缩功能默认不启用。").accepted()).isTrue();
        assertThat(rule.evaluate("压缩功能默认关闭。").accepted()).isTrue();
        assertThat(rule.evaluate("压缩功能默认设置可以调整。").accepted()).isFalse();
    }

    @Test
    void acceptsConcreteDefaultsStartingWithKeAndDoesNotAcceptADefinitionAsAValue() {
        var rule = query("数据库事务的默认隔离级别究竟是什么？");
        assertThat(rule.evaluate("数据库事务默认隔离级别为可重复读。").accepted()).isTrue();
        assertThat(rule.evaluate("数据库事务默认隔离级别是可配置的参数。").accepted()).isFalse();
        assertThat(rule.evaluate("数据库事务默认隔离级别是数据库未主动配置时采用的事务隔离级别。")
                .accepted()).isFalse();
    }

    @Test
    void observedPercentageNeedsTheSubjectMeasurementAndAnActualPercentage() {
        var rule = query("缓存命中率的实测百分比是多少？");
        assertThat(rule.active()).isTrue();
        assertThat(rule.evaluate("缓存命中率表示访问命中缓存的比例。").accepted()).isFalse();
        assertThat(rule.evaluate("缓存命中率实测为 83.5%。").accepted()).isTrue();
        assertThat(rule.evaluate("缓存命中率实际测量为百分之八十三点五。").accepted()).isTrue();
        assertThat(rule.evaluate("缓存命中率为 83.5%。").accepted()).isFalse();
        assertThat(rule.evaluate("缓存命中率需要测量。磁盘利用率实测为 83.5%。").accepted()).isFalse();
        assertThat(rule.evaluate("缓存命中率需要测量，磁盘利用率实测为 83.5%。").accepted()).isFalse();
        assertThat(rule.evaluate("缓存命中率待统计而网络成功率实测为 83.5%。").accepted()).isFalse();
        assertThat(rule.evaluate("缓存命中率待统计并且网络成功率实测为 83.5%。").accepted()).isFalse();
    }

    @Test
    void keepsTheRequestedPeriodWithTheObservedNumber() {
        var rule = query("2026年第二季度缓存命中率的实测百分比是多少？");
        assertThat(rule.evaluate("2026年第二季度缓存命中率实测为 83.5%。").accepted()).isTrue();
        assertThat(rule.evaluate("2025年第二季度缓存命中率实测为 83.5%。").accepted()).isFalse();
        assertThat(rule.evaluate("2026年第一季度缓存命中率实测为 83.5%。").accepted()).isFalse();
        assertThat(rule.evaluate("2026年第二季度开展缓存实验。2025年第二季度缓存命中率实测为 83.5%。").accepted()).isFalse();
        var relative = query("本学期缓存命中率的实测百分比是多少？");
        assertThat(relative.evaluate("上学期缓存命中率实测为 83.5%。").accepted()).isFalse();
        assertThat(relative.evaluate("本学期缓存命中率实测为 83.5%。").accepted()).isTrue();
        var spaced = query("2026 年 3 月缓存命中率的实测百分比是多少？");
        assertThat(spaced.evaluate("2025年3月缓存命中率实测为83.5%。").accepted()).isFalse();
        assertThat(spaced.evaluate("2026年2月缓存命中率实测为83.5%。").accepted()).isFalse();
        assertThat(spaced.evaluate("2026年3月缓存命中率实测为83.5%。").accepted()).isTrue();
        assertThat(spaced.evaluate("2026 年 3 月缓存命中率实测为83.5%。").accepted()).isTrue();
    }

    @Test
    void excludesHypotheticalTargetsAndFormulaConstantsFromObservedPercentages() {
        var rule = query("缓存命中率的实测百分比是多少？");
        for (String text : List.of(
                "假设缓存命中率实测为 83.5%。",
                "例如缓存命中率实测为 83.5%。",
                "缓存命中率实测目标为 83.5%。",
                "缓存命中率实测未达到 83.5%。",
                "缓存命中率实测公式为命中次数除以总次数再乘以 100%。",
                "缓存命中率没有实测记录；83.5% 只是其他指标。")) {
            assertThat(rule.evaluate(text).accepted()).as(text).isFalse();
        }
    }

    @Test
    void leavesConceptMethodAndWhetherCoveredQuestionsToOrdinaryRetrieval() {
        for (String question : List.of(
                "什么是数据库事务隔离级别？",
                "什么是默认隔离级别？",
                "默认配置的含义是什么？",
                "缓存命中率如何计算？",
                "缓存命中率的计算公式是什么？",
                "如何测量缓存命中率的实际百分比？",
                "怎样配置连接池默认最大连接数？",
                "课件是否提及连接池默认最大连接数？",
                "资料有没有给出本学期缓存命中率的实测百分比？")) {
            var rule = query(question);
            assertThat(rule.active()).as(question).isFalse();
            assertThat(rule.evaluate("本资料没有介绍这个细节。").accepted()).isTrue();
        }
    }

    @Test
    void nonPercentagePhysicalRatesKeepTheirOwnUnits() {
        for (String question : List.of("实际采样频率是多少？", "实测帧率是多少？", "实测功率是多少？",
                "实际采样率是多少？", "实测码率是多少？")) {
            var rule = query(question);
            assertThat(rule.active()).as(question).isFalse();
        }
        assertThat(query("缓存命中率实测是多少？").evaluate("缓存命中率实测为83.5%。").accepted()).isTrue();
        assertThat(engine.search(List.of(new Bm25Engine.Document("sample", "实际采样频率为48千赫兹。")),
                "实际采样频率是多少？", 3)).extracting(Bm25Engine.Hit::id).containsExactly("sample");
    }

    @Test
    void reportsBoundedReasonsAndDoesNotInventASubject() {
        var unspecified = query("默认值是多少？");
        assertThat(unspecified.evaluate("某功能默认为关闭。").reason()).isEqualTo("missing_subject_anchor");
        assertThat(query("缓存命中率的实测百分比是多少？").evaluate("").reason())
                .isEqualTo("missing_same_context_observed_percentage");
        assertThat(query("连接池默认最大连接数是多少？").evaluate("连接池用于复用连接。").reason())
                .isEqualTo("missing_same_context_default_setting");
    }
}
