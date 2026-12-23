package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:teaching_weekly;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "campusai.dev-password=WeeklyFixture-Password", "campusai.rag.study-tools=true",
        "campusai.rag.model.base-url=", "campusai.rag.model.name="
})
@AutoConfigureMockMvc
class TeachingWeeklyApiTest {
    private static final String API = "/campusai/courses/1/rag/teaching-weekly";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired RagRepository files;
    @Autowired Fake fake;
    private String teacher;

    @TestConfiguration
    static class Local {
        @Bean @Primary Fake fake(ModelGateway gateway, ObjectMapper json) { return new Fake(gateway, json); }
    }

    static class Fake extends StudyModel {
        JsonNode response;
        Object received;
        Runnable hook;
        Fake(ModelGateway gateway, ObjectMapper json) { super(gateway, json, 1); }
        @Override boolean configured() { return response != null; }
        @Override JsonNode complete(String system, Object input, int tokens, int timeout) {
            received = input;
            if (hook != null) hook.run();
            return response;
        }
    }

    @BeforeEach
    void setup() throws Exception {
        fake.response = null;
        fake.received = null;
        fake.hook = null;
        db.update("DELETE FROM campus_qa_record");
        db.update("DELETE FROM campus_practice");
        db.update("DELETE FROM rag_material");
        db.update("UPDATE campus_course SET teacher_username='teacher' WHERE id=1");
        db.update("MERGE INTO campus_account(user_id,username) KEY(user_id) VALUES(63,'guest63')");
        for (var student : List.of("student", "student2", "guest63")) {
            db.update("MERGE INTO campus_course_enrollment KEY(course_id,student_username) VALUES(1,?)", student);
        }
        teacher = login("teacher");
    }

    @Test
    void permissionAndSmallCohorts() throws Exception {
        call(login("student"), "{}", 403);
        call(login("teacher2"), "{}", 404);
        call(teacher, "{\"student\":3}", 400);
        fake.response = json.readTree("{\"methods\":[\"demo\"]}");
        for (int i = 0; i < 5; i++) ask(3, "验收标准怎么写？", "no_evidence", "{}", null);
        ask(4, "验收标准的例子", "no_evidence", "{}", null);
        ask(63, "验收标准", "no_evidence", "{}", null);
        db.update("UPDATE campus_qa_record SET created_at=? WHERE student_user_id=63",
                Timestamp.from(Instant.now().minusSeconds(8 * 86400L)));
        var report = call(teacher, "{}", 200);
        assertTrue(report.path("topics").isEmpty());
        assertFalse(report.path("questions").isNumber());
        assertNull(fake.received);
    }

    @Test
    void localGroupingAndRecheckIncludeOnlyPublishedCurrentData() throws Exception {
        var id = UUID.randomUUID().toString();
        files.create(id, 1, "notes.txt", new byte[]{1}, "a".repeat(64), 1, "test", "READY", null);
        files.insertChunk(UUID.randomUUID().toString(), id, 1, 1,
                new DocumentParser.ParsedChunk("验收标准应包含预期结果。", 2, null, null, null));
        files.publish(id, true);
        seed();
        for (String user : List.of("student", "student2", "guest63")) {
            db.update("""
                    INSERT INTO campus_practice(id,course_id,student_username,chapter_title,submitted_at,correct_count,question_count)
                    VALUES(?,1,?,'全部章节',?,2,5)
                    """, UUID.randomUUID().toString(), user, System.currentTimeMillis() - 1000);
        }
        var report = call(teacher, "{}", 200);
        assertFalse(report.path("assisted").asBoolean());
        assertEquals(40, report.at("/practice/accuracy").asInt());
        assertEquals(3, report.path("questions").asInt());
        var topic = report.at("/topics/0");
        assertEquals("验收标准", topic.path("title").asText());
        assertEquals(3, topic.path("people").asInt());
        assertEquals(1, topic.path("missing").asInt());
        assertEquals(1, topic.path("negative").asInt());
        assertEquals(1, topic.path("changed").asInt());
        assertEquals(2, topic.at("/candidate/page").asInt());
        assertFalse(report.toString().contains("13912345678"));
        assertFalse(report.toString().contains("private"));
        fake.response = json.readTree("{\"methods\":[\"demo\"]}");
        fake.hook = () -> files.publish(id, false);
        call(teacher, "{}", 409);
        fake.hook = null;
        assertFalse(call(teacher, "{}", 200).toString().contains("notes.txt"));
    }

    @Test
    void onlyClosedSignalsReachProviderAndInvalidOutputFallsBack() throws Exception {
        seed();
        fake.response = json.readTree("{\"methods\":[\"demo\"]}");
        assertTrue(call(teacher, "{}", 200).path("assisted").asBoolean());
        var sent = json.writeValueAsString(fake.received);
        assertFalse(sent.contains("验收标准") || sent.contains("13912345678") || sent.contains("private"));
        assertFalse(sent.contains("student") || sent.contains("guest63"));
        fake.response = json.readTree("{\"methods\":[\"编造的个人建议\"]}");
        var fallback = call(teacher, "{}", 200);
        assertFalse(fallback.path("assisted").asBoolean());
        assertFalse(fallback.toString().contains("编造"));
        fake.hook = () -> db.update("UPDATE campus_course SET teacher_username='teacher2' WHERE id=1");
        call(teacher, "{}", 404);
    }

    private void seed() {
        ask(3, "验收标准是什么？我的电话13912345678", "no_evidence", "{}", null);
        ask(4, "请说明验收标准", "generated",
                "{\"citations\":[{\"materialId\":\"private\",\"version\":1}]}", null);
        ask(63, "如何理解验收标准？", "retrieval_only", "{}", "unhelpful");
    }

    private void ask(int student, String question, String status, String stored, String rating) {
        db.update("""
                INSERT INTO campus_qa_record(question_id,course_id,student_user_id,question,original_status,result_json,feedback,created_at)
                VALUES(?,1,?,?,?,?,?,?)
                """, UUID.randomUUID().toString(), student, question, status, stored, rating,
                Timestamp.from(Instant.now().minusSeconds(3)));
    }

    private JsonNode call(String token, String body, int code) throws Exception {
        var response = mvc.perform(post(API).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.code").value(code)).andReturn().getResponse();
        if (code == 200) assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        return json.readTree(response.getContentAsByteArray()).path("data");
    }

    private String login(String user) throws Exception {
        var response = mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("username", user, "password", "WeeklyFixture-Password"))))
                .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsByteArray()).path("token").asText();
    }
}
