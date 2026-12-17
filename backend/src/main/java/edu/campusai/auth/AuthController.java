package edu.campusai.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.web.ApiResult;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

// The login, profile and route response shape follows RuoYi-Vue's SysLoginController.
@RestController
public class AuthController {
    private final AuthenticationManager authenticationManager;
    private final SessionTokens tokens;
    private final Accounts accounts;
    private final AuthRateLimiter registrationRateLimiter;
    private final AuthRateLimiter loginRateLimiter;

    public AuthController(AuthenticationManager authenticationManager, SessionTokens tokens, Accounts accounts,
                          @Qualifier("registrationRateLimiter") AuthRateLimiter registrationRateLimiter,
                          @Qualifier("loginRateLimiter") AuthRateLimiter loginRateLimiter) {
        this.authenticationManager = authenticationManager;
        this.tokens = tokens;
        this.accounts = accounts;
        this.registrationRateLimiter = registrationRateLimiter;
        this.loginRateLimiter = loginRateLimiter;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResult> register(@RequestBody Registration request, HttpServletRequest httpRequest) {
        String username = Accounts.normalizeUsername(request.username());
        Duration retryAfter = registrationRateLimiter.reserve(username, httpRequest.getRemoteAddr());
        if (!retryAfter.isZero()) {
            return rateLimited("注册", retryAfter);
        }
        return ResponseEntity.ok(createStudent(request, username));
    }

    private static ResponseEntity<ApiResult> rateLimited(String action, Duration retryAfter) {
        long seconds = retryAfter.toSeconds() + (retryAfter.getNano() == 0 ? 0 : 1);
        return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
                .body(ApiResult.error(429, action + "请求过于频繁，请在 " + seconds + " 秒后重试")
                        .with("retryAfterSeconds", seconds));
    }

    private ApiResult createStudent(Registration request, String username) {
        String nickname = strip(request.nickName());
        String password = request.password();
        if (username.isEmpty()) {
            return ApiResult.error(400, "账号须为 3 至 32 位字母、数字或下划线");
        }
        if (password == null || password.isBlank() || password.length() < 8
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            return ApiResult.error(400, "密码至少 8 个字符，UTF-8 编码后最多 72 字节");
        }
        if (!validNickname(nickname)) {
            return ApiResult.error(400, "请输入 1 至 20 字的昵称");
        }
        return accounts.registerStudent(username, nickname, password)
                ? ApiResult.success()
                : ApiResult.error(409, "该账号已存在或已保留");
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResult> login(@RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        String username = Accounts.normalizeUsername(request.username());
        Duration retryAfter = loginRateLimiter.reserve(username, httpRequest.getRemoteAddr());
        if (!retryAfter.isZero()) {
            return rateLimited("登录", retryAfter);
        }
        if (request.username() == null || request.username().isBlank()
                || request.password() == null || request.password().isBlank()) {
            return ResponseEntity.ok(ApiResult.error(400, "请输入账号和密码"));
        }
        try {
            Authentication result = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(request.username(), request.password()));
            return ResponseEntity.ok(ApiResult.success().with("token", tokens.issue(result)));
        } catch (BadCredentialsException | DisabledException error) {
            return ResponseEntity.ok(ApiResult.error(401, "账号或密码错误"));
        }
    }

    @GetMapping("/captchaImage")
    public ApiResult captcha() {
        return ApiResult.success().with("captchaEnabled", false);
    }

    @GetMapping("/getInfo")
    public ApiResult getInfo(Authentication principal) {
        Account account = accounts.authenticated(principal);
        String permission = account.role().equals("admin") ? "*:*:*" : "campusai:courses:list";
        return ApiResult.success()
                .with("user", userProfile(account))
                .with("roles", List.of(account.role()))
                .with("permissions", List.of(permission));
    }

    @GetMapping("/campusai/profile")
    public ApiResult profile(Authentication principal) {
        return ApiResult.success().with("data", userProfile(accounts.authenticated(principal)));
    }

    @PutMapping("/campusai/profile")
    public ApiResult updateProfile(Authentication principal, @RequestBody ProfileUpdate request) {
        Account account = accounts.authenticated(principal);
        String nickname = strip(request.nickName());
        if (!validNickname(nickname)) {
            return ApiResult.error(400, "请输入 1 至 20 字的昵称");
        }
        accounts.updateNickname(account.userName(), nickname);
        return ApiResult.success().with("data",
                userProfile(new Account(account.userId(), account.userName(), nickname, account.role())));
    }

    private static Map<String, Object> userProfile(Account account) {
        return Map.of("userId", account.userId(), "userName", account.userName(),
                "nickName", account.nickName(), "avatar", "");
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }

    private static boolean validNickname(String nickname) {
        return !nickname.isBlank() && nickname.length() <= 20;
    }

    @GetMapping("/getRouters")
    public ApiResult getRouters(Authentication principal) {
        accounts.authenticated(principal);
        var page = Map.of("path", "", "name", "CampusAiCoursesIndex", "component", "campusai/courses/index",
                "meta", Map.of("title", "校园课程", "icon", "education"));
        var menu = Map.of("path", "/campusai-courses", "name", "CampusAiCourses", "component", "Layout",
                "children", List.of(page));
        return ApiResult.success().with("data", List.of(menu));
    }

    @PostMapping("/logout")
    public ApiResult logout(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        tokens.revoke(authorization);
        return ApiResult.success();
    }

    public record LoginRequest(String username, String password) {
    }

    public record Registration(String username, String password, String nickName) {
    }

    public record ProfileUpdate(String nickName) {
    }
}
