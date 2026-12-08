-- Apply after V20261203__campus_account.sql when SQL initialization is disabled.
-- An existing account with no access row remains an enabled student at session version zero.
CREATE TABLE IF NOT EXISTS campus_account_access (
    user_id BIGINT PRIMARY KEY,
    account_role VARCHAR(10) NOT NULL CHECK (account_role IN ('student', 'teacher', 'admin')),
    enabled BOOLEAN NOT NULL,
    session_version BIGINT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES campus_account(user_id) ON DELETE CASCADE
);
