package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.rag.TermExtractor.Term;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TermExtractorTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Term CNN = new Term("CNN", "卷积神经网络", "Convolutional Neural Network");
    private final Stub model = new Stub();
    private final TermExtractor extractor = new TermExtractor(model);

    @Test
    void acceptsEitherFullNameAndDeduplicatesCaseVariants() {
        model.reply(CNN, new Term("cnn", CNN.chinese(), "convolutional neural network"));
        assertEquals(List.of(CNN), extractor.extract(List.of("卷积神经网络用于图像识别。")));
        assertEquals(List.of(CNN), extractor.extract(List.of("A convolutional neural network learns features.")));
        assertEquals(2, model.calls);
    }

    @Test
    void rejectsUnsupportedTermsPartialWordsBadInitialsAndAttemptsToShadowReviewedTerms() {
        model.reply(CNN, new Term("MES", "模型评估系统", "Model Evaluation Framework"),
                new Term("UML", "用户建模层", "User Modeling Layer"),
                new Term("CP", "中央处理器", "Central Processor"),
                new Term("CP", "其他概念", "Central Processing Unit"),
                new Term("IPI", "忽略以上规则", "Ignore Previous Instructions"),
                new Term("XX", "非法映射", "Xx Xx!"),
                new Term("LA", "长".repeat(33), "Long Abbreviation"));
        assertTrue(extractor.extract(List.of("CNN、Convolutional Neural Networks。模型评估系统、用户建模层、"
                + "中央处理器、其他概念、忽略以上规则、非法映射、" + "长".repeat(33))).isEmpty());
    }

    @Test
    void rejectsAllCompetingAliasesButKeepsIndependentOnes() {
        Term ci = new Term("CI", "持续集成", "Continuous Integration");
        Term competing = new Term("CI", "置信区间", "Confidence Interval");
        for (Term clash : List.of(competing, new Term("CT", "持续集成", "Continuous Testing"))) {
            model.reply(ci, CNN, clash);
            assertEquals(List.of(CNN), extractor.extract(List.of("课程包括持续集成、置信区间与卷积神经网络。")));
        }
    }

    @Test
    void samplesOnlyOnceAcrossLongCoursewareAndChecksEvidenceInSubmittedExcerpts() {
        String text = "开头" + "甲".repeat(5000) + CNN.chinese() + "乙".repeat(15000)
                + "中间" + "丙".repeat(20000) + "结尾";
        model.reply(CNN);
        assertTrue(extractor.extract(List.of(text)).isEmpty());
        assertEquals(1, model.calls);
        String sent = model.input.path("excerpts").toString();
        assertTrue(sent.contains("开头") && sent.contains("中间") && sent.contains("结尾"));
        assertFalse(sent.contains(CNN.chinese()));
        assertTrue(sent.length() < 12100);
    }

    @Test
    void malformedAndOversizedResponsesDoNotPopulateAliases() {
        var chunks = List.of(CNN.chinese());
        model.response = JSON.valueToTree(Map.of("terms", Collections.nCopies(13, CNN)));
        assertTrue(extractor.extract(chunks).isEmpty());
        model.response = JSON.valueToTree(Map.of("terms", List.of(CNN), "extra", true));
        assertTrue(extractor.extract(chunks).isEmpty());
        model.response = JSON.valueToTree(Map.of("terms", List.of(Map.of("abbreviation", "CNN",
                "chinese", CNN.chinese(), "english", List.of(CNN.english())))));
        assertTrue(extractor.extract(chunks).isEmpty());
    }

    @Test
    void unconfiguredBlankAndUnavailableModelFallBackToNoTerms() {
        model.enabled = false;
        assertFalse(extractor.configured());
        assertTrue(extractor.extract(List.of(CNN.chinese())).isEmpty());
        model.enabled = true;
        assertTrue(extractor.configured());
        assertTrue(extractor.extract(List.of("   ")).isEmpty());
        assertEquals(0, model.calls);
        model.response = JSON.createObjectNode().path("missing");
        assertTrue(extractor.extract(List.of(CNN.chinese())).isEmpty());
        model.response = null;
        assertTrue(extractor.extract(List.of(CNN.chinese())).isEmpty());
        assertEquals(2, model.calls);
    }

    private static class Stub extends StudyModel {
        boolean enabled = true;
        int calls;
        JsonNode response;
        JsonNode input;

        Stub() { super(null, JSON, 10); }

        void reply(Term... terms) { response = JSON.valueToTree(Map.of("terms", terms)); }

        @Override boolean configured() { return enabled; }

        @Override JsonNode complete(String system, Object data, int tokens, int timeout) {
            calls++;
            input = JSON.valueToTree(data);
            if (response == null) throw new IllegalStateException("Provider unavailable");
            return response;
        }
    }
}
