package edu.campusai.auth;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import edu.campusai.auth.AdminAccounts.AccountChangeRejected;
import edu.campusai.web.ApiResult;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/campusai", consumes = MediaType.APPLICATION_JSON_VALUE)
public class AccountCredentialsController {
    private final AccountCredentials credentials;
    private final AuthRateLimiter limiter;
    private final ObjectReader reader;

    public AccountCredentialsController(AccountCredentials credentials,
            @Qualifier("passwordChangeRateLimiter") AuthRateLimiter limiter, ObjectMapper json) {
        this.credentials = credentials;
        this.limiter = limiter;
        this.reader = json.readerFor(JsonNode.class).with(
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @PutMapping("/profile/password")
    public ResponseEntity<ApiResult> changePassword(Authentication principal, @RequestBody String request,
                                                     HttpServletRequest http) {
        var retry = limiter.reserve(principal.getName(), http.getRemoteAddr());
        if (!retry.isZero()) {
            return AuthController.rateLimited("修改密码", retry);
        }
        JsonNode body = fields(request, "oldPassword", "newPassword");
        credentials.changePassword(principal, body.get("oldPassword").textValue(), body.get("newPassword").textValue());
        return ResponseEntity.ok(ApiResult.success());
    }

    @PostMapping("/admin/teachers")
    public ApiResult createTeacher(Authentication principal, @RequestBody String request) {
        JsonNode body = fields(request, "username", "nickName", "password");
        credentials.createTeacher(principal, body.get("username").textValue(), body.get("nickName").textValue(),
                body.get("password").textValue());
        return ApiResult.success();
    }

    @PutMapping("/admin/users/{userId}/password")
    public ApiResult resetPassword(Authentication principal, @PathVariable long userId, @RequestBody String request) {
        JsonNode body = fields(request, "newPassword");
        credentials.resetPassword(principal, userId, body.get("newPassword").textValue());
        return ApiResult.success();
    }

    private JsonNode fields(String request, String... names) {
        JsonNode body;
        try {
            body = reader.readValue(request);
        } catch (JsonProcessingException invalid) {
            throw new AccountChangeRejected(400, "请求内容须为有效 JSON");
        }
        if (body == null || !body.isObject() || body.size() != names.length) {
            throw new AccountChangeRejected(400, "请核对账号表单字段");
        }
        for (String name : names) {
            if (!body.path(name).isTextual()) {
                throw new AccountChangeRejected(400, "请核对账号表单字段");
            }
        }
        return body;
    }

    @ExceptionHandler(AccountChangeRejected.class)
    ApiResult rejected(AccountChangeRejected error) {
        return ApiResult.error(error.code(), error.getMessage());
    }
}
