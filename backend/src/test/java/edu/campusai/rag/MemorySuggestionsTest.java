package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MemorySuggestionsTest {
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 21);
    private final ObjectMapper json = new ObjectMapper();
    private final StudyModel offline = new StudyModel(null, json, 1) {
        @Override boolean configured() { return false; }
    };

    private List<MemorySuggestions.Suggestion> suggest(String question) {
        return new MemorySuggestions(offline).propose(question, "turn-1", MONDAY, MONDAY);
    }

    @Test void answerPreferencesWorkWithoutAProviderOrACourseSearch() {
        for (String input : List.of("我喜欢简单的回答", "我比较喜欢简短一点的解释", "我希望你以后回答简单点",
                "以后请简单一点回答", "我偏好通俗易懂的讲解", "我喜欢你直接说重点", "我喜欢代码示例",
                "以后回答尽量短一点", "请记住我喜欢简单的回答", "我不喜欢简单的回答",
                "以后，回答我简单一点。", "我想让你以后简洁回答我的问题")) {
            assertTrue(AnswerPreference.standalone(input), input);
            var result = suggest(input);
            assertEquals(1, result.size(), input);
            assertEquals("preference", result.get(0).kind(), input);
            assertTrue(input.contains(result.get(0).text()), input);
        }
        var both = suggest("我喜欢简单的回答，什么是需求分析？");
        assertEquals(List.of(new MemorySuggestions.Suggestion("preference","我喜欢简单的回答","turn-1")), both);
        assertTrue(AnswerPreference.detail("我不喜欢简单的回答").contains("步骤"));
        assertTrue(AnswerPreference.detail("我更喜欢简洁的回复").contains("简明"));
        assertFalse(AnswerPreference.standalone("我喜欢简单的回答，帮我分析软件需求"));
    }

    @Test void explicitPreferenceDoesNotDependOnModelExtraction() {
        var parser = new MemorySuggestions(new StudyModel(null,json,1) {
            @Override boolean configured() { return true; }
            @Override JsonNode complete(String system, Object input, int maxTokens) {
                throw new AssertionError("A clear preference does not require model extraction");
            }
        });
        var expected = new MemorySuggestions.Suggestion("preference","我喜欢简单的回答","q");
        assertEquals(List.of(expected), parser.propose("我喜欢简单的回答", "q", MONDAY, MONDAY));
        assertEquals(List.of(expected), parser.propose("我喜欢简单的回答，什么是需求分析？", "q", MONDAY, MONDAY));
    }

    @Test void simpleDoesNotTurnEveryRequestOrPersonalRemarkIntoAStudyPreference() {
        for (String input : List.of("我喜欢简单的题目", "我喜欢简单的生活", "这个问题简单回答一下",
                "请简单回答这道题", "这次请用简短的回答", "我喜欢简单的回答吗？", "如果我喜欢简单的回答",
                "我同学喜欢简单的回答", "不要记住我喜欢简单的回答", "我以前喜欢简单的回答")) {
            assertTrue(suggest(input).isEmpty(), input);
        }
    }

    @Test void keepsDistinctDifficultiesAndSkipsRepeatedOrVagueStatements() {
        var results = suggest("我一直分不清边界值和等价类，我分不清边界值和等价类。UML 的依赖方向我总是记不住，怎么办？我还是不懂。");
        assertEquals(List.of("我一直分不清边界值和等价类", "UML 的依赖方向我总是记不住"),
                results.stream().map(MemorySuggestions.Suggestion::text).toList());
        assertTrue(results.stream().allMatch(s -> s.kind().equals("difficulty") && s.questionId().equals("turn-1")));
        assertTrue(MemorySuggestions.equivalent("我喜欢 UML 图示。", "喜欢uml图示"));
        assertFalse(MemorySuggestions.equivalent("我不喜欢代码例子", "喜欢代码例子"));
    }

    @Test void interpretsDurationsAndRelativeDatesUsingTheOriginalQuestionDay() {
        var values = suggest("我每晚只能挤出一个半小时，1月5号考试，目标是独立画用例图。");
        assertEquals(List.of("90", "2027-01-05", "目标是独立画用例图"),
                values.stream().map(MemorySuggestions.Suggestion::text).toList());
        assertEquals("2027-01-12", suggest("我的考试日期改为2027年1月12日").get(0).text());
        assertEquals("45", suggest("每天有四十五分钟复习").get(0).text());
        assertEquals("30", suggest("我每天可以学习半小时").get(0).text());
        assertTrue(suggest("每天学习五小时，2027年2月30日考试").isEmpty());
        assertTrue(new MemorySuggestions(offline).propose("明天考试", "old", MONDAY, MONDAY.plusDays(2)).isEmpty());
    }

    @Test void treatsQuestionsAndThirdPartyDetailsAsNonEvidenceBeforeCallingTheModel() {
        StudyModel forbidden = new StudyModel(null, json, 1) {
            @Override boolean configured() { return true; }
            @Override JsonNode complete(String system, Object input, int maxTokens) {
                throw new AssertionError("No eligible student statement should reach the provider");
            }
        };
        var extractor = new MemorySuggestions(forbidden);
        for (String question : List.of("你还记得我的考试时间吗？", "我是不是下周三考试", "每天复习60分钟够吗？",
                "如果我明天考试，每天学两小时够吗？", "我同学说他分不清用例关系，下周三考试。",
                "我之前不懂需求分析，现在明白了。", "我的学号是123456，我喜欢举例。",
                "别记这次内容，我分不清用例的包含和扩展。")) {
            assertTrue(extractor.propose(question, "question", MONDAY, MONDAY).isEmpty(), question);
        }
    }

    @Test void ordinaryCourseQuestionsAndSingleTasksDoNotBecomePersonalGoals() {
        for (String text : List.of("测试计划有什么用？", "解释一下复习计划", "请帮我生成学习计划",
                "我喜欢打篮球", "今天复习了考试大纲吗？", "今天复习考试大纲", "下周三考试范围公布", "程序不会自动退出", "下周三开始备课")) {
            assertTrue(suggest(text).isEmpty(), text);
        }
    }

    @Test void onlyUsesGroundedShortQuotesAndNeverFlipsANegativePreference() throws Exception {
        JsonNode answer = json.readTree("""
                {"items":[{"kind":"difficulty","quote":"分不清包含和扩展"},
                          {"kind":"preference","quote":"喜欢代码示例"},
                          {"kind":"goal","quote":"我想学会写测试用例"},
                          {"kind":"exam","quote":"2026-12-24"}]}
                """);
        StudyModel model = new StudyModel(null, json, 1) {
            @Override boolean configured() { return true; }
            @Override JsonNode complete(String system, Object input, int maxTokens) {
                assertFalse(input.toString().contains("王同学"));
                return answer;
            }
        };
        var values = new MemorySuggestions(model).propose(
                "王同学说他想转专业。我看了好几遍课件还是分不清包含和扩展，我不喜欢代码示例。", "turn", MONDAY, MONDAY);
        assertEquals(List.of("分不清包含和扩展", "我不喜欢代码示例"),
                values.stream().map(MemorySuggestions.Suggestion::text).toList());
    }
}
