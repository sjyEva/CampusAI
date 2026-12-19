package edu.campusai.auth;

import java.nio.charset.StandardCharsets;

final class AccountInput {
    private AccountInput() {}

    static String registrationError(String username, String nickname, String password) {
        if (username.isEmpty()) {
            return "账号须为 3 至 32 位字母、数字或下划线";
        }
        if (!validPassword(password)) {
            return PASSWORD_RULE;
        }
        return validNickname(nickname) ? null : "请输入 1 至 20 字的昵称";
    }

    static final String PASSWORD_RULE = "密码至少 8 个字符，UTF-8 编码后最多 72 字节";

    static boolean validPassword(String password) {
        return password != null && password.length() >= 8 && validCurrentPassword(password);
    }

    static boolean validCurrentPassword(String password) {
        return password != null && password.length() <= 72 && !password.isBlank()
                && StandardCharsets.UTF_8.newEncoder().canEncode(password)
                && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    static boolean validNickname(String nickname) {
        return !nickname.isBlank() && nickname.length() <= 20 && nickname.indexOf(0) < 0
                && StandardCharsets.UTF_8.newEncoder().canEncode(nickname);
    }
}
