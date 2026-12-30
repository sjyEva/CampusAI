package edu.campusai.auth;

import edu.campusai.auth.AdminAccounts.AccountChangeRejected;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class AccountCredentials {
    private final Accounts accounts;
    private final DemoAccounts demos;
    private final PasswordEncoder encoder;
    private final JdbcClient jdbc;

    public AccountCredentials(Accounts accounts, DemoAccounts demos, PasswordEncoder encoder, JdbcClient jdbc) {
        this.accounts = accounts;
        this.demos = demos;
        this.encoder = encoder;
        this.jdbc = jdbc;
    }

    public void createTeacher(Authentication principal, String username, String nickname, String password) {
        requireAdmin(principal);
        String normalized = Accounts.normalizeUsername(username);
        String name = nickname.strip();
        String error = AccountInput.registrationError(normalized, name, password);
        if (error != null) {
            throw new AccountChangeRejected(400, error);
        }
        // A new login must never inherit courses from an unregistered legacy owner.
        if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM campus_course WHERE LOWER(teacher_username) = ?)")
                .param(normalized).query(Boolean.class).single()) {
            throw unavailableUsername();
        }
        long id = accounts.insertAccount(normalized, name, password)
                .orElseThrow(AccountCredentials::unavailableUsername);
        jdbc.sql("""
                INSERT INTO campus_account_access (user_id, account_role, enabled, session_version)
                VALUES (?, 'teacher', TRUE, 0)
                """).param(id).update();
    }

    private static AccountChangeRejected unavailableUsername() {
        return new AccountChangeRejected(409, "该账号已存在或已保留");
    }

    public void changePassword(Authentication principal, String oldPassword, String newPassword) {
        long id = accounts.authenticated(principal).userId();
        if (demos.hasFixedPassword(id)) {
            throw new AccountChangeRejected(409, "公开演示账号的密码由部署配置管理");
        }
        String hash = lockPassword(id);
        // A reset or role change may have completed while this request waited for the lock.
        accounts.authenticated(principal);
        if (!AccountInput.validCurrentPassword(oldPassword) || !encoder.matches(oldPassword, hash)) {
            throw new AccountChangeRejected(400, "当前密码不正确");
        }
        replacePassword(id, hash, newPassword);
    }

    public void resetPassword(Authentication principal, long id, String newPassword) {
        if (id <= 0) {
            throw new AccountChangeRejected(400, "用户编号无效");
        }
        String hash = lockPassword(id);
        long actor = requireAdmin(principal);
        if (actor == id || DemoAccounts.isReservedId(id)) {
            throw new AccountChangeRejected(409, "不能重置本人或预置账号的密码");
        }
        replacePassword(id, hash, newPassword);
    }

    private long requireAdmin(Authentication principal) {
        var actor = accounts.authenticated(principal);
        if (!"admin".equals(actor.role())) {
            throw new AccountChangeRejected(403, "仅管理员可执行此操作");
        }
        return actor.userId();
    }

    private String lockPassword(long id) {
        return jdbc.sql("SELECT password_hash FROM campus_account WHERE user_id = ? AND password_hash IS NOT NULL FOR UPDATE")
                .param(id).query(String.class).optional()
                .orElseThrow(() -> new AccountChangeRejected(404, "账号不存在"));
    }

    private void replacePassword(long id, String hash, String password) {
        if (!AccountInput.validPassword(password)) {
            throw new AccountChangeRejected(400, AccountInput.PASSWORD_RULE);
        }
        if (encoder.matches(password, hash)) {
            throw new AccountChangeRejected(400, "新密码不能与当前密码相同");
        }
        jdbc.sql("UPDATE campus_account SET password_hash = ? WHERE user_id = ?")
                .params(encoder.encode(password), id).update();
        int updated = jdbc.sql("""
                UPDATE campus_account_access SET session_version = session_version + 1 WHERE user_id = ?
                """).param(id).update();
        if (updated == 0) {
            // Legacy students without an access row authenticate with version zero.
            jdbc.sql("""
                    INSERT INTO campus_account_access (user_id, account_role, enabled, session_version)
                    VALUES (?, 'student', TRUE, 1)
                    """).param(id).update();
        }
    }
}
