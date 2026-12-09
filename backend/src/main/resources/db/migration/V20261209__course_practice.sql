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
