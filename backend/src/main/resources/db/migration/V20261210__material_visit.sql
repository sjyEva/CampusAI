CREATE TABLE IF NOT EXISTS campus_material_visit (
    material_id VARCHAR(36) NOT NULL,
    student_username VARCHAR(50) NOT NULL,
    action_type VARCHAR(10) NOT NULL,
    event_id VARCHAR(64) NOT NULL,
    visited_at BIGINT NOT NULL,
    PRIMARY KEY (material_id, student_username, action_type, event_id),
    FOREIGN KEY (material_id) REFERENCES rag_material(id) ON DELETE CASCADE
);
