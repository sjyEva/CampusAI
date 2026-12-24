package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.auth.Accounts;
import edu.campusai.auth.SessionTokens;
import edu.campusai.rag.RagTypes.Material;
import edu.campusai.rag.RagTypes.Source;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:teaching_weekly;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "campusai.dev-password=Weekly-test-fixture",
        "campusai.rag.model.base-url=", "campusai.rag.model.name="
})
@AutoConfigureMockMvc
@Transactional
class TeachingWeeklyApiTest {
    private static final String API = "/campusai/courses/701/rag/teaching-weekly";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired RagRepository files;
    @Autowired SessionTokens sessions;
    @Autowired Accounts accounts;
    @Autowired Changes changes;
    private String teacher;

    // Run an actual update after the read, before the response is assembled.
    @TestConfiguration
    static class Changes {
        final AtomicReference<Runnable> afterRead = new AtomicReference<>();

        @Bean @Primary
        RagRepository changingRepository(JdbcClient jdbc) {
            return new RagRepository(jdbc) {
                @Override List<Source> sampleSources(long courseId, List<Material> files, int limit) {
                    var sources = super.sampleSources(courseId, files, limit);
                    var update = afterRead.getAndSet(null);
                    if (update != null) update.run();
                    return sources;
                }
            };
        }
    }

    @BeforeEach
    void setup() {
        changes.afterRead.set(null);
        teacher = session("teacher");
        db.update("""
                INSERT INTO campus_course(id,course_code,name,description,teacher_username)
                VALUES(701,'WEEK701','试验课一','','teacher'),(702,'WEEK702','试验课二','','teacher2')
                """);
        for (int id = 711; id <= 714; id++) {
            db.update("INSERT INTO campus_account(user_id,username) VALUES(?,?)", id, "user" + id);
            db.update("INSERT INTO campus_course_enrollment VALUES(701,?)", "user" + id);
        }
    }

    @Test
    void onlyCourseManagersCanReadAndCannotSupplyStudentData() throws Exception {
        call(session("student"), "{}", 403);
        call(session("teacher2"), "{}", 404);
        call(teacher, "{\"courseId\":702}", 400);
        call(teacher, "[]", 400);
        assertTrue(call(session("admin"), "{}", 200).path("topics").isEmpty());
        assertTrue(call(teacher, "{}", 200).path("topics").isEmpty());
    }

    @Test
    void requireThreeCurrentStudentsPerTopicWithinSevenLocalDates() throws Exception {
        for (int i = 0; i < 5; i++) ask(711, "验收标准");
        ask(712, "验收标准");
        ask(713, "测试用例");
        ask(714, "验收标准");
        db.update("DELETE FROM campus_course_enrollment WHERE course_id=701 AND student_username='user714'");
        ask(713, "验收标准");
        var boundary = Instant.now().atZone(ZoneId.of("Asia/Shanghai")).toLocalDate()
                .minusDays(6).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant();
        db.update("UPDATE campus_qa_record SET created_at=? WHERE student_user_id=713 AND question='验收标准'",
                Timestamp.from(boundary.minusMillis(1)));
        ask(713, "验收标准（另一课程）");
        db.update("UPDATE campus_qa_record SET course_id=702 WHERE question='验收标准（另一课程）'");
        db.update("INSERT INTO campus_course_enrollment VALUES(702,'user713')");
        assertTrue(report().path("topics").isEmpty());
        db.update("UPDATE campus_qa_record SET created_at=? WHERE student_user_id=713 AND question='验收标准'",
                Timestamp.from(boundary));
        var topic = report().at("/topics/0");
        assertEquals("验收标准", topic.path("title").asText());
        assertEquals(3, topic.path("people").asInt());
        assertEquals(7, topic.path("count").asInt());
    }

    @Test
    void onlyApprovedLabelsAndLiveLocationsLeaveTheServer() throws Exception {
        var id = handout(701, "课堂.txt", "验收标准　机密联络人 privatealias", true);
        handout(701, "未发布.txt", "数据库", false);
        handout(702, "跨课.txt", "数据库", true);
        for (int person = 711; person <= 713; person++) {
            ask(person, "机密联络人 privatealias 13912345678");
            ask(person, "数据库");
        }
        ask(711, "怎么写验收标准？13912345678", "no_evidence", "{}", null);
        ask(712, "验收标准怎么写？", "generated",
                "{\"citations\":[{\"materialId\":\"" + id + "\",\"version\":1}]}", null);
        ask(713, "验收标准 privatealias", "retrieval_only",
                "{\"evidence\":[{\"source\":{\"materialId\":\"" + id + "\",\"version\":2}}]}", "unhelpful");
        var data = report();
        assertEquals(2, data.path("topics").size());
        var topic = data.at("/topics/0");
        assertEquals("验收标准", topic.path("title").asText());
        assertEquals("方法", topic.path("intent").asText());
        assertFalse(topic.path("activity").asText().isBlank());
        assertEquals(1, topic.path("missing").asInt());
        assertEquals(1, topic.path("changed").asInt());
        assertEquals(1, topic.path("negative").asInt());
        assertEquals("课堂.txt", topic.at("/candidate/filename").asText());
        assertEquals(2, topic.at("/candidate/version").asInt());
        assertEquals(5, topic.at("/candidate/paragraphEnd").asInt());
        assertTrue(data.at("/topics/1/candidate").isNull());
        for (String hidden : List.of("机密联络人", "privatealias", "13912345678", "user711", "未发布", "跨课", id)) {
            assertFalse(data.toString().contains(hidden));
        }
        files.publish(id, false);
        var stale = report().at("/topics/0");
        assertEquals(2, stale.path("changed").asInt());
        assertTrue(stale.path("candidate").isNull());
    }

    @Test
    void overlappingTermsDoNotCreateArtificialSharedTopicsOrCandidates() throws Exception {
        handout(701, "另一主题.txt", "非功能需求和快速排序", true);
        ask(711, "非功能需求");
        ask(712, "功能需求");
        ask(713, "功能需求");
        ask(711, "快速排序");
        ask(712, "归并排序");
        ask(713, "排序");
        assertTrue(report().path("topics").isEmpty());
        ask(714, "功能需求");
        var data = report();
        assertEquals(1, data.path("topics").size());
        assertEquals("功能需求", data.at("/topics/0/title").asText());
        assertEquals(3, data.at("/topics/0/count").asInt());
        assertTrue(data.at("/topics/0/candidate").isNull());
    }

    @Test
    void capAppliesBeforeCountingAndDoesNotExposeSmallCohortVolume() throws Exception {
        ask(713, "验收标准");
        db.update("UPDATE campus_qa_record SET created_at=? WHERE student_user_id=713",
                Timestamp.from(Instant.now().minusSeconds(300)));
        for (int i = 0; i < 500; i++) ask(711 + i % 2, "验收标准");
        var hidden = report();
        assertTrue(hidden.path("topics").isEmpty());
        assertFalse(hidden.path("recentOnly").asBoolean());
        db.update("UPDATE campus_qa_record SET created_at=? WHERE student_user_id=713",
                Timestamp.from(Instant.now().minusSeconds(1)));
        var capped = report();
        assertTrue(capped.path("recentOnly").asBoolean());
        assertEquals(500, capped.at("/topics/0/count").asInt());
        assertEquals(3, capped.at("/topics/0/people").asInt());
    }

    @Test
    void sampledMaterialsUseOnlyThePublishedVersionAndKeepLaterPages() throws Exception {
        var id = handout(701, "课程.txt", "第一段", true);
        files.insertChunk(UUID.randomUUID().toString(), id, 1, 1,
                new DocumentParser.ParsedChunk("旧版数据库", null, 1, 1, null));
        for (int ordinal = 2; ordinal <= 257; ordinal++) {
            files.insertChunk(UUID.randomUUID().toString(), id, 2, ordinal, new DocumentParser.ParsedChunk(
                    ordinal == 257 ? "验收标准" : "其它内容", null, ordinal, ordinal, null));
        }
        for (int student = 711; student <= 713; student++) {
            ask(student, "验收标准");
            ask(student, "数据库");
        }
        var data = report();
        assertTrue(data.path("sampledMaterials").asBoolean());
        assertEquals(256, files.sampleSources(701, files.list(701, false), 256).size());
        assertEquals(257, data.at("/topics/0/candidate/paragraph").asInt());
        assertTrue(data.at("/topics/1/candidate").isNull());
    }

    @Test
    void comparisonNeedsThreeDistinctComparersAndOneFragmentWithBothTerms() throws Exception {
        handout(701, "进程.txt", "进程", true);
        handout(701, "线程.txt", "线程", true);
        ask(711, "请比较进程和线程");
        ask(711, "区分进程与线程");
        ask(712, "线程与进程的区别");
        ask(713, "进程的定义");
        assertEquals("进程", report().at("/topics/0/title").asText());
        ask(713, "如何辨别进程和线程之间的差异");
        var pair = report().at("/topics/0");
        assertEquals("线程 与 进程", pair.path("title").asText());
        assertEquals("辨析", pair.path("intent").asText());
        assertEquals(3, pair.path("people").asInt());
        assertEquals(4, pair.path("count").asInt());
        assertTrue(pair.path("candidate").isNull());
        handout(701, "并发.txt", "进程和线程的区别", true);
        for (int student = 711; student <= 714; student++) ask(student, "线程");
        var groups = report().path("topics");
        assertEquals(2, groups.size());
        assertEquals("并发.txt", groups.get(0).at("/candidate/filename").asText());
        assertEquals("线程", groups.get(1).path("title").asText());
        assertEquals(4, groups.get(1).path("count").asInt());
    }

    @Test
    void limitToEightTopicsAndDoNotCountOneQuestionTwice() throws Exception {
        for (int student = 711; student <= 713; student++) ask(student, "进程与线程的区别");
        var paired = report().path("topics");
        assertEquals(1, paired.size());
        assertEquals(3, paired.get(0).path("count").asInt());
        assertEquals("辨析", paired.get(0).path("intent").asText());
        for (String topic : List.of("类图", "用例图", "活动图", "死锁", "分页", "缓存", "递归", "单元测试")) {
            for (int student = 711; student <= 713; student++) ask(student, topic);
        }
        var capped = report().path("topics");
        assertEquals(8, capped.size());
        assertEquals(capped, report().path("topics"));
    }

    @Test
    void revokeEnrollmentOrStudentRoleDuringAnalysis() throws Exception {
        for (int student = 711; student <= 714; student++) ask(student, "CPU");
        db.update("INSERT INTO campus_account_access VALUES(714,'teacher',TRUE,1)");
        assertEquals(3, report().at("/topics/0/people").asInt());
        changes.afterRead.set(() -> db.update("DELETE FROM campus_course_enrollment WHERE course_id=701 AND student_username='user713'"));
        call(teacher, "{}", 409);
        assertTrue(report().path("topics").isEmpty());
        db.update("UPDATE campus_account_access SET account_role='student',enabled=FALSE WHERE user_id=714");
        assertTrue(report().path("topics").isEmpty());
    }

    @Test
    void recheckMaterialsAssignmentAndSessionBeforeReturning() throws Exception {
        var id = handout(701, "讲义.txt", "CPU", true);
        ask(711, "CPU");
        ask(712, "中央处理器");
        ask(713, "cpu");
        assertEquals("CPU", report().at("/topics/0/title").asText());
        changes.afterRead.set(() -> files.publish(id, false));
        call(teacher, "{}", 409);
        changes.afterRead.set(() -> db.update("UPDATE campus_course SET teacher_username='teacher2' WHERE id=701"));
        call(teacher, "{}", 404);
        db.update("UPDATE campus_course SET teacher_username='teacher' WHERE id=701");
        changes.afterRead.set(() -> sessions.revoke(teacher));
        call(teacher, "{}", 401);
    }

    private String handout(int course, String filename, String text, boolean published) {
        String id = UUID.randomUUID().toString();
        files.create(id, course, filename, new byte[]{1}, "a".repeat(64), 2, "test", "READY", null);
        files.insertChunk(UUID.randomUUID().toString(), id, 2, 1,
                new DocumentParser.ParsedChunk(text, null, 3, 5, null));
        files.publish(id, published);
        return id;
    }

    private void ask(int student, String question) {
        ask(student, question, "generated", "{}", null);
    }

    private void ask(int student, String question, String status, String stored, String rating) {
        db.update("""
                INSERT INTO campus_qa_record(question_id,course_id,student_user_id,question,original_status,result_json,feedback,created_at)
                VALUES(?,701,?,?,?,?,?,?)
                """, UUID.randomUUID().toString(), student, question, status, stored, rating,
                Timestamp.from(Instant.now().minusSeconds(3)));
    }

    private String session(String username) {
        var testUser = accounts.loadUserByUsername(username);
        return "Bearer " + sessions.issue(new UsernamePasswordAuthenticationToken(testUser, null, testUser.getAuthorities()));
    }

    private JsonNode report() throws Exception {
        return call(teacher, "{}", 200);
    }

    private JsonNode call(String token, String body, int code) throws Exception {
        var response = mvc.perform(post(API).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code)).andReturn().getResponse();
        if (code == 200) assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        return json.readTree(response.getContentAsByteArray()).path("data");
    }
}
