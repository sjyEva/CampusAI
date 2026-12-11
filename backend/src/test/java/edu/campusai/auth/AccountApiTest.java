package edu.campusai.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.lessThan;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_accounts_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "campusai.dev-password=CampusTest-Password"
})
@AutoConfigureMockMvc
@Transactional
class AccountApiTest {
    private static final String PASSWORD = "StudentTest-2026";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcClient jdbc;
    @Autowired private PasswordEncoder encoder;
    @Autowired private DemoAccountInitializer fixtureInitializer;
    @Value("${campusai.dev-password}") private String testFixturePassword;

    @Test
    void fixtureLoginUsesDatabasePasswordAndKeepsAdminIdentity() throws Exception {
        jdbc.sql("UPDATE campus_account SET password_hash = ?, nickname = NULL WHERE user_id = 1")
                .param(encoder.encode(PASSWORD)).update();

        String token = login("admin", PASSWORD);
        mvc.perform(get("/getInfo").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.user.userId").value(1))
                .andExpect(jsonPath("$.user.userName").value("admin"))
                .andExpect(jsonPath("$.roles[0]").value("admin"));
        fixtureInitializer.afterSingletonsInstantiated();
        mvc.perform(get("/getInfo").header(HttpHeaders.AUTHORIZATION, login("admin", PASSWORD)))
                .andExpect(jsonPath("$.user.nickName").value("系统管理员"));
        mvc.perform(post("/login").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "admin", "password", testFixturePassword))))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void allFixtureAccountsUseTheSameTestPasswordAndRetainTheirIdsAndRoles() throws Exception {
        record Fixture(String username, int id, String role) {
        }
        for (var fixture : List.of(
                new Fixture("admin", 1, "admin"), new Fixture("teacher", 2, "teacher"),
                new Fixture("student", 3, "student"), new Fixture("student2", 4, "student"),
                new Fixture("teacher2", 5, "teacher"))) {
            mvc.perform(get("/getInfo").header(HttpHeaders.AUTHORIZATION, login(fixture.username(), testFixturePassword)))
                    .andExpect(jsonPath("$.user.userId").value(fixture.id()))
                    .andExpect(jsonPath("$.roles[0]").value(fixture.role()));
        }
    }

    @Test
    void registeredStudentCanLogInAndJoinACourseWithStudentPermissions() throws Exception {
        register("  New_Student  ", PASSWORD, " 新同学 ")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.token").doesNotExist());
        String hash = jdbc.sql("SELECT password_hash FROM campus_account WHERE username = 'new_student'")
                .query(String.class).single();
        assertThat(hash).isNotEqualTo(PASSWORD);
        assertThat(encoder.matches(PASSWORD, hash)).isTrue();

        String token = login("New_Student", PASSWORD);
        mvc.perform(get("/getInfo").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.user.userId")
                        .value(allOf(greaterThanOrEqualTo(1L << 52), lessThan(1L << 53)), Long.class))
                .andExpect(jsonPath("$.user.userName").value("new_student"))
                .andExpect(jsonPath("$.user.nickName").value("新同学"))
                .andExpect(jsonPath("$.roles[0]").value("student"));
        mvc.perform(get("/getRouters").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/campusai/courses").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.data").isEmpty());

        jdbc.sql("INSERT INTO campus_course_invitation (course_id, join_code) VALUES (2, 'REGISTRATION2026')").update();
        mvc.perform(post("/campusai/courses/join").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(APPLICATION_JSON).content("{\"joinCode\":\"REGISTRATION2026\"}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.alreadyJoined").value(false));
        mvc.perform(get("/campusai/courses/2/chapters").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").isNotEmpty());
        mvc.perform(get("/campusai/favorites").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void rejectsInvalidRegistrationsAndExistingOrReservedUsernames() throws Exception {
        register("one space", PASSWORD, "昵称").andExpect(jsonPath("$.code").value(400));
        register("valid_user", "短".repeat(25), "昵称").andExpect(jsonPath("$.code").value(400));
        register("valid_user", PASSWORD, " ").andExpect(jsonPath("$.code").value(400));
        register(" Teacher2 ", PASSWORD, "昵称").andExpect(jsonPath("$.code").value(409));
        register("valid_user", PASSWORD, "昵称").andExpect(jsonPath("$.code").value(200));
        register("VALID_USER", PASSWORD, "另一个昵称").andExpect(jsonPath("$.code").value(409));
    }

    @Test
    void reservesUsernamesBelongingToHistoricalStudentData() throws Exception {
        jdbc.sql("INSERT INTO campus_course_enrollment VALUES (1, 'Legacy_Enrollment')").update();
        jdbc.sql("""
                INSERT INTO rag_material (id, course_id, filename, content, sha256, parse_status,
                                          version, parser_version)
                VALUES ('legacy-material', 1, 'lesson.txt', X'41', 'fixture-sha', 'READY', 1, 'fixture')
                """).update();
        jdbc.sql("INSERT INTO campus_material_favorite VALUES ('Legacy_Favorite', 'legacy-material')").update();

        register("legacy_enrollment", PASSWORD, "昵称").andExpect(jsonPath("$.code").value(409));
        register("legacy_favorite", PASSWORD, "昵称").andExpect(jsonPath("$.code").value(409));
    }

    @Test
    void updatesOnlyTheAuthenticatedProfileAndShowsItOnOtherSessions() throws Exception {
        mvc.perform(get("/campusai/profile")).andExpect(jsonPath("$.code").value(401));
        mvc.perform(put("/campusai/profile").contentType(APPLICATION_JSON).content("{\"nickName\":\"昵称\"}"))
                .andExpect(jsonPath("$.code").value(401));

        register("profile_student", PASSWORD, "原昵称").andExpect(jsonPath("$.code").value(200));
        String token = login("profile_student", PASSWORD);
        mvc.perform(put("/campusai/profile").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(APPLICATION_JSON).content("{\"nickName\":\" \"}"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(put("/campusai/profile").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(APPLICATION_JSON).content("{\"nickName\":\" 新昵称 \"}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.nickName").value("新昵称"))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
        String nextSession = login("profile_student", PASSWORD);
        mvc.perform(get("/campusai/profile").header(HttpHeaders.AUTHORIZATION, nextSession))
                .andExpect(jsonPath("$.data.userName").value("profile_student"))
                .andExpect(jsonPath("$.data.nickName").value("新昵称"));
        mvc.perform(get("/getInfo").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.user.nickName").value("新昵称"));
        mvc.perform(get("/campusai/profile")
                        .header(HttpHeaders.AUTHORIZATION, login("student", "CampusTest-Password")))
                .andExpect(jsonPath("$.data.userId").value(3))
                .andExpect(jsonPath("$.data.nickName").value("演示学生"));
    }

    @Test
    void schemaInitializationCompletesAndPreservesExistingDataOnRepeat() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:campusai_account_upgrade;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var database = JdbcClient.create(source);
        database.sql("CREATE TABLE campus_course (id BIGINT PRIMARY KEY)").update();
        database.sql("INSERT INTO campus_course VALUES (17)").update();
        var baseline = new ResourceDatabasePopulator(new ClassPathResource("schema.sql"));
        baseline.execute(source);
        database.sql("UPDATE campus_account SET nickname = '已有昵称' WHERE username = 'student'").update();
        baseline.execute(source);
        assertThat(database.sql("SELECT id FROM campus_course").query(Long.class).single()).isEqualTo(17L);
        assertThat(database.sql("SELECT COUNT(*) FROM campus_account").query(Integer.class).single()).isEqualTo(5);
        assertThat(database.sql("SELECT nickname FROM campus_account WHERE username = 'student'")
                .query(String.class).single()).isEqualTo("已有昵称");
        assertThat(database.sql("SELECT COUNT(*) FROM campus_material_visit").query(Integer.class).single()).isZero();
    }

    private ResultActions register(String username, String password, String nickname) throws Exception {
        return mvc.perform(post("/register").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "username", username, "password", password, "nickName", nickname))))
                .andExpect(status().isOk());
    }

    private String login(String username, String password) throws Exception {
        var result = mvc.perform(post("/login").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", username, "password", password))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200)).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }
}
