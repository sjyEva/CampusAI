package edu.campusai.auth;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import edu.campusai.auth.DemoAccounts.Account;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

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
        return demos.lookup(username).map(this::demoProfile).orElseGet(() -> registered(username).account());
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
        RegisteredStudent student = registered(username);
        return User.withUsername(student.username()).password(student.passwordHash()).roles("student").build();
    }

    static String normalizeUsername(String username) {
        String stripped = username == null ? "" : username.strip();
        return USERNAME.matcher(stripped).matches() ? stripped.toLowerCase(Locale.ROOT) : "";
    }

    private RegisteredStudent registered(String username) {
        String normalized = normalizeUsername(username);
        if (normalized.isEmpty()) {
            throw new UsernameNotFoundException("账号不存在");
        }
        return jdbc.sql("""
                SELECT user_id, username, nickname, password_hash
                FROM campus_account
                WHERE username = ? AND password_hash IS NOT NULL
                """)
                .param(normalized)
                .query((row, index) -> new RegisteredStudent(row.getLong("user_id"), row.getString("username"),
                        row.getString("nickname"), row.getString("password_hash")))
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

    private record RegisteredStudent(long userId, String username, String nickname, String passwordHash) {
        private Account account() {
            return new Account(userId, username, nickname, "student");
        }
    }
}
