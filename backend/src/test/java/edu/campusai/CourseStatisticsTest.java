package edu.campusai;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:course_stats;MODE=MySQL",
        "campusai.dev-password=CourseStats-test-password",
        "campusai.rag.model.base-url=", "campusai.rag.model.name="
})
class CourseStatisticsTest {
    private static final Instant START = Instant.parse("2026-12-06T16:00:00Z");
    private static final Instant END = Instant.parse("2026-12-13T16:00:00Z");
    private static final String WINDOW = "/statistics?from=2026-12-07T00:00:00&until=2026-12-14T00:00:00";
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;

    private String login(String name) {
        return http.postForObject("/login", Map.of("username", name, "password", "CourseStats-test-password"),
                JsonNode.class).required("token").asText();
    }

    private JsonNode call(String token, HttpMethod method, int course, String path, Object body, int code) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        var response = http.exchange("/campusai/courses/" + course + path, method,
                new HttpEntity<>(body, headers), JsonNode.class);
        var json = response.getBody();
        assertNotNull(json);
        assertEquals(code, json.required("code").asInt(), json::toString);
        return json.path("data");
    }

    private void submitted(String id, int course, String student, Instant time, int correct, int total) {
        db.update("""
                INSERT INTO campus_practice(id,course_id,student_username,chapter_title,submitted_at,correct_count,question_count)
                VALUES(?,?,?,'全部章节',?,?,?)
                """, id, course, student, time == null ? null : time.toEpochMilli(), correct, total);
    }

    @Test
    void statisticsForBeijingWeek() {
        String teacher = login("teacher"), admin = login("admin"), a = login("student"), b = login("student2");
        db.update("UPDATE campus_course SET teacher_username='teacher2' WHERE id=2");
        db.update("INSERT INTO campus_course_enrollment VALUES(2,'student')");
        call(a, HttpMethod.PUT, 1, "/visits/v1", null, 200);
        call(a, HttpMethod.PUT, 1, "/visits/v1", null, 200);
        call(a, HttpMethod.PUT, 1, "/visits/v2", null, 200);
        call(b, HttpMethod.PUT, 1, "/visits/v3", null, 404);
        call(b, HttpMethod.PUT, 2, "/visits/v4", null, 200);
        call(a, HttpMethod.PUT, 2, "/visits/v5", null, 200);
        call(a, HttpMethod.PUT, 2, "/visits/v6", null, 200);
        call(b, HttpMethod.PUT, 2, "/visits/v1", null, 409);
        db.update("UPDATE campus_course_visit SET entered_at=?", START.toEpochMilli());
        db.update("UPDATE campus_course_visit SET entered_at=? WHERE event_id='v6'", END.toEpochMilli());

        String ask = "/rag/ask";
        call(a, HttpMethod.POST, 1, ask, Map.of("question","事务原子性是什么？"), 200);
        call(a, HttpMethod.POST, 1, ask, Map.of("question"," 事务原子性是什么？ "), 200);
        call(b, HttpMethod.POST, 1, ask, Map.of("question","另一门课的问题"), 404);
        var question = Map.of("question","什么是集成测试？","requestId",UUID.randomUUID().toString());
        call(a, HttpMethod.POST, 2, ask, question, 200);
        call(a, HttpMethod.POST, 2, ask, question, 200);
        call(b, HttpMethod.POST, 2, ask, Map.of("question","什么是集成测试？"), 200);
        call(b, HttpMethod.POST, 2, ask, Map.of("question","如何理解边界值？"), 200);
        db.update("UPDATE campus_qa_record SET created_at=?", Timestamp.from(START));
        call(a, HttpMethod.POST, 2, ask, Map.of("question","窗外问题"), 200);
        db.update("UPDATE campus_qa_record SET created_at=? WHERE question='窗外问题'", Timestamp.from(END));

        submitted("A1", 1, "student", START, 3, 4);
        submitted("A2", 2, "student", START, 2, 3);
        submitted("B1", 2, "student2", END.minusMillis(1), 2, 3);
        submitted("A3", 1, "student", END, 1, 1);
        submitted("unsubmitted", 2, "student2", null, 0, 10);
        submitted("unenrolled", 1, "student2", START, 0, 10);

        call(a, HttpMethod.GET, 1, WINDOW, null, 403);
        call(teacher, HttpMethod.GET, 2, WINDOW, null, 404);
        var first = call(teacher, HttpMethod.GET, 1, WINDOW, null, 200);
        var second = call(admin, HttpMethod.GET, 2, WINDOW, null, 200);
        assertEquals(2, first.required("visitCount").asInt());
        assertEquals(2, second.required("visitCount").asInt());
        var h1 = first.required("hotQuestions");
        assertEquals(1, h1.size());
        assertEquals("事务原子性是什么？", h1.get(0).required("question").asText());
        assertEquals(2, h1.get(0).required("count").asInt());
        var h2 = second.required("hotQuestions");
        assertEquals(2, h2.size());
        assertEquals("什么是集成测试？", h2.get(0).required("question").asText());
        assertEquals(2, h2.get(0).required("count").asInt());
        assertEquals("如何理解边界值？", h2.get(1).required("question").asText());
        assertEquals(1, h2.get(1).required("count").asInt());
        var p1 = first.required("practice");
        var p2 = second.required("practice");
        assertEquals(1, p1.required("submissionCount").asInt());
        assertEquals(2, p2.required("submissionCount").asInt());
        assertEquals(7, p1.required("correctCount").asInt() + p2.required("correctCount").asInt());
        assertEquals(10, p1.required("answeredCount").asInt() + p2.required("answeredCount").asInt());
        assertEquals(75, p1.required("accuracyPercent").asDouble());
        assertEquals(100.0*4/6, p2.required("accuracyPercent").asDouble());
        var empty = call(admin, HttpMethod.GET, 2, WINDOW.replace("12-14", "12-07"), null, 200);
        assertEquals(0, empty.required("visitCount").asInt());
        assertTrue(empty.required("hotQuestions").isEmpty());
        var p = empty.required("practice");
        assertTrue(p.required("accuracyPercent").isNull());
        assertEquals(0, p.required("submissionCount").asInt());
        assertEquals(0, p.required("answeredCount").asInt());
        call(admin, HttpMethod.GET, 2, WINDOW.replace("12-14","12-06"), null, 400);
        db.update("UPDATE campus_qa_record SET question=? WHERE course_id=1 AND question_id=(SELECT MIN(question_id) FROM campus_qa_record WHERE course_id=1)", "  ACID\t 原子性");
        db.update("UPDATE campus_qa_record SET question=? WHERE course_id=1 AND question<>?", "ACID　原子性", "  ACID\t 原子性");
        var normalized = call(admin, HttpMethod.GET, 1, WINDOW, null, 200).required("hotQuestions");
        assertEquals(1, normalized.size());
        assertEquals("ACID 原子性", normalized.get(0).required("question").asText());
        assertEquals(2, normalized.get(0).required("count").asInt());
    }
}
