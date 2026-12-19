package edu.campusai.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_credentials_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "campusai.public-demo=false",
        "campusai.login.attempts-per-username=20"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class AccountCredentialsApiTest {
    private static final String SELF = "/campusai/profile/password";
    private static final String TEACHERS = "/campusai/admin/teachers";
    private static final String USER = "/campusai/admin/users/{id}";
    private static final String RESET = USER + "/password";
    private static final String FIXTURE_PASSWORD = secret();

    @DynamicPropertySource
    static void temporaryCredentials(DynamicPropertyRegistry properties) {
        properties.add("campusai.dev-password", () -> FIXTURE_PASSWORD);
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcClient jdbc;
    @Autowired private AuthenticationManager authenticator;
    @Autowired private SessionTokens tokens;
    @Autowired @Qualifier("passwordChangeRateLimiter") private AuthRateLimiter changes;

    @ParameterizedTest
    @ValueSource(strings = {"student", "teacher", "admin"})
    @Transactional
    void eachRoleCanChangeItsOwnPasswordAndAllOldSessionsExpire(String role) throws Exception {
        String first = token(role, FIXTURE_PASSWORD);
        String second = token(role, FIXTURE_PASSWORD);
        String next = " " + secret() + " ";
        write(put(SELF), first, change(FIXTURE_PASSWORD, next), 200);
        info(first, 401);
        info(second, 401);
        login(role, FIXTURE_PASSWORD, 401);
        login(role, next.strip(), 401);
        info(token(role, next), 200).andExpect(jsonPath("$.roles[0]").value(role));
    }

    @Test
    void invalidChangesDoNotInvalidateSessionsOrAlterThePassword() throws Exception {
        String current = secret();
        register("invalid_change", current);
        String session = token("invalid_change", current);
        for (var body : List.of(change(secret(), secret()), change(current, current),
                change(current, secret().substring(0, 7)), change(current, " ".repeat(10)),
                change(current, "字".repeat(25)), change("字".repeat(25), secret()), Map.of("newPassword", secret()),
                Map.of("oldPassword", current, "newPassword", secret(), "userId", 1))) {
            write(put(SELF), session, body, 400);
        }
        info(session, 200);
        String boundary = "字".repeat(12) + secret();
        write(put(SELF), session, change(current, boundary), 200);
        info(token("invalid_change", boundary), 200);
    }

    @Test
    void changeLimitIsSeparateFromLoginAndAppliesAcrossSessions() throws Exception {
        String password = secret();
        register("limited_change", password);
        String first = token("limited_change", password);
        for (int i = 0; i < 19; i++) {
            assertThat(changes.reserve("limited_change", "192.0.2.1")).isZero();
        }
        write(put(SELF), first, change(secret(), secret()), 400);
        String second = token("limited_change", password);
        mvc.perform(request(put(SELF), second, change(password, secret())))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value(429));
        info(first, 200);
        login("limited_change", password, 200);
    }

    @Test
    void anonymousAndNonAdminSessionsCannotManageOthers() throws Exception {
        String initial = secret();
        long id = register("protected_target", initial);
        var teacher = account("forbidden_teacher", secret());
        var reset = Map.of("newPassword", secret());
        write(put(SELF), null, change(initial, secret()), 401);
        write(post(TEACHERS), null, teacher, 401);
        write(put(RESET, id), null, reset, 401);
        for (String role : List.of("student", "teacher")) {
            String session = token(role, FIXTURE_PASSWORD);
            write(post(TEACHERS), session, teacher, 403);
            write(put(RESET, id), session, reset, 403);
        }
        login("protected_target", initial, 200);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM campus_account WHERE username = 'forbidden_teacher'")
                .query(Integer.class).single()).isZero();
    }

    @Test
    void createdTeacherCanLogInAndResetPreservesRoleAndInvalidatesOnlyTargetSessions() throws Exception {
        String admin = token("admin", FIXTURE_PASSWORD);
        String initial = secret();
        write(post(TEACHERS), admin, account("  New_Teacher  ", initial), 200);
        write(post(TEACHERS), admin, account("new_teacher", secret()), 409);
        write(post(TEACHERS), admin, account("ADMIN", secret()), 409);
        long id = userId("new_teacher");
        String first = token("new_teacher", initial);
        String second = token("new_teacher", initial);
        info(first, 200).andExpect(jsonPath("$.roles[0]").value("teacher"))
                .andExpect(jsonPath("$.user.nickName").value("测试用户"));
        String next = secret();
        write(put(RESET, id), admin, Map.of("newPassword", next), 200);
        info(first, 401);
        info(second, 401);
        info(admin, 200);
        login("new_teacher", initial, 401);
        String current = token("new_teacher", next);
        write(put(RESET, id), admin, Map.of("newPassword", next), 400);
        info(current, 200).andExpect(jsonPath("$.roles[0]").value("teacher"))
                .andExpect(jsonPath("$.user.userId").value(id));
    }

    @Test
    void rejectsMalformedRequestsRoleInjectionAndInvalidTeacherAccounts() throws Exception {
        String admin = token("admin", FIXTURE_PASSWORD);
        String password = secret();
        long id = register("strict_target", password);
        write(post(TEACHERS), admin, account("strict_target", secret()), 409);
        for (Object body : List.of("{", "[]", "{}", account("ab", secret()), account("invalid!", secret()),
                account("bad_teacher", "字".repeat(25)), account("bad_teacher", secret().substring(0, 7)),
                Map.of("username", "bad_teacher", "nickName", " ", "password", secret()),
                Map.of("username", "bad_teacher", "nickName", "测试", "password", secret(), "role", "admin"))) {
            write(post(TEACHERS), admin, body, 400);
        }
        String value = json.writeValueAsString(Map.of("newPassword", secret()));
        for (Object body : List.of("{", "{}", value + "{}", "{\"newPassword\":null," + value.substring(1),
                Map.of("newPassword", 123456789), Map.of("newPassword", "字".repeat(25)),
                Map.of("newPassword", secret(), "enabled", true))) {
            write(put(RESET, id), admin, body, 400);
        }
        info(token("strict_target", password), 200).andExpect(jsonPath("$.roles[0]").value("student"));
        write(post(TEACHERS), admin, account("bad_teacher", secret()), 200);
    }

    @Test
    void resetAlsoRevokesPendingLoginsForAStudentWithoutAnAccessRow() throws Exception {
        String admin = token("admin", FIXTURE_PASSWORD);
        String initial = secret();
        long id = register("legacy_student", initial);
        String session = token("legacy_student", initial);
        var pending = authenticator.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated("legacy_student", initial));

        String next = secret();
        write(put(RESET, id), admin, Map.of("newPassword", next), 200);
        info(session, 401);
        info("Bearer " + tokens.issue(pending), 401);
        login("legacy_student", initial, 401);
        info(token("legacy_student", next), 200).andExpect(jsonPath("$.roles[0]").value("student"));
    }

    @Test
    void resetProtectsFixturesAndTheActingAdminAndDoesNotEnableDisabledUsers() throws Exception {
        String admin = token("admin", FIXTURE_PASSWORD);
        String ownPassword = secret();
        long ownId = register("another_admin", ownPassword);
        write(patch(USER, ownId), admin, Map.of("role", "admin"), 200);
        String actor = token("another_admin", ownPassword);
        var reset = Map.of("newPassword", secret());
        write(put(RESET, ownId), actor, reset, 409);
        write(put(RESET, 2), actor, reset, 409);
        write(put(RESET, 999), actor, reset, 404);

        String initial = secret();
        long id = register("disabled_student", initial);
        write(patch(USER, id), actor, Map.of("enabled", false), 200);
        write(put(RESET, id), actor, reset, 200);
        login("disabled_student", reset.get("newPassword"), 401);
        write(patch(USER, id), actor, Map.of("enabled", true), 200);
        login("disabled_student", initial, 401);
        info(token("disabled_student", reset.get("newPassword")), 200)
                .andExpect(jsonPath("$.roles[0]").value("student"));
    }

    @Test
    void concurrentChangesCannotBothUseTheSameStalePassword() throws Exception {
        String initial = secret();
        register("racing_change", initial);
        String session = token("racing_change", initial);
        String first = secret();
        String second = secret();
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(() -> concurrentChange(start, session, initial, first));
            var two = pool.submit(() -> concurrentChange(start, session, initial, second));
            int a = one.get(10, TimeUnit.SECONDS);
            int b = two.get(10, TimeUnit.SECONDS);
            assertThat(List.of(a, b)).containsOnlyOnce(200);
            assertThat(a == 200 ? b : a).isIn(400, 401);
            login("racing_change", a == 200 ? first : second, 200);
            login("racing_change", a == 200 ? second : first, 401);
        } finally {
            pool.shutdownNow();
        }
    }

    private int concurrentChange(CyclicBarrier start, String session, String initial, String next) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        var response = mvc.perform(request(put(SELF), session, change(initial, next)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).path("code").asInt();
    }

    private static String secret() {
        return UUID.randomUUID().toString();
    }

    private static Map<String, String> account(String username, String password) {
        return Map.of("username", username, "nickName", " 测试用户 ", "password", password);
    }

    private static Map<String, String> change(String current, String next) {
        return Map.of("oldPassword", current, "newPassword", next);
    }

    private long register(String username, String password) throws Exception {
        write(post("/register"), null, account(username, password), 200);
        return userId(username);
    }

    private long userId(String username) {
        return jdbc.sql("SELECT user_id FROM campus_account WHERE username = ?")
                .param(username).query(Long.class).single();
    }

    private MockHttpServletRequestBuilder request(MockHttpServletRequestBuilder builder, String session,
                                                  Object body) throws Exception {
        if (session != null) {
            builder.header(HttpHeaders.AUTHORIZATION, session);
        }
        return builder.contentType(APPLICATION_JSON)
                .content(body instanceof String raw ? raw : json.writeValueAsString(body));
    }

    private void write(MockHttpServletRequestBuilder builder, String session, Object body, int code) throws Exception {
        mvc.perform(request(builder, session, body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist());
    }

    private ResultActions login(String username, String password, int code) throws Exception {
        return mvc.perform(request(post("/login"), null, Map.of("username", username, "password", password)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code));
    }

    private String token(String username, String password) throws Exception {
        var response = login(username, password, 200).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsByteArray()).path("token").asText();
    }

    private ResultActions info(String session, int code) throws Exception {
        return mvc.perform(get("/getInfo").header(HttpHeaders.AUTHORIZATION, session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code));
    }
}
