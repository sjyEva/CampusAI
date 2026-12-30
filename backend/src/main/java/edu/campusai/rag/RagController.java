package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import edu.campusai.auth.Accounts;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.course.MaterialStatistics;
import jakarta.servlet.http.HttpServletRequest;
import edu.campusai.rag.RagTypes.FileData;
import edu.campusai.web.ApiResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;

@RestController
@RequestMapping("/campusai/courses/{courseId}/rag")
public class RagController {
    private final Accounts accounts;
    private final RagAccess access;
    private final RagMaterialService materials;
    private final RagService rag;
    private final RagAsk questions;
    private final RagPreviewService previews;
    private final OfficePdfConverter officePreviews;
    private final MaterialPdfPages pdfPages;
    private final MaterialStatistics usage;

    public RagController(Accounts accounts, RagAccess access, RagMaterialService materials, RagService rag,
                          RagPreviewService previews, OfficePdfConverter officePreviews, MaterialPdfPages pdfPages,
                          RagAsk questions, MaterialStatistics usage) {
        this.accounts = accounts;
        this.access = access;
        this.materials = materials;
        this.rag = rag;
        this.previews = previews;
        this.officePreviews = officePreviews;
        this.pdfPages = pdfPages;
        this.questions = questions;
        this.usage = usage;
    }

    @GetMapping("/materials")
    public ApiResult list(Authentication principal, @PathVariable long courseId,
                          @RequestParam(required = false) Long chapterId) {
        return ok(materials.list(account(principal), courseId, chapterId));
    }

    @GetMapping("/capabilities")
    public ApiResult capabilities(Authentication principal, @PathVariable long courseId) {
        return ok(rag.capabilities(account(principal), courseId));
    }

    @GetMapping("/materials/{id}")
    public ApiResult detail(Authentication principal, @PathVariable long courseId, @PathVariable String id) {
        return ok(materials.detail(account(principal), courseId, id));
    }

    @PostMapping(value = "/materials", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResult upload(Authentication principal, @PathVariable long courseId, @RequestParam MultipartFile file,
                            @RequestParam(required = false) Long chapterId) {
        Account account = account(principal);
        return ok(materials.uploadFrom(account, courseId, file.getOriginalFilename(), () -> bytes(file), chapterId));
    }

    @PatchMapping("/materials/{id}/chapter")
    public ApiResult assignChapter(Authentication principal, @PathVariable long courseId, @PathVariable String id,
                                    @RequestBody ChapterAssignment request) {
        if (request == null || request.chapterId() == null || request.expectedVersion() == null
                || !request.expectedVersion().isIntegralNumber() || !request.expectedVersion().canConvertToInt()
                || request.expectedVersion().intValue() < 1) {
            throw new RagException(400, "必须指定 chapterId（正整数或 null）和 expectedVersion 正整数");
        }
        JsonNode chapter = request.chapterId();
        if (!chapter.isNull() && (!chapter.isIntegralNumber() || !chapter.canConvertToLong() || chapter.longValue() < 1)) {
            throw new RagException(400, "chapterId 必须是正整数或 null");
        }
        return ok(materials.assignChapter(account(principal), courseId, id,
                chapter.isNull() ? null : chapter.longValue(), request.expectedVersion().intValue()));
    }

    @PutMapping(value = "/materials/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResult replace(Authentication principal, @PathVariable long courseId, @PathVariable String id,
                             @RequestParam MultipartFile file, @RequestParam(required = false) Integer version) {
        Account account = account(principal);
        access.manage(account, courseId);
        return ok(materials.replace(account, courseId, id, file.getOriginalFilename(), bytes(file), version));
    }

    @GetMapping("/materials/{id}/terms")
    public ApiResult terms(Authentication principal, @PathVariable long courseId, @PathVariable String id,
                           @RequestParam int version) {
        return ok(materials.terms(account(principal), courseId, id, version));
    }

    @PostMapping("/materials/{id}/reprocess")
    public ApiResult reprocess(Authentication principal, @PathVariable long courseId, @PathVariable String id,
                               @RequestParam(required = false) Integer version) {
        return ok(materials.reprocess(account(principal), courseId, id, version));
    }

    @PatchMapping("/materials/{id}/publication")
    public ApiResult publish(Authentication principal, @PathVariable long courseId, @PathVariable String id, @RequestBody Publication request) {
        if (request == null || request.published() == null || !request.published().isBoolean()) {
            throw new RagException(400, "必须指定 published 布尔值");
        }
        Integer expectedVersion = null;
        if (request.expectedVersion() != null) {
            if (!request.expectedVersion().isIntegralNumber() || !request.expectedVersion().canConvertToInt()
                    || request.expectedVersion().intValue() < 1) throw new RagException(400, "expectedVersion 必须是正整数");
            expectedVersion = request.expectedVersion().intValue();
        }
        return ok(materials.publish(account(principal), courseId, id, request.published().booleanValue(), expectedVersion));
    }

    @DeleteMapping("/materials/{id}")
    public ApiResult delete(Authentication principal, @PathVariable long courseId, @PathVariable String id,
                            @RequestParam(required = false) Integer version) {
        materials.delete(account(principal), courseId, id, version);
        return ApiResult.success();
    }

    @RequestMapping(value = "/materials/{id}/file", method = RequestMethod.HEAD)
    public ResponseEntity<Void> fileHead(Authentication principal, @PathVariable long courseId, @PathVariable String id,
                                         @RequestParam(required = false) Integer version) {
        var info = materials.fileInfo(account(principal), courseId, id, version);
        return originalHeaders(ResponseEntity.ok(), info.filename(), info.version(), false)
                .contentLength(info.sizeBytes()).build();
    }

    @GetMapping("/materials/{id}/file")
    public ResponseEntity<?> file(Authentication principal, @PathVariable long courseId, @PathVariable String id,
                                  @RequestParam(required = false) Integer version,
                                  @RequestParam(required = false) String eventId, HttpServletRequest request) {
        Account actor = account(principal);
        String rangeHeader = String.join(",", Collections.list(request.getHeaders(HttpHeaders.RANGE))).trim();
        if (rangeHeader.regionMatches(true, 0, "bytes=", 0, 6)) {
            var info = materials.fileInfo(actor, courseId, id, version);
            String validator = request.getHeader(HttpHeaders.IF_RANGE);
            if (validator == null || validator.equals(fileTag(info.version()))) {
                var selection = FileByteRange.resolve(rangeHeader, info.sizeBytes());
                if (selection.isEmpty()) {
                    return ResponseEntity.status(416).cacheControl(CacheControl.noStore())
                            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                            .header(HttpHeaders.CONTENT_RANGE, "bytes */" + info.sizeBytes())
                            .contentType(MediaType.APPLICATION_JSON).body(ApiResult.error(416, "请请求一个有效的文件字节范围"));
                }
                // Multiple ranges can be ignored with a complete 200 response (RFC 9110 §14.2).
                if (rangeHeader.indexOf(',') < 0) {
                    FileByteRange range = selection.get(0);
                    byte[] bytes = materials.fileRange(actor, courseId, id, info.version(), range);
                    if (eventId != null) usage.record(actor, courseId, id, info.version(), "file", eventId);
                    String contentRange = "bytes " + range.start() + "-" + range.end() + "/" + info.sizeBytes();
                    return originalHeaders(ResponseEntity.status(206), info.filename(), info.version(), true)
                            .header(HttpHeaders.CONTENT_RANGE, contentRange).contentLength(bytes.length).body(bytes);
                }
            }
        }
        FileData file = materials.file(actor, courseId, id, version);
        if (rangeHeader.isEmpty() || eventId != null) usage.record(actor, courseId, id, file.version(), "file", eventId);
        return originalHeaders(ResponseEntity.ok(), file.filename(), file.version(), false)
                .contentLength(file.bytes().length).body(file.bytes());
    }

    private static String fileTag(int version) {
        return "\"v" + version + "\"";
    }

    private static ResponseEntity.BodyBuilder originalHeaders(ResponseEntity.BodyBuilder response, String filename,
                                                               int version, boolean partial) {
        boolean pdfPreview = partial && filename.toLowerCase(Locale.ROOT).endsWith(".pdf");
        ContentDisposition.Builder disposition = pdfPreview ? ContentDisposition.inline() : ContentDisposition.attachment();
        return response.header(HttpHeaders.ACCEPT_RANGES, "bytes").eTag(fileTag(version))
                .contentType(pdfPreview ? MediaType.APPLICATION_PDF : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.filename(filename, StandardCharsets.UTF_8).build().toString())
                .header("X-Material-Version", Integer.toString(version))
                .header("X-Content-Type-Options", "nosniff").cacheControl(CacheControl.noStore());
    }

    @GetMapping("/materials/{id}/file-preview")
    public ResponseEntity<byte[]> filePreview(Authentication principal, @PathVariable long courseId,
                                              @PathVariable String id, @RequestParam int version) {
        Account actor = account(principal);
        access.manage(actor, courseId);
        FileData source = materials.file(actor, courseId, id, version);
        OfficeFormat format = OfficeFormat.of(source.filename());
        byte[] pdf = officePreviews.convert(source, format);
        // Permission or the current file version may have changed during conversion.
        var current = materials.detail(account(principal), courseId, id);
        RagMaterialService.checkVersion(current.version(), version);
        return fileResponse(new FileData(format.pdfName(source.filename()), pdf, source.version()),
                MediaType.APPLICATION_PDF, ContentDisposition.inline());
    }

    private static ResponseEntity<byte[]> fileResponse(FileData file, MediaType type, ContentDisposition.Builder disposition) {
        return ResponseEntity.ok().contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.filename(file.filename(), StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Material-Version", Integer.toString(file.version()))
                .header("X-Content-Type-Options", "nosniff").body(file.bytes());
    }

    @GetMapping("/materials/{id}/pdf-pages/{page}")
    public ResponseEntity<byte[]> pdfPage(Authentication principal, @PathVariable long courseId,
                                          @PathVariable String id, @PathVariable int page, @RequestParam int version,
                                          @RequestParam(required = false) String eventId, HttpServletRequest request) {
        var actor = account(principal);
        var result = pdfPages.render(actor, courseId, id, version, page);
        actor = account(principal);
        materials.previewFilename(actor, courseId, id, version);
        if ("GET".equals(request.getMethod()) && eventId != null) {
            usage.recordPreviewOpen(actor, courseId, id, version, eventId);
        }
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Material-Version", Integer.toString(version))
                .header("X-Pdf-Page-Count", Integer.toString(result.count()))
                .contentLength(result.jpeg().length).body(result.jpeg());
    }

    @GetMapping("/materials/{id}/preview")
    public ResponseEntity<ApiResult> preview(Authentication principal, @PathVariable long courseId,
                                             @PathVariable String id, @RequestParam int version,
                                             @RequestParam(defaultValue = "0") int offset,
                                             @RequestParam(defaultValue = "12") int limit,
                                             @RequestParam(required = false) String eventId, HttpServletRequest request) {
        Account actor = account(principal);
        RagPreviewService.Preview preview = previews.preview(actor, courseId, id, version, offset, limit);
        if ("GET".equals(request.getMethod()) && (eventId != null || offset == 0))
            usage.record(actor, courseId, id, version, "open", eventId);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(ok(preview));
    }

    @GetMapping("/search")
    public ApiResult search(Authentication principal, @PathVariable long courseId, @RequestParam String q,
                            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                            @RequestParam(defaultValue = "3") int topK) {
        return ok(questions.search(principal, authorization, courseId, q, topK));
    }

    @GetMapping("/sources/{chunkId}")
    public ApiResult source(Authentication principal, @PathVariable long courseId, @PathVariable String chunkId) {
        return ok(rag.source(account(principal), courseId, chunkId));
    }

    @PostMapping("/ask")
    public ResponseEntity<ApiResult> ask(Authentication principal, @PathVariable long courseId,
                                         @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                                         @RequestBody QaTypes.Question request) {
        RagAsk.Prepared question = questions.prepare(principal, authorization, courseId, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ok(questions.answer(question)));
    }

    private Account account(Authentication principal) { return accounts.authenticated(principal); }
    private static ApiResult ok(Object data) { return ApiResult.success().with("data", data); }
    private static byte[] bytes(MultipartFile file) {
        if (file.getSize() == 0 || file.getSize() > DocumentParser.MAX_FILE_BYTES) throw new RagException(400, "请选择不超过 10MB 的非空资料文件");
        try { return file.getBytes(); }
        catch (IOException ex) { throw new RagException(400, "无法读取上传文件，请重试"); }
    }
    public record Publication(JsonNode published, JsonNode expectedVersion) {}
    public record ChapterAssignment(JsonNode chapterId, JsonNode expectedVersion) {}
}
