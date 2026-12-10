package edu.campusai.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Self-authored contrastive examples, independent of F's sealed questions. */
class Bm25EvidenceRegressionTest {
    private final Bm25Engine engine = new Bm25Engine(0.5);

    @Test
    void aDefaultSettingQuestionRequiresMoreThanTheRelatedConcept() {
        var concept = doc("concept", "数据库事务的隔离级别会影响并发行为，具体实现需要结合数据库配置。"
                + "网络连接的默认超时为三十秒。");
        assertThat(engine.search(List.of(concept), "数据库事务的默认隔离级别是什么？", 3)).isEmpty();
        var answer = doc("answer", "数据库事务的缺省隔离级别为串行化，用户可以调整该设置。");
        assertThat(engine.search(List.of(concept, answer), "数据库事务的默认隔离级别是什么？", 1))
                .extracting(Bm25Engine.Hit::id).containsExactly("answer");
    }

    @Test
    void measuredPercentageCannotBorrowANumberFromAnotherTopic() {
        var concept = doc("concept", "课程练习正确率表示答对题数占总作答题数的比例。"
                + "本次实测网络请求成功率为百分之九十八。");
        assertThat(engine.search(List.of(concept), "课程练习正确率的实测百分比是多少？", 3)).isEmpty();
        var answer = doc("answer", "本次实测课程练习正确率为87.5%。");
        assertThat(engine.search(List.of(concept, answer), "课程练习正确率的实测百分比是多少？", 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("answer");
    }

    @Test
    void measuredPercentageMustBelongToTheRequestedPeriod() {
        var old = doc("old", "2025年实测课程练习正确率为87.5%。");
        var current = doc("current", "2026年实测课程练习正确率为91%。");
        assertThat(engine.search(List.of(old, current), "2026年课程练习正确率的实测百分比是多少？", 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("current");
    }

    @Test
    void conceptAndCalculationQuestionsStillRetrieveTheirDefinitions() {
        var documents = List.of(doc("definition", "课程练习正确率通过答对题数除以总作答题数计算。"));
        assertThat(engine.search(documents, "课程练习正确率如何计算？", 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("definition");
        assertThat(engine.search(List.of(doc("default", "默认隔离级别是数据库未主动配置时采用的事务隔离级别。")),
                "什么是默认隔离级别？", 3)).isNotEmpty();
    }

    @Test
    void validConstrainedRequestsRemainIndependentAcrossSuccessiveSearches() {
        var documents = List.of(doc("same-id", "本次实测课程练习正确率为87.5%。"));
        assertThat(engine.search(documents, "课程练习正确率的实测百分比是多少？", 3)).hasSize(1);
        assertThat(engine.search(List.of(doc("same-id", "课程练习正确率表示答对题数占总作答题数的比例。")),
                "课程练习正确率的实测百分比是多少？", 3)).isEmpty();
        assertThat(engine.search(documents, "课程练习正确率的实测百分比是多少？", 3)).hasSize(1);
    }

    private static Bm25Engine.Document doc(String id, String text) {
        return new Bm25Engine.Document(id, text);
    }
}
