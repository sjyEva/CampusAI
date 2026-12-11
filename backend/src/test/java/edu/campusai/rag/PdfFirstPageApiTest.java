package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_first_page;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "campusai.dev-password=CampusTest-Password"
})
@AutoConfigureMockMvc
class PdfFirstPageApiTest {
    private static final String BASE = "/campusai/courses/1/rag/materials";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;
    private String teacher;

    @BeforeEach
    void loginTeacher() throws Exception {
        teacher = login("teacher");
    }

    @Test
    void firstPageUsesOriginalOrientationAndHonorsVisibilityAndVersion() throws Exception {
        String id = upload("slides.PDF", pdf("First version", 90));
        String page = BASE + "/" + id + "/first-page";
        var response = mvc.perform(get(page).param("version", "1").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_JPEG))
                .andExpect(header().string("X-Material-Version", "1"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse();
        var image = ImageIO.read(new ByteArrayInputStream(response.getContentAsByteArray()));
        assertNotNull(image);
        assertEquals(640, image.getWidth());
        assertEquals(1280, image.getHeight());
        String student = login("student");
        mvc.perform(get(page).param("version", "1")).andExpect(jsonPath("$.code").value(401));
        mvc.perform(get(page).param("version", "1").header(HttpHeaders.AUTHORIZATION, login("teacher2")))
                .andExpect(jsonPath("$.code").value(404));
        mvc.perform(get(page).param("version", "2").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.code").value(404));
        mvc.perform(get(page).param("version", "2").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.code").value(409));
        mvc.perform(get(page).header(HttpHeaders.AUTHORIZATION, teacher)).andExpect(jsonPath("$.code").value(400));
        publish(id);
        mvc.perform(head(page).param("version", "1").param("eventId", "head")
                        .header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, response.getContentAsByteArray().length))
                .andExpect(content().bytes(new byte[0]));
        mvc.perform(get(page).param("version", "1").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(content().bytes(response.getContentAsByteArray()));
        assertEquals(0, visits(id));
        for (int i = 0; i < 2; i++) {
            mvc.perform(get(page).param("version", "1").param("eventId", "one-open")
                            .header(HttpHeaders.AUTHORIZATION, student)).andExpect(content().contentType(MediaType.IMAGE_JPEG));
        }
        assertEquals(1, visits(id));
        replace(id, "lesson.txt", "Current text".getBytes(StandardCharsets.UTF_8));
        mvc.perform(get(page).param("version", "1").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.code").value(409));
        mvc.perform(get(page).param("version", "2").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.code").value(404));
        mvc.perform(get(page).param("version", "2").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(status().isNoContent());
        assertEquals(0, count(id));
    }

    @Test
    void missingHistoricalImageCanBeRegeneratedWithoutRepublishingOrChangingVersion() throws Exception {
        String id = upload("history.pdf", pdf("Original text", 0));
        publish(id);
        jdbc.sql("DELETE FROM rag_material_first_page WHERE material_id=?").param(id).update();
        String page = BASE + "/" + id + "/first-page";
        mvc.perform(get(page).param("version", "1").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(status().isNoContent()).andExpect(header().string("X-Material-Version", "1"));
        mvc.perform(get(page).param("version", "1").param("eventId", "fallback")
                        .header(HttpHeaders.AUTHORIZATION, login("student"))).andExpect(status().isNoContent());
        assertEquals(0, visits(id));
        assertEquals(0, count(id));
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(BASE + "/" + id + "/reprocess").param("version", "1")
                            .header(HttpHeaders.AUTHORIZATION, teacher))
                    .andExpect(jsonPath("$.data.version").value(1)).andExpect(jsonPath("$.data.published").value(true));
        }
        assertEquals(1, count(id));
        mvc.perform(get(page).param("version", "1").header(HttpHeaders.AUTHORIZATION, login("student")))
                .andExpect(content().contentType(MediaType.IMAGE_JPEG));
        replace(id, "history.pdf", pdf("Second version", 90));
        mvc.perform(get(page).param("version", "2").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(content().contentType(MediaType.IMAGE_JPEG)).andExpect(header().string("X-Material-Version", "2"));
        assertEquals(1, count(id));
        mvc.perform(delete(BASE + "/" + id).param("version", "2").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(0, count(id));
    }

    @Test
    void thumbnailHeadUsesStatusEvenWithoutAReadableBody() throws Exception {
        String id = upload("head.pdf", pdf("Status tests", 0));
        String path = BASE + "/" + id + "/first-page";
        mvc.perform(head(path).param("version", "1")).andExpect(status().isUnauthorized());
        mvc.perform(head(path).param("version", "1").header(HttpHeaders.AUTHORIZATION, login("student")))
                .andExpect(status().isNotFound()).andExpect(content().bytes(new byte[0]));
        mvc.perform(head(path).param("version", "2").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(status().isConflict());
        mvc.perform(head(path).header(HttpHeaders.AUTHORIZATION, teacher)).andExpect(status().isBadRequest());
    }

    @Test
    void backfillReplacesAnImageLeftByAnOlderWriter() throws Exception {
        String id = upload("legacy.pdf", pdf("New version", 0));
        publish(id);
        jdbc.sql("UPDATE rag_material SET version=2 WHERE id=?").param(id).update();
        mvc.perform(get(BASE + "/" + id + "/first-page").param("version", "2")
                        .header(HttpHeaders.AUTHORIZATION, teacher)).andExpect(status().isNoContent());
        mvc.perform(post(BASE + "/" + id + "/reprocess").param("version", "2").header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.data.version").value(2)).andExpect(jsonPath("$.data.published").value(true));
        assertEquals(2, jdbc.sql("SELECT version FROM rag_material_first_page WHERE material_id=?")
                .param(id).query(Integer.class).single());
    }

    @Test
    void corruptPdfRemainsDownloadableForItsTeacherWithoutAnImage() throws Exception {
        byte[] damaged = "broken pdf".getBytes(StandardCharsets.UTF_8);
        String id = upload("bad.pdf", damaged);
        mvc.perform(get(BASE + "/" + id + "/first-page").param("version", "1")
                        .header(HttpHeaders.AUTHORIZATION, teacher)).andExpect(status().isNoContent());
        mvc.perform(get(BASE + "/" + id + "/file").param("version", "1")
                        .header(HttpHeaders.AUTHORIZATION, teacher)).andExpect(content().bytes(damaged));
    }

    private int count(String id) {
        return jdbc.sql("SELECT COUNT(*) FROM rag_material_first_page WHERE material_id=?")
                .param(id).query(Integer.class).single();
    }

    private int visits(String id) {
        return jdbc.sql("SELECT COUNT(*) FROM campus_material_visit WHERE material_id=?")
                .param(id).query(Integer.class).single();
    }

    private String upload(String name, byte[] bytes) throws Exception {
        var result = mvc.perform(multipart(BASE).file(new MockMultipartFile("file", name, null, bytes))
                        .header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse();
        return json.readTree(result.getContentAsByteArray()).path("data").path("id").asText();
    }

    private void replace(String id, String name, byte[] bytes) throws Exception {
        mvc.perform(multipart(HttpMethod.PUT, BASE + "/" + id)
                        .file(new MockMultipartFile("file", name, null, bytes)).param("version", "1")
                        .header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.data.version").value(2));
    }

    private void publish(String id) throws Exception {
        mvc.perform(patch(BASE + "/" + id + "/publication").header(HttpHeaders.AUTHORIZATION, teacher)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"published\":true,\"expectedVersion\":1}"))
                .andExpect(jsonPath("$.code").value(200));
    }

    private String login(String user) throws Exception {
        JsonNode login = json.readTree(mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("username", user, "password", "CampusTest-Password"))))
                .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse().getContentAsByteArray());
        return "Bearer " + login.path("token").asText();
    }

    private static byte[] pdf(String text, int rotation) throws Exception {
        try (PDDocument doc = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            var page = new PDPage(new PDRectangle(512, 256));
            page.setRotation(rotation);
            doc.addPage(page);
            try (var stream = new PDPageContentStream(doc, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 24);
                stream.newLineAtOffset(24, 48);
                stream.showText(text);
                stream.endText();
            }
            doc.save(bytes);
            return bytes.toByteArray();
        }
    }
}
