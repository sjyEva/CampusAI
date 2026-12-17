package edu.campusai.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_login_limits;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "campusai.dev-password=CampusTest-Password",
        "campusai.login.attempts-per-username=2",
        "campusai.login.attempts-per-ip=3"
})
@AutoConfigureMockMvc
class LoginRateLimitApiTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;

    @Test
    void normalizedAccountIsThrottledAcrossAddressesBeforeAuthentication() throws Exception {
        login("192.0.2.1", " Student ", "wrong-password").andExpect(jsonPath("$.code").value(401));
        login("192.0.2.2", "STUDENT", "wrong-password").andExpect(jsonPath("$.code").value(401));

        expectThrottled(login("192.0.2.3", "student", "CampusTest-Password"));
        login("192.0.2.3", "student2", "CampusTest-Password")
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void addressQuotaSpansUsernamesAndIsIndependentOfRegistration() throws Exception {
        login("192.0.2.4", "", "").andExpect(jsonPath("$.code").value(400));
        login("192.0.2.4", "unknown_one", "wrong-password").andExpect(jsonPath("$.code").value(401));
        login("192.0.2.4", "unknown_two", "wrong-password").andExpect(jsonPath("$.code").value(401));

        expectThrottled(login("192.0.2.4", "teacher", "CampusTest-Password"));
        login("192.0.2.5", "teacher", "CampusTest-Password").andExpect(jsonPath("$.token").isNotEmpty());

        mvc.perform(post("/register").with(request -> {
                    request.setRemoteAddr("192.0.2.4");
                    return request;
                }).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of(
                        "username", "new_student", "password", "TestPassword-2026", "nickName", "新同学"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
    }

    private ResultActions login(String address, String username, String password) throws Exception {
        return mvc.perform(post("/login").with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                }).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", username, "password", password))));
    }

    private void expectThrottled(ResultActions response) throws Exception {
        var result = response.andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn().getResponse();
        long seconds = Long.parseLong(result.getHeader(HttpHeaders.RETRY_AFTER));
        assertThat(seconds).isBetween(1L, 300L);
        assertThat(json.readTree(result.getContentAsByteArray()).path("retryAfterSeconds").asLong()).isEqualTo(seconds);
    }
}
