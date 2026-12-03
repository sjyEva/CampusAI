-- Manual additive migration for environments with spring.sql.init.mode=never.
CREATE TABLE IF NOT EXISTS campus_account (
    user_id BIGINT PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    nickname VARCHAR(20),
    password_hash VARCHAR(60)
);

-- Reserve the existing fixture identities, including the QA-only teacher.
-- Fixture passwords still come from the environment. An existing nickname survives startup.
INSERT IGNORE INTO campus_account (user_id, username)
VALUES (1, 'admin'), (2, 'teacher'), (3, 'student'), (4, 'student2'), (5, 'teacher2');
