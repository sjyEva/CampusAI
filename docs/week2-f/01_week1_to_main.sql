-- Additive migration from F's four-table baseline. Follow with the release data.sql.
CREATE TABLE IF NOT EXISTS campus_course_chapter (
    id BIGINT PRIMARY KEY,
    course_id BIGINT NOT NULL,
    title VARCHAR(120) NOT NULL,
    sort_order INT NOT NULL,
    FOREIGN KEY (course_id) REFERENCES campus_course(id)
);

CREATE TABLE IF NOT EXISTS rag_chunk_location (
    chunk_id VARCHAR(36) PRIMARY KEY,
    slide_number INT,
    sheet_name VARCHAR(255),
    cell_range VARCHAR(64),
    FOREIGN KEY (chunk_id) REFERENCES rag_chunk(id) ON DELETE CASCADE
);
