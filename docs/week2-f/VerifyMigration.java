import java.nio.file.*;
import java.io.Reader;
import java.sql.*;
import java.util.Arrays;
import org.h2.tools.RunScript;

/** Exercise only on a newly created, empty QA database. Never targets an existing schema. */
class VerifyMigration {
    static void script(Connection c, Path sql) throws Exception {
        try (Reader r = Files.newBufferedReader(sql)) { RunScript.execute(c, r); }
    }
    static String query(Statement s, String sql) throws Exception {
        try (ResultSet r = s.executeQuery(sql)) {
            if (!r.next()) throw new AssertionError(sql);
            return r.getString(1);
        }
    }
    static void expect(Statement s, String sql, String expected) throws Exception {
        String actual = query(s, sql);
        if (!expected.equals(actual)) throw new AssertionError(sql+" -> "+actual+" expected "+expected);
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !Arrays.asList("new","upgrade").contains(args[1])) {
            throw new IllegalArgumentException("VerifyMigration <integration-repo> new|upgrade");
        }
        Path root=Path.of(args[0]);
        Path qa=root.resolve("docs/week2-f");
        Path old=root.resolve("docs/week1-f/02_\u521d\u59cb\u5316\u4e0e\u6837\u4f8b");
        Path res=root.resolve("backend/src/main/resources");
        boolean upgrade=args[1].equals("upgrade");
        try (Connection c=DriverManager.getConnection(System.getenv("QA_JDBC_URL"),
                System.getenv("QA_JDBC_USER"), System.getenv("QA_JDBC_PASSWORD")); Statement s=c.createStatement()) {
            boolean mysql=c.getMetaData().getDatabaseProductName().equals("MySQL");
            String tableCount="SELECT COUNT(*) FROM information_schema.tables WHERE table_schema="+(mysql?"DATABASE()":"'PUBLIC'");
            expect(s,tableCount,"0");
            if (upgrade) {
                script(c,old.resolve("schema.sql"));script(c,old.resolve("data.sql"));
                s.executeUpdate("INSERT INTO rag_material (id,course_id,filename,content,sha256,parse_status,published,version,parser_version) VALUES ('legacy-f',1,'legacy.txt',X'4832','ae1a64d34d1c58553d436923cc6eb2386a63892c0bdd3f1a924eb7f7a30ae975','READY',TRUE,3,'fixture')");
                s.executeUpdate("INSERT INTO rag_chunk(id,material_id,version,ordinal,text,paragraph_start,paragraph_end) VALUES('legacy-chunk','legacy-f',3,1,'H2',1,1)");
                s.executeUpdate("INSERT INTO campus_course_enrollment VALUES(2,'legacy-student')");
                expect(s,tableCount,"4");
            }
            for (int run=1;run<=2;run++) {
                if (upgrade) {
                    script(c,qa.resolve("01_week1_to_main.sql"));
                    script(c,res.resolve("db/migration/V20261127__rag_material_chapter.sql"));
                }
                script(c,res.resolve("schema.sql"));script(c,res.resolve("data.sql"));
                expect(s,tableCount,"7");
                expect(s,"SELECT COUNT(*) FROM campus_course","2");
                expect(s,"SELECT COUNT(*) FROM campus_course_enrollment",upgrade?"3":"2");
                expect(s,"SELECT COUNT(*) FROM campus_course_chapter","3");
                expect(s,"SELECT COUNT(*) FROM rag_material_chapter","0");
                if (upgrade) {
                    expect(s,"SELECT COUNT(*) FROM campus_course_enrollment WHERE course_id=2 AND student_username='legacy-student'","1");
                    expect(s,"SELECT COUNT(*) FROM rag_material WHERE id='legacy-f' AND course_id=1 AND version=3 AND published=TRUE AND content=X'4832'","1");
                    expect(s,"SELECT COUNT(*) FROM rag_chunk WHERE id='legacy-chunk' AND material_id='legacy-f' AND version=3 AND text='H2' AND paragraph_start=1","1");
                }
                System.out.println(c.getMetaData().getDatabaseProductName()+" "+args[1]+" run="+run+" PASS tables=7");
            }
        }
    }
}
