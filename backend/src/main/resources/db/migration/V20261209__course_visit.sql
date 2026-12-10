CREATE TABLE IF NOT EXISTS campus_course_visit (
    course_id BIGINT NOT NULL,
    student_username VARCHAR(50) NOT NULL,
    event_id VARCHAR(64) NOT NULL,
    entered_at BIGINT NOT NULL,
    PRIMARY KEY (event_id),
    FOREIGN KEY (course_id) REFERENCES campus_course(id) ON DELETE CASCADE
);
