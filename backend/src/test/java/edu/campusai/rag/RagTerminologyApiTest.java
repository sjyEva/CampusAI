package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_rag_terminology;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "campusai.dev-password=CampusTest-Password",
        "campusai.rag.model.base-url=", "campusai.rag.model.name=", "campusai.rag.model.api-key="
})
@AutoConfigureMockMvc
class RagTerminologyApiTest {
    private static final String BASE = "/campusai/courses/1/rag";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private String teacher;
    private String student;

    @Test
    void abbreviationSearchKeepsOriginalChineseSourcesAndRejectsLookalikesAfterWithdrawal() throws Exception {
        teacher = login("teacher");
        student = login("student");
        String graphics = "图形处理器使用显存保存纹理数据。";
        String processor = "中央处理器使用寄存器暂存运算结果。";
        String graphicsId = publish("graphics.txt", graphics);
        String processorId = publish("processor.txt", processor);
        publish("device.txt", "GPU2 显存容量见设备清单。");
        publish("utility.txt", "CPU-Z 寄存器信息显示在工具窗口。");

        String gpuSource = checkSource("GPU 显存", graphicsId, graphics);
        String cpuSource = checkSource("CPU 寄存器", processorId, processor);
        // Leave both distractors published throughout the withdrawal checks.
        withdrawAndCheck("GPU 显存", graphicsId, gpuSource);
        withdrawAndCheck("CPU 寄存器", processorId, cpuSource);
    }

    private String checkSource(String query, String materialId, String original) throws Exception {
        JsonNode result = search(query);
        assertEquals("ok", result.path("status").asText(), query);
        assertEquals(1, result.path("hits").size(), query);
        JsonNode source = result.at("/hits/0/source");
        assertEquals(materialId, source.path("materialId").asText());
        assertEquals(original, source.path("text").asText());
        assertEquals(1, source.path("version").asInt());
        assertEquals(1, source.path("paragraphStart").asInt());
        String path = BASE + "/sources/" + source.path("chunkId").asText();
        assertEquals(source, data(get(path), student));
        return path;
    }

    private void withdrawAndCheck(String query, String id, String sourcePath) throws Exception {
        setPublished(id, false);
        JsonNode result = search(query);
        assertEquals("no_evidence", result.path("status").asText(), query);
        assertTrue(result.required("hits").isEmpty());
        mvc.perform(get(sourcePath).header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(404));
    }

    private JsonNode search(String query) throws Exception {
        return data(get(BASE + "/search").param("q", query).param("topK", "3"), student);
    }

    private String publish(String name, String text) throws Exception {
        var file = new MockMultipartFile("file", name, "text/plain", text.getBytes(StandardCharsets.UTF_8));
        JsonNode material = data(multipart(BASE + "/materials").file(file), teacher);
        assertEquals("READY", material.path("parseStatus").asText());
        String id = material.required("id").asText();
        setPublished(id, true);
        return id;
    }

    private void setPublished(String id, boolean published) throws Exception {
        JsonNode material = data(patch(BASE + "/materials/" + id + "/publication")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("published", published))), teacher);
        assertEquals(published, material.required("published").asBoolean());
    }

    private JsonNode data(MockHttpServletRequestBuilder request, String auth) throws Exception {
        return json.readTree(mvc.perform(request.header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsByteArray()).required("data");
    }

    private String login(String username) throws Exception {
        var credentials = Map.of("username", username, "password", "CampusTest-Password");
        return "Bearer " + json.readTree(mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(credentials))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray()).required("token").asText();
    }
}
