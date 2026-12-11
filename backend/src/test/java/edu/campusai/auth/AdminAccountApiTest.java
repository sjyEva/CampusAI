package edu.campusai.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.web.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_account_admin_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "campusai.dev-password=CampusTest-Password"
})
@AutoConfigureMockMvc
@Transactional
class AdminAccountApiTest {
    private static final String USERS = "/campusai/admin/users";
    private static final String DEMO_PASSWORD = "CampusTest-Password";
    private static final String TEST_PASSWORD = "StudentTest-2026";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcClient jdbc;
    @Autowired private AuthenticationManager authenticator;
    @Autowired private SessionTokens tokens;
    @Autowired private AuthController authController;

    @Test
    void paginatesPublicRowsAndAppliesCombinedFilters() throws Exception {
        long managed = register("account_search", "课程管理_测试");
        String admin = demoLogin("admin");

        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, admin).param("pageSize", "4"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.total").value(6))
                .andExpect(jsonPath("$.data.items.length()").value(4))
                .andExpect(jsonPath("$.data.items[0].userName").value("admin"))
                .andExpect(jsonPath("$.data.items[0].managed").value(false))
                .andExpect(jsonPath("$.data.items[3].userName").value("student2"));
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, admin)
                        .param("page", "2").param("pageSize", "4"))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].userId").value(5))
                .andExpect(jsonPath("$.data.items[0].userName").value("teacher2"))
                .andExpect(jsonPath("$.data.items[0].managed").value(false))
                .andExpect(jsonPath("$.data.items[1].userId").value(managed))
                .andExpect(jsonPath("$.data.items[1].userName").value("account_search"))
                .andExpect(jsonPath("$.data.items[1].nickName").value("课程管理_测试"))
                .andExpect(jsonPath("$.data.items[1].role").value("student"))
                .andExpect(jsonPath("$.data.items[1].enabled").value(true))
                .andExpect(jsonPath("$.data.items[1].managed").value(true))
                .andExpect(jsonPath("$.data.items[1].passwordHash").doesNotExist())
                .andExpect(jsonPath("$.data.items[1].sessionVersion").doesNotExist());
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, admin)
                        .param("q", "管理_测").param("role", "student").param("enabled", "true"))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].userName").value("account_search"));
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, admin).param("q", "%"))
                .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, admin).param("q", "ACCOUNT_"))
                .andExpect(jsonPath("$.data.total").value(1));
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, admin).param("pageSize", "101"))
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void rejectsMissingAuthorizationAndProtectsFixtureOrOwnAccount() throws Exception {
        mvc.perform(get(USERS)).andExpect(jsonPath("$.code").value(401));
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, demoLogin("student")))
                .andExpect(jsonPath("$.code").value(403));
        change(demoLogin("teacher"), 3, "{\"enabled\":false}").andExpect(jsonPath("$.code").value(403));

        String admin = demoLogin("admin");
        change(admin, 2, "{\"enabled\":false}").andExpect(jsonPath("$.code").value(409));
        change(admin, 5, "{\"enabled\":false}").andExpect(jsonPath("$.code").value(409));
        change(admin, 999, "{\"role\":\"teacher\"}").andExpect(jsonPath("$.code").value(404));

        long id = register("independent_admin", "管理员");
        change(admin, id, "{\"role\":\"admin\"}").andExpect(jsonPath("$.code").value(200));
        String ownSession = token("independent_admin", TEST_PASSWORD);
        change(ownSession, id, "{\"enabled\":false}").andExpect(jsonPath("$.code").value(409));
        change(ownSession, id, "{\"role\":\"teacher\"}").andExpect(jsonPath("$.code").value(409));
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, ownSession))
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void rejectsMalformedPatchesWithoutChangingTheAccount() throws Exception {
        long id = register("strict_patch", "严格校验");
        String admin = demoLogin("admin");
        for (String body : new String[]{"{}", "[]", "{\"enabled\":null}", "{\"enabled\":\"false\"}",
                "{\"enabled\":0}", "{\"role\":\"Teacher\"}", "{\"role\":1}", "{\"role\":null}",
                "{\"role\":\"student\",\"username\":\"extra\"}", "{\"role\":\"teacher\",\"role\":\"student\"}",
                "{\"role\":\"teacher\"}{\"role\":\"student\"}"}) {
            change(admin, id, body).andExpect(jsonPath("$.code").value(400));
        }
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, admin).param("q", "strict_patch"))
                .andExpect(jsonPath("$.data.items[0].role").value("student"))
                .andExpect(jsonPath("$.data.items[0].enabled").value(true));
    }

    @Test
    void invalidatesEverySessionOnEffectiveChangeIncludingAuthenticationIssuedLater() throws Exception {
        long id = register("session_changes", "会话校验");
        String admin = demoLogin("admin");
        String first = token("session_changes", TEST_PASSWORD);
        String second = token("session_changes", TEST_PASSWORD);
        var pendingLogin = authenticator.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated("session_changes", TEST_PASSWORD));

        change(admin, id, "{\"role\":\"student\",\"enabled\":true}")
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(put("/campusai/profile").header(HttpHeaders.AUTHORIZATION, first)
                        .contentType(APPLICATION_JSON).content("{\"nickName\":\"更新昵称\"}"))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(tokens.authenticate(first)).isNotNull();
        assertThat(tokens.authenticate(second)).isNotNull();

        change(admin, id, "{\"role\":\"teacher\",\"enabled\":false}")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.role").value("teacher"))
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.nickName").value("更新昵称"));
        login("session_changes", TEST_PASSWORD).andExpect(jsonPath("$.code").value(401));
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, admin)
                        .param("role", "teacher").param("enabled", "false"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].userId").value(id));

        change(admin, id, "{\"enabled\":true}").andExpect(jsonPath("$.code").value(200));
        String issuedAfterChange = "Bearer " + tokens.issue(pendingLogin);
        assertThat(tokens.authenticate(issuedAfterChange)).isNull();
        mvc.perform(get("/getInfo").header(HttpHeaders.AUTHORIZATION, first))
                .andExpect(jsonPath("$.code").value(401));
        assertThat(tokens.authenticate(second)).isNull();
        String current = token("session_changes", TEST_PASSWORD);
        mvc.perform(get("/getInfo").header(HttpHeaders.AUTHORIZATION, current))
                .andExpect(jsonPath("$.roles[0]").value("teacher"))
                .andExpect(jsonPath("$.user.userId").value(id));
    }

    @Test
    void profileHandlerRequiresTheSameActiveSessionSnapshot() throws Exception {
        long id = register("active_snapshot", "账号资料");
        var old = authenticator.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated("active_snapshot", TEST_PASSWORD));
        var profiles = MockMvcBuilders.standaloneSetup(authController)
                .setControllerAdvice(new ApiExceptionHandler()).build();
        profiles.perform(get("/getInfo").principal(old))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.roles[0]").value("student"));

        String admin = demoLogin("admin");
        change(admin, id, "{\"role\":\"teacher\"}").andExpect(jsonPath("$.code").value(200));
        profiles.perform(get("/getInfo").principal(old))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.roles").doesNotExist());

        var current = authenticator.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated("active_snapshot", TEST_PASSWORD));
        profiles.perform(get("/getInfo").principal(current))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.roles[0]").value("teacher"));
        change(admin, id, "{\"enabled\":false}").andExpect(jsonPath("$.code").value(200));
        profiles.perform(get("/getInfo").principal(current))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void protectsCourseOwnershipAndRejectsNewAssignmentsToDisabledTeachers() throws Exception {
        long id = register("managed_teacher", "课程教师");
        String admin = demoLogin("admin");
        change(admin, id, "{\"role\":\"teacher\"}").andExpect(jsonPath("$.code").value(200));
        createCourse(admin, "ACCT-OWNER", "Managed_Teacher").andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.teacherUsername").value("managed_teacher"));
        change(admin, id, "{\"role\":\"admin\"}").andExpect(jsonPath("$.code").value(409));
        change(admin, id, "{\"enabled\":false}").andExpect(jsonPath("$.code").value(409));

        long course = jdbc.sql("SELECT id FROM campus_course WHERE course_code = 'ACCT-OWNER'")
                .query(Long.class).single();
        mvc.perform(patch("/campusai/courses/{id}", course).header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(APPLICATION_JSON).content("{\"teacherUsername\":\"teacher\"}"))
                .andExpect(jsonPath("$.code").value(200));
        change(admin, id, "{\"enabled\":false}").andExpect(jsonPath("$.code").value(200));
        createCourse(admin, "ACCT-BLOCKED", "managed_teacher").andExpect(jsonPath("$.code").value(400));
        mvc.perform(patch("/campusai/courses/{id}", course).header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(APPLICATION_JSON).content("{\"teacherUsername\":\"managed_teacher\"}"))
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void additiveMigrationPreservesLegacyIdentityCredentialsAndSubsequentAccountStatus() {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:campusai_admin_upgrade;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var database = JdbcClient.create(source);
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V20261203__campus_account.sql"))
                .execute(source);
        database.sql("""
                INSERT INTO campus_account (user_id, username, nickname, password_hash)
                VALUES (51, 'legacy_account', '已有昵称', 'legacy-test-hash')
                """).update();

        var migration = new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V20261208__campus_account_management.sql"));
        migration.execute(source);
        database.sql("""
                INSERT INTO campus_account_access (user_id, account_role, enabled, session_version)
                VALUES (51, 'teacher', FALSE, 7)
                """).update();
        migration.execute(source);
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(source);

        assertThat(database.sql("SELECT COUNT(*) FROM campus_account").query(Integer.class).single()).isEqualTo(6);
        assertThat(database.sql("""
                SELECT a.user_id, a.username, a.nickname, a.password_hash, r.account_role, r.enabled, r.session_version
                FROM campus_account a JOIN campus_account_access r ON r.user_id = a.user_id WHERE a.user_id = 51
                """).query().singleRow()).containsEntry("USER_ID", 51L)
                .containsEntry("USERNAME", "legacy_account")
                .containsEntry("NICKNAME", "已有昵称")
                .containsEntry("PASSWORD_HASH", "legacy-test-hash")
                .containsEntry("ACCOUNT_ROLE", "teacher")
                .containsEntry("ENABLED", false)
                .containsEntry("SESSION_VERSION", 7L);
    }

    private long register(String username, String nickname) throws Exception {
        mvc.perform(post("/register").contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "username", username, "nickName", nickname, "password", TEST_PASSWORD, "role", "admin"))))
                .andExpect(jsonPath("$.code").value(200));
        return jdbc.sql("SELECT user_id FROM campus_account WHERE username = ?").param(username)
                .query(Long.class).single();
    }

    private String demoLogin(String username) throws Exception {
        return token(username, DEMO_PASSWORD);
    }

    private String token(String username, String password) throws Exception {
        var result = login(username, password).andExpect(jsonPath("$.code").value(200)).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsByteArray()).path("token").asText();
    }

    private ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/login").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", username, "password", password))))
                .andExpect(status().isOk());
    }

    private ResultActions change(String token, long id, String body) throws Exception {
        return mvc.perform(patch(USERS + "/{id}", id).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(APPLICATION_JSON).content(body));
    }

    private ResultActions createCourse(String token, String code, String teacher) throws Exception {
        return mvc.perform(post("/campusai/courses").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "courseCode", code, "name", "管理账号课程", "teacherUsername", teacher))));
    }
}
