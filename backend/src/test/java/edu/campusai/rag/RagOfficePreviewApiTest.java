package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.course.MaterialStatistics;
import edu.campusai.rag.RagTypes.FileData;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessResourceFailureException;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campusai_office_preview;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "campusai.dev-password=CampusTest-Password",
        "campusai.office-preview.parallelism=2"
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
    @Autowired TestStatistics statistics;
    private String teacher;

    @BeforeEach
    void prepare() throws Exception {
        jdbc.sql("DELETE FROM rag_material").update();
        converter.calls.set(0);
        converter.failure = null;
        converter.afterConversion = () -> {};
        statistics.failure = null;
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

        assertEquals(2, converter.calls.get());
        assertDownload(id, UNPARSEABLE);
        error(get(BASE + "/" + id + "/preview").param("version", "1"), teacher, 404);
    }

    @Test
    void authorizationAndVersionAreCheckedBeforeStartingConversion() throws Exception {
        String id = upload("lesson.pptx", OfficeSampleFiles.create("pptx")).path("id").asText();
        error(preview(id), null, 401);
        error(preview(id), login("student"), 403);
        error(preview(id), login("teacher2"), 404);
        error(get("/campusai/courses/2/rag/materials/" + id + "/file-preview").param("version", "1"),
                login("admin"), 404);
        error(get(BASE + "/" + id + "/file-preview").param("version", "2"), teacher, 409);
        error(get(BASE + "/" + id + "/file-preview").param("version", "0"), teacher, 400);
        error(get(BASE + "/" + id + "/file-preview"), teacher, 400);
        assertEquals(0, converter.calls.get());
    }

    @Test
    void wholeFileOfficePreviewRemainsRestrictedToManagersAfterPublication() throws Exception {
        String id = upload("lesson.pptx", OfficeSampleFiles.create("pptx")).path("id").asText();
        String student = login("student");
        publish(id);
        error(preview(id), student, 403);
        error(preview(id), login("student2"), 403);
        assertEquals(0, converter.calls.get());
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
        assertEquals(2, converter.calls.get());
    }

    @Test
    void nonOfficeDownloadsAndParsedTextKeepTheirContracts() throws Exception {
        byte[] text = "资料文本预览回归验证。".getBytes(StandardCharsets.UTF_8);
        String id = upload("lesson.txt", text).path("id").asText();
        assertDownload(id, text);
        publish(id);
        mvc.perform(get(BASE + "/" + id + "/preview").param("version", "1")
                        .header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(jsonPath("$.data.sources[0].text").value(new String(text, StandardCharsets.UTF_8)));
        error(preview(id), teacher, 400);
        error(page(id, 1), login("student"), 400);

        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", png);
        for (var sample : Map.of("picture.png", png.toByteArray(), "already.pdf", converter.pdf).entrySet()) {
            String materialId = upload(sample.getKey(), sample.getValue()).path("id").asText();
            assertDownload(materialId, sample.getValue());
            error(preview(materialId), teacher, 400);
        }
        assertEquals(0, converter.calls.get());
    }

    @Test
    void inlinePdfPagesConvertOfficeOnceAndRecheckAccessForEveryPage() throws Exception {
        String id = upload("lesson.pptx", OfficeSampleFiles.create("pptx")).path("id").asText();
        String student = login("student");
        error(page(id, 1), student, 404);
        publish(id);
        for (int page = 1; page <= 2; page++) {
            var result = mvc.perform(page(id, page).header(HttpHeaders.AUTHORIZATION, student))
                    .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                    .andExpect(header().string("X-Pdf-Page-Count", "2"))
                    .andExpect(header().string("X-Material-Version", "1"))
                    .andReturn().getResponse();
            assertTrue(result.getContentAsByteArray().length > 100);
        }
        assertEquals(1, converter.calls.get());
        assertEquals(OfficeFormat.PPTX, converter.lastFormat);
        error(page(id, 1), login("student2"), 404);
        error(page(id, 3), student, 400);
        error(get(BASE + "/" + id + "/pdf-pages/1").param("version", "2"), student, 409);
        jdbc.sql("UPDATE rag_material SET published=false WHERE id=:id").param("id", id).update();
        error(page(id, 2), student, 404);
        assertEquals(1, converter.calls.get());
    }

    @Test
    void revokedPublicationWhileOfficeConvertsInvalidatesPageResponse() throws Exception {
        String id = upload("lesson.pptx", OfficeSampleFiles.create("pptx")).path("id").asText();
        publish(id);
        converter.afterConversion = () -> jdbc.sql("UPDATE rag_material SET published=false WHERE id=:id")
                .param("id", id).update();

        error(page(id, 1), login("student"), 404);
        assertEquals(1, converter.calls.get());
        assertEquals(0, visitCount(id));
    }

    @Test
    void pageVisitsRequireExplicitStudentEventAndReusingItCountsOnlyOnce() throws Exception {
        String id = upload("native.pdf", converter.pdf).path("id").asText();
        publish(id);
        String student = login("student");
        mvc.perform(page(id, 1).header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(content().contentType(MediaType.IMAGE_JPEG));
        mvc.perform(page(id, 1).header(HttpHeaders.AUTHORIZATION, teacher).param("eventId", "teacher-open"))
                .andExpect(content().contentType(MediaType.IMAGE_JPEG));
        assertEquals(0, visitCount(id));

        mvc.perform(page(id, 2).header(HttpHeaders.AUTHORIZATION, student).param("eventId", "student-open"))
                .andExpect(content().contentType(MediaType.IMAGE_JPEG));
        assertEquals(1, visitCount(id));
        mvc.perform(page(id, 2).header(HttpHeaders.AUTHORIZATION, student).param("eventId", "student-open"))
                .andExpect(content().contentType(MediaType.IMAGE_JPEG));
        mvc.perform(page(id, 1).header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(content().contentType(MediaType.IMAGE_JPEG));
        assertEquals(1, visitCount(id));
        assertEquals(0, converter.calls.get());
    }

    @Test
    void statsConnectionFailureDoesNotHideAnAuthorizedPageButAccessErrorsStillDo() throws Exception {
        String id = upload("native.pdf", converter.pdf).path("id").asText();
        publish(id);
        String student = login("student");

        statistics.failure = new DataAccessResourceFailureException("test statistics connection failure");
        mvc.perform(page(id, 1).header(HttpHeaders.AUTHORIZATION, student).param("eventId", "stat-db-down"))
                .andExpect(content().contentType(MediaType.IMAGE_JPEG));
        statistics.failure = new RagException(404, "资料不可访问或版本已变化");
        error(page(id, 1).param("eventId", "stat-state-changed"), student, 404);
        assertEquals(0, visitCount(id));
    }

    @Test
    void inProgressOfficeLoadsRejectDuplicatesAndAllowNativePagesThenRecover() throws Exception {
        String firstOffice = upload("lesson.pptx", OfficeSampleFiles.create("pptx")).path("id").asText();
        String secondOffice = upload("lesson.ppt", OfficeSampleFiles.create("ppt")).path("id").asText();
        String nativePdf = upload("native.pdf", converter.pdf).path("id").asText();
        publish(firstOffice);
        publish(secondOffice);
        publish(nativePdf);
        String student = login("student");
        var firstConversion = new CountDownLatch(1);
        var bothConversions = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        converter.afterConversion = () -> {
            firstConversion.countDown();
            bothConversions.countDown();
            try {
                assertTrue(release.await(40, TimeUnit.SECONDS), "conversion was never released");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        };
        var requests = Executors.newFixedThreadPool(3);
        try {
            var first = requests.submit(() -> mvc.perform(page(firstOffice, 1).header(HttpHeaders.AUTHORIZATION, student))
                    .andExpect(content().contentType(MediaType.IMAGE_JPEG)));
            assertTrue(firstConversion.await(8, TimeUnit.SECONDS));
            requests.submit(() -> {
                error(page(firstOffice, 2), student, 503);
                return null;
            }).get(8, TimeUnit.SECONDS);
            assertEquals(1, converter.calls.get());

            var second = requests.submit(() -> mvc.perform(page(secondOffice, 1).header(HttpHeaders.AUTHORIZATION, student))
                    .andExpect(content().contentType(MediaType.IMAGE_JPEG)));
            assertTrue(bothConversions.await(8, TimeUnit.SECONDS));
            requests.submit(() -> mvc.perform(page(nativePdf, 1).header(HttpHeaders.AUTHORIZATION, student))
                    .andExpect(content().contentType(MediaType.IMAGE_JPEG))).get(8, TimeUnit.SECONDS);
            assertEquals(2, converter.calls.get());
            release.countDown();
            first.get(8, TimeUnit.SECONDS);
            second.get(8, TimeUnit.SECONDS);
            mvc.perform(page(firstOffice, 2).header(HttpHeaders.AUTHORIZATION, student))
                    .andExpect(content().contentType(MediaType.IMAGE_JPEG));
            assertEquals(2, converter.calls.get());
        } finally {
            release.countDown();
            requests.shutdownNow();
        }
    }

    @Test
    void aTimedOutOfficeConversionCanBeRetriedForTheSameVersion() throws Exception {
        String id = upload("lesson.pptx", OfficeSampleFiles.create("pptx")).path("id").asText();
        publish(id);
        String student = login("student");

        converter.failure = new RagException(504, "Office 文件转换超时，请重试");
        error(page(id, 1), student, 504);
        converter.failure = null;
        mvc.perform(page(id, 1).header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(content().contentType(MediaType.IMAGE_JPEG));
        assertEquals(2, converter.calls.get());
    }

    @Test
    void conversionErrorsUseJsonWithoutPdfHeaders() throws Exception {
        String id = upload("lesson.docx", UNPARSEABLE).path("id").asText();
        for (int code : new int[]{422, 503, 504}) {
            converter.failure = new RagException(code, "预览失败示例");
            error(preview(id).accept(MediaType.APPLICATION_PDF), teacher, code);
        }
        error(get(BASE + "/" + id + "/file-preview").accept(MediaType.APPLICATION_PDF), teacher, 400);
        assertEquals(3, converter.calls.get());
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

    private MockHttpServletRequestBuilder page(String id, int page) {
        return get(BASE + "/" + id + "/pdf-pages/" + page).param("version", "1");
    }

    private void publish(String id) throws Exception {
        mvc.perform(patch(BASE + "/" + id + "/publication").header(HttpHeaders.AUTHORIZATION, teacher)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"published\":true,\"expectedVersion\":1}"))
                .andExpect(jsonPath("$.code").value(200));
    }

    private int visitCount(String id) {
        return jdbc.sql("SELECT COUNT(*) FROM campus_material_visit WHERE material_id=?")
                .param(id).query(Integer.class).single();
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

        @Bean @Primary
        TestStatistics testStatistics(JdbcClient jdbc, RagAccess access) { return new TestStatistics(jdbc, access); }
    }

    static class TestStatistics extends MaterialStatistics {
        private RuntimeException failure;

        TestStatistics(JdbcClient jdbc, RagAccess access) { super(jdbc, access); }

        @Override
        public void record(Account actor, long courseId, String materialId, int version, String action, String eventId) {
            if (failure != null) throw failure;
            super.record(actor, courseId, materialId, version, action, eventId);
        }
    }

    static class TestConverter extends OfficePdfConverter {
        private final byte[] pdf;
        private final AtomicInteger calls = new AtomicInteger();
        private volatile OfficeFormat lastFormat;
        private RagException failure;
        private Runnable afterConversion;

        TestConverter() throws Exception {
            super("unused", 30, 1);
            try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                var firstPage = new PDPage();
                document.addPage(firstPage);
                try (var stream = new PDPageContentStream(document, firstPage)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 16);
                    stream.newLineAtOffset(24, 48);
                    stream.showText("Course material preview.");
                    stream.endText();
                }
                document.addPage(new PDPage());
                document.save(output);
                pdf = output.toByteArray();
            }
        }

        @Override
        byte[] convert(FileData file, OfficeFormat format) {
            calls.incrementAndGet();
            lastFormat = format;
            if (failure != null) throw failure;
            afterConversion.run();
            return pdf;
        }
    }
}
