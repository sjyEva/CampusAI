package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:study_tools;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "campusai.dev-password=CampusTest-Password", "campusai.rag.study-tools=true",
        "campusai.rag.model.base-url=", "campusai.rag.model.name="
})
@AutoConfigureMockMvc
class StudyToolsApiTest {
    private static final String ROOT = "/campusai/courses/1/rag";
    private static final String TEXT = "验收标准应写明前置条件、触发动作和可观察的预期结果。";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired TestModel model;

    @TestConfiguration
    static class LocalConfiguration {
        @Primary @Bean TestModel localModel(ModelGateway gateway, ObjectMapper mapper) {
            return new TestModel(gateway, mapper);
        }
    }

    static class TestModel extends StudyModel {
        final java.util.Queue<JsonNode> responses = new java.util.ArrayDeque<>();
        Runnable before;
        TestModel(ModelGateway gateway, ObjectMapper mapper) { super(gateway, mapper, 1); }
        @Override boolean configured() { return !responses.isEmpty() || before != null; }
        @Override JsonNode complete(String system, Object input, int tokens, int timeout) {
            if (before != null) before.run();
            return responses.isEmpty() ? MissingNode.getInstance() : responses.remove();
        }
    }
    private String student, other, teacher;

    @BeforeEach
    void setup() throws Exception {
        model.before = null;
        model.responses.clear();
        jdbc.sql("DELETE FROM rag_material").update();
        for (String user : List.of("student", "student2")) {
            jdbc.sql("MERGE INTO campus_course_enrollment KEY(course_id,student_username) VALUES(1,:u)").param("u", user).update();
        }
        student = login("student");
        other = login("student2");
        teacher = login("teacher");
    }

    @Test
    void scopeAndBodyAreStrict() throws Exception {
        assertTrue(call(get(ROOT + "/capabilities"), student, 200).path("studyTools").asBoolean());
        review("outline", Map.of(), teacher, 403);
        review("outline", Map.of("chapterId", "1"), student, 400);
        review("notes", Map.of("questionId", "x", "chapterId", 1), student, 400);
        review("plan", Map.of("minutesPerDay", 30, "days", 15), student, 400);
        review("plan", Map.of("minutesPerDay", 30, "days", 3, "goal", false), student, 400);
        review("quiz", Map.of("courseId", 2), student, 400);
        review("mistake", Map.of("key", "foreign"), student, 404);
        assertTrue(review("mistakes", Map.of(), student, 200).path("items").isEmpty());
        String hidden = upload("hidden.txt", TEXT, false);
        review("notes", Map.of("materialId", hidden), student, 404);
        assertEquals("no_evidence", review("outline", Map.of(), student, 200).path("status").asText());
        jdbc.sql("DELETE FROM campus_course_enrollment WHERE course_id=1 AND student_username='student'").update();
        review("notes", Map.of(), student, 404);
    }

    @Test
    void limitedSampleDoesNotMixFilesOrPersistSelfAssessment() throws Exception {
        String id = upload("lecture.txt", TEXT + "回归测试用于检查修改是否引入新的缺陷。", true);
        upload("unrelated.txt", "另外一份讲义中的信息。", true);
        Map<String, String> request = Map.of("materialId", id);
        JsonNode outline = review("outline", request, student, 200);
        assertEquals("extractive", outline.path("status").asText());
        assertFalse(outline.toString().contains("另外一份"));
        JsonNode quiz = review("quiz", request, student, 200);
        assertFalse(quiz.path("questions").isEmpty());
        for (var question : quiz.path("questions")) {
            String correct = question.path("options").get(question.path("correct").asInt()).asText();
            String prompt = question.path("prompt").asText().substring("按原文填空：".length());
            assertFalse(prompt.contains(correct));
            assertEquals(question.path("quote").asText(), prompt.replace("____", correct));
            assertTrue(question.path("source").path("text").asText().contains(question.path("quote").asText()));
        }
        assertTrue(review("mistakes", Map.of(), student, 200).path("items").isEmpty());
        JsonNode plan = review("plan", Map.of("days", 2, "minutesPerDay", 37), student, 200);
        assertEquals(2, plan.path("days").size());
        for (var day : plan.path("days")) {
            int total = 0;
            for (var task : day.path("tasks")) total += task.path("minutes").asInt();
            assertEquals(37, total);
        }
        for (int i = 0; i < 10; i++) upload("unit" + i + ".txt", "讲义内容为第" + i + "章的复习知识。", true);
        var sampled = review("outline", Map.of(), student, 200);
        assertTrue(sampled.path("partial").asBoolean());
        assertEquals(10, sampled.path("topics").size());
    }

    @Test
    void countedCompositionFindsTheDefinitionNotTheDesignChapter() throws Exception {
        String id = upload("definition.txt", "软件是程序、数据及相关文档的完整集合。", true);
        upload("design.txt", "软件设计分为三个部分组成，必须核对设计文档。", true);
        String question = "软件由哪三部分组成";
        var hits = call(get(ROOT + "/search").param("q", question), student, 200).path("hits");
        assertEquals(1, hits.size());
        assertEquals(id, hits.get(0).path("source").path("materialId").asText());
        var answer = call(post(ROOT + "/ask").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("question", question))), student, 200);
        assertEquals("retrieval_only", answer.path("status").asText());
        assertEquals(hits, answer.path("evidence"));
        hide(id);
        assertTrue(call(get(ROOT + "/search").param("q", question), student, 200).path("hits").isEmpty());
    }

    @Test
    void multipleFactsPerChunkKeepExactSentencesAndDoNotRepeatQuizPrompts() throws Exception {
        String second = "边界值分析选取输入范围的边界和相邻值。";
        String third = "回归测试检查修改后已有的功能是否仍符合需求。";
        String id = upload("course.txt", TEXT + second + third, true);
        var request = Map.of("materialId", id);
        var answers = List.of(
                Map.of("id", 1, "title", "需求评估框架", "summary", "验收标准应包括触发动作。"),
                Map.of("id", 2, "title", "边界值分析", "summary", "边界值分析需要相邻值。"),
                Map.of("id", 3, "title", "回归测试", "summary", "回归测试关注已有的功能。"),
                Map.of("id", 4, "title", "虚构", "summary", "捏造的原文。"));
        model.responses.add(json.valueToTree(Map.of("items", answers)));
        var result = review("outline", request, student, 200);
        assertEquals("generated", result.path("status").asText());
        assertEquals(3, result.path("topics").size());
        assertFalse(result.toString().contains("需求评估框架"));
        assertFalse(result.toString().contains("捏造"));
        assertEquals(second, result.at("/topics/1/quote").asText());
        var proposal = Map.of("id", 1, "term", "验收标准", "others", List.of("等价划分", "用户画像"));
        model.responses.add(json.valueToTree(Map.of("items", List.of(proposal, proposal,
                Map.of("id", 2, "term", "边界值分析", "others", List.of("语句覆盖", "随机测试"))))));
        var quiz = review("quiz", request, student, 200);
        assertEquals("generated", quiz.path("status").asText());
        assertEquals(3, quiz.path("questions").size());
        var seen = new java.util.HashSet<String>();
        for (var q : quiz.path("questions")) assertTrue(seen.add(q.path("quote").asText()));
    }

    @Test
    void excessModelItemsStillCoverBothChaptersWithoutUnboundedResults() throws Exception {
        var items = new java.util.ArrayList<Map<String, Object>>();
        for (int file = 0; file < 2; file++) {
            StringBuilder lecture = new StringBuilder();
            for (int index = 0; index < 8; index++) {
                int id = file * 8 + index + 1;
                lecture.append("验收标准应说明触发条件和预期结果，示例").append(id).append("。");
                items.add(Map.of("id", id, "title", "验收标准", "summary", "验收标准需要明确预期结果。"));
            }
            upload("chapter" + file + ".txt", lecture.toString(), true);
        }
        model.responses.add(json.valueToTree(Map.of("items", items)));
        var notes = review("notes", Map.of(), student, 200);
        assertEquals("generated", notes.path("status").asText());
        assertEquals(10, notes.path("notes").size());
        assertNotEquals(notes.at("/notes/0/source/materialId"), notes.at("/notes/9/source/materialId"));
    }

    @Test
    void questionNotesAreOwnerOnlyAndTrackPublication() throws Exception {
        String id = upload("lecture.txt", TEXT, true);
        JsonNode ask = call(post(ROOT + "/ask").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("question", "验收标准"))), student, 200);
        var body = Map.of("questionId", ask.path("questionId").asText());
        review("notes", body, other, 404);
        var notes = review("notes", body, student, 200);
        assertEquals("验收标准", notes.path("title").asText());
        assertTrue(notes.toString().contains(TEXT));
        hide(id);
        review("notes", body, student, 409);
    }

    @Test
    void acceptsOnlyExactQuotesAndChecksNumericClaimsAndPublicationAfterInference() throws Exception {
        String id = upload("lecture.txt", TEXT, true);
        var request = Map.of("materialId", id);
        java.util.Collections.addAll(model.responses,
                item(Map.of("id", 1, "title", "验收标准", "summary", "验收标准应包含触发动作。", "quote", TEXT)),
                item(Map.of("id", 1, "title", "验收标准", "summary", "验收标准的达标率为99%。", "quote", TEXT)),
                item(Map.of("id", 1, "term", "触发动作", "quote", TEXT, "others", List.of("缺陷跟踪", "需求变更"))),
                item(Map.of("id", 1, "term", "触发动作", "quote", "伪造的触发动作及题干不能被展示。", "others", List.of("错误"))),
                MissingNode.getInstance());
        assertEquals("generated", review("notes", request, student, 200).path("status").asText());
        var invalid = review("notes", request, student, 200);
        assertEquals("extractive", invalid.path("status").asText());
        assertFalse(invalid.toString().contains("99%"));
        assertEquals("generated", review("quiz", request, student, 200).path("status").asText());
        assertFalse(review("quiz", request, student, 200).toString().contains("伪造"));
        assertEquals("extractive", review("outline", request, student, 200).path("status").asText());
        model.before = () -> jdbc.sql("UPDATE rag_material SET published=FALSE WHERE id=:id").param("id", id).update();
        review("notes", request, student, 409);
    }

    private JsonNode item(Map<String, Object> item) {
        return json.valueToTree(Map.of("items", List.of(item)));
    }

    private String upload(String filename, String content, boolean publish) throws Exception {
        JsonNode material = call(multipart(ROOT + "/materials").file(new MockMultipartFile("file", filename,
                "text/plain", content.getBytes(StandardCharsets.UTF_8))), teacher, 200);
        String id = material.path("id").asText();
        if (publish) call(patch(ROOT + "/materials/" + id + "/publication")
                .contentType(MediaType.APPLICATION_JSON).content("{\"published\":true}"), teacher, 200);
        return id;
    }

    private void hide(String id) throws Exception {
        call(patch(ROOT + "/materials/" + id + "/publication")
                .contentType(MediaType.APPLICATION_JSON).content("{\"published\":false}"), teacher, 200);
    }

    private JsonNode review(String action, Object body, String token, int code) throws Exception {
        return call(post(ROOT + "/study/" + action).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body)), token, code);
    }

    private JsonNode call(MockHttpServletRequestBuilder request, String token, int code) throws Exception {
        var result = mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code)).andReturn();
        if (code == 200 && result.getRequest().getRequestURI().contains("/study/")) {
            assertTrue(result.getResponse().getHeader("Cache-Control").contains("no-store"));
        }
        return json.readTree(result.getResponse().getContentAsByteArray()).path("data");
    }

    private String login(String user) throws Exception {
        var response = mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("username", user, "password", "CampusTest-Password"))))
                .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsByteArray()).path("token").asText();
    }
}
