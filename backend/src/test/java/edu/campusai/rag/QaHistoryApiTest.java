package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.campusai.auth.Accounts;
import edu.campusai.auth.SessionTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_qa_history;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.hikari.transaction-isolation=TRANSACTION_REPEATABLE_READ",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "campusai.dev-password=QaTest-Password",
        "campusai.rag.model.base-url=", "campusai.rag.model.name="
})
// The default result printer iterates headers while the SSE writer is still updating them.
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class QaHistoryApiTest {
    private static final String COURSE = "/campusai/courses/1";
    private static final String HISTORY = COURSE + "/qa/history";
    private static final String RECORDS = COURSE + "/qa/records";
    private static final String ORIGINAL = "残差连接让输入绕过中间层，从而建立梯度传播路径。";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired DataSource dataSource;
    @Autowired FeedbackRaceRepository records;
    @Autowired Accounts accounts;
    @Autowired RagMaterialService materials;
    @Autowired RagAsk questions;
    @Autowired SessionTokens sessions;
    private String student;
    private String student2;
    private String teacher;
    private String admin;

    @BeforeEach
    void setup() throws Exception {
        records.beforeFeedback(() -> {});
        jdbc.sql("DELETE FROM rag_material").update();
        jdbc.sql("UPDATE campus_course SET teacher_username='teacher' WHERE id=1").update();
        jdbc.sql("MERGE INTO campus_course_enrollment KEY(course_id,student_username) VALUES(1,'student')").update();
        jdbc.sql("MERGE INTO campus_course_enrollment KEY(course_id,student_username) VALUES(1,'student2')").update();
        jdbc.sql("DELETE FROM campus_qa_record").update();
        student = login("student");
        student2 = login("student2");
        teacher = login("teacher");
        admin = login("admin");
    }

    @Test
    void recordsLegacyStudentAnswersAndKeepsOtherRolesOutOfHistory() throws Exception {
        JsonNode answer = ask(student, "未收录问题", null, 200);
        String id = answer.path("questionId").asText();
        assertFalse(id.isBlank());
        assertEquals(id, UUID.fromString(id).toString());
        assertEquals("no_evidence", answer.path("status").asText());
        assertFalse(ask(teacher, "未收录问题", null, 200).has("questionId"));
        assertFalse(ask(admin, "未收录问题", null, 200).has("questionId"));

        JsonNode page = call(get(HISTORY), student, 200);
        assertEquals(1, page.path("page").asInt());
        assertEquals(20, page.path("pageSize").asInt());
        assertEquals(1, page.path("total").asInt());
        JsonNode summary = page.path("items").get(0);
        assertEquals(id, summary.path("questionId").asText());
        assertEquals("未收录问题", summary.path("question").asText());
        assertEquals("no_evidence", summary.path("originalStatus").asText());
        assertTrue(summary.path("feedback").isNull());
        assertFalse(summary.path("createdAt").asText().isBlank());
        assertFalse(summary.has("result"));
        assertFalse(summary.has("studentUserId"));
        assertFalse(summary.has("studentNo"));
        assertFalse(summary.has("studentName"));

        ObjectNode expected = ((ObjectNode) answer).deepCopy();
        expected.remove("questionId");
        assertEquals(expected, call(get(HISTORY + "/" + id), student, 200).path("result"));
    }

    @Test
    void studentHistoryOmitsManagementFieldsAndBothRecordsEndpointsCheckAccess() throws Exception {
        String id = ask(student, "个人记录", null, 200).path("questionId").asText();
        JsonNode summary = call(get(HISTORY), student, 200).path("items").get(0);
        JsonNode detail = call(get(HISTORY + "/" + id), student, 200);
        for (JsonNode item : new JsonNode[]{summary, detail}) {
            assertEquals(id, item.path("questionId").asText());
            assertFalse(item.has("studentUserId"));
            assertFalse(item.has("studentNo"));
            assertFalse(item.has("studentName"));
        }
        for (String path : new String[]{RECORDS, RECORDS + "/" + id}) {
            call(get(path), null, 401);
            call(get(path), student, 403);
        }
        jdbc.sql("UPDATE campus_course SET teacher_username='other_teacher' WHERE id=1").update();
        call(get(RECORDS), teacher, 404);
        call(get(RECORDS + "/" + id), teacher, 404);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void missingAccountPreservesManagementRecordWithoutSubstitutingIdentity() throws Exception {
        String id = ask(student, "历史记录", null, 200).path("questionId").asText();
        jdbc.sql("UPDATE campus_qa_record SET student_user_id=987654321 WHERE question_id=?").param(id).update();
        JsonNode page = call(get(RECORDS), teacher, 200);
        assertEquals(1, page.path("total").asInt());
        assertEquals(1, page.path("items").size());
        JsonNode detail = call(get(RECORDS + "/" + id), admin, 200);
        for (JsonNode item : new JsonNode[]{page.path("items").get(0), detail}) {
            assertEquals(id, item.path("questionId").asText());
            assertEquals(987654321L, item.path("studentUserId").asLong());
            assertFalse(item.has("studentNo"));
            assertFalse(item.has("studentName"));
        }
    }

    @Test
    void validatesRequestIdAndReturnsOriginalRecordOnRetry() throws Exception {
        for (String invalid : new String[]{"null", "7", "false", "\"\"", "\"1-1-1-1-1\"", "\"bad-id\""}) {
            ask(student, "问题", invalid, 400);
        }
        String key = UUID.randomUUID().toString();
        String first = ask(student, "原问题", json.writeValueAsString(key), 200).path("questionId").asText();
        JsonNode again = ask(student, "原问题", json.writeValueAsString(key.toUpperCase(java.util.Locale.ROOT)), 200);
        assertEquals(first, again.path("questionId").asText());
        ask(student, "不同问题", json.writeValueAsString(key), 409);
        String other = ask(student2, "不同问题", json.writeValueAsString(key), 200).path("questionId").asText();
        assertNotEquals(first, other);
        assertEquals(1, call(get(HISTORY), student, 200).path("total").asInt());
    }

    @Test
    void concurrentRetriesProduceOneRecordAndOneQuestionId() throws Exception {
        String key = json.writeValueAsString(UUID.randomUUID().toString());
        CountDownLatch start = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> { start.await(); return ask(student, "并发重试", key, 200); });
            var second = workers.submit(() -> { start.await(); return ask(student, "并发重试", key, 200); });
            start.countDown();
            String id = first.get(10, TimeUnit.SECONDS).path("questionId").asText();
            assertFalse(id.isBlank());
            assertEquals(id, second.get(10, TimeUnit.SECONDS).path("questionId").asText());
            assertEquals(1, call(get(HISTORY), student, 200).path("total").asInt());
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void followsOnlyAnExplicitTurnAndReplaysTheSameParentAcrossStreamAndSync() throws Exception {
        var owner = accounts.find("teacher");
        String material = materials.upload(owner, 1, "follow.txt", ORIGINAL.getBytes(StandardCharsets.UTF_8)).id();
        materials.publish(owner, 1, material, true, 1);
        String parent = ask(student, "残差连接", null, 200).path("questionId").asText();
        assertEquals("no_evidence", ask(student, "为什么呢", null, 200).path("status").asText());

        String key = UUID.randomUUID().toString();
        ObjectNode follow = json.createObjectNode().put("question", "为什么呢")
                .put("requestId", key).put("parentQuestionId", parent);
        JsonNode answer = stream(student, follow.toString());
        assertEquals("retrieval_only", answer.path("status").asText());
        assertEquals(ORIGINAL, answer.at("/evidence/0/source/text").asText());
        String id = answer.path("questionId").asText();
        JsonNode detail = call(get(HISTORY + "/" + id), student, 200);
        assertEquals("为什么呢", detail.path("question").asText());
        assertFalse(detail.path("result").has("parentQuestionId"));
        assertEquals(answer, follow(student, 1, follow, 200));
        ask(student, "为什么呢", json.writeValueAsString(key), 409);
        follow(student, 1, follow.deepCopy().put("parentQuestionId", id), 409);

        ObjectNode next = json.createObjectNode().put("question", "如何").put("parentQuestionId", id);
        assertEquals(ORIGINAL, follow(student, 1, next, 200).at("/evidence/0/source/text").asText());
        materials.publish(owner, 1, material, false, 1);
        follow(student, 1, next, 409);
        assertEquals("sources_changed", follow(student, 1, follow, 200).path("status").asText());
    }

    @Test
    void parentReplacedAfterStreamPreparationCannotPublishDeltasOrSaveAChild() throws Exception {
        var owner = accounts.find("teacher");
        String material = materials.upload(owner, 1, "follow.txt", ORIGINAL.getBytes(StandardCharsets.UTF_8)).id();
        materials.publish(owner, 1, material, true, 1);
        String id = ask(student, "残差连接", null, 200).path("questionId").asText();
        ObjectNode child = json.createObjectNode().put("question", "为什么呢")
                .put("parentQuestionId", id).put("requestId", UUID.randomUUID().toString());
        var prepared = questions.prepare(sessions.authenticate(student), student, 1,
                json.treeToValue(child, QaTypes.Question.class));
        materials.replace(owner, 1, material, "follow.txt", "残差连接新版。".getBytes(StandardCharsets.UTF_8), 1);
        materials.publish(owner, 1, material, true, 2);
        var changed = assertThrows(RagException.class, () -> questions.stream(prepared,
                ignored -> {}, text -> fail("stale stream produced output"),
                new ModelGateway.StreamCancellation(), () -> {}));
        assertEquals(409, changed.code());
        follow(student, 1, child, 409);
        assertEquals(1, call(get(HISTORY), student, 200).path("total").asInt());
    }

    @Test
    void nestedRetriesKeepTheirBranchAndUseAtMostTwoPriorQuestions() throws Exception {
        String root = ask(student, "第一轮原题", null, 200).path("questionId").asText();
        ObjectNode second = json.createObjectNode().put("question", "第二轮")
                .put("parentQuestionId", root).put("requestId", UUID.randomUUID().toString());
        JsonNode b = follow(student, 1, second, 200);
        ObjectNode third = json.createObjectNode().put("question", "第三轮")
                .put("parentQuestionId", b.path("questionId").asText()).put("requestId", UUID.randomUUID().toString());
        JsonNode c = stream(student, third.toString());
        assertEquals(c, follow(student, 1, third, 200));
        assertEquals(b, stream(student, second.toString()));
        follow(student, 1, third.deepCopy().put("parentQuestionId", root), 409);
        ObjectNode fourth = json.createObjectNode().put("question", "第四轮")
                .put("parentQuestionId", c.path("questionId").asText()).put("requestId", UUID.randomUUID().toString());
        var prepared = questions.prepare(sessions.authenticate(student), student, 1,
                json.treeToValue(fourth, QaTypes.Question.class));
        assertEquals(java.util.List.of("第二轮", "第三轮"), prepared.query().previous());
        assertFalse(prepared.query().generationQuestion().contains("第一轮原题"));
        assertEquals(3, call(get(HISTORY), student, 200).path("total").asInt());
    }

    @Test
    void rejectsForeignOrInvalidParentsBeforeStartingTheStream() throws Exception {
        String id = ask(student, "仅本人可见", null, 200).path("questionId").asText();
        ObjectNode input = json.createObjectNode().put("question", "举个例子").put("parentQuestionId", id);
        follow(student2, 1, input, 404);
        follow(teacher, 1, input, 403);
        call(post(COURSE + "/rag/ask/stream").accept(MediaType.TEXT_EVENT_STREAM)
                .contentType(MediaType.APPLICATION_JSON).content(input.toString()), student2, 404);
        int added = jdbc.sql("INSERT INTO campus_course_enrollment(course_id,student_username) "
                + "SELECT 2,'student' WHERE NOT EXISTS (SELECT 1 FROM campus_course_enrollment "
                + "WHERE course_id=2 AND student_username='student')").update();
        try {
            follow(student, 2, input, 404);
        } finally {
            if (added == 1) jdbc.sql("DELETE FROM campus_course_enrollment WHERE course_id=2 AND student_username='student'").update();
        }
        follow(student, 1, input.put("parentQuestionId", "bad-id"), 400);
        follow(student, 1, input.put("parentQuestionId", 123), 400);
        follow(student, 1, input.putNull("parentQuestionId"), 400);
        assertEquals(1, call(get(HISTORY), student, 200).path("total").asInt());
    }

    private JsonNode follow(String token, long course, ObjectNode body, int code) throws Exception {
        return call(post("/campusai/courses/" + course + "/rag/ask")
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()), token, code);
    }

    @Test
    void streamDoneIsFlatAndSharesTheSyncRequestId() throws Exception {
        String key = UUID.randomUUID().toString();
        JsonNode done = stream(student, "直播问题", key);
        assertFalse(done.path("questionId").asText().isBlank());
        assertEquals("no_evidence", done.path("status").asText());
        assertFalse(done.has("data"));
        assertEquals(done, ask(student, "直播问题", json.writeValueAsString(key), 200));
        assertEquals(done, stream(student, "直播问题", key));
        assertFalse(stream(teacher, "教师问题", key).has("questionId"));
        assertEquals(1, call(get(HISTORY), student, 200).path("total").asInt());
    }

    @Test
    void streamRejectsInvalidAndConflictingKeysBeforeStarting() throws Exception {
        String key = UUID.randomUUID().toString();
        ask(student, "首次提问", json.writeValueAsString(key), 200);
        call(post(COURSE + "/rag/ask/stream").accept(MediaType.TEXT_EVENT_STREAM)
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"问题\",\"requestId\":\"short\"}"), student, 400);
        call(post(COURSE + "/rag/ask/stream").accept(MediaType.TEXT_EVENT_STREAM)
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\":"), student, 400);
        call(post(COURSE + "/rag/ask/stream").accept(MediaType.TEXT_EVENT_STREAM)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.createObjectNode().put("question", "其他问题").put("requestId", key).toString()), student, 409);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void managementReadsCurrentIdentityAcrossQuestionsAndDoesNotSubstituteMissingNames() throws Exception {
        String id = ask(student, "第一个问题", null, 200).path("questionId").asText();
        ask(student, "第二个问题", null, 200);
        jdbc.sql("UPDATE campus_account SET nickname='思佳怡' WHERE username='student'").update();
        JsonNode items = call(get(RECORDS), teacher, 200).path("items");
        assertEquals(2, items.size());
        for (JsonNode item : items) {
            assertEquals("student", item.path("studentNo").asText());
            assertEquals("思佳怡", item.path("studentName").asText());
        }
        assertEquals("思佳怡", call(get(RECORDS + "/" + id), teacher, 200).path("studentName").asText());
        jdbc.sql("UPDATE campus_account SET nickname='   ' WHERE username='student'").update();
        assertFalse(call(get(RECORDS + "/" + id), teacher, 200).has("studentName"));
        for (JsonNode item : call(get(RECORDS), teacher, 200).path("items")) {
            assertFalse(item.has("studentName"));
            assertEquals("student", item.path("studentNo").asText());
        }
    }

    @Test
    void historyAndFeedbackAreScopedAndManagementSupportsFilters() throws Exception {
        String id = ask(student, "第一个问题", null, 200).path("questionId").asText();
        ask(student2, "第二个问题", null, 200);
        call(get(HISTORY), null, 401);
        call(get(HISTORY), teacher, 403);
        call(get(RECORDS), student, 403);
        call(get(HISTORY + "/" + id), student2, 404);
        call(get("/campusai/courses/2/qa/records/" + id), admin, 404);
        call(put(HISTORY + "/" + id + "/feedback").contentType(MediaType.APPLICATION_JSON)
                .content("{\"feedback\":\"helpful\"}"), student2, 404);
        call(put(HISTORY + "/" + id + "/feedback").contentType(MediaType.APPLICATION_JSON)
                .content("{\"feedback\":\"unrated\"}"), student, 400);
        assertEquals("helpful", call(put(HISTORY + "/" + id + "/feedback").contentType(MediaType.APPLICATION_JSON)
                .content("{\"feedback\":\"helpful\"}"), student, 200).path("feedback").asText());
        assertEquals("helpful", call(get(HISTORY + "/" + id), student, 200).path("feedback").asText());

        JsonNode management = call(get(RECORDS).param("feedback", "helpful").param("status", "no_evidence"), teacher, 200);
        assertEquals(1, management.path("total").asInt());
        assertEquals(3, management.path("items").get(0).path("studentUserId").asLong());
        assertEquals("student", management.path("items").get(0).path("studentNo").asText());
        assertFalse(management.path("items").get(0).path("studentName").asText().isBlank());
        assertEquals(1, call(get(RECORDS).param("feedback", "unrated"), admin, 200).path("total").asInt());
        call(get(RECORDS).param("status", "other"), teacher, 400);
        call(get(RECORDS).param("page", "0"), admin, 400);
        call(get(RECORDS).param("pageSize", "101"), admin, 400);
        assertEquals(100, call(get(RECORDS).param("pageSize", "100"), admin, 200).path("pageSize").asInt());
        assertEquals(2, call(get(RECORDS).param("pageSize", "1").param("page", "2"), admin, 200).path("total").asInt());

        jdbc.sql("UPDATE campus_course SET teacher_username='other_teacher' WHERE id=1").update();
        call(get(RECORDS + "/" + id), teacher, 404);
        assertEquals(id, call(get(RECORDS + "/" + id), admin, 200).path("questionId").asText());
        jdbc.sql("DELETE FROM campus_course_enrollment WHERE course_id=1 AND student_username='student'").update();
        call(get(HISTORY + "/" + id), student, 404);
    }

    @Test
    void replacedSourcesRedactStoredEvidenceForStudentTeacherAndRetry() throws Exception {
        var owner = accounts.find("teacher");
        String materialId = materials.upload(owner, 1, "qa.txt", ORIGINAL.getBytes(StandardCharsets.UTF_8)).id();
        materials.publish(owner, 1, materialId, true, 1);
        String key = json.writeValueAsString(UUID.randomUUID().toString());
        JsonNode answer = ask(student, "残差连接", key, 200);
        assertEquals("retrieval_only", answer.path("status").asText());
        assertEquals(ORIGINAL, answer.path("evidence").get(0).path("source").path("text").asText());
        String id = answer.path("questionId").asText();

        materials.replace(owner, 1, materialId, "qa.txt", "残差连接的新版课程资料。".getBytes(StandardCharsets.UTF_8), 1);
        materials.publish(owner, 1, materialId, true, 2);
        JsonNode detail = call(get(HISTORY + "/" + id), student, 200);
        assertEquals("retrieval_only", detail.path("originalStatus").asText());
        for (JsonNode result : new JsonNode[]{detail.path("result"),
                call(get(RECORDS + "/" + id), teacher, 200).path("result"), ask(student, "残差连接", key, 200)}) {
            assertEquals("sources_changed", result.path("status").asText());
            assertEquals("sources_changed", result.path("reason").asText());
            assertTrue(result.path("citations").isEmpty());
            assertTrue(result.path("evidence").isEmpty());
            assertTrue(result.path("claims").isEmpty());
            assertFalse(result.toString().contains(ORIGINAL));
        }
        assertEquals(1, call(get(HISTORY), student, 200).path("total").asInt());
    }

    @Test
    void feedbackRollsBackWhenEnrollmentChangesAfterTheFirstAuthorizationCheck() throws Exception {
        String id = ask(student, "需要核对的提问", null, 200).path("questionId").asText();
        records.beforeFeedback(() -> {
            try (var connection = dataSource.getConnection();
                 var remove = connection.prepareStatement(
                         "DELETE FROM campus_course_enrollment WHERE course_id=1 AND student_username='student'")) {
                assertTrue(connection.getAutoCommit());
                assertEquals(1, remove.executeUpdate());
            } catch (SQLException ex) {
                throw new IllegalStateException(ex);
            }
        });

        call(put(HISTORY + "/" + id + "/feedback").contentType(MediaType.APPLICATION_JSON)
                .content(json.createObjectNode().put("feedback", "helpful").toString()), student, 404);
        assertTrue(call(get(RECORDS + "/" + id), teacher, 200).path("feedback").isNull());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FeedbackRaceConfiguration {
        @Bean
        @Primary
        FeedbackRaceRepository feedbackRaceRepository(JdbcClient jdbc) {
            return new FeedbackRaceRepository(jdbc);
        }
    }

    static class FeedbackRaceRepository extends QaRecordRepository {
        private Runnable beforeFeedback = () -> {};

        FeedbackRaceRepository(JdbcClient jdbc) {
            super(jdbc);
        }

        void beforeFeedback(Runnable operation) {
            beforeFeedback = operation;
        }

        @Override
        Optional<QaTypes.Summary> feedback(long courseId, long studentId, String id, String feedback) {
            beforeFeedback.run();
            return super.feedback(courseId, studentId, id, feedback);
        }
    }

    private String login(String username) throws Exception {
        String body = json.createObjectNode().put("username", username).put("password", "QaTest-Password").toString();
        String result = mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getContentAsString();
        String token = json.readTree(result).path("token").asText();
        assertFalse(token.isBlank(), result);
        return "Bearer " + token;
    }

    private JsonNode ask(String token, String question, String rawRequestId, int code) throws Exception {
        String body = "{\"question\":" + json.writeValueAsString(question)
                + (rawRequestId == null ? "}" : ",\"requestId\":" + rawRequestId + "}");
        return call(post(COURSE + "/rag/ask").contentType(MediaType.APPLICATION_JSON).content(body), token, code);
    }

    private JsonNode call(MockHttpServletRequestBuilder request, String token, int code) throws Exception {
        if (token != null) request.header(HttpHeaders.AUTHORIZATION, token);
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        JsonNode body = json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(code, body.path("code").asInt(), body.toString());
        return body.path("data");
    }

    private JsonNode stream(String token, String question, String key) throws Exception {
        String body = json.createObjectNode().put("question", question).put("requestId", key).toString();
        return stream(token, body);
    }

    private JsonNode stream(String token, String body) throws Exception {
        var started = mvc.perform(post(COURSE + "/rag/ask/stream").header(HttpHeaders.AUTHORIZATION, token)
                        .accept(MediaType.TEXT_EVENT_STREAM).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(request().asyncStarted()).andReturn();
        started.getAsyncResult(5000);
        var response = mvc.perform(asyncDispatch(started)).andReturn().getResponse();
        String events = response.getContentAsString(StandardCharsets.UTF_8);
        for (String event : events.split("\\R\\R")) {
            if (event.startsWith("event:done")) return json.readTree(event.substring(event.indexOf("data:") + 5));
        }
        throw new AssertionError("Missing done event: " + events);
    }
}
