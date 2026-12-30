-- Add to an existing CampusAI PostgreSQL database as the schema owner after backup.
-- No original material or chunk is updated. Existing files need no placeholders.
BEGIN;
SET LOCAL lock_timeout = '3s';
SET LOCAL statement_timeout = '30s';
SET LOCAL search_path = pg_catalog, campusai;

CREATE TABLE IF NOT EXISTS campusai.rag_material_terms (
    first_chunk_id VARCHAR(36) PRIMARY KEY,
    terms_json TEXT NOT NULL,
    FOREIGN KEY (first_chunk_id) REFERENCES campusai.rag_chunk(id) ON DELETE CASCADE
);

-- Reject an unrelated table or a foreign key that could retain obsolete aliases.
DO $verify$
DECLARE
    target CONSTANT regclass := 'campusai.rag_material_terms'::regclass;
    columns_found text[];
BEGIN
    SELECT array_agg(attname || ':' || format_type(atttypid,atttypmod)
                     || CASE WHEN attnotnull THEN '' ELSE '?' END ORDER BY attnum)
      INTO columns_found
      FROM pg_attribute WHERE attrelid=target AND attnum>0 AND NOT attisdropped;
    IF columns_found IS DISTINCT FROM ARRAY['first_chunk_id:character varying(36)','terms_json:text']
       OR NOT EXISTS (SELECT 1 FROM pg_class WHERE oid=target AND relkind='r')
       OR NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid=target AND contype='p'
                      AND conkey=ARRAY[1]::smallint[])
       OR NOT EXISTS (
            SELECT 1 FROM pg_constraint c JOIN pg_attribute a
              ON a.attrelid=c.confrelid AND c.confkey=ARRAY[a.attnum]
            WHERE c.conrelid=target AND c.contype='f' AND c.convalidated
              AND c.conkey=ARRAY[1]::smallint[] AND c.confrelid='campusai.rag_chunk'::regclass
              AND a.attname='id' AND c.confdeltype='c'
       ) THEN
        RAISE EXCEPTION 'Incompatible rag_material_terms structure. Stop and inspect existing table.';
    END IF;
    IF NOT has_schema_privilege('campusai_backend','campusai','USAGE') THEN
        RAISE EXCEPTION 'The CampusAI runtime role needs access to the private schema.';
    END IF;
END
$verify$;

REVOKE ALL ON TABLE campusai.rag_material_terms FROM PUBLIC;
GRANT SELECT, INSERT ON TABLE campusai.rag_material_terms TO campusai_backend;

-- Course-derived data is private, including when the project has custom default grants.
DO $privacy$
BEGIN
    IF EXISTS (
        SELECT 1 FROM pg_roles WHERE rolname IN ('anon','authenticated') AND (
            has_any_column_privilege(oid,'campusai.rag_material_terms','SELECT,INSERT,UPDATE,REFERENCES')
            OR has_table_privilege(oid,'campusai.rag_material_terms','DELETE,TRUNCATE,TRIGGER')
        )
    ) THEN
        RAISE EXCEPTION 'Unexpected client privileges on private material terms. Check default grants.';
    END IF;
END
$privacy$;
COMMIT;
