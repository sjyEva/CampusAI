package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.rag.RagTypes.FileData;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_office_preview;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "campusai.dev-password=CampusTest-Password"
})
@AutoConfigureMockMvc
@Import(RagOfficePreviewApiTest.ConverterConfiguration.class)
class RagOfficePreviewApiTest {
    private static final String BASE = "/campusai/courses/1/rag/materials";
    private static final byte[] UNPARSEABLE = "invalid Office document".getBytes(StandardCharsets.UTF_8);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired TestConverter converter;
    private String teacher;

    @BeforeEach
    void prepare() throws Exception {
        jdbc.sql("DELETE FROM rag_material").update();
        converter.calls = 0;
        converter.failure = null;
        converter.afterConversion = () -> {};
        teacher = login("teacher");
    }

    @Test
    void teacherAndAdminCanPreviewFailedUnpublishedOfficeWithoutChangingDownload() throws Exception {
        JsonNode material = upload("中文课件.DOCX", UNPARSEABLE);
        String id = material.path("id").asText();
        assertEquals("FAILED", material.path("parseStatus").asText());
        assertFalse(material.path("published").asBoolean());

        for (String actor : new String[]{teacher, login("admin")}) {
            var response = mvc.perform(preview(id).header(HttpHeaders.AUTHORIZATION, actor))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                    .andExpect(content().bytes(converter.pdf))
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("X-Material-Version", "1"))
                    .andReturn().getResponse();
            var disposition = ContentDisposition.parse(response.getHeader(HttpHeaders.CONTENT_DISPOSITION));
            assertEquals("inline", disposition.getType());
            assertEquals("中文课件.pdf", disposition.getFilename());
        }

        assertEquals(2, converter.calls);
        assertDownload(id, UNPARSEABLE);
        error(get(BASE + "/" + id + "/preview").param("version", "1"), teacher, 404);
    }

    @Test
    void authorizationAndVersionAreCheckedBeforeStartingConversion() throws Exception {
        String id = upload("lesson.pptx", OfficeSampleFiles.create("pptx")).path("id").asText();
        error(preview(id), null, 401);
        error(preview(id), login("student"), 404);
        error(preview(id), login("teacher2"), 404);
        error(get("/campusai/courses/2/rag/materials/" + id + "/file-preview").param("version", "1"),
                login("admin"), 404);
        error(get(BASE + "/" + id + "/file-preview").param("version", "2"), teacher, 409);
        error(get(BASE + "/" + id + "/file-preview").param("version", "0"), teacher, 400);
        error(get(BASE + "/" + id + "/file-preview"), teacher, 400);
        assertEquals(0, converter.calls);
    }

    @Test
    void enrolledStudentCanPreviewOnlyTheCurrentPublishedOfficeVersion() throws Exception {
        String id = upload("lesson.pptx", OfficeSampleFiles.create("pptx")).path("id").asText();
        String student = login("student");
        error(preview(id), student, 404);
        mvc.perform(patch(BASE + "/" + id + "/publication").header(HttpHeaders.AUTHORIZATION, teacher)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"published\":true,\"expectedVersion\":1}"))
                .andExpect(jsonPath("$.code").value(200));
        error(preview(id), login("student2"), 404);
        error(get(BASE + "/" + id + "/file-preview").param("version", "2"), student, 409);
        mvc.perform(preview(id).header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(content().bytes(converter.pdf));
        converter.afterConversion = () -> jdbc.sql("UPDATE rag_material SET published=false WHERE id=:id")
                .param("id", id).update();
        error(preview(id), student, 404);
        assertEquals(2, converter.calls);
    }

    @Test
    void replacementAndCourseRevocationDuringConversionInvalidateResponse() throws Exception {
        String id = upload("lesson.ppt", OfficeSampleFiles.create("ppt")).path("id").asText();
        converter.afterConversion = () -> jdbc.sql("UPDATE rag_material SET version=2 WHERE id=:id")
                .param("id", id).update();
        error(preview(id), teacher, 409);

        converter.afterConversion = () -> jdbc.sql("UPDATE campus_course SET teacher_username='teacher2' WHERE id=1")
                .update();
        try {
            error(get(BASE + "/" + id + "/file-preview").param("version", "2"), teacher, 404);
        } finally {
            jdbc.sql("UPDATE campus_course SET teacher_username='teacher' WHERE id=1").update();
        }
        assertEquals(2, converter.calls);
    }

    @Test
    void nonOfficeDownloadsAndParsedTextKeepTheirContracts() throws Exception {
        byte[] text = "资料文本预览回归验证。".getBytes(StandardCharsets.UTF_8);
        String id = upload("lesson.txt", text).path("id").asText();
        assertDownload(id, text);
        mvc.perform(patch(BASE + "/" + id + "/publication").header(HttpHeaders.AUTHORIZATION, teacher)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"published\":true,\"expectedVersion\":1}"))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get(BASE + "/" + id + "/preview").param("version", "1")
                        .header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.data.sources[0].text").value(new String(text, StandardCharsets.UTF_8)));
        mvc.perform(preview(id).header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(content().contentType(MediaType.APPLICATION_PDF));

        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", png);
        for (var sample : Map.of("picture.png", png.toByteArray(), "already.pdf", converter.pdf).entrySet()) {
            String materialId = upload(sample.getKey(), sample.getValue()).path("id").asText();
            assertDownload(materialId, sample.getValue());
            error(preview(materialId), teacher, 400);
        }
        assertEquals(1, converter.calls);
    }

    @Test
    void inlinePdfPagesConvertTextOnceAndRecheckAccessForEveryPage() throws Exception {
        String id = upload("lesson.txt", "资料分页转换验证。".getBytes(StandardCharsets.UTF_8)).path("id").asText();
        String student = login("student");
        var first = get(BASE + "/" + id + "/pdf-pages/1").param("version", "1").param("eventId", "pdf-view");
        error(first, student, 404);
        mvc.perform(patch(BASE + "/" + id + "/publication").header(HttpHeaders.AUTHORIZATION, teacher)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"published\":true,\"expectedVersion\":1}"))
                .andExpect(jsonPath("$.code").value(200));
        for (int page = 1; page <= 2; page++) {
            var result = mvc.perform(get(BASE + "/" + id + "/pdf-pages/" + page)
                            .param("version", "1").param("eventId", "pdf-view").header(HttpHeaders.AUTHORIZATION, student))
                    .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                    .andExpect(header().string("X-Pdf-Page-Count", "2"))
                    .andExpect(header().string("X-Material-Version", "1"))
                    .andReturn().getResponse();
            assertTrue(result.getContentAsByteArray().length > 100);
        }
        assertEquals(1, converter.calls);
        assertEquals(OfficeFormat.TXT, converter.lastFormat);
        error(get(BASE + "/" + id + "/pdf-pages/3").param("version", "1"), student, 400);
        error(get(BASE + "/" + id + "/pdf-pages/1").param("version", "2"), student, 409);
        jdbc.sql("UPDATE rag_material SET published=false WHERE id=:id").param("id", id).update();
        error(get(BASE + "/" + id + "/pdf-pages/2").param("version", "1"), student, 404);
        assertEquals(1, converter.calls);
    }

    @Test
    void conversionErrorsUseJsonWithoutPdfHeaders() throws Exception {
        String id = upload("lesson.docx", UNPARSEABLE).path("id").asText();
        for (int code : new int[]{422, 503, 504}) {
            converter.failure = new RagException(code, "预览失败示例");
            error(preview(id).accept(MediaType.APPLICATION_PDF), teacher, code);
        }
        error(get(BASE + "/" + id + "/file-preview").accept(MediaType.APPLICATION_PDF), teacher, 400);
        assertEquals(3, converter.calls);
    }

    private void assertDownload(String id, byte[] original) throws Exception {
        mvc.perform(get(BASE + "/" + id + "/file").param("version", "1")
                        .header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_OCTET_STREAM))
                .andExpect(content().bytes(original))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, org.hamcrest.Matchers.startsWith("attachment")));
    }

    private MockHttpServletRequestBuilder preview(String id) {
        return get(BASE + "/" + id + "/file-preview").param("version", "1");
    }

    private void error(MockHttpServletRequestBuilder request, String actor, int code) throws Exception {
        if (actor != null) request.header(HttpHeaders.AUTHORIZATION, actor);
        mvc.perform(request).andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value(code)).andExpect(jsonPath("$.msg").isNotEmpty())
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION));
    }

    private JsonNode upload(String filename, byte[] content) throws Exception {
        return json.readTree(mvc.perform(multipart(BASE).file(new MockMultipartFile("file", filename,
                        MediaType.APPLICATION_OCTET_STREAM_VALUE, content)).header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse().getContentAsByteArray()).path("data");
    }

    private String login(String username) throws Exception {
        return "Bearer " + json.readTree(mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("username", username, "password", "CampusTest-Password"))))
                .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse().getContentAsByteArray()).path("token").asText();
    }

    @TestConfiguration
    static class ConverterConfiguration {
        @Bean @Primary
        TestConverter testConverter() throws Exception { return new TestConverter(); }
    }

    static class TestConverter extends OfficePdfConverter {
        private final byte[] pdf;
        private int calls;
        private OfficeFormat lastFormat;
        private RagException failure;
        private Runnable afterConversion;

        TestConverter() throws Exception {
            super("unused", 30, 1);
            try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                document.addPage(new PDPage());
                document.addPage(new PDPage());
                document.save(output);
                pdf = output.toByteArray();
            }
        }

        @Override
        byte[] convert(FileData file, OfficeFormat format) {
            calls++;
            lastFormat = format;
            if (failure != null) throw failure;
            afterConversion.run();
            return pdf;
        }
    }
}
