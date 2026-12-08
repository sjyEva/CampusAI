package edu.campusai.auth;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import edu.campusai.auth.DemoAccounts.Account;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Accounts implements UserDetailsService {
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_]{3,32}");
    private final SecureRandom random = new SecureRandom();
    private final DemoAccounts demos;
    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;

    public Accounts(DemoAccounts demos, JdbcClient jdbc, PasswordEncoder encoder) {
        this.demos = demos;
        this.jdbc = jdbc;
        this.encoder = encoder;
    }

    public boolean registerStudent(String username, String nickname, String password) {
        boolean hasStudentData = jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM campus_course_enrollment WHERE LOWER(student_username) = ?
                    UNION ALL
                    SELECT 1 FROM campus_material_favorite WHERE LOWER(student_username) = ?
                )
                """).params(username, username).query(Boolean.class).single();
        if (hasStudentData) {
            return false;
        }

        // The miniapp keys local notes by userId. Keep IDs stable and avoid sequence reuse
        // after a demo database reset while staying within JavaScript's safe integer range.
        long userId = random.nextLong(1L << 52, 1L << 53);
        try {
            jdbc.sql("INSERT INTO campus_account (user_id, username, nickname, password_hash) VALUES (?, ?, ?, ?)")
                    .params(userId, username, nickname, encoder.encode(password))
                    .update();
            return true;
        } catch (DuplicateKeyException error) {
            return false;
        }
    }

    public Account find(String username) {
        return demos.lookup(username).map(this::demoProfile).orElseGet(() -> registered(username, false).account());
    }

    public Account authenticated(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw expiredSession();
        }
        Optional<Account> current = authentication.getPrincipal() instanceof ManagedUser user
                ? activeAccount(user)
                : demos.lookup(authentication.getName()).map(this::demoProfile);
        return current.filter(account -> authentication.getAuthorities()
                        .contains(new SimpleGrantedAuthority("ROLE_" + account.role())))
                .orElseThrow(Accounts::expiredSession);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Account findForCourseAssignment(String username) {
        return demos.lookup(username).orElseGet(() -> {
            RegisteredAccount registered = registered(username, true);
            if (!registered.enabled()) {
                throw new UsernameNotFoundException("账号不可用");
            }
            return registered.account();
        });
    }

    public void updateNickname(String username, String nickname) {
        jdbc.sql("UPDATE campus_account SET nickname = ? WHERE username = ?")
                .params(nickname, username)
                .update();
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        if (demos.lookup(username).isPresent()) {
            return demos.loadUserByUsername(username);
        }
        return new ManagedUser(registered(username, false));
    }

    boolean isCurrent(ManagedUser user) {
        return activeAccount(user).isPresent();
    }

    private Optional<Account> activeAccount(ManagedUser user) {
        return jdbc.sql("""
                SELECT COALESCE(a.nickname, a.username)
                FROM campus_account a LEFT JOIN campus_account_access r ON r.user_id = a.user_id
                WHERE a.user_id = ? AND a.username = ? AND a.password_hash IS NOT NULL
                  AND COALESCE(r.enabled, TRUE) AND COALESCE(r.session_version, 0) = ?
                  AND COALESCE(r.account_role, 'student') = ?
                """).params(user.userId, user.getUsername(), user.sessionVersion, user.role)
                .query(String.class).optional()
                .map(nickname -> new Account(user.userId, user.getUsername(), nickname, user.role));
    }

    private static CredentialsExpiredException expiredSession() {
        return new CredentialsExpiredException("登录状态已失效，请重新登录");
    }

    static String normalizeUsername(String username) {
        String stripped = username == null ? "" : username.strip();
        return USERNAME.matcher(stripped).matches() ? stripped.toLowerCase(Locale.ROOT) : "";
    }

    private RegisteredAccount registered(String username, boolean lock) {
        String normalized = normalizeUsername(username);
        if (normalized.isEmpty()) {
            throw new UsernameNotFoundException("账号不存在");
        }
        if (lock) {
            jdbc.sql("""
                    SELECT user_id FROM campus_account WHERE username = ? AND password_hash IS NOT NULL FOR UPDATE
                    """).param(normalized).query(Long.class).optional()
                    .orElseThrow(() -> new UsernameNotFoundException("账号不存在"));
        }
        return jdbc.sql("""
                SELECT a.user_id, a.username, COALESCE(a.nickname, a.username) AS nickname, a.password_hash,
                       COALESCE(r.account_role, 'student') AS account_role,
                       COALESCE(r.enabled, TRUE) AS enabled, COALESCE(r.session_version, 0) AS session_version
                FROM campus_account a LEFT JOIN campus_account_access r ON r.user_id = a.user_id
                WHERE a.username = ? AND a.password_hash IS NOT NULL
                """).param(normalized)
                .query((row, index) -> new RegisteredAccount(
                        new Account(row.getLong("user_id"), row.getString("username"), row.getString("nickname"),
                                row.getString("account_role")), row.getString("password_hash"),
                        row.getBoolean("enabled"), row.getLong("session_version")))
                .optional()
                .orElseThrow(() -> new UsernameNotFoundException("账号不存在"));
    }

    private Account demoProfile(Account account) {
        Optional<String> nickname = jdbc.sql("""
                SELECT nickname FROM campus_account WHERE user_id = ? AND nickname IS NOT NULL
                """).param(account.userId()).query(String.class).optional();
        return nickname.map(value -> new Account(account.userId(), account.userName(), value, account.role()))
                .orElse(account);
    }

    private record RegisteredAccount(Account account, String passwordHash, boolean enabled, long sessionVersion) {
    }

    static final class ManagedUser extends User {
        private final long userId;
        private final long sessionVersion;
        private final String role;

        ManagedUser(RegisteredAccount registered) {
            super(registered.account().userName(), registered.passwordHash(), registered.enabled(),
                    true, true, true, List.of(new SimpleGrantedAuthority("ROLE_" + registered.account().role())));
            this.userId = registered.account().userId();
            this.sessionVersion = registered.sessionVersion();
            this.role = registered.account().role();
        }
    }
}
