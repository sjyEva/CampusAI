package edu.campusai.auth;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminAccounts {
    private static final String MANAGED_ACCOUNTS = """
            SELECT a.user_id, a.username, COALESCE(a.nickname, a.username) AS nickname,
                   COALESCE(r.account_role, 'student') AS account_role, COALESCE(r.enabled, TRUE) AS enabled,
                   TRUE AS managed
            FROM campus_account a LEFT JOIN campus_account_access r ON r.user_id = a.user_id
            WHERE a.password_hash IS NOT NULL
            """;
    private static final RowMapper<AccountRow> ACCOUNT_ROW = (row, index) -> new AccountRow(
            row.getLong("user_id"), row.getString("username"), row.getString("nickname"),
            row.getString("account_role"), row.getBoolean("enabled"), row.getBoolean("managed"));

    private final DemoAccounts demos;
    private final JdbcClient jdbc;

    public AdminAccounts(DemoAccounts demos, JdbcClient jdbc) {
        this.demos = demos;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AccountPage list(String q, String role, Boolean enabled, int page, int pageSize) {
        var params = new ArrayList<>();
        var visible = new StringBuilder(" FROM (").append(MANAGED_ACCOUNTS);
        for (var account : demos.configuredAccounts()) {
            visible.append("""
                    UNION ALL SELECT ?, ?,
                        COALESCE((SELECT nickname FROM campus_account WHERE user_id = ?), ?),
                        ?, TRUE, FALSE
                    """);
            params.addAll(List.of(account.userId(), account.userName(), account.userId(), account.nickName(),
                    account.role()));
        }
        visible.append(") visible_accounts WHERE 1 = 1");
        if (!q.isEmpty()) {
            String term = "%" + q.toLowerCase(Locale.ROOT)
                    .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            visible.append(" AND (LOWER(username) LIKE ? ESCAPE '!' OR LOWER(nickname) LIKE ? ESCAPE '!')");
            params.addAll(List.of(term, term));
        }
        if (role != null) {
            visible.append(" AND account_role = ?");
            params.add(role);
        }
        if (enabled != null) {
            visible.append(" AND enabled = ?");
            params.add(enabled);
        }
        long total = jdbc.sql("SELECT COUNT(*)" + visible).params(params).query(Long.class).single();
        long offset = ((long) page - 1) * pageSize;
        if (offset >= total) {
            return new AccountPage(List.of(), page, pageSize, total);
        }
        params.addAll(List.of(pageSize, offset));
        var items = jdbc.sql("SELECT *" + visible + " ORDER BY user_id LIMIT ? OFFSET ?")
                .params(params).query(ACCOUNT_ROW).list();
        return new AccountPage(items, page, pageSize, total);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AccountRow change(String actor, long userId, String newRole, Boolean newEnabled) {
        if (demos.configuredAccounts().stream().anyMatch(account -> account.userId() == userId)) {
            throw new AccountChangeRejected(409, "演示账号由配置管理");
        }
        jdbc.sql("SELECT user_id FROM campus_account WHERE user_id = ? AND password_hash IS NOT NULL FOR UPDATE")
                .param(userId).query(Long.class).optional()
                .orElseThrow(() -> new AccountChangeRejected(404, "账号不存在"));
        var current = jdbc.sql(MANAGED_ACCOUNTS + " AND a.user_id = ?")
                .param(userId).query(ACCOUNT_ROW).single();
        if (current.userName().equals(actor)) {
            throw new AccountChangeRejected(409, "无法修改自己的角色或启用状态");
        }

        String role = newRole == null ? current.role() : newRole;
        boolean enabled = newEnabled == null ? current.enabled() : newEnabled;
        if (current.role().equals(role) && current.enabled() == enabled) {
            return current;
        }

        // Course assignment locks this same account row. A non-locking read here
        // avoids waiting on a course row while holding the prospective teacher's row.
        if ("teacher".equals(current.role()) && (!"teacher".equals(role) || !enabled)
                && jdbc.sql("SELECT EXISTS (SELECT 1 FROM campus_course WHERE teacher_username = ?)")
                .param(current.userName()).query(Boolean.class).single()) {
            throw new AccountChangeRejected(409, "请先将该教师负责的课程分配给其他教师");
        }

        int updated = jdbc.sql("""
                UPDATE campus_account_access SET account_role = ?, enabled = ?, session_version = session_version + 1
                WHERE user_id = ?
                """).params(role, enabled, userId).update();
        if (updated == 0) {
            jdbc.sql("""
                    INSERT INTO campus_account_access (user_id, account_role, enabled, session_version)
                    VALUES (?, ?, ?, 1)
                    """).params(userId, role, enabled).update();
        }
        return new AccountRow(userId, current.userName(), current.nickName(), role, enabled, true);
    }

    public record AccountRow(long userId, String userName, String nickName, String role,
                             boolean enabled, boolean managed) {
    }

    public record AccountPage(List<AccountRow> items, int page, int pageSize, long total) {
    }

    static class AccountChangeRejected extends RuntimeException {
        private final int code;

        AccountChangeRejected(int code, String message) {
            super(message);
            this.code = code;
        }

        int code() {
            return code;
        }
    }
}
