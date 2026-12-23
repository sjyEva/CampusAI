package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import edu.campusai.auth.Accounts;
import edu.campusai.auth.SessionTokens;
import edu.campusai.web.ApiResult;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name = "campusai.rag.study-tools", havingValue = "true")
class TeachingWeeklyController {
    private final Accounts accounts;
    private final SessionTokens sessions;
    private final RagAccess access;
    private final TeachingWeekly weekly;

    TeachingWeeklyController(Accounts accounts, SessionTokens sessions, RagAccess access, TeachingWeekly weekly) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.access = access;
        this.weekly = weekly;
    }

    @PostMapping("/campusai/courses/{courseId}/rag/teaching-weekly")
    ResponseEntity<ApiResult> report(Authentication principal, @RequestHeader(HttpHeaders.AUTHORIZATION) String token,
                                     @PathVariable long courseId, @RequestBody JsonNode body) {
        var actor = accounts.authenticated(principal);
        access.manage(actor, courseId);
        if (!body.isObject() || !body.isEmpty()) throw new RagException(400, "周报仅按当前课程生成，请提交空对象");
        Runnable check = () -> {
            Authentication current = sessions.authenticate(token);
            if (current == null || !current.getName().equals(actor.userName())
                    || current.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_" + actor.role()))) {
                throw new RagException(401, "登录状态已失效，请重新登录");
            }
            access.manage(actor, courseId);
        };
        var report = weekly.generate(courseId, check);
        check.run();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResult.success().with("data", report));
    }
}
