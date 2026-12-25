-- Existing CampusAI PostgreSQL only. Run as the schema owner after a verified backup.
-- Do not run schema.sql / data.sql or enable Spring SQL initialization on this database.
BEGIN;
SET LOCAL lock_timeout = '3s';
SET LOCAL statement_timeout = '30s';
SET LOCAL search_path = pg_catalog, campusai;

CREATE TABLE IF NOT EXISTS campusai.campus_study_memory (
    course_id BIGINT NOT NULL REFERENCES campusai.campus_course(id) ON DELETE CASCADE,
    student_user_id BIGINT NOT NULL REFERENCES campusai.campus_account(user_id) ON DELETE CASCADE,
    revision BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL,
    items_json TEXT NOT NULL,
    PRIMARY KEY (course_id, student_user_id)
);

-- IF NOT EXISTS alone would silently accept a different object with the same name.
DO $verify$
DECLARE
    target CONSTANT regclass := 'campusai.campus_study_memory'::regclass;
    columns_found text[];
BEGIN
    SELECT array_agg(attname || ':' || format_type(atttypid,atttypmod)
                     || CASE WHEN attnotnull THEN '' ELSE '?' END ORDER BY attnum)
      INTO columns_found
      FROM pg_attribute WHERE attrelid=target AND attnum>0 AND NOT attisdropped;
    IF columns_found IS DISTINCT FROM ARRAY['course_id:bigint','student_user_id:bigint',
                                          'revision:bigint','enabled:boolean','items_json:text']
       OR NOT EXISTS (SELECT 1 FROM pg_class WHERE oid=target AND relkind='r')
       OR NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid=target AND contype='p'
                      AND conkey=ARRAY[1,2]::smallint[]) THEN
        RAISE EXCEPTION 'Incompatible campus_study_memory structure. Stop and inspect existing table.';
    END IF;
    IF EXISTS (
        SELECT 1 FROM (VALUES (1,'campusai.campus_course'::regclass,'id'),
                              (2,'campusai.campus_account'::regclass,'user_id')) AS expected(pos,parent,col)
        WHERE NOT EXISTS (
            SELECT 1 FROM pg_constraint c JOIN pg_attribute a
              ON a.attrelid=c.confrelid AND c.confkey=ARRAY[a.attnum]
            WHERE c.conrelid=target AND c.contype='f' AND c.convalidated
              AND c.conkey=ARRAY[expected.pos]::smallint[] AND c.confrelid=expected.parent
              AND a.attname=expected.col AND c.confdeltype='c'
        )
    ) THEN
        RAISE EXCEPTION 'Unexpected course/student references. No automatic repairs will be made.';
    END IF;
    IF NOT has_schema_privilege('campusai_backend','campusai','USAGE') THEN
        RAISE EXCEPTION 'The CampusAI runtime role needs access to the private schema.';
    END IF;
END
$verify$;

REVOKE ALL ON TABLE campusai.campus_study_memory FROM PUBLIC;
GRANT SELECT, INSERT, UPDATE ON TABLE campusai.campus_study_memory TO campusai_backend;

-- Do not silently expose private study data via inherited Supabase client privileges.
DO $privacy$
BEGIN
    IF EXISTS (
        SELECT 1 FROM pg_roles WHERE rolname IN ('anon','authenticated')
          AND has_table_privilege(oid,'campusai.campus_study_memory','SELECT,INSERT,UPDATE,DELETE')
    ) THEN
        RAISE EXCEPTION 'Unexpected client privileges on private study memory. Check default grants.';
    END IF;
END
$privacy$;
COMMIT;
