package edu.campusai.auth;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class DemoAccounts {
    private static final List<Account> USERS = List.of(
            new Account(1, "admin", "系统管理员", "admin"),
            new Account(2, "teacher", "演示教师", "teacher"),
            new Account(3, "student", "演示学生", "student"),
            new Account(4, "student2", "第二位演示学生", "student"),
            new Account(5, "teacher2", "第二位演示教师", "teacher")
    );

    private final PasswordEncoder encoder;
    private final String devPassword;
    private final Map<String, String> configuredPasswords;
    private final boolean publicDemo;

    public DemoAccounts(PasswordEncoder encoder, @Value("${campusai.dev-password}") String devPassword,
                        Environment environment) {
        this.encoder = encoder;
        this.devPassword = devPassword;
        this.publicDemo = environment.getProperty("campusai.public-demo", Boolean.class, false);
        this.configuredPasswords = publicDemo ? configuredPasswords(environment) : Map.of();
        if (publicDemo) {
            validatePublicPasswords(configuredPasswords, devPassword);
        }
    }

    private static Map<String, String> configuredPasswords(Environment environment) {
        Map<String, String> passwords = new LinkedHashMap<>();
        for (Account account : USERS) {
            String password = environment.getProperty("campusai.demo-passwords." + account.userName());
            if (password != null && !password.isBlank()) {
                passwords.put(account.userName(), password);
            }
        }
        return passwords;
    }

    private static void validatePublicPasswords(Map<String, String> passwords, String devPassword) {
        Set<String> distinctPasswords = new HashSet<>();
        for (Account account : USERS) {
            String property = "campusai.demo-passwords." + account.userName();
            String password = passwords.get(account.userName());
            if (password == null || password.length() < 16) {
                throw new IllegalStateException("Public demo requires " + property
                        + " to be explicitly configured with at least 16 characters.");
            }
            if (password.equals(devPassword)) {
                throw new IllegalStateException("Public demo requires " + property
                        + " to differ from campusai.dev-password.");
            }
            if (!distinctPasswords.add(password)) {
                throw new IllegalStateException("Public demo requires a distinct password for each demo account.");
            }
        }
    }

    static boolean isReservedId(long userId) {
        return USERS.stream().anyMatch(account -> account.userId() == userId);
    }

    boolean hasFixedPassword(long userId) {
        return publicDemo && isReservedId(userId);
    }

    List<Account> configuredAccounts() {
        return USERS;
    }

    String initialPasswordHash(String username) {
        return encoder.encode(configuredPasswords.getOrDefault(username, devPassword));
    }

    void checkExistingPassword(String username, String hash) {
        if (publicDemo && !encoder.matches(configuredPasswords.get(username), hash)) {
            throw new IllegalStateException("Stored password for " + username
                    + " does not match the configured public demo password.");
        }
    }

    public record Account(long userId, String userName, String nickName, String role) {
    }
}
