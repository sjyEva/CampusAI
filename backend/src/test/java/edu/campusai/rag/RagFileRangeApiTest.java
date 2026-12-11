package edu.campusai.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Arrays;
import java.util.Map;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:rag_file_ranges;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "campusai.dev-password=CampusTest-Password"
})
@AutoConfigureMockMvc
class RagFileRangeApiTest {
    private static final String ID = "range-material";
    private static final String URL = "/campusai/courses/1/rag/materials/" + ID + "/file";
    private static final byte[] PDF = new byte[600013];
    static {
        for (int i = 0; i < PDF.length; i++) PDF[i] = (byte) (i % 251);
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired RagRepository repository;
    String student;

    @BeforeEach
    void seed() throws Exception {
        jdbc.sql("DELETE FROM rag_material WHERE id=?").param(ID).update();
        repository.create(ID, 1, "课件.PDF", PDF, "a".repeat(64), 1, "sample", "READY", null);
        repository.publish(ID, true);
        student = login("student");
    }

    @Test
    void servesOnlyTheRequestedWindowAndClampsTheLastByte() throws Exception {
        slice("bytes=0-65535", 0, 65535);
        slice("bytes=511998-512005", 511998, 512005);
        slice("bytes=-6", PDF.length - 6, PDF.length - 1);
        slice("bytes=600003-", 600003, PDF.length - 1);
        slice("bytes=600008-900000", 600008, PDF.length - 1);
        slice("bytes=600008-99999999999999999999999", 600008, PDF.length - 1);
    }

    @Test
    void givesAuthorizedSizeOn416AndConcealsItForStaleOrUnpublishedFiles() throws Exception {
        for (String value : new String[]{"bytes=600013-", "bytes=5-2", "bytes=x-9", "bytes=-0", "bytes=4-2,7-8",
                "bytes=600013-,900000-", "bytes=0-0" + ",2-2".repeat(16)}) {
            perform(get(URL).header(HttpHeaders.RANGE, value))
                    .andExpect(status().isRequestedRangeNotSatisfiable())
                    .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes */" + PDF.length))
                    .andExpect(jsonPath("$.code").value(416));
        }
        perform(get(URL).param("version", "2").header(HttpHeaders.RANGE, "bytes=600013-"))
                .andExpect(jsonPath("$.code").value(409)).andExpect(header().doesNotExist(HttpHeaders.CONTENT_RANGE));
        repository.publish(ID, false);
        perform(get(URL).param("version", "2").header(HttpHeaders.RANGE, "bytes=600013-"))
                .andExpect(jsonPath("$.code").value(404)).andExpect(header().doesNotExist(HttpHeaders.CONTENT_RANGE));
    }

    @Test
    void ordinaryMultipleRangesFallBackToTheWholeRepresentation() throws Exception {
        for (String range : new String[]{"bytes=0-0, 2-2", "bytes=600013-, 2-2"}) {
            perform(get(URL).param("version", "1").header(HttpHeaders.RANGE, range))
                    .andExpect(status().isOk()).andExpect(content().bytes(PDF))
                    .andExpect(header().doesNotExist(HttpHeaders.CONTENT_RANGE))
                    .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, PDF.length));
        }
        assertEquals(0, visitCount());
    }

    @Test
    void headHasNoBytesAndReportsUnpublishedOrStaleWithoutRevealingSize() throws Exception {
        mvc.perform(head(URL)).andExpect(status().isUnauthorized()).andExpect(content().bytes(new byte[0]));
        perform(head(URL).param("version", "invalid")).andExpect(status().isBadRequest()).andExpect(content().bytes(new byte[0]));
        perform(head(URL).header(HttpHeaders.RANGE, "bytes=1-4")).andExpect(status().isOk())
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, PDF.length))
                .andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
                .andExpect(header().string("X-Material-Version", "1")).andExpect(content().bytes(new byte[0]));
        perform(head(URL).param("version", "2")).andExpect(status().isConflict()).andExpect(content().bytes(new byte[0]));
        repository.publish(ID, false);
        perform(head(URL)).andExpect(status().isNotFound()).andExpect(content().bytes(new byte[0]));
        assertEquals(0, visitCount());
    }

    @Test
    void validatorsAndPreviousWholeDownloadContract() throws Exception {
        String etag = perform(head(URL)).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        perform(get(URL).header(HttpHeaders.RANGE, "bytes=0-7").header(HttpHeaders.IF_RANGE, etag))
                .andExpect(status().isPartialContent()).andExpect(content().bytes(Arrays.copyOf(PDF, 8)));
        perform(get(URL).header(HttpHeaders.RANGE, "bytes=0-7").header(HttpHeaders.IF_RANGE, "\"old\""))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, startsWith("attachment")))
                .andExpect(content().contentType(MediaType.APPLICATION_OCTET_STREAM)).andExpect(content().bytes(PDF));
        perform(get(URL).param("version", "2").header(HttpHeaders.RANGE, "bytes=0-7")
                .header(HttpHeaders.IF_RANGE, "\"old\"")).andExpect(jsonPath("$.code").value(409));
        perform(get(URL).header(HttpHeaders.RANGE, "items=0-1")).andExpect(status().isOk()).andExpect(content().bytes(PDF));
    }

    @Test
    void partialReadsOnlyRecordAnExplicitOpenOnce() throws Exception {
        perform(head(URL).param("eventId", "open-1")).andExpect(status().isOk());
        perform(get(URL).param("eventId", "open-1").header(HttpHeaders.RANGE, "bytes=0-7")).andExpect(status().isPartialContent());
        perform(get(URL).param("eventId", "open-1").header(HttpHeaders.RANGE, "bytes=0-7")).andExpect(status().isPartialContent());
        perform(get(URL).header(HttpHeaders.RANGE, "bytes=40000-40010")).andExpect(status().isPartialContent());
        perform(get(URL).header(HttpHeaders.RANGE, "bytes=0-7").header(HttpHeaders.IF_RANGE, "\"old\""))
                .andExpect(status().isOk());
        assertEquals(1, visitCount());
        perform(get(URL)).andExpect(status().isOk());
        assertEquals(2, visitCount());
    }

    private void slice(String range, int from, int to) throws Exception {
        perform(get(URL).param("version", "1").header(HttpHeaders.RANGE, range))
                .andExpect(status().isPartialContent()).andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, startsWith("inline")))
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes " + from + "-" + to + "/" + PDF.length))
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, to - from + 1L))
                .andExpect(header().string("X-Material-Version", "1"))
                .andExpect(content().bytes(Arrays.copyOfRange(PDF, from, to + 1)));
    }

    private int visitCount() {
        return jdbc.sql("SELECT COUNT(*) FROM campus_material_visit WHERE material_id=?").param(ID).query(Integer.class).single();
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, student));
    }

    private String login(String username) throws Exception {
        return "Bearer " + json.readTree(mvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("username", username, "password", "CampusTest-Password"))))
                .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse().getContentAsByteArray()).path("token").asText();
    }
}
