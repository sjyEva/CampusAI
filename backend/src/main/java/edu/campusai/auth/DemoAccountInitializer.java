package edu.campusai.auth;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class DemoAccountInitializer implements SmartInitializingSingleton {
    private final JdbcClient jdbc;
    private final DemoAccounts demos;

    DemoAccountInitializer(JdbcClient jdbc, DemoAccounts demos) {
        this.jdbc = jdbc;
        this.demos = demos;
    }

    @Override
    @Transactional
    public void afterSingletonsInstantiated() {
        for (var account : demos.configuredAccounts()) {
            var existing = jdbc.sql("""
                    SELECT password_hash, nickname FROM campus_account WHERE user_id = ? AND username = ? FOR UPDATE
                    """).params(account.userId(), account.userName())
                    .query((row, index) -> new ExistingAccount(row.getString("password_hash"), row.getString("nickname")))
                    .optional()
                    .orElseThrow(() -> new IllegalStateException("Missing reserved account " + account.userName()
                            + " with ID " + account.userId() + ". Apply the account initialization SQL."));
            jdbc.sql("""
                    INSERT INTO campus_account_access (user_id, account_role, enabled, session_version)
                    SELECT ?, ?, TRUE, 0
                    WHERE NOT EXISTS (SELECT 1 FROM campus_account_access WHERE user_id = ?)
                    """).params(account.userId(), account.role(), account.userId()).update();
            String hash = existing.passwordHash();
            if (hash != null) {
                demos.checkExistingPassword(account.userName(), hash);
            }
            if (hash == null || existing.nickname() == null) {
                jdbc.sql("""
                        UPDATE campus_account SET password_hash = COALESCE(password_hash, ?),
                            nickname = COALESCE(nickname, ?) WHERE user_id = ?
                        """).params(hash == null ? demos.initialPasswordHash(account.userName()) : hash,
                                account.nickName(), account.userId())
                        .update();
            }
        }
    }

    private record ExistingAccount(String passwordHash, String nickname) {
    }
}
