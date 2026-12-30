package edu.campusai.auth;

import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import edu.campusai.web.ApiResult;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/campusai/admin/users")
public class AdminAccountsController {
    private static final Set<String> ROLES = Set.of("student", "teacher", "admin");

    private final Accounts accounts;
    private final AdminAccounts adminAccounts;
    private final ObjectReader patchReader;

    public AdminAccountsController(Accounts accounts, AdminAccounts adminAccounts, ObjectMapper json) {
        this.accounts = accounts;
        this.adminAccounts = adminAccounts;
        this.patchReader = json.readerFor(JsonNode.class).with(
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping
    public ApiResult list(Authentication principal, @RequestParam(defaultValue = "") String q,
                          @RequestParam(required = false) String role, @RequestParam(required = false) String enabled,
                          @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        accounts.authenticated(principal);
        if (page < 1 || pageSize < 1 || pageSize > 100 || (role != null && !ROLES.contains(role))
                || (enabled != null && !"true".equals(enabled) && !"false".equals(enabled))) {
            return ApiResult.error(400, "账号筛选或分页参数不正确");
        }
        Boolean enabledFilter = enabled == null ? null : Boolean.valueOf(enabled);
        return ApiResult.success().with("data", adminAccounts.list(q.strip(), role, enabledFilter, page, pageSize));
    }

    @PatchMapping(path = "/{userId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResult change(Authentication principal, @PathVariable long userId, @RequestBody String request) {
        JsonNode body;
        try {
            body = patchReader.readValue(request);
        } catch (JsonProcessingException invalid) {
            return ApiResult.error(400, "账号修改内容须为有效 JSON");
        }
        if (body == null || !body.isObject() || body.isEmpty()) {
            return ApiResult.error(400, "请提供要修改的角色或启用状态");
        }

        JsonNode roleField = body.get("role");
        JsonNode enabledField = body.get("enabled");
        String role = roleField == null ? null : roleField.textValue();
        if (body.size() != (roleField == null ? 0 : 1) + (enabledField == null ? 0 : 1)
                || (roleField != null && (role == null || !ROLES.contains(role)))
                || (enabledField != null && !enabledField.isBoolean())) {
            return ApiResult.error(400, "角色或启用状态不正确");
        }
        Boolean enabled = enabledField == null ? null : enabledField.booleanValue();
        var actor = accounts.authenticated(principal);
        return ApiResult.success().with("data", adminAccounts.change(actor.userName(), userId, role, enabled));
    }

    @ExceptionHandler(AdminAccounts.AccountChangeRejected.class)
    ApiResult rejectedChange(AdminAccounts.AccountChangeRejected error) {
        return ApiResult.error(error.code(), error.getMessage());
    }
}
