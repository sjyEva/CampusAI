package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import edu.campusai.auth.Accounts;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.auth.SessionTokens;
import edu.campusai.web.ApiResult;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Set;

@RestController
@ConditionalOnProperty(name = "campusai.rag.study-tools", havingValue = "true")
@RequestMapping("/campusai/courses/{courseId}/rag/study")
class StudyController {
    private final Accounts accounts;
    private final SessionTokens sessions;
    private final RagAccess access;
    private final StudyMaterials study;
    private final PersonalStudy personal;
    private final StudyMemory memory;

    StudyController(Accounts accounts, SessionTokens sessions, RagAccess access,
                    StudyMaterials study, PersonalStudy personal, StudyMemory memory) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.access = access;
        this.study = study;
        this.personal = personal;
        this.memory = memory;
    }

    @PostMapping("/{action}")
    ResponseEntity<ApiResult> review(Authentication principal, @RequestHeader(HttpHeaders.AUTHORIZATION) String token,
                                     @PathVariable long courseId, @PathVariable String action, @RequestBody JsonNode body) {
        Account student = accounts.authenticated(principal);
        if (!"student".equals(student.role())) throw new RagException(403, "仅限学生本人使用复习工具");
        access.read(student, courseId);
        if (!body.isObject()) throw new RagException(400, "请提交复习参数对象");
        Object result = switch (action) {
            case "outline", "notes", "quiz" -> {
                if ("notes".equals(action) && body.has("questionId")) {
                    fields(body, "questionId");
                    yield study.questionNotes(student, courseId, uuid(body, "questionId"));
                }
                fields(body, "chapterId", "materialId");
                Long chapter = body.has("chapterId") ? number(body, "chapterId", 1, Long.MAX_VALUE) : null;
                String file = body.has("materialId") ? uuid(body, "materialId") : null;
                yield study.review(student, courseId, action, chapter, file);
            }
            case "memory" -> memory.action(student, courseId, body);
            case "plan" -> {
                fields(body, "days", "minutesPerDay", "goal", "useMemory");
                if (body.has("useMemory") && !body.path("useMemory").isBoolean())
                    throw new RagException(400,"useMemory 必须是布尔值");
                String goal = body.has("goal") ? body.path("goal").textValue() : "";
                yield personal.plan(student, courseId, (int) number(body, "days", 1, 14),
                        (int) number(body, "minutesPerDay", 10, 240), goal,
                        memory.active(student, courseId, body.path("useMemory").asBoolean(false)));
            }
            case "mistakes" -> {
                fields(body);
                yield personal.mistakes(student, courseId);
            }
            case "mistake" -> {
                fields(body, "key");
                String key = body.path("key").textValue();
                if (key == null || key.isBlank() || key.length() > 256) throw new RagException(400, "错题标识无效");
                yield personal.mistake(student, courseId, key);
            }
            default -> throw new RagException(404, "复习功能不存在");
        };
        Authentication current = sessions.authenticate(token);
        if (current == null || !current.getName().equals(student.userName())
                || current.getAuthorities().stream().noneMatch(a -> "ROLE_student".equals(a.getAuthority()))) {
            throw new RagException(401, "登录状态已失效，请重新登录");
        }
        access.read(student, courseId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResult.success().with("data", result));
    }

    private static String uuid(JsonNode body, String field) {
        return QaTypes.uuid(body.path(field).textValue(), field);
    }

    private static void fields(JsonNode body, String... allowed) {
        var names = Set.of(allowed);
        body.fieldNames().forEachRemaining(key -> {
            if (!names.contains(key)) throw new RagException(400, "复习参数与所选功能不匹配");
        });
    }

    private static long number(JsonNode body, String field, long min, long max) {
        JsonNode n = body.path(field);
        if (!n.isIntegralNumber() || !n.canConvertToLong() || n.longValue() < min || n.longValue() > max) {
            throw new RagException(400, field + " 必须是 " + min + " 至 " + max + " 的整数");
        }
        return n.longValue();
    }
}
