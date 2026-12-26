package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.rag.RagTypes.Source;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StudyQuizQualityTest {
    private static final String ADMIN = """
            示例大学 计算机与软件学院 示例姓名
            软件工程的授 课 老 师是示例姓名。
            第六章统一建模语言的教学安排是2课时。
            课程目标1：理解结构化分析方法，支持毕业要求3.4。
            上课时间是每周四上午八点至十点。
            期末考核包括平时成绩和卷面成绩。
            课程组的联系邮箱是teacher@example.edu。
            The course instructor is Prof. Example.
            """;
    private static final String BOUNDARY = "边界值分析通过选择输入范围边界及其相邻值来检查程序是否正确处理临界条件。";
    private static final String CLASSES = "等价类划分把预期行为相同的输入归为一组，从各组中选择代表性的测试数据。";
    private static final String REGRESSION = "回归测试用于检查修改是否引入新的缺陷。";

    private static Source source(String id, String text) {
        return new Source(id, id, 2, 1, "课程介绍.pptx", text, null, null, null, null, 3, null, null);
    }

    private static class Proposals extends StudyModel {
        final ObjectMapper mapper = new ObjectMapper();
        JsonNode input;

        Proposals() { super(null, null, 1); }

        @Override boolean configured() { return true; }
        @Override JsonNode complete(String system, Object data, int tokens, int timeout) {
            input = mapper.valueToTree(data);
            return mapper.valueToTree(Map.of("items", List.of(
                    Map.of("id", 1, "term", "边界值分析", "others", List.of("授课老师", "主要", "等价类划分"),
                            "clue", "输入范围边界及其相邻值"),
                    Map.of("id", 2, "term", "等价类划分", "others", List.of("回归测试", "边界值分析"),
                            "clue", "资料中不存在的教学提示"),
                    Map.of("id", 3, "term", "检查", "others", List.of("主讲教师", "专业课程")))));
        }
    }

    @Test
    void administrativeMaterialNeverBecomesAQuestionOrProviderInput() {
        var model = new Proposals();
        var quiz = new StudyDrafts(model, new Bm25Engine(.5)).quiz(List.of(source("intro", ADMIN)));
        assertEquals("no_evidence", quiz.status());
        assertTrue(quiz.questions().isEmpty());
        assertNull(model.input);
    }

    @Test
    void offlineQuizUsesWholeConceptsAndNeverPadsTheResultWithAdministrativeText() {
        var offline = new Proposals() { @Override boolean configured() { return false; } };
        var draft = new StudyDrafts(offline, new Bm25Engine(.5));
        var intro = source("intro", ADMIN);
        var handout = source("lecture", BOUNDARY + CLASSES + REGRESSION);
        var quiz = draft.quiz(List.of(intro, handout, source("duplicate", CLASSES)));
        assertEquals("extractive", quiz.status());
        assertEquals(3, quiz.questions().size());
        var expected = Set.of("边界值分析", "等价类划分", "回归测试");
        var answers = new HashSet<String>();
        for (var q : quiz.questions()) {
            assertEquals(handout, q.source());
            assertEquals(expected, Set.copyOf(q.options()));
            String term = q.options().get(q.correct());
            answers.add(term);
            assertEquals(q.quote(), q.prompt().substring("按原文填空：".length()).replace("____", term));
        }
        assertEquals(expected, answers);
        assertEquals("no_evidence", draft.quiz(List.of(intro, source("one", BOUNDARY))).status());
    }

    @Test
    void sameSlideCanContainBothLogisticsAndFactsButOnlyFactsReachTheProvider() {
        var model = new Proposals();
        var quiz = new StudyDrafts(model, new Bm25Engine(.5))
                .quiz(List.of(source("mixed", ADMIN + BOUNDARY + CLASSES + REGRESSION)));
        assertEquals("generated", quiz.status());
        var lines = model.input.path("sources");
        assertEquals(3, lines.size());
        assertEquals(BOUNDARY, lines.get(0).path("text").asText());
        assertEquals(CLASSES, lines.get(1).path("text").asText());
        assertEquals(REGRESSION, lines.get(2).path("text").asText());
        assertEquals(3, quiz.questions().size());
        assertTrue(quiz.questions().get(0).explanation().contains("输入范围边界及其相邻值"));
        for (var q : quiz.questions()) {
            assertFalse(q.explanation().contains("不存在"));
            assertEquals(Set.of("边界值分析", "等价类划分", "回归测试"), Set.copyOf(q.options()));
        }
    }

    @Test
    void keepsKnowledgeAboutCourseSoftwareAndIgnoresPresentationNumbering() {
        assertEquals("功能需求", QuizContent.subject("功能需求描述系统应提供的行为，例如学生按课程名称搜索讲义。"));
        assertEquals("数据流", QuizContent.subject("④ 数据流描述的是被处理的数据，不应体现处理控制内容。"));
        assertEquals("CPU", QuizContent.subject("CPU 负责执行指令和处理运算。"));
        assertEquals("Regression testing", QuizContent.subject(
                "Regression testing is used to detect unexpected effects of changes."));
        assertEquals("", QuizContent.subject("边界值分析用于检查输入的边界条件吗？"));
    }
}
