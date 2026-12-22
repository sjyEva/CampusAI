package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:personal_study_api;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "campusai.dev-password=PersonalStudy-Test", "campusai.rag.study-tools=true",
        "campusai.rag.model.base-url=", "campusai.rag.model.name=", "campusai.rag.model.api-key="
})
@AutoConfigureMockMvc
class PersonalStudyApiRegressionTest {
    private static final String COURSE = "/campusai/courses/1";
    private static final String STUDY = COURSE + "/rag/study/";
    private static final String TEXT = "残差连接通过恒等映射为梯度传播提供直接路径。";
    private static final String EXPLANATION = "恒等映射直接保留输入。";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired ReadBoundary boundary;
    private String teacher, student, other, questionId, key;

    @BeforeEach
    void setup() throws Exception {
        jdbc.sql("DELETE FROM campus_practice").update();
        jdbc.sql("DELETE FROM campus_question").update();
        jdbc.sql("DELETE FROM rag_material").update();
        jdbc.sql("MERGE INTO campus_course_enrollment KEY(course_id,student_username) VALUES(1,'student2')").update();
        teacher = login("teacher");
        student = login("student");
        other = login("student2");
        questionId = send(teacher, post(COURSE + "/questions"), Map.of(
                "chapterId", 101, "type", "single", "prompt", "残差连接使用什么映射？",
                "options", List.of("随机映射", "恒等映射", "对数映射"), "correct", 1, "explanation", EXPLANATION), 200)
                .path("id").asText();
        assertFalse(questionId.isBlank());
        key = "1:" + questionId;
    }

    @Test
    void switchingStudentsNeverExposesAnotherStudentsSubmittedSnapshot() throws Exception {
        submit(student, start(student), 0);
        var items = mistakes(student);
        assertEquals(1, items.size());
        assertEquals(key, items.get(0).path("key").asText());
        assertEquals(2, items.get(0).size());
        assertFalse(items.get(0).has("correct"));
        String otherAttempt = start(other);
        assertTrue(mistakes(other).isEmpty());
        analysis(other, 404);
        analysis(teacher, 403);
        send(other, post(STUDY + "mistake"), Map.of("key", key, "studentUsername", "student"), 400);
        send(other, post("/campusai/courses/2/rag/study/mistake"), Map.of("key", key), 404);
        submit(other, otherAttempt, 2);
        assertEquals("对数映射", analysis(other, 200).path("selected").asText());
        var original = analysis(student, 200);
        assertEquals("随机映射", original.path("selected").asText());
        assertEquals("恒等映射", original.path("correct").asText());
        assertEquals(EXPLANATION, original.path("analysis").asText());
        assertEquals("no_evidence", original.path("status").asText());
        assertTrue(original.path("source").isNull());
        jdbc.sql("DELETE FROM campus_course_enrollment WHERE course_id=1 AND student_username='student2'").update();
        analysis(other, 404);
        assertEquals(original, analysis(student, 200));
    }

    @Test
    void resubmissionIsIdempotentAndOnlyTheLatestAttemptCounts() throws Exception {
        String first = start(student);
        submit(student, first, 0);
        submit(student, first, 1);
        assertEquals("随机映射", analysis(student, 200).path("selected").asText());
        submit(student, start(student), 2);
        assertEquals(1, mistakes(student).size());
        assertEquals("对数映射", analysis(student, 200).path("selected").asText());
        assertTrue(plan(student, 1, 10).at("/days/0/tasks/0/reason").asText().contains("1 题中答错 1 题"));
        submit(student, start(student), 1);
        assertTrue(mistakes(student).isEmpty());
        analysis(student, 404);
        assertFalse(plan(student, 2, 35).toString().contains("重做错题"));
        assertEquals(3, call(student, get("/campusai/practice-attempts").param("courseId", "1"), 200).size());
    }

    @Test
    void teacherEditsCannotChangeTheIssuedAnswerOrExposeANewAnswerKey() throws Exception {
        String issued = start(student);
        send(teacher, put(COURSE + "/questions/" + questionId), Map.of(
                "chapterId", 102, "type", "single", "prompt", "新题干",
                "options", List.of("新版答案", "新版干扰项"), "correct", 0, "explanation", "新版解析"), 200);
        submit(student, issued, 0);
        var original = analysis(student, 200);
        assertEquals("恒等映射", original.path("correct").asText());
        assertEquals(EXPLANATION, original.path("analysis").asText());
        assertFalse(original.toString().contains("新版"));
        assertEquals(101, plan(student, 1, 10).at("/days/0/tasks/0/chapterId").asInt());
    }

    @Test
    void dailyBudgetIsExactAtBothLimitsAndWrongTopicsArePersonal() throws Exception {
        submit(student, start(student), 0);
        var shortest = plan(student, 1, 10);
        assertEquals(1, shortest.path("days").size());
        assertEquals(10, shortest.at("/days/0/tasks/0/minutes").asInt());
        assertEquals(101, shortest.at("/days/0/tasks/0/chapterId").asInt());
        var unrelated = plan(other, 1, 10);
        assertEquals(102, unrelated.at("/days/0/tasks/0/chapterId").asInt());
        assertFalse(unrelated.toString().contains("重做错题"));
        var longest = plan(student, 14, 240);
        assertEquals(14, longest.path("days").size());
        int day = 0;
        for (var entry : longest.path("days")) {
            assertEquals(++day, entry.path("day").asInt());
            int total = 0;
            for (var task : entry.path("tasks")) {
                int minutes = task.path("minutes").asInt();
                assertTrue(minutes > 0 && minutes <= 35);
                total += minutes;
            }
            assertEquals(240, total);
        }
        for (var invalid : List.of(Map.of("days", 0, "minutesPerDay", 10),
                Map.of("days", 14, "minutesPerDay", 241), Map.of("days", 1, "minutesPerDay", 9),
                Map.of("days", 1.5, "minutesPerDay", 30), Map.of("days", 1, "minutesPerDay", Long.MAX_VALUE),
                Map.of("days", 1, "minutesPerDay", 10, "goal", "甲".repeat(101)))) {
            send(student, post(STUDY + "plan"), invalid, 400);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void correctionCommittedDuringRetrievalInvalidatesBothFallbacks(boolean published) throws Exception {
        if (published) {
            var file = new MockMultipartFile("file", "讲义.txt", "text/plain", TEXT.getBytes(StandardCharsets.UTF_8));
            var material = call(teacher, multipart(COURSE + "/rag/materials").file(file), 200);
            send(teacher, patch(COURSE + "/rag/materials/" + material.path("id").asText() + "/publication"),
                    Map.of("published", true), 200);
        }
        submit(student, start(student), 0);
        assertEquals(published ? "extractive" : "no_evidence", analysis(student, 200).path("status").asText());
        String retry = start(student);
        var read = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        boundary.afterRead.set(() -> {
            read.countDown();
            try {
                assertTrue(resume.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
        });
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending = executor.submit(() -> analysis(student, 409));
            assertTrue(read.await(10, TimeUnit.SECONDS));
            submit(student, retry, 1);
            resume.countDown();
            assertTrue(pending.get(10, TimeUnit.SECONDS).isMissingNode());
            assertTrue(mistakes(student).isEmpty());
        } finally {
            boundary.afterRead.set(null);
            resume.countDown();
            executor.shutdownNow();
        }
    }

    /** Pause only after the real published-source query. Both HTTP requests still use H2. */
    @TestConfiguration
    static class ReadBoundary {
        final AtomicReference<Runnable> afterRead = new AtomicReference<>();

        @Bean @Primary RagRepository repositoryForRace(JdbcClient jdbc) {
            return new RagRepository(jdbc) {
                @Override public List<RagTypes.Source> activeSources(long courseId) {
                    var sources = super.activeSources(courseId);
                    var action = afterRead.getAndSet(null);
                    if (action != null) action.run();
                    return sources;
                }
            };
        }
    }

    private String start(String token) throws Exception {
        var practice = call(token, get(COURSE + "/practice").param("chapterId", "101"), 200);
        assertEquals(questionId, practice.at("/questions/0/id").asText());
        assertFalse(practice.at("/questions/0").has("correct"));
        return practice.path("id").asText();
    }

    private void submit(String token, String attempt, int selected) throws Exception {
        send(token, post(COURSE + "/practice-attempts"),
                Map.of("practiceId", attempt, "answers", Map.of(questionId, selected)), 200);
    }

    private JsonNode plan(String token, int days, int minutes) throws Exception {
        return send(token, post(STUDY + "plan"), Map.of("days", days, "minutesPerDay", minutes), 200);
    }

    private JsonNode mistakes(String token) throws Exception {
        return send(token, post(STUDY + "mistakes"), Map.of(), 200).path("items");
    }

    private JsonNode analysis(String token, int code) throws Exception {
        return send(token, post(STUDY + "mistake"), Map.of("key", key), code);
    }

    private JsonNode send(String token, MockHttpServletRequestBuilder request, Object body, int code) throws Exception {
        return call(token, request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)), code);
    }

    private JsonNode call(String token, MockHttpServletRequestBuilder request, int code) throws Exception {
        var response = mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code)).andReturn();
        if (code == 200 && response.getRequest().getRequestURI().startsWith(STUDY)) {
            assertTrue(response.getResponse().getHeader(HttpHeaders.CACHE_CONTROL).contains("no-store"));
        }
        var data = json.readTree(response.getResponse().getContentAsByteArray()).path("data");
        if (code != 200) assertTrue(data.isMissingNode());
        return data;
    }

    private String login(String user) throws Exception {
        var response = mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("username", user, "password", "PersonalStudy-Test"))))
                .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsByteArray()).path("token").asText();
    }
}
