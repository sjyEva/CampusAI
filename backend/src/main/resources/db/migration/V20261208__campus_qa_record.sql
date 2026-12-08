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
