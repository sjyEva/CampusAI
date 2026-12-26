"""Replay the 18-table upgrade for study memory and material terms on loopback only."""
import argparse
import os
import re
import runpy
import secrets
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "backend/src/main/resources"
PG = runpy.run_path(str(ROOT / "scripts/verify-postgres-runtime.py"))
MIGRATE = (ROOT / "backend/deploy/postgresql-study-memory.sql").read_text(encoding="utf-8")
MIGRATE_TERMS = (ROOT / "backend/deploy/postgresql-material-terms.sql").read_text(encoding="utf-8")
RAG = "/campusai/courses/2/rag/"
OWNER = PG["OWNER"]


def verify(work, jar):
    tools = {k: os.environ[k] for k in (
        "PATH", "HOME", "TEMP", "TMP", "JAVA_HOME", "SYSTEMROOT", "COMSPEC", "WINDIR",
        "LOCALAPPDATA", "APPDATA", "USERPROFILE", "LANG") if k in os.environ}
    tools["PGCLIENTENCODING"] = "UTF8"
    port = str(PG["free_port"]())
    cluster = work / "postgres"
    subprocess.run(["initdb", "-D", str(cluster), "-U", "postgres", "--auth=trust", "--no-locale",
                    "--encoding=UTF8"], env=tools, check=True, stdout=subprocess.DEVNULL)
    if os.name != "nt":
        with (cluster / "postgresql.auto.conf").open("a", encoding="utf-8") as conf:
            conf.write("\nunix_socket_directories = ''\n")
    ctl = ["pg_ctl", "-D", str(cluster), "-w"]
    subprocess.run(ctl + ["-l", str(work / "pg.log"), "-o", f"-p {port} -h 127.0.0.1", "start"],
                   env=tools, check=True, stdout=subprocess.DEVNULL)

    def sql(statement, *, admin=False, expected_error=None):
        result = subprocess.run(["psql", "-X", "-Aqt", "-v", "ON_ERROR_STOP=1", "-h", "127.0.0.1",
                                 "-p", port, "-U", "postgres" if admin else OWNER, "-d", "postgres"],
                                input="SET search_path=campusai;\n" + statement, encoding="utf-8",
                                errors="replace", env=tools, capture_output=True)
        if expected_error:
            assert result.returncode and expected_error in result.stderr, result.stderr
        elif result.returncode:
            raise RuntimeError(result.stderr)
        return result.stdout.strip()

    try:
        sql(f"CREATE ROLE {OWNER} LOGIN; CREATE SCHEMA campusai AUTHORIZATION {OWNER};"
            "CREATE ROLE anon; CREATE ROLE authenticated;", admin=True)
        baseline = (RES / "db/postgresql/schema.sql").read_text(encoding="utf-8")
        # Reconstruct the pre-feature schema, never seed or copy a shared database.
        baseline, removed = re.subn(
            r"CREATE TABLE IF NOT EXISTS (?:campus_study_memory|rag_material_terms) \(.*?\n\);",
            "", baseline, flags=re.S)
        tables = re.findall(r"CREATE TABLE IF NOT EXISTS (\w+) ", baseline)
        assert removed == 2 and len(tables) == 18
        sql(baseline)
        sql("""
            INSERT INTO campus_course VALUES(2,'SE101','软件工程','本地验证','teacher');
            INSERT INTO campus_course_chapter VALUES(201,2,'需求分析',1);
            INSERT INTO campus_account(user_id,username) VALUES(60,'local_learner');
            INSERT INTO campus_course_enrollment VALUES(2,'student'),(2,'student2'),(2,'local_learner');
            INSERT INTO campus_course_invitation VALUES(2,'offline-check');
            INSERT INTO rag_material(id,course_id,filename,content,sha256,parse_status,published,version,parser_version)
              VALUES ('00000000-0000-4000-8000-000000000001',2,'需求分析.txt',
                convert_to('旧课件','UTF8'),repeat('a',64),'READY',true,1,'test');
            INSERT INTO rag_material_chapter VALUES ('00000000-0000-4000-8000-000000000001',201);
            INSERT INTO rag_chunk(id, material_id,version,ordinal,text,paragraph_start,paragraph_end)
              VALUES ('00000000-0000-4000-8000-000000000002','00000000-0000-4000-8000-000000000001',1,1,
                '验收标准是用来判断软件需求是否得到满足的可验证条件。验收标准应当写明输入条件、执行操作和可观察的预期结果。边界值分析通过选择输入范围边界及其相邻值来检查程序是否正确处理临界条件。等价类划分把预期行为相同的输入归为一组，从各组中选择代表性的测试数据。回归测试用于检查修改是否引入新的缺陷。',1,1);
            INSERT INTO campus_material_favorite VALUES ('student','00000000-0000-4000-8000-000000000001');
            INSERT INTO campus_qa_record(question_id,course_id,student_user_id,question,original_status,result_json)
              SELECT gen_random_uuid()::text,2,id,'验收标准是什么？','no_evidence','{}' FROM (VALUES(3),(4),(60)) q(id);
            INSERT INTO campus_practice VALUES ('old-session',2,'student',201,'需求分析',1000,1,1);
        """)
        def snapshot():
            return sql(" UNION ALL ".join(
                f"SELECT '{name}', coalesce(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t))::text,'[]') FROM {name} t"
                for name in tables) + " ORDER BY 1")
        sql("CREATE TABLE campus_study_memory (placeholder int); INSERT INTO campus_study_memory VALUES(11);")
        sql(MIGRATE, expected_error="Incompatible campus_study_memory")
        assert sql("SELECT placeholder FROM campus_study_memory") == "11"
        sql(f"CREATE SCHEMA fixtures AUTHORIZATION {OWNER}", admin=True)
        sql("ALTER TABLE campus_study_memory SET SCHEMA fixtures")
        # A structurally similar relation without cascading deletion is unsafe.
        sql("""
            CREATE TABLE rag_material_terms (
                first_chunk_id VARCHAR(36) PRIMARY KEY REFERENCES rag_chunk(id),
                terms_json TEXT NOT NULL
            );
            INSERT INTO rag_material_terms SELECT id, '[]' FROM rag_chunk;
        """)
        sql(MIGRATE_TERMS, expected_error="Incompatible rag_material_terms")
        assert sql("SELECT terms_json FROM rag_material_terms") == "[]"
        # Remove the deliberate NO ACTION reference before testing real cascades.
        sql("ALTER TABLE rag_material_terms SET SCHEMA fixtures; DELETE FROM fixtures.rag_material_terms;")
        print("PASS incompatible memory and non-cascading terms tables rejected and preserved")
        password = secrets.token_urlsafe(24)
        app = {**tools, "CAMPUSAI_ADDRESS": "127.0.0.1", "CAMPUSAI_JDBC_USERNAME": OWNER,
               "CAMPUSAI_JDBC_URL": f"jdbc:postgresql://127.0.0.1:{port}/postgres", "CAMPUSAI_JDBC_PASSWORD": "",
               "SPRING_PROFILES_ACTIVE": "postgresql", "SPRING_SQL_INIT_MODE": "never",
               "CAMPUSAI_DEV_PASSWORD": password, "CAMPUSAI_RAG_STUDY_TOOLS": "false",
               "CAMPUSAI_RAG_AUTO_TERMS": "false"}
        def request(url, token, path, body=None):
            reply = PG["http"](url, RAG + path, body, token)
            assert reply["code"] == 200, (path, reply.get("code"), reply.get("msg"))
            return reply["data"]

        with PG["java_backend"](jar, app, work / "disabled.log") as (proc, url):
            assert PG["outcome"](proc, url) == "ready"
            student = PG["token"](url, "student", password)
            teacher = PG["token"](url, "teacher", password)
            assert not request(url, student, "capabilities").get("studyTools")
            assert request(url, teacher, "teaching-weekly", {})["topics"][0]["people"] == 3
        print("PASS old schema without memory or terms, teacher weekly independent of student switch")
        app["CAMPUSAI_RAG_STUDY_TOOLS"] = "true"
        PG["expect_start"](jar, app, work / "missing.log", ("campus_study_memory is missing",))
        print("PASS enabling before migration rejected")
        before = snapshot()
        sql(MIGRATE)
        assert sql("SELECT count(*) FROM campus_study_memory") == "0"
        assert before == snapshot()
        print("PASS memory migration, original 18 tables identical")
        app["CAMPUSAI_RAG_AUTO_TERMS"] = "true"
        PG["expect_start"](jar, app, work / "missing-terms.log", ("rag_material_terms is missing",))
        # Use a separate DDL owner to verify the runtime grants, not just object ownership.
        sql(MIGRATE_TERMS, admin=True)
        assert sql("SELECT count(*) FROM rag_material_terms") == "0"
        assert sql("SELECT count(*) FROM pg_tables WHERE schemaname='campusai'") == "20"
        assert before == snapshot()
        sql("GRANT SELECT (terms_json) ON rag_material_terms TO anon", admin=True)
        sql(MIGRATE_TERMS, admin=True, expected_error="Unexpected client privileges")
        sql("REVOKE SELECT (terms_json) ON rag_material_terms FROM anon", admin=True)
        assert sql("""
            SELECT has_table_privilege('rag_material_terms', 'SELECT')
               AND has_table_privilege('rag_material_terms', 'INSERT')
               AND NOT has_table_privilege('rag_material_terms', 'UPDATE,DELETE')
        """) == "t"
        sql("""INSERT INTO rag_material_terms
               SELECT id, '[{"abbreviation":"RT","chinese":"回归测试","english":"Regression Testing"}]'
               FROM rag_chunk""")
        aliases = sql("SELECT first_chunk_id, terms_json FROM rag_material_terms")
        assert "回归测试" in aliases
        for table in ("rag_chunk", "rag_material"):
            assert sql(f"BEGIN; DELETE FROM {table}; SELECT count(*) FROM rag_material_terms; ROLLBACK;") == "0"
        print("PASS terms migration, runtime grants, client privilege rejection and both cascades")
        with PG["java_backend"](jar, app, work / "enabled.log") as (proc, url):
            assert PG["outcome"](proc, url) == "ready"
            student = PG["token"](url, "student", password)
            assert request(url, student, "capabilities")["studyTools"]
            assert request(url, student, "study/notes", {})["notes"]
            assert request(url, student, "study/quiz", {})["questions"]
            saved = request(url, student, "study/memory", {"action":"enable","revision":0})
            request(url, student, "study/memory", {"action":"save","kind":"goal","text":"复习需求",
                                                    "revision":saved["revision"]})
            other = PG["token"](url, "student2", password)
            assert not request(url, other, "study/memory", {"action":"read"})["items"]
        print("PASS student capabilities, notes, quiz, memory, student isolation")
        sql(MIGRATE)
        sql(MIGRATE_TERMS, admin=True)
        assert sql("SELECT first_chunk_id, terms_json FROM rag_material_terms") == aliases
        assert before == snapshot()
        with PG["java_backend"](jar, app, work / "restart.log") as (proc, url):
            assert PG["outcome"](proc, url) == "ready"
            student = PG["token"](url, "student", password)
            assert request(url, student, "study/memory", {"action":"read"})["goal"] == "复习需求"
            teacher = PG["token"](url, "teacher", password)
            assert request(url, teacher, "teaching-weekly", {})["topics"][0]["people"] == 3
        assert before == snapshot()
        print("PASS repeated migrations and restart, original 18 tables, terms, memory and teacher topics preserved")
    finally:
        subprocess.run(ctl + ["-m","fast","stop"], env=tools, check=True, stdout=subprocess.DEVNULL)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("work", type=Path)
    parser.add_argument("--jar", type=Path, required=True)
    args = parser.parse_args()
    dest = args.work.resolve()
    if dest.is_relative_to(ROOT) or not __debug__:
        parser.error("use a new external directory and enable assertions")
    dest.mkdir()
    verify(dest, args.jar.resolve(strict=True))
