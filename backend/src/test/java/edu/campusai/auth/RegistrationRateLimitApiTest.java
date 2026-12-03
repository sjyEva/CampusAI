package edu.campusai.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_register_limits;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "campusai.dev-password=CampusTest-Password",
        "campusai.registration.attempts-per-username=2",
        "campusai.registration.attempts-per-ip=3"
})
@AutoConfigureMockMvc
class RegistrationRateLimitApiTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcClient jdbc;

    @Test
    void normalizedUsernameHasItsOwnQuotaAcrossAddresses() throws Exception {
        register("192.0.2.1", " Shared_User ", "").andExpect(jsonPath("$.code").value(400));
        register("192.0.2.2", "SHARED_USER", "").andExpect(jsonPath("$.code").value(400));

        expectThrottled(register("192.0.2.3", "shared_user", "新同学"));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM campus_account WHERE username = 'shared_user'")
                .query(Integer.class).single()).isZero();
        register("192.0.2.3", "another_student", "新同学").andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void differentUsernamesShareTheAddressQuota() throws Exception {
        register("192.0.2.4", "bad name", "新同学").andExpect(jsonPath("$.code").value(400));
        register("192.0.2.4", "campus_one", "").andExpect(jsonPath("$.code").value(400));
        register("192.0.2.4", "campus_two", "新同学").andExpect(jsonPath("$.code").value(200));

        expectThrottled(register("192.0.2.4", "campus_three", "新同学"));
        register("192.0.2.5", "campus_three", "新同学").andExpect(jsonPath("$.code").value(200));
    }

    private ResultActions register(String address, String username, String nickname) throws Exception {
        return mvc.perform(post("/register").with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                }).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of(
                        "username", username, "password", "StudentTest-2026", "nickName", nickname))));
    }

    private static void expectThrottled(ResultActions response) throws Exception {
        response.andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.retryAfterSeconds").isNumber())
                .andExpect(jsonPath("$.code").value(429));
    }
}
