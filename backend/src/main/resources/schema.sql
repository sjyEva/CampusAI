CREATE TABLE IF NOT EXISTS campus_account (
    user_id BIGINT PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    nickname VARCHAR(20),
    password_hash VARCHAR(60)
);

-- Reserve the fixture identities before account initialization fills missing credentials.
INSERT IGNORE INTO campus_account (user_id, username)
VALUES (1, 'admin'), (2, 'teacher'), (3, 'student'), (4, 'student2'), (5, 'teacher2');

-- Missing access rows leave existing registered users enabled as students.
CREATE TABLE IF NOT EXISTS campus_account_access (
    user_id BIGINT PRIMARY KEY,
    account_role VARCHAR(10) NOT NULL CHECK (account_role IN ('student', 'teacher', 'admin')),
    enabled BOOLEAN NOT NULL,
    session_version BIGINT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES campus_account(user_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS campus_course (
    id BIGINT PRIMARY KEY,
    course_code VARCHAR(20) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    description VARCHAR(400) NOT NULL,
    teacher_username VARCHAR(50) NOT NULL
);

CREATE TABLE IF NOT EXISTS campus_course_enrollment (
    course_id BIGINT NOT NULL,
    student_username VARCHAR(50) NOT NULL,
    PRIMARY KEY (course_id, student_username),
    FOREIGN KEY (course_id) REFERENCES campus_course(id)
);

CREATE TABLE IF NOT EXISTS campus_course_chapter (
    id BIGINT PRIMARY KEY,
    course_id BIGINT NOT NULL,
    title VARCHAR(120) NOT NULL,
    sort_order INT NOT NULL,
    FOREIGN KEY (course_id) REFERENCES campus_course(id)
);

-- E's module-owned ingestion adapter. B may call RagMaterialService from its
-- material lifecycle; do not maintain a second independent published flag.
CREATE TABLE IF NOT EXISTS rag_material (
    id VARCHAR(36) PRIMARY KEY,
    course_id BIGINT NOT NULL,
    filename VARCHAR(180) NOT NULL,
    content LONGBLOB NOT NULL,
    sha256 VARCHAR(64) NOT NULL,
    parse_status VARCHAR(20) NOT NULL,
    published BOOLEAN NOT NULL DEFAULT FALSE,
    version INT NOT NULL,
    parser_version VARCHAR(30) NOT NULL,
    error_message VARCHAR(300),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (course_id) REFERENCES campus_course(id)
);

CREATE TABLE IF NOT EXISTS rag_material_first_page (
    material_id VARCHAR(36) PRIMARY KEY,
    version INT NOT NULL,
    jpeg MEDIUMBLOB NOT NULL,
    FOREIGN KEY (material_id) REFERENCES rag_material(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS campus_course_invitation (
    course_id BIGINT PRIMARY KEY,
    join_code VARCHAR(32) NOT NULL UNIQUE,
    FOREIGN KEY (course_id) REFERENCES campus_course(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS campus_material_favorite (
    student_username VARCHAR(50) NOT NULL,
    material_id VARCHAR(36) NOT NULL,
    PRIMARY KEY (student_username, material_id),
    FOREIGN KEY (material_id) REFERENCES rag_material(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS rag_chunk (
    id VARCHAR(36) PRIMARY KEY,
    material_id VARCHAR(36) NOT NULL,
    version INT NOT NULL,
    ordinal INT NOT NULL,
    text TEXT NOT NULL,
    page_number INT,
    paragraph_start INT,
    paragraph_end INT,
    heading VARCHAR(700),
    UNIQUE (material_id, version, ordinal),
    FOREIGN KEY (material_id) REFERENCES rag_material(id) ON DELETE CASCADE
);

-- Additive extension: existing PDF/DOCX/TXT chunks need no migration or rewrite.
-- Both H2 and MySQL cascade location deletion with the owning chunk.
CREATE TABLE IF NOT EXISTS rag_chunk_location (
    chunk_id VARCHAR(36) PRIMARY KEY,
    slide_number INT,
    sheet_name VARCHAR(255),
    cell_range VARCHAR(64),
    FOREIGN KEY (chunk_id) REFERENCES rag_chunk(id) ON DELETE CASCADE
);

-- One alias set per parsed material. Removing its first chunk invalidates the aliases.
CREATE TABLE IF NOT EXISTS rag_material_terms (
    first_chunk_id VARCHAR(36) PRIMARY KEY,
    terms_json TEXT NOT NULL,
    FOREIGN KEY (first_chunk_id) REFERENCES rag_chunk(id) ON DELETE CASCADE
);

-- Additive week-two metadata: old materials keep their UUID, version and sources.
-- A chapter may only be assigned through the service after checking course ownership.
-- Chapter deletion removes its materials and questions in the same transaction.
CREATE TABLE IF NOT EXISTS rag_material_chapter (
    material_id VARCHAR(36) PRIMARY KEY,
    chapter_id BIGINT NOT NULL,
    FOREIGN KEY (material_id) REFERENCES rag_material(id) ON DELETE CASCADE,
    FOREIGN KEY (chapter_id) REFERENCES campus_course_chapter(id)
);

CREATE TABLE IF NOT EXISTS campus_qa_record (
    question_id VARCHAR(36) PRIMARY KEY,
    course_id BIGINT NOT NULL,
    student_user_id BIGINT NOT NULL,
    request_id VARCHAR(36),
    question VARCHAR(500) NOT NULL,
    original_status VARCHAR(20) NOT NULL,
    result_json MEDIUMTEXT NOT NULL,
    feedback VARCHAR(10),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (course_id, student_user_id, request_id),
    INDEX qa_course_created (course_id, created_at, question_id),
    INDEX qa_student_created (course_id, student_user_id, created_at, question_id),
    FOREIGN KEY (course_id) REFERENCES campus_course(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS campus_question (
    id VARCHAR(36) PRIMARY KEY,
    course_id BIGINT NOT NULL,
    chapter_id BIGINT,
    content TEXT NOT NULL,
    FOREIGN KEY (course_id) REFERENCES campus_course(id),
    FOREIGN KEY (chapter_id) REFERENCES campus_course_chapter(id)
);

CREATE TABLE IF NOT EXISTS campus_practice (
    id VARCHAR(36) PRIMARY KEY,
    course_id BIGINT NOT NULL,
    student_username VARCHAR(50) NOT NULL,
    chapter_id BIGINT,
    chapter_title VARCHAR(120) NOT NULL,
    submitted_at BIGINT,
    correct_count INT,
    question_count INT NOT NULL,
    FOREIGN KEY (course_id) REFERENCES campus_course(id)
);

CREATE TABLE IF NOT EXISTS campus_practice_item (
    practice_id VARCHAR(36) NOT NULL,
    question_id VARCHAR(36) NOT NULL,
    chapter_title VARCHAR(120),
    content TEXT NOT NULL,
    correct_index INT NOT NULL,
    selected_index INT,
    PRIMARY KEY (practice_id, question_id),
    FOREIGN KEY (practice_id) REFERENCES campus_practice(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS campus_course_visit (
    course_id BIGINT NOT NULL,
    student_username VARCHAR(50) NOT NULL,
    event_id VARCHAR(64) NOT NULL,
    entered_at BIGINT NOT NULL,
    PRIMARY KEY (event_id),
    FOREIGN KEY (course_id) REFERENCES campus_course(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS campus_material_visit (
    material_id VARCHAR(36) NOT NULL,
    student_username VARCHAR(50) NOT NULL,
    action_type VARCHAR(10) NOT NULL,
    event_id VARCHAR(64) NOT NULL,
    visited_at BIGINT NOT NULL,
    PRIMARY KEY (material_id, student_username, action_type, event_id),
    FOREIGN KEY (material_id) REFERENCES rag_material(id) ON DELETE CASCADE
);

-- Private opt-in state, one bounded document per student/course. CAS revisions survive clearing.
CREATE TABLE IF NOT EXISTS campus_study_memory (
    course_id BIGINT NOT NULL REFERENCES campus_course(id) ON DELETE CASCADE,
    student_user_id BIGINT NOT NULL REFERENCES campus_account(user_id) ON DELETE CASCADE,
    revision BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL,
    items_json TEXT NOT NULL,
    PRIMARY KEY (course_id, student_user_id)
);
