package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import edu.campusai.auth.Accounts;
import edu.campusai.web.ApiResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/campusai/courses/{courseId}/qa")
class QaHistoryController {
    private final Accounts accounts;
    private final QaHistoryService qa;

    QaHistoryController(Accounts accounts, QaHistoryService qa) {
        this.accounts = accounts;
        this.qa = qa;
    }

    @GetMapping("/history")
    ResponseEntity<ApiResult> history(Authentication principal, @PathVariable long courseId,
                                      @RequestParam(defaultValue = "1") int page,
                                      @RequestParam(defaultValue = "20") int pageSize) {
        return result(qa.history(accounts.find(principal.getName()), courseId, page, pageSize));
    }

    @GetMapping("/history/{questionId}")
    ResponseEntity<ApiResult> historyDetail(Authentication principal, @PathVariable long courseId,
                                            @PathVariable String questionId) {
        return result(qa.detail(accounts.find(principal.getName()), courseId, questionId, false));
    }

    @PutMapping("/history/{questionId}/feedback")
    ResponseEntity<ApiResult> feedback(Authentication principal, @PathVariable long courseId,
                                       @PathVariable String questionId, @RequestBody Feedback request) {
        return result(qa.feedback(accounts.find(principal.getName()), courseId, questionId,
                request == null ? null : request.feedback()));
    }

    @GetMapping("/records")
    ResponseEntity<ApiResult> records(Authentication principal, @PathVariable long courseId,
                                      @RequestParam(defaultValue = "1") int page,
                                      @RequestParam(defaultValue = "20") int pageSize,
                                      @RequestParam(required = false) String status,
                                      @RequestParam(required = false) String feedback) {
        return result(qa.management(accounts.find(principal.getName()), courseId, page, pageSize,
                status, feedback));
    }

    @GetMapping("/records/{questionId}")
    ResponseEntity<ApiResult> recordDetail(Authentication principal, @PathVariable long courseId,
                                           @PathVariable String questionId) {
        return result(qa.detail(accounts.find(principal.getName()), courseId, questionId, true));
    }

    private static ResponseEntity<ApiResult> result(Object value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResult.success().with("data", value));
    }

    record Feedback(JsonNode feedback) {}
}
