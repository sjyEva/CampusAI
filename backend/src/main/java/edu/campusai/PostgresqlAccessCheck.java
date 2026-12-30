package edu.campusai;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@Profile("postgresql")
@DependsOnDatabaseInitialization
final class PostgresqlAccessCheck implements InitializingBean {

    // PostgreSQL also requires UPDATE for the tables locked with SELECT ... FOR UPDATE.
    private static final String CHECK_SQL = """
            WITH required(table_name, privileges) AS (
                VALUES
                    ('campus_account',             'SELECT,INSERT,UPDATE'),
                    ('campus_account_access',      'SELECT,INSERT,UPDATE'),
                    ('campus_course',              'SELECT,INSERT,UPDATE,DELETE'),
                    ('campus_course_chapter',      'SELECT,INSERT,UPDATE,DELETE'),
                    ('campus_course_enrollment',   'SELECT,INSERT,UPDATE,DELETE'),
                    ('campus_course_invitation',   'SELECT,INSERT,UPDATE,DELETE'),
                    ('campus_course_visit',        'SELECT,INSERT'),
                    ('campus_material_favorite',   'SELECT,INSERT,DELETE'),
                    ('campus_material_visit',      'SELECT,INSERT'),
                    ('campus_practice',            'SELECT,INSERT,UPDATE,DELETE'),
                    ('campus_practice_item',       'SELECT,INSERT,UPDATE'),
                    ('campus_qa_record',           'SELECT,INSERT,UPDATE'),
                    ('campus_study_memory',        'SELECT,INSERT,UPDATE'),
                    ('campus_question',            'SELECT,INSERT,UPDATE,DELETE'),
                    ('rag_chunk',                  'SELECT,INSERT,DELETE'),
                    ('rag_chunk_location',         'SELECT,INSERT'),
                    ('rag_material',               'SELECT,INSERT,UPDATE,DELETE'),
                    ('rag_material_chapter',       'SELECT,INSERT,DELETE'),
                    ('rag_material_first_page',    'SELECT,INSERT,DELETE'),
                    ('rag_material_terms',         'SELECT,INSERT')
            ), checks AS (
                SELECT CASE
                    WHEN ns.oid IS NULL THEN 'schema campusai is missing'
                    WHEN NOT pg_catalog.has_schema_privilege(ns.oid, 'USAGE') THEN 'schema campusai requires USAGE'
                    WHEN tbl.oid IS NULL THEN req.table_name || ' is missing'
                    WHEN NOT pg_catalog.has_table_privilege(tbl.oid, needed.privilege)
                        THEN req.table_name || ' requires ' || needed.privilege
                END AS problem
                FROM required req
                LEFT JOIN pg_catalog.pg_namespace ns ON ns.nspname = 'campusai'
                LEFT JOIN pg_catalog.pg_class tbl
                    ON tbl.relnamespace = ns.oid AND tbl.relname = req.table_name AND tbl.relkind IN ('r', 'p')
                CROSS JOIN LATERAL pg_catalog.unnest(pg_catalog.string_to_array(req.privileges, ','))
                    AS needed(privilege)
                WHERE (req.table_name <> 'campus_study_memory' OR :memoryEnabled)
                  AND (req.table_name <> 'rag_material_terms' OR :termsEnabled)
            )
            SELECT DISTINCT problem FROM checks WHERE problem IS NOT NULL ORDER BY problem
            """;

    private final JdbcClient jdbc;
    private final boolean studyTools;
    private final boolean autoTerms;

    PostgresqlAccessCheck(JdbcClient jdbc, @Value("${campusai.rag.study-tools:false}") boolean studyTools,
                          @Value("${campusai.rag.auto-terms:false}") boolean autoTerms) {
        this.jdbc = jdbc;
        this.studyTools = studyTools;
        this.autoTerms = autoTerms;
    }

    @Override
    public void afterPropertiesSet() {
        var problems = jdbc.sql(CHECK_SQL).param("memoryEnabled", studyTools)
                .param("termsEnabled", autoTerms).query(String.class).list();
        if (!problems.isEmpty()) {
            throw new IllegalStateException("PostgreSQL startup check failed: " + String.join("; ", problems)
                    + ". Verify CAMPUSAI_JDBC_USERNAME and apply any missing database migrations separately.");
        }
    }
}
