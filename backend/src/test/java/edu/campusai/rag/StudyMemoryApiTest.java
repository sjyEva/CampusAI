package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:study_memory;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "campusai.dev-password=Study-Memory-Test", "campusai.rag.study-tools=true",
        "campusai.rag.model.base-url=", "campusai.rag.model.name=", "campusai.rag.model.api-key="
})
// The default result printer iterates headers while the SSE writer is still updating them.
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class StudyMemoryApiTest {
    static final String RAG = "/campusai/courses/1/rag/";
    static final String MEMORY = RAG + "study/memory";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired StudyMemory memory;
    String student, other;
    @BeforeEach void enroll() throws Exception {
        db.update("DELETE FROM campus_study_memory");
        db.update("MERGE INTO campus_course_enrollment KEY(course_id,student_username) VALUES(1,'student2')");
        student = login("student");
        other = login("student2");
    }

    @Test void suggestionsComeFromMyOwnDialogueAndRequireConfirmation() throws Exception {
        var question = postAs(student, RAG+"ask", Map.of("question","我分不清条件覆盖和判定覆盖，喜欢代码例子，每天复习60分钟，下周三考试。",
                "requestId",UUID.randomUUID().toString()),200).path("questionId").asText();
        assertFalse(question.isBlank());
        assertFalse(read(student).path("enabled").asBoolean());
        var extract = Map.of("action","extract","revision",1,"questionId",question);
        send(student, Map.of("action","enable","revision",0),200);
        send(other, Map.of("action","enable","revision",0),200);
        send(other, extract,404);
        var proposal = send(student, extract,200);
        assertEquals(4,proposal.path("suggestions").size());
        assertTrue(read(student).path("items").isEmpty());
        send(student, Map.of("action","save","revision",1,"kind","preference","text","喜欢代码例子","questionId",question),200);
        var after = read(login("student"));
        assertEquals("对话",after.at("/items/0/source").asText());
        assertEquals(1,after.path("items").size());
        assertTrue(read(other).path("items").isEmpty());
        assertTrue(postAs(other,MEMORY.replace("/1/","/2/"),Map.of("action","read"),200).path("items").isEmpty());
        send(login("teacher"),Map.of("action","read"),403);
        send(student,Map.of("action","read","studentUserId",4),400);
        db.update("DELETE FROM campus_course_enrollment WHERE course_id=1 AND student_username='student'");
        try { send(student,Map.of("action","read"),404); }
        finally { db.update("INSERT INTO campus_course_enrollment VALUES(1,'student')"); }
    }

    @Test void preferenceFollowUpStaysPrivateUntilConfirmedAndThenGuidesNewAnswers() throws Exception {
        String phrase = "我喜欢简单的回答";
        send(student, Map.of("action","enable","revision",0),200);
        String parent = postAs(student,RAG+"ask",Map.of("question","什么是需求分析？"),200).path("questionId").asText();
        Integer before = db.queryForObject("SELECT count(*) FROM campus_qa_record",Integer.class);
        var input = Map.of("question",phrase,"useMemory",true,"parentQuestionId",parent);
        for (var reply : java.util.List.of(postAs(student,RAG+"ask",input,200), privateStream(input))) {
            assertEquals("personal_memory",reply.path("status").asText());
            assertEquals("preference_suggestion",reply.path("reason").asText());
            assertTrue(reply.path("citations").isEmpty() && reply.path("evidence").isEmpty());
            assertFalse(reply.has("questionId"));
        }
        var me = new edu.campusai.auth.DemoAccounts.Account(3L,"student","学生","student");
        assertTrue(read(student).path("items").isEmpty());
        assertEquals("",memory.style(me,1,true,"需求分析"));
        var confirm = Map.of("action","confirmPreference","text",phrase,"revision",1);
        var saved = send(student,confirm,200);
        assertEquals("对话",saved.at("/items/0/source").asText());
        assertEquals("preference",saved.at("/items/0/kind").asText());
        assertEquals(phrase,saved.at("/items/0/text").asText());
        send(student,confirm,409);
        var unchanged = send(student,Map.of("action","confirmPreference","text","喜欢简单的回答。","revision",2),200);
        assertEquals(2,unchanged.path("revision").asInt());
        assertEquals(1,unchanged.path("items").size());
        String fresh = login("student");
        var repeated = postAs(fresh,RAG+"ask",Map.of("question",phrase,"useMemory",true),200);
        assertEquals("preference_saved",repeated.path("reason").asText());
        var recall = postAs(fresh,RAG+"ask",Map.of("question","我的讲解偏好是什么？","useMemory",true),200);
        assertTrue(recall.path("answer").asText().contains(phrase));
        assertEquals(1,read(fresh).path("items").size());
        String style = memory.style(me,1,true,"需求分析");
        assertTrue(style.contains("简明"));
        assertFalse(style.contains(phrase));
        assertEquals(before,db.queryForObject("SELECT count(*) FROM campus_qa_record",Integer.class));
    }

    @Test void preferenceDoesNotSwallowACourseQuestionOrBypassMemoryControls() throws Exception {
        String phrase = "我喜欢简单的回答";
        send(student,Map.of("action","enable","revision",0),200);
        send(student,Map.of("action","confirmPreference","text","请简单回答这道题","revision",1),400);
        send(student,Map.of("action","confirmPreference","text",phrase,"kind","goal","revision",1),400);
        var mixed = postAs(student,RAG+"ask",Map.of("question",phrase+"，什么是需求分析？","useMemory",true),200);
        assertNotEquals("personal_memory",mixed.path("status").asText());
        var proposal = send(student,Map.of("action","extract","revision",1,"questionId",mixed.path("questionId").asText()),200);
        assertEquals("preference",proposal.at("/suggestions/0/kind").asText());
        assertEquals(phrase,proposal.at("/suggestions/0/text").asText());
        assertNotEquals("personal_memory",postAs(student,RAG+"ask",Map.of("question",phrase,"useMemory",false),200).path("status").asText());
        send(student,Map.of("action","pause","revision",1),200);
        send(student,Map.of("action","confirmPreference","text",phrase,"revision",2),409);
        assertNotEquals("personal_memory",postAs(student,RAG+"ask",Map.of("question",phrase,"useMemory",true),200).path("status").asText());
        assertTrue(read(student).path("items").isEmpty());
    }

    @Test void selfAssessmentRevisesTheSameTopicWithoutAffectingPractice() throws Exception {
        send(student,Map.of("action","enable","revision",0),200);
        var before = db.queryForObject("SELECT COUNT(*) FROM campus_practice",Long.class);
        var bad = send(student,Map.of("action","quiz","revision",1,"topic","残差连接","correct",false,"chapterId",101),200);
        assertEquals("review", bad.at("/items/0/state").asText());
        assertTrue(bad.path("recommendations").toString().contains("残差连接"));
        var plan = postAs(student,RAG+"study/plan",Map.of("useMemory",true,"days",2,"minutesPerDay",30),200);
        assertTrue(plan.path("advice").asText().contains("残差连接"));
        assertFalse(postAs(student,RAG+"study/plan",Map.of("days",2,"minutesPerDay",30),200).toString().contains("残差连接"));
        var good = send(student,Map.of("action","quiz","revision",2,"topic","残差连接","correct",true,"chapterId",101),200);
        assertEquals("verified",good.at("/items/0/state").asText());
        assertEquals(1,good.path("items").size());
        assertEquals(before,db.queryForObject("SELECT COUNT(*) FROM campus_practice",Long.class));
        send(student,Map.of("action","quiz","revision",3,"topic","x","correct",true,"chapterId",201),400);
        assertFalse(postAs(student,RAG+"study/plan",Map.of("useMemory",true,"days",2,"minutesPerDay",30),200)
                .path("advice").asText().contains("残差连接"));
    }

    @Test void editPauseClearAndStaleTabCannotUndoDeletion() throws Exception {
        send(student,Map.of("action","enable","revision",0),200);
        String id = send(student,Map.of("action","save","revision",1,"kind","goal","text","复习测试"),200).at("/items/0/id").asText();
        send(student,Map.of("action","save","revision",2,"id",id,"kind","goal","text","复习边界值"),200);
        assertEquals("复习边界值",read(student).path("goal").asText());
        assertTrue(send(student,Map.of("action","pause","revision",3),200).path("recommendations").isEmpty());
        assertFalse(postAs(student,RAG+"study/plan",Map.of("useMemory",true,"days",2,"minutesPerDay",30),200).toString().contains("复习边界值"));
        send(student,Map.of("action","save","revision",4,"kind","minutes","text","30"),409);
        send(student,Map.of("action","delete","revision",4,"id",id),200);
        send(student,Map.of("action","enable","revision",5),200);
        send(student,Map.of("action","save","revision",6,"kind","minutes","text","9"),400);
        send(student,Map.of("action","save","revision",6,"kind","exam","text","2000-01-01"),400);
        send(student,Map.of("action","save","revision",6,"kind","minutes","text","45"),200);
        assertEquals(45,read(student).path("minutesPerDay").asInt());
        send(student,Map.of("action","clear","revision",7),200);
        send(student,Map.of("action","save","revision",7,"kind","minutes","text","45"),409);
        assertTrue(read(student).path("items").isEmpty());
        assertEquals("[]",db.queryForObject("SELECT items_json FROM campus_study_memory",String.class));
    }

    @Test void privateRecallSurvivesLoginAndNeverAppearsInTeacherHistory() throws Exception {
        LocalDate date = LocalDate.now(StudyMemory.ZONE).plusDays(4);
        send(student, Map.of("action","enable","revision",0),200);
        send(student, Map.of("action","save","revision",1,"kind","exam","text",date.toString()),200);
        send(student, Map.of("action","save","revision",2,"kind","minutes","text","45"),200);
        send(student, Map.of("action","save","revision",3,"kind","difficulty","text","分不清边界值与等价类"),200);
        String fresh = login("student");
        Integer count = db.queryForObject("SELECT count(*) FROM campus_qa_record", Integer.class);
        var request = Map.of("question","我的考试日期是什么时候","requestId",UUID.randomUUID().toString(),"useMemory",true);
        var reply = postAs(fresh, RAG+"ask", request,200);
        assertEquals("personal_memory",reply.path("status").asText());
        assertFalse(reply.has("questionId"));
        assertTrue(reply.path("answer").asText().contains(date.toString()));
        assertTrue(reply.path("answer").asText().contains("4 天"));
        assertTrue(reply.path("citations").isEmpty());
        assertFalse(reply.toString().contains("边界值"));
        var summary = postAs(fresh, RAG+"ask", Map.of("question","你记住了我哪些信息？","useMemory",true),200);
        assertTrue(summary.toString().contains("边界值"));
        assertTrue(summary.toString().contains("45 分钟"));
        assertEquals(count, db.queryForObject("SELECT count(*) FROM campus_qa_record", Integer.class));
        send(other, Map.of("action","enable","revision",0),200);
        assertFalse(postAs(other,RAG+"ask",request,200).toString().contains(date.toString()));
        assertFalse(postAs(other,RAG.replace("/1/","/2/")+"ask",request,200).toString().contains(date.toString()));
        assertFalse(postAs(fresh,RAG+"ask",Map.of("question","我的考试日期是什么时候","useMemory",false),200)
                .toString().contains(date.toString()));
        send(fresh,Map.of("action","save","revision",4,"kind","exam","text",date.plusDays(1).toString()),200);
        assertTrue(postAs(fresh,RAG+"ask",request,200).path("answer").asText().contains("5 天"));
        send(fresh,Map.of("action","clear","revision",5),200);
        assertTrue(postAs(fresh,RAG+"ask",request,200).path("answer").asText().contains("还没有"));
        send(fresh,Map.of("action","pause","revision",6),200);
        assertNotEquals("personal_memory",postAs(fresh,RAG+"ask",request,200).path("status").asText());
    }

    @Test void conversationalCountdownUsesTheConfirmedDateWithoutPublishingTheQuery() throws Exception {
        String date = LocalDate.now(StudyMemory.ZONE).plusDays(1).toString();
        send(student, Map.of("action","enable","revision",0),200);
        send(student, Map.of("action","save","revision",1,"kind","exam","text",date),200);
        send(student, Map.of("action","save","revision",2,"kind","minutes","text","60"),200);
        send(student, Map.of("action","save","revision",3,"kind","difficulty","text","分不清边界值和等价类"),200);
        send(student, Map.of("action","save","revision",4,"kind","preference","text","喜欢代码示例"),200);
        Integer before = db.queryForObject("SELECT count(*) FROM campus_qa_record", Integer.class);
        for (String question : java.util.List.of("我还有多长时间才能考试", "离考试还有多少时间？",
                "我还要等多长时间才开考啊", "距离期末还剩多久", "考试还有多长时间？",
                "距离期末考试还有几天？", "考试还要多久才能开始？", "我还有多长时间才能参加期末考试",
                "我还有几天可以准备期末考试", "我还有多长时间就要考试了？",
                "再过几天才考试", "还有多久才考？", "距期末考试还有几周", " 我 还 有 多 长 时 间 才 能 考 试 ？")) {
            var reply = postAs(student,RAG+"ask",Map.of("question",question,"useMemory",true),200);
            assertEquals("personal_memory",reply.path("status").asText(),question);
            assertTrue(reply.path("answer").asText().contains(date),question);
            assertTrue(reply.path("answer").asText().contains("还剩 1 天"),question);
            assertFalse(reply.path("answer").asText().contains("代码示例"),question);
            assertTrue(reply.path("citations").isEmpty());
            assertFalse(reply.has("questionId"));
        }
        var hidden = postAs(student,RAG+"ask",Map.of("question","我的讲解偏好是什么？","useMemory",true),200);
        assertEquals("personal_memory",hidden.path("status").asText());
        assertTrue(hidden.path("answer").asText().contains("喜欢代码示例"));
        assertFalse(hidden.path("answer").asText().contains(date));
        assertEquals(4,read(student).path("items").size());
        assertEquals(before, db.queryForObject("SELECT count(*) FROM campus_qa_record", Integer.class));
    }

    @Test void examDurationAndCourseContentAreNotPersonalCountdowns() {
        for (String question : java.util.List.of("考试持续多长时间？", "考试要考多久", "期末考试一般要多久？",
                "考试时长是多少？", "考试时间是多长？", "这门课考试考几天？", "考试还剩多少分钟可以答题？",
                "课件里写的考试日期是什么时候", "老师说离考试还有多久", "他还有多长时间才能考试",
                "考试结束还有多久", "距离考试报名截止还剩多久", "考试成绩什么时候公布",
                "考试还有多久才结束？", "考试时间是几小时？", "什么时候公布考试的考场？",
                "期末考试要复习多长时间", "考试前还要多久才能学完第三章", "考试前需要多久掌握边界值分析",
                "编写测试用例需要多长时间？", "下周三考试，我每天要看书多久？")) {
            assertFalse(MemoryRecall.isLookup(question),question);
        }
    }

    @Test void privateStreamOnlyReturnsConfirmedPersonalContext() throws Exception {
        String today = LocalDate.now(StudyMemory.ZONE).toString();
        send(student, Map.of("action","enable","revision",0),200);
        send(student, Map.of("action","save","revision",1,"kind","exam","text",today),200);
        var reply = privateStream(Map.of("question","我还有多长时间才能考试","useMemory",true));
        assertEquals("personal_memory",reply.path("status").asText());
        assertTrue(reply.path("answer").asText().contains("今天考试"));
        assertFalse(reply.has("questionId"));
    }

    private JsonNode privateStream(Object body) throws Exception {
        var async = mvc.perform(post(RAG+"ask/stream").header("Authorization",student)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                .andExpect(request().asyncStarted()).andReturn();
        async.getAsyncResult(5000);
        String events = async.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(events.contains("event:delta"));
        for (String event : events.split("\\R\\R")) {
            if (event.startsWith("event:done")) return json.readTree(event.substring(event.indexOf("data:") + 5));
        }
        throw new AssertionError("Missing done event: " + events);
    }

    @Test void concurrentSavesCannotLoseAnUpdate() throws Exception {
        send(student,Map.of("action","enable","revision",0),200);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var gate = new CyclicBarrier(2);
            Callable<Integer> task = () -> {
                gate.await(5, TimeUnit.SECONDS);
                var response = mvc.perform(post(MEMORY).header("Authorization",student).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("action","save","revision",1,"kind","difficulty","text","测试边界"))))
                        .andReturn().getResponse();
                return json.readTree(response.getContentAsByteArray()).path("code").asInt();
            };
            var a = pool.submit(task);
            var b = pool.submit(task);
            assertEquals(609, a.get(12,TimeUnit.SECONDS)+b.get(12,TimeUnit.SECONDS));
            assertEquals(2,read(student).path("revision").asInt());
        } finally { pool.shutdownNow(); }
    }

    @Test void untrustedModelCannotInventFactsOrRetainPersonalSecrets() throws Exception {
        JsonNode response = json.readTree("""
                {"items":[{"kind":"difficulty","quote":"未知课程内容"},{"kind":"preference","quote":"通过实验理解"}]}
                """);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        StudyModel model = new StudyModel(null,json,1) {
            @Override boolean configured() { return true; }
            @Override JsonNode complete(String system,Object data,int tokens) {
                calls.incrementAndGet();
                return response;
            }
        };
        var parser = new MemorySuggestions(model);
        var day = LocalDate.of(2026,12,21);
        var values = parser.propose("通过实验理解，每天复习一小时，下周三考试","id",day,day);
        assertEquals(3,values.size());
        assertTrue(values.stream().anyMatch(i -> i.text().equals("2026-12-30")));
        assertTrue(values.stream().anyMatch(i -> i.text().equals("60")));
        assertTrue(values.stream().anyMatch(i -> i.text().equals("通过实验理解")));
        assertTrue(parser.propose("我喜欢代码，密码是不要记录","id",day,day).isEmpty());
        assertEquals(1,calls.get());
    }

    private JsonNode read(String user) throws Exception { return send(user,Map.of("action","read"),200); }
    private JsonNode send(String user, Object body, int code) throws Exception {
        return postAs(user,MEMORY,body,code);
    }
    private JsonNode postAs(String token, String path, Object body, int code) throws Exception {
        var response = mvc.perform(post(path).header("Authorization",token)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code)).andReturn().getResponse();
        if (code == 200 && path.equals(MEMORY)) assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        return json.readTree(response.getContentAsByteArray()).path("data");
    }
    private String login(String user) throws Exception {
        var result = mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("username",user,"password","Study-Memory-Test"))))
                .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse();
        return "Bearer " + json.readTree(result.getContentAsByteArray()).path("token").asText();
    }

    @Test void latestPreferencesWinAndPrivateStringsNeverBecomeEvidence() throws Exception {
        send(student,Map.of("action","enable","revision",0),200);
        send(student,Map.of("action","save","kind","preference","text","喜欢代码示例","revision",1),200);
        var me = new edu.campusai.auth.DemoAccounts.Account(3L,"student","学生","student");
        assertTrue(memory.style(me,1,true,"验收标准").contains("代码示例"));
        send(student,Map.of("action","save","kind","preference","text","不要举例，分步骤讲解，私有标记","revision",2),200);
        var style = memory.style(me,1,true,"验收标准");
        assertTrue(style.contains("省略示例"));
        assertTrue(style.contains("步骤"));
        assertFalse(style.contains("代码示例"));
        assertFalse(style.contains("私有标记"));
        assertFalse(json.writeValueAsString(new SmartRetrieval.Query("验收标准",java.util.List.of(),style)).contains("省略"));
        assertEquals("", memory.style(me,1,false,"验收标准"));
        assertEquals("", memory.style(me,2,true,"验收标准"));
        send(student,Map.of("action","pause","revision",3),200);
        assertEquals("",memory.style(me,1,true,"验收标准"));
    }

    @Test void selfTestKeysAccountForSourceAndFullTextAndRejectWithdrawnChunks() throws Exception {
        String file = UUID.randomUUID().toString(), chunk = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO rag_material(id,course_id,filename,content,sha256,parse_status,published,version,parser_version)
                VALUES(?,1,'复习.txt',X'4142','digest','READY',TRUE,1,'office-v2-smartcn-v1')
                """, file);
        db.update("INSERT INTO rag_material_chapter VALUES(?,101)", file);
        db.update("INSERT INTO rag_chunk(id,material_id,version,ordinal,text) VALUES(?,?,1,1,'资料原文')", chunk,file);
        send(student,Map.of("action","enable","revision",0),200);
        String common = "重复题干".repeat(15);
        String one = common+"第一个空", two = common+"第二个空";
        send(student,Map.of("action","quiz","revision",1,"topic",common,"prompt",one,"chunkId",chunk,"correct",false),200);
        send(student,Map.of("action","quiz","revision",2,"topic",common,"prompt",two,"chunkId",chunk,"correct",false),200);
        var good = send(student,Map.of("action","quiz","revision",3,"topic",common,"prompt",one,"chunkId",chunk,"correct",true),200);
        assertEquals(2,good.path("items").size());
        assertEquals(101,good.at("/items/0/chapterId").asInt());
        assertEquals("verified",good.at("/items/0/state").asText());
        assertEquals("review",good.at("/items/1/state").asText());
        db.update("UPDATE rag_material SET published=false WHERE id=?",file);
        send(student,Map.of("action","quiz","revision",4,"topic",common,"prompt",two,"chunkId",chunk,"correct",true),404);
        assertEquals(4,read(student).path("revision").asInt());
    }
}
