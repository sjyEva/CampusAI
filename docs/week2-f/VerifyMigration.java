import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Set;
import org.h2.tools.RunScript;

/** Verifies deployment SQL against a disposable, initially empty QA database. */
class VerifyMigration {
    static void runSql(Connection connection, Path sql) throws Exception {
        try (Reader reader = Files.newBufferedReader(sql)) {
            RunScript.execute(connection, reader);
        }
    }

    static void expect(Statement statement, String sql, int expected) throws Exception {
        try (ResultSet rows = statement.executeQuery(sql)) {
            if (!rows.next() || rows.getInt(1) != expected) {
                throw new AssertionError("Expected " + expected + " for " + sql);
            }
        }
    }

    static void restoreLegacyFixture(Connection connection, Statement statement, Path root) throws Exception {
        Path old = root.resolve("docs/week1-f/02_\u521d\u59cb\u5316\u4e0e\u6837\u4f8b");
        runSql(connection, old.resolve("schema.sql"));
        runSql(connection, old.resolve("data.sql"));
        statement.executeUpdate("""
                INSERT INTO rag_material (id, course_id, filename, content, sha256, parse_status,
                                          published, version, parser_version)
                VALUES ('legacy-f', 1, 'legacy.txt', X'4832',
                        'ae1a64d34d1c58553d436923cc6eb2386a63892c0bdd3f1a924eb7f7a30ae975',
                        'READY', TRUE, 3, 'fixture')
                """);
        statement.executeUpdate("""
                INSERT INTO rag_chunk (id, material_id, version, ordinal, text, paragraph_start, paragraph_end)
                VALUES ('legacy-chunk', 'legacy-f', 3, 1, 'H2', 1, 1)
                """);
        statement.executeUpdate("INSERT INTO campus_course_enrollment VALUES (2, 'legacy-student')");
    }

    static void verifyLegacyFixture(Statement statement) throws Exception {
        expect(statement, "SELECT COUNT(*) FROM campus_course_enrollment WHERE course_id=2 AND student_username='legacy-student'", 1);
        expect(statement, "SELECT COUNT(*) FROM rag_material WHERE id='legacy-f' AND course_id=1 AND version=3 AND published=TRUE AND content=X'4832'", 1);
        expect(statement, "SELECT COUNT(*) FROM rag_chunk WHERE id='legacy-chunk' AND material_id='legacy-f' AND version=3 AND text='H2' AND paragraph_start=1", 1);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !Set.of("new", "upgrade").contains(args[1])) {
            throw new IllegalArgumentException("VerifyMigration <release-repo> new|upgrade");
        }
        Path root = Path.of(args[0]);
        Path resources = root.resolve("backend/src/main/resources");
        Path materialChapterMigration = resources.resolve("db/migration/V20261127__rag_material_chapter.sql");
        Path courseBusinessMigration = resources.resolve("db/migration/V20261202__course_invitations_and_favorites.sql");
        Path accountMigration = resources.resolve("db/migration/V20261203__campus_account.sql");
        boolean hasMaterialChapters = Files.isRegularFile(materialChapterMigration);
        boolean hasBusinessMigration = Files.isRegularFile(courseBusinessMigration);
        boolean hasAccounts = Files.isRegularFile(accountMigration);
        boolean hasCourseBusiness = hasBusinessMigration || Files.isRegularFile(root.resolve(
                "backend/src/main/java/edu/campusai/course/MaterialFavorites.java"));
        int baseTables = 6 + (hasMaterialChapters ? 1 : 0) + (hasAccounts ? 1 : 0);
        int migrationTables = baseTables + (hasBusinessMigration ? 2 : 0);
        int expectedTables = baseTables + (hasCourseBusiness ? 2 : 0);
        boolean upgrade = args[1].equals("upgrade");
        try (Connection connection = DriverManager.getConnection(System.getenv("QA_JDBC_URL"),
                System.getenv("QA_JDBC_USER"), System.getenv("QA_JDBC_PASSWORD"));
             Statement statement = connection.createStatement()) {
            String engine = connection.getMetaData().getDatabaseProductName();
            String schema = engine.equals("MySQL") ? "DATABASE()" : "'PUBLIC'";
            String tableCount = "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=" + schema;
            expect(statement, tableCount, 0);
            if (upgrade) {
                restoreLegacyFixture(connection, statement, root);
                expect(statement, tableCount, 4);
            }
            for (int run = 1; run <= 2; run++) {
                if (upgrade) {
                    runSql(connection, root.resolve("docs/week2-f/01_week1_to_main.sql"));
                    if (run == 1) expect(statement, tableCount, 6);
                    if (hasMaterialChapters) runSql(connection, materialChapterMigration);
                    if (hasBusinessMigration) runSql(connection, courseBusinessMigration);
                    if (hasAccounts) runSql(connection, accountMigration);
                    expect(statement, tableCount, run == 1 ? migrationTables : expectedTables);
                }
                runSql(connection, resources.resolve("schema.sql"));
                runSql(connection, resources.resolve("data.sql"));
                expect(statement, tableCount, expectedTables);
                expect(statement, "SELECT COUNT(*) FROM campus_course", 2);
                expect(statement, "SELECT COUNT(*) FROM campus_course_enrollment", upgrade ? 3 : 2);
                expect(statement, "SELECT COUNT(*) FROM campus_course_chapter", 3);
                if (hasMaterialChapters) expect(statement, "SELECT COUNT(*) FROM rag_material_chapter", 0);
                if (hasAccounts) {
                    expect(statement, "SELECT COUNT(*) FROM campus_account", 5);
                    if (run == 1) {
                        statement.executeUpdate("UPDATE campus_account SET nickname='Migration check' WHERE username='student'");
                    }
                    expect(statement, "SELECT COUNT(*) FROM campus_account WHERE user_id=3 AND nickname='Migration check'", 1);
                }
                if (hasCourseBusiness) {
                    if (run == 1 && upgrade) {
                        statement.executeUpdate("INSERT INTO campus_course_invitation (course_id, join_code) VALUES (1, 'MIGRATION-CHECK')");
                        statement.executeUpdate("INSERT INTO campus_material_favorite (student_username, material_id) VALUES ('student', 'legacy-f')");
                    }
                    expect(statement, "SELECT COUNT(*) FROM campus_course_invitation WHERE course_id=1 AND join_code='MIGRATION-CHECK'", upgrade ? 1 : 0);
                    expect(statement, "SELECT COUNT(*) FROM campus_material_favorite WHERE student_username='student' AND material_id='legacy-f'", upgrade ? 1 : 0);
                }
                if (upgrade) verifyLegacyFixture(statement);
                System.out.printf("%s %s run=%d PASS tables=%d%n", engine, args[1], run, expectedTables);
            }
        }
    }
}
