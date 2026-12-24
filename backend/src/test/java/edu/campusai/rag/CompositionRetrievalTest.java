package edu.campusai.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CompositionRetrievalTest {
    private final Bm25Engine engine = new Bm25Engine(0.5);
    private static final String QUESTION = "软件由哪三部分组成？";
    private static final Bm25Engine.Document FORMULA = new Bm25Engine.Document("definition",
            "软件的定义和特点\n软件=程序+数据+文档\n程序是指令序列。数据是处理对象。文档包含开发与使用说明。");
    private static final Bm25Engine.Document SUMMARY = new Bm25Engine.Document("summary",
            "软件危机\n软件是程序、数据及相关文档的完整集合。软件开发需要多人协作。");

    @Test
    void definitionWinsBeforeTopKRegardlessOfInputOrderOrTermFrequency() {
        var table = new Bm25Engine.Document("table", "判定表由条件桩、动作桩、条件项和动作项四个部分组成。\n软件工程");
        for (var documents : List.of(List.of(SUMMARY, table, FORMULA), List.of(FORMULA, table, SUMMARY))) {
            for (String question : List.of(QUESTION, "软件由哪三部分组成", "请问，软件是由哪 3 个部分组成的？")) {
                assertThat(ids(documents, question, 1)).containsExactly("definition");
                assertThat(ids(documents, question, 3)).containsExactly("definition");
            }
            assertThat(ids(documents, "判定表由哪四部分组成？", 3)).containsExactly("table");
        }
        assertThat(ids(List.of(SUMMARY), QUESTION, 3)).containsExactly("summary");
    }

    @Test
    void requiresTheRightSubjectAndExactlyTheRequestedNumberOfDistinctItems() {
        var distractors = List.of("软件设计=输入+输出+控制", "应用软件=甲+乙+丙", "软件=程序+数据",
                "软件=程序+数据+文档+硬件", "软件=程序++文档", "软件=程序+数据+数据",
                "软件由哪三部分组成？", "软件不包括程序、数据和文档。", "软件工程\n数据项的组成方式有顺序、选择、重复。");
        for (String text : distractors) {
            assertThat(ids(List.of(new Bm25Engine.Document("bad", text)), QUESTION, 1)).as(text).isEmpty();
        }
        assertThat(ids(List.of(FORMULA, SUMMARY), "软件由哪四部分组成？", 3)).isEmpty();
    }

    @Test
    void aProcessStepDoesNotOwnTheRestOfTheFlowChart() {
        var flow = new Bm25Engine.Document("flow", "需求分析\n软件设计\n程序编码\n测试\n运行维护");
        assertThat(ids(List.of(flow), "软件设计由哪三部分组成？", 3)).isEmpty();
        for (String text : List.of("软件由程序、数据和文档四部分组成。", "软件是程序、数据和文档吗？")) {
            assertThat(ids(List.of(new Bm25Engine.Document("bad", text)), QUESTION, 1)).isEmpty();
        }
    }

    @Test
    void bilingualLabelsMustBeDistinctAndPageNumbersAreNotParts() {
        String title = "软件(software)：\n与硬件相互依存的部分，包括\n";
        String labels = "程序(program)：指令。\n数据(data)：信息。\n文档(document)：说明。";
        for (String text : List.of(title + labels, "软件的定义\n软件\n程序\n数据\n文档\n5")) {
            assertThat(ids(List.of(new Bm25Engine.Document("ok", text)), QUESTION, 1)).containsExactly("ok");
        }
        for (String text : List.of(title + labels.replace("文档", "数据"), "软件\n程序\n数据\n5")) {
            assertThat(ids(List.of(new Bm25Engine.Document("bad", text)), QUESTION, 1)).isEmpty();
        }
    }

    @Test
    void acceptsOtherSubjectsAndKeepsOriginalDocumentUnchanged() {
        String text = "报文 ＝ 首部 ＋ 数据";
        var doc = new Bm25Engine.Document("packet", text);
        assertThat(ids(List.of(doc), "报文由哪两部分组成？", 3)).containsExactly("packet");
        assertThat(doc.text()).isEqualTo(text);
        for (String list : List.of("软件的组成：\n程序\n数据\n文档", "软件由程序、数据和文档组成。")) {
            assertThat(ids(List.of(new Bm25Engine.Document("list", list)), QUESTION, 1)).containsExactly("list");
        }
    }

    private List<String> ids(List<Bm25Engine.Document> documents, String question, int limit) {
        return engine.search(documents, question, limit).stream().map(Bm25Engine.Hit::id).toList();
    }
}
