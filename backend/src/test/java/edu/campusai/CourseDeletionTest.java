package edu.campusai;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_course_deletion_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "campusai.dev-password=CampusTest-Password"
})
@AutoConfigureMockMvc
class CourseDeletionTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcClient jdbc;
    @Autowired private DataSource dataSource;

    @Test
    void onlyManagersCanDeleteAndAllDependentRowsAreRemoved() throws Exception {
        seed(301, "teacher");
        seed(302, "teacher2");
        String student = login("student");
        String teacher = login("teacher");
        String admin = login("admin");

        mvc.perform(delete("/campusai/courses/301")).andExpect(jsonPath("$.code").value(401));
        deleteCourse(student, 301, 403);
        deleteCourse(teacher, 302, 404);
        assertFixture(301, 1);
        assertFixture(302, 1);

        deleteCourse(teacher, 301, 200);
        assertFixture(301, 0);
        assertFixture(302, 1);
        deleteCourse(teacher, 301, 404);
        mvc.perform(get("/campusai/courses/301").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.code").value(404));
        mvc.perform(post("/campusai/courses/join").header(HttpHeaders.AUTHORIZATION, student)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"joinCode\":\"DEL301\"}"))
                .andExpect(jsonPath("$.code").value(404));

        deleteCourse(admin, 302, 200);
        assertFixture(302, 0);
    }

    @Test
    void dependentWriteFailureRollsBackTheWholeDeletion() throws Exception {
        seed(303, "teacher");
        seed(304, "teacher2");
        // A legacy cross-course reference must never cause deletion of another course's data.
        jdbc.sql("UPDATE campus_question SET chapter_id=303 WHERE id='q304'").update();
        String admin = login("admin");
        deleteCourse(admin, 303, 409);
        assertFixture(303, 1);
        assertFixture(304, 1);
        jdbc.sql("UPDATE campus_question SET chapter_id=304 WHERE id='q304'").update();
        deleteCourse(admin, 303, 200);
        deleteCourse(admin, 304, 200);
    }

    @Test
    void restartingWithDemoInitializationDoesNotRecreateDeletedCourse() throws Exception {
        deleteCourse(login("admin"), 2, 200);
        new ResourceDatabasePopulator(new ClassPathResource("data.sql"),
                new ClassPathResource("b-week2-local.sql")).execute(dataSource);
        assertCount("campus_course", "id", 2, 0);
        assertCount("campus_course_enrollment", "course_id", 2, 0);
        assertCount("campus_course_chapter", "course_id", 2, 0);
        assertCount("campus_course_invitation", "course_id", 2, 0);
        assertCount("campus_course", "id", 1, 1);
    }

    @Test
    void managementAndQuestionBankCanReadWhileAnotherTransactionLocksTheCourse() throws Exception {
        seed(306, "teacher");
        String teacher = login("teacher");
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement("SELECT id FROM campus_course WHERE id=? FOR UPDATE")) {
                lock.setLong(1, 306);
                try (var rows = lock.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                }
                mvc.perform(get("/campusai/courses/306/management").header(HttpHeaders.AUTHORIZATION, teacher))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.id").value(306));
                mvc.perform(get("/campusai/courses/306/questions").header(HttpHeaders.AUTHORIZATION, teacher))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data[0].id").value("q306"));
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void simultaneousRequestsDeleteTheCourseOnlyOnce() throws Exception {
        seed(305, "teacher");
        String teacher = login("teacher");
        var start = new CountDownLatch(1);
        Callable<Integer> remove = () -> {
            if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Delete requests did not start");
            var result = mvc.perform(delete("/campusai/courses/305").header(HttpHeaders.AUTHORIZATION, teacher))
                    .andExpect(status().isOk()).andReturn();
            return json.readTree(result.getResponse().getContentAsByteArray()).path("code").asInt();
        };
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(remove);
            var second = executor.submit(remove);
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 404);
        } finally {
            executor.shutdownNow();
        }
        assertFixture(305, 0);
    }

    @Test
    void chapterDeletionPreservesOrderAndPracticeSnapshots() throws Exception {
        seed(310, "teacher");
        seed(311, "teacher2");
        String teacher = login("teacher");
        String student = login("student");
        String admin = login("admin");
        deleteChapter(student, 310, 310, 403);
        deleteChapter(teacher, 311, 311, 404);
        deleteChapter(admin, 310, 311, 404);
        assertFixture(310, 1);
        assertFixture(311, 1);

        jdbc.sql("INSERT INTO campus_course_chapter VALUES (313,310,'middle',3),(312,310,'last',7)").update();
        deleteChapter(teacher, 310, 313, 200);
        deleteChapter(teacher, 310, 313, 404);
        for (String actor : List.of(teacher, student)) {
            mvc.perform(get("/campusai/courses/310/chapters").header(HttpHeaders.AUTHORIZATION, actor))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.length()").value(2))
                    .andExpect(jsonPath("$.data[0].id").value(310))
                    .andExpect(jsonPath("$.data[0].sortOrder").value(0))
                    .andExpect(jsonPath("$.data[1].id").value(312))
                    .andExpect(jsonPath("$.data[1].sortOrder").value(7));
        }
        assertCount("rag_material", "course_id", 310, 1);
        assertCount("campus_question", "course_id", 310, 1);
        deleteChapter(admin, 310, 310, 200);
        assertCount("campus_course_chapter", "id", 312, 1);
        assertCount("rag_material", "course_id", 310, 0);
        assertCount("campus_question", "course_id", 310, 0);
        for (String table : List.of("rag_material_chapter", "rag_chunk", "campus_material_favorite", "campus_material_visit")) {
            assertCount(table, "material_id", "m310", 0);
        }
        assertCount("campus_practice", "chapter_id", 310, 1);
        assertCount("campus_practice_item", "question_id", "q310", 1);
        assertFixture(311, 1);
    }

    @Test
    void crossCourseReferenceRollsBackChapterAndContentDeletion() throws Exception {
        seed(314, "teacher");
        seed(315, "teacher2");
        jdbc.sql("UPDATE campus_question SET chapter_id=314 WHERE id='q315'").update();
        deleteChapter(login("teacher"), 314, 314, 409);
        assertFixture(314, 1);
        assertFixture(315, 1);
    }

    private void deleteChapter(String token, long course, long chapter, int code) throws Exception {
        mvc.perform(delete("/campusai/courses/{course}/chapters/{chapter}", course, chapter)
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code));
    }

    private void deleteCourse(String token, long id, int code) throws Exception {
        mvc.perform(delete("/campusai/courses/{id}", id).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code));
    }

    private String login(String username) throws Exception {
        var result = mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", username,
                                "password", "CampusTest-Password"))))
                .andExpect(jsonPath("$.code").value(200)).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsByteArray()).path("token").asText();
    }

    private void seed(long id, String owner) {
        jdbc.sql("INSERT INTO campus_course VALUES (?, ?, '删除测试课', '', ?)").params(id, "DEL" + id, owner).update();
        jdbc.sql("INSERT INTO campus_course_chapter VALUES (?, ?, '测试章', 0)").params(id, id).update();
        jdbc.sql("INSERT INTO campus_course_enrollment VALUES (?, 'student')").param(id).update();
        jdbc.sql("INSERT INTO campus_course_invitation VALUES (?, ?)").params(id, "DEL" + id).update();
        jdbc.sql("""
                INSERT INTO rag_material (id,course_id,filename,content,sha256,parse_status,published,version,parser_version)
                VALUES (?, ?, 'lesson.txt', ?, 'hash', 'READY', TRUE, 1, '1')
                """).params("m" + id, id, new byte[] {1}).update();
        jdbc.sql("INSERT INTO rag_material_chapter VALUES (?, ?)").params("m" + id, id).update();
        jdbc.sql("INSERT INTO campus_material_favorite VALUES ('student', ?)").param("m" + id).update();
        jdbc.sql("""
                INSERT INTO campus_material_visit (material_id,student_username,action_type,event_id,visited_at)
                VALUES (?, 'student', 'open', 'event', 1)
                """).param("m" + id).update();
        jdbc.sql("INSERT INTO rag_chunk (id,material_id,version,ordinal,text) VALUES (?, ?, 1, 1, 'text')")
                .params("chunk" + id, "m" + id).update();
        jdbc.sql("INSERT INTO rag_chunk_location (chunk_id,slide_number) VALUES (?, 1)").param("chunk" + id).update();
        jdbc.sql("INSERT INTO campus_question VALUES (?, ?, ?, '{}')").params("q" + id, id, id).update();
        jdbc.sql("""
                INSERT INTO campus_practice (id,course_id,student_username,chapter_id,chapter_title,question_count)
                VALUES (?, ?, 'student', ?, '测试章', 1)
                """).params("p" + id, id, id).update();
        jdbc.sql("""
                INSERT INTO campus_practice_item (practice_id,question_id,content,correct_index)
                VALUES (?, ?, '{}', 0)
                """).params("p" + id, "q" + id).update();
        jdbc.sql("""
                INSERT INTO campus_qa_record (question_id,course_id,student_user_id,question,original_status,result_json)
                VALUES (?, ?, 3, '问题', 'generated', '{}')
                """).params("qa" + id, id).update();
        jdbc.sql("""
                INSERT INTO campus_course_visit (course_id,student_username,event_id,entered_at)
                VALUES (?, 'student', ?, 1)
                """).params(id, "event" + id).update();
    }

    private void assertFixture(long id, int count) {
        assertCount("campus_course", "id", id, count);
        for (String table : new String[] {"campus_course_chapter", "campus_course_enrollment", "campus_course_invitation",
                "rag_material", "campus_question", "campus_practice", "campus_qa_record", "campus_course_visit"}) {
            assertCount(table, "course_id", id, count);
        }
        for (String table : new String[] {"rag_material_chapter", "rag_chunk", "campus_material_favorite",
                "campus_material_visit"}) {
            assertCount(table, "material_id", "m" + id, count);
        }
        assertCount("rag_chunk_location", "chunk_id", "chunk" + id, count);
        assertCount("campus_practice_item", "practice_id", "p" + id, count);
    }

    private void assertCount(String table, String column, Object key, int count) {
        assertThat(jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE " + column + "=?")
                .param(key).query(Integer.class).single()).as(table).isEqualTo(count);
    }
}
