package edu.campusai.rag;

import edu.campusai.auth.Accounts;
import edu.campusai.course.MaterialStatistics;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/campusai/courses/{courseId}/rag/materials")
class PdfFirstPageController {
    private final Accounts accounts;
    private final RagMaterialService materials;
    private final MaterialStatistics visits;

    PdfFirstPageController(Accounts accounts, RagMaterialService materials, MaterialStatistics visits) {
        this.accounts = accounts;
        this.materials = materials;
        this.visits = visits;
    }

    @GetMapping("/{id}/first-page")
    ResponseEntity<byte[]> firstPage(Authentication principal, @PathVariable long courseId, @PathVariable String id,
                                     @RequestParam int version, @RequestParam(required = false) String eventId,
                                     HttpServletRequest request) {
        var actor = accounts.authenticated(principal);
        boolean sendImage = "GET".equals(request.getMethod());
        var page = materials.firstPage(actor, courseId, id, version, sendImage);
        var response = ResponseEntity.status(page.size() == null ? HttpStatus.NO_CONTENT : HttpStatus.OK)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Material-Version", Integer.toString(page.version()));
        if (page.size() == null) return response.build();
        if (sendImage && eventId != null) visits.record(actor, courseId, id, version, "file", eventId);
        return response.contentType(MediaType.IMAGE_JPEG).contentLength(page.size()).body(page.image());
    }
}
