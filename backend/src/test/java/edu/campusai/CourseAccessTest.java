package edu.campusai;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.auth.AuthController;
import edu.campusai.auth.Accounts;
import edu.campusai.auth.AuthRateLimiter;
import edu.campusai.auth.SessionTokens;
import edu.campusai.web.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_course_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "campusai.dev-password=CampusTest-Password"
})
@AutoConfigureMockMvc
class CourseAccessTest {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void studentsCanOnlyReadTheirOwnCoursesAndCannotReadAdminMenu() throws Exception {
        mvc.perform(get("/campusai/courses"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        String student = login("student");
        mvc.perform(get("/getInfo").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.roles[0]").value("student"));
        mvc.perform(get("/campusai/courses").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].courseCode").value("CS101"));
        mvc.perform(get("/getRouters").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/campusai/courses/1").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.courseCode").value("CS101"));
        mvc.perform(get("/campusai/courses/2").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.data").doesNotExist());

        String otherStudent = login("student2");
        mvc.perform(get("/campusai/courses").header(HttpHeaders.AUTHORIZATION, otherStudent))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].courseCode").value("SE101"));
        mvc.perform(get("/campusai/courses/1").header(HttpHeaders.AUTHORIZATION, otherStudent))
                .andExpect(jsonPath("$.code").value(404));
    }

    @Test
    @Transactional
    void teacherAndAdminCanLoadCoursesAndAdminMenu() throws Exception {
        jdbc.sql("""
                INSERT INTO campus_course (id, course_code, name, description, teacher_username)
                VALUES (3, 'WEB101', 'Web 应用开发', '用于验证教师课程隔离', 'otherTeacher')
                """).update();

        for (String username : new String[] {"teacher", "admin"}) {
            String auth = login(username);
            mvc.perform(get("/getInfo").header(HttpHeaders.AUTHORIZATION, auth))
                    .andExpect(jsonPath("$.roles[0]").value(username));
            mvc.perform(get("/campusai/courses").header(HttpHeaders.AUTHORIZATION, auth))
                    .andExpect(jsonPath("$.data.length()").value(username.equals("admin") ? 3 : 2));
            mvc.perform(get("/getRouters").header(HttpHeaders.AUTHORIZATION, auth))
                    .andExpect(jsonPath("$.data[0].children[0].component").value("campusai/courses/index"));
            mvc.perform(get("/campusai/courses/3").header(HttpHeaders.AUTHORIZATION, auth))
                    .andExpect(jsonPath("$.code").value(username.equals("admin") ? 200 : 404));
        }
    }

    @Test
    @Transactional
    void chaptersFollowCourseScopeAndReturnAnEmptyListForAnAccessibleEmptyCourse() throws Exception {
        jdbc.sql("""
                INSERT INTO campus_course (id, course_code, name, description, teacher_username)
                VALUES (3, 'WEB101', 'Web 应用开发', '用于验证空章节与教师课程隔离', 'otherTeacher')
                """).update();
        jdbc.sql("""
                INSERT INTO campus_course_chapter (id, course_id, title, sort_order)
                VALUES (103, 1, '程序设计基础', 2)
                """).update();

        mvc.perform(get("/campusai/courses/1/chapters"))
                .andExpect(jsonPath("$.code").value(401));

        String student = login("student");
        mvc.perform(get("/campusai/courses/1/chapters").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].id").value(102))
                .andExpect(jsonPath("$.data[0].title").value("课程导论"))
                .andExpect(jsonPath("$.data[0].sortOrder").value(1))
                .andExpect(jsonPath("$.data[1].id").value(101))
                .andExpect(jsonPath("$.data[2].id").value(103));
        for (long unavailableCourseId : new long[] {2, 999}) {
            mvc.perform(get("/campusai/courses/{id}/chapters", unavailableCourseId)
                            .header(HttpHeaders.AUTHORIZATION, student))
                    .andExpect(jsonPath("$.code").value(404))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
        mvc.perform(get("/campusai/courses/invalid/chapters").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.code").value(400));

        String otherStudent = login("student2");
        mvc.perform(get("/campusai/courses/2/chapters").header(HttpHeaders.AUTHORIZATION, otherStudent))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(201));
        mvc.perform(get("/campusai/courses/1/chapters").header(HttpHeaders.AUTHORIZATION, otherStudent))
                .andExpect(jsonPath("$.code").value(404));

        String teacher = login("teacher");
        mvc.perform(get("/campusai/courses/2/chapters").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].id").value(201));
        mvc.perform(get("/campusai/courses/3/chapters").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.code").value(404));

        String admin = login("admin");
        mvc.perform(get("/campusai/courses/3/chapters").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void malformedRequestsAndUnavailableCoursesUseTheCommonEnvelope() throws Exception {
        mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON).content("{broken"))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").isString());
        mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"student\",\"password\":\"\"}"))
                .andExpect(jsonPath("$.code").value(400));
        String auth = login("student");
        mvc.perform(get("/campusai/courses/999").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(jsonPath("$.code").value(404));
        mvc.perform(get("/campusai/courses/invalid").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void invalidPasswordDoesNotIssueTokenAndLogoutRevokesToken() throws Exception {
        mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "student", "password": "wrong"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("账号或密码错误"))
                .andExpect(jsonPath("$.token").doesNotExist());

        String auth = login("student");
        mvc.perform(post("/logout").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/campusai/courses").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void unknownEndpointMethodAndMediaTypeUseJsonAndKeepHttpSemantics() throws Exception {
        String auth = login("teacher");
        mvc.perform(get("/campusai/missing-endpoint").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.msg").value("接口或资源不存在"));
        mvc.perform(post("/getInfo").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("GET")))
                .andExpect(jsonPath("$.code").value(405))
                .andExpect(jsonPath("$.msg").value("该接口不支持此请求方法"));
        mvc.perform(post("/login").contentType(MediaType.TEXT_PLAIN).content("student"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string(HttpHeaders.ACCEPT, containsString("application/json")))
                .andExpect(jsonPath("$.code").value(415))
                .andExpect(jsonPath("$.msg").value("该接口不支持此请求内容类型"));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void internalFailuresAreLoggedAndReturnOnlyThePublicMessage(
            @Autowired SessionTokens tokens, @Autowired Accounts accounts,
            @Autowired @Qualifier("registrationRateLimiter") AuthRateLimiter registrationRateLimiter,
            @Autowired @Qualifier("loginRateLimiter") AuthRateLimiter loginRateLimiter,
            CapturedOutput output) throws Exception {
        for (RuntimeException failure : new RuntimeException[] {
                new InternalAuthenticationServiceException("auth-provider-test-diagnostic"),
                new DataAccessResourceFailureException("database-test-diagnostic")}) {
            var controller = new AuthController(request -> { throw failure; }, tokens, accounts,
                    registrationRateLimiter, loginRateLimiter);
            MockMvc isolated = MockMvcBuilders.standaloneSetup(controller)
                    .setControllerAdvice(new ApiExceptionHandler()).build();
            var result = isolated.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"student\",\"password\":\"test\"}"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andReturn();
            assertThat(json.readTree(result.getResponse().getContentAsByteArray()))
                    .isEqualTo(json.readTree("{\"code\":500,\"msg\":\"服务暂时不可用，请稍后重试\"}"));
            assertThat(output.getAll()).contains(failure.getMessage());
        }
    }

    private String login(String username) throws Exception {
        MvcResult result = mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","password":"CampusTest-Password"}
                                """.formatted(username)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsByteArray()).path("token").asText();
    }
}
