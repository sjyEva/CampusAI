package edu.campusai;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:material_statistics;MODE=MySQL",
        "campusai.dev-password=MaterialStats-test-password"
})
class MaterialStatisticsTest {
    private static final String COURSE = "/campusai/courses/1";
    private static final String SUMMARY = COURSE + "/materials/statistics";
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;

    private String login(String user) {
        return http.postForObject("/login", Map.of("username",user,"password","MaterialStats-test-password"),
                JsonNode.class).required("token").asText();
    }

    private JsonNode call(String token, HttpMethod method, String path, Object body, int expected) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        var response = http.exchange(path, method, new HttpEntity<>(body,headers), JsonNode.class);
        assertTrue(response.getStatusCode().is2xxSuccessful());
        var json = response.getBody();
        assertNotNull(json);
        assertEquals(expected, json.required("code").asInt(), json::toString);
        return json.path("data");
    }

    private JsonNode upload(String teacher, String name) {
        var form = new LinkedMultiValueMap<String,Object>();
        form.add("file",new ByteArrayResource("学生通过课程讲义复习知识，教师可以查看资料的使用情况。".getBytes(StandardCharsets.UTF_8)) {
            @Override public String getFilename() { return name; }
        });
        return call(teacher,HttpMethod.POST,COURSE+"/rag/materials",form,200);
    }

    private void counts(String token, String id, int favorites, int visits) {
        var items = call(token,HttpMethod.GET,SUMMARY,null,200);
        for (var item : items) {
            if (item.required("materialId").asText().equals(id)) {
                assertEquals(favorites,item.required("favoriteCount").asLong());
                assertEquals(visits,item.required("visitCount").asLong());
                return;
            }
        }
        fail("未返回目标资料");
    }

    @Test
    void countsStudentReadsAndCurrentFavorites() {
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        String a=login("student"), b=login("student2"), teacher=login("teacher"), admin=login("admin");
        var material=upload(teacher,"课堂讲义.txt");
        String id=material.required("id").asText();
        String another=upload(teacher,"拓展阅读.txt").required("id").asText();
        String detail=COURSE+"/rag/materials/"+id;
        String preview=detail+"/preview?version=1";
        String favorite=COURSE+"/materials/"+id+"/favorite";
        counts(teacher,id,0,0);
        call(a,HttpMethod.GET,SUMMARY,null,403);
        db.update("UPDATE campus_course SET teacher_username='teacher2' WHERE id=2");
        call(teacher,HttpMethod.GET,"/campusai/courses/2/materials/statistics",null,404);
        assertTrue(call(admin,HttpMethod.GET,"/campusai/courses/2/materials/statistics",null,200).isEmpty());
        call(a,HttpMethod.GET,preview,null,404);
        call(teacher,HttpMethod.PATCH,detail+"/publication",Map.of("published",true,"expectedVersion",1),200);
        call(b,HttpMethod.GET,preview,null,404);
        db.update("INSERT INTO campus_course_enrollment VALUES(1,'student2')");
        call(a,HttpMethod.PUT,favorite,null,200);
        call(a,HttpMethod.PUT,favorite,null,200);
        call(b,HttpMethod.PUT,favorite,null,200);
        counts(admin,id,2,0);
        call(a,HttpMethod.GET,preview+"&eventId=read-1&offset=1",null,200);
        call(a,HttpMethod.GET,preview+"&eventId=read-1",null,200);
        call(a,HttpMethod.GET,preview+"&offset=1",null,200);
        call(teacher,HttpMethod.GET,preview,null,200);
        call(a,HttpMethod.GET,detail+"/preview?version=2",null,409);
        counts(teacher,id,2,1);
        call(a,HttpMethod.GET,preview,null,200);
        var headers=new HttpHeaders();
        headers.setBearerAuth(b);
        var download=http.exchange(detail+"/file?version=1",HttpMethod.GET,new HttpEntity<>(headers),byte[].class);
        assertEquals(MediaType.APPLICATION_OCTET_STREAM,download.getHeaders().getContentType());
        assertTrue(new String(download.getBody(),StandardCharsets.UTF_8).contains("课程讲义"));
        counts(teacher,id,2,3);
        call(b,HttpMethod.DELETE,favorite,null,200);
        counts(teacher,id,1,3);
        counts(teacher,another,0,0);
        call(teacher,HttpMethod.DELETE,detail+"?version=1",null,200);
        var remaining=call(admin,HttpMethod.GET,SUMMARY,null,200);
        assertEquals(1,remaining.size());
        assertEquals(another,remaining.get(0).required("materialId").asText());
        assertTrue(call(a,HttpMethod.GET,"/campusai/favorites",null,200).isEmpty());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM campus_material_visit WHERE material_id=?",Integer.class,id));
    }
}
