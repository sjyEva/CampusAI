-- Run as the table owner on an existing CampusAI PostgreSQL database before deploying this backend.
CREATE TABLE IF NOT EXISTS campusai.rag_material_first_page (
    material_id VARCHAR(36) PRIMARY KEY,
    version INT NOT NULL,
    jpeg BYTEA NOT NULL,
    FOREIGN KEY (material_id) REFERENCES campusai.rag_material(id) ON DELETE CASCADE
);
