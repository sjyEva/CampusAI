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
