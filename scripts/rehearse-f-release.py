"""Run a clean local PostgreSQL installation, fixture acceptance and recovery drill.

Requires Python 3.11+, requests, psycopg 3, Java 17, PostgreSQL command line tools
and a freshly packaged backend JAR. Run from the repository root.
"""
import argparse
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import sys
import time

import psycopg
from psycopg import sql
import requests

ROOT = Path(__file__).resolve().parents[1]
SAMPLES = ROOT / "docs/rag/samples"


def write_json(path, obj):
    with path.open("x", encoding="utf8") as out:
        json.dump(obj, out, ensure_ascii=False, indent=2, allow_nan=False)
        out.write("\n")


def port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


@contextmanager
def backend(jar, env, log):
    url = "http://127.0.0.1:" + env["CAMPUSAI_PORT"]
    with log.open("wb") as out, requests.Session() as client:
        client.trust_env = False
        proc = subprocess.Popen(["java", "-jar", str(jar)], cwd=log.parent, env=env,
                                stdout=out, stderr=subprocess.STDOUT)
        try:
            for _ in range(120):
                if proc.poll() is not None:
                    raise RuntimeError(f"Startup failed; inspect {log.name}")
                try:
                    if client.get(url + "/captchaImage", timeout=1).json()["code"] == 200:
                        break
                except requests.RequestException:
                    pass
                time.sleep(0.5)
            else:
                raise RuntimeError("Java backend did not start within the deadline")
            yield client, url
        finally:
            if proc.poll() is None:
                proc.terminate()
                proc.wait(30)


def api(client, url, method, path, token=None, **kw):
    headers = {"Authorization": "Bearer " + token} if token else {}
    response = client.request(method, url + path, headers=headers, timeout=25, **kw)
    response.raise_for_status()
    body = response.json()
    if body.get("code") != 200:
        raise ValueError((method, path, body.get("code")))
    return body


def login(client, url, env, name):
    return api(client, url, "POST", "/login", json={"username": name,
               "password": env["CAMPUSAI_" + name.upper() + "_PASSWORD"]})["token"]


def seed(client, url, env):
    student = login(client, url, env, "student")
    courses = []
    for cid, chapter, owner in [(1, 102, "teacher"), (2, 201, "teacher2")]:
        teacher = login(client, url, env, owner)
        path = f"/campusai/courses/{cid}"
        invitation = api(client, url, "POST", path + "/join-code", teacher)["data"]
        if cid == 2:
            for repeated in (False, True):
                join = api(client, url, "POST", "/campusai/courses/join", student, json=invitation)
                assert join["data"]["alreadyJoined"] is repeated
        mats = []
        for filename in (f"course-{cid}-evaluation.txt", "parsing-demo.pdf", "parsing-demo.docx"):
            content = (SAMPLES / filename).read_bytes()
            mat = api(client, url, "POST", path + "/rag/materials", teacher, params={"chapterId": chapter},
                      files={"file": (filename, content)})["data"]
            assert mat["parseStatus"] == "READY" and not mat["published"]
            api(client, url, "PATCH", path + "/rag/materials/" + mat["id"] + "/publication", teacher,
                json={"published": True, "expectedVersion": mat["version"]})
            mats.append({"id": mat["id"], "version": mat["version"], "file": filename,
                         "sha256": hashlib.sha256(content).hexdigest()})
        courses.append({"courseId": cid, "materials": mats})
    favorite = "/campusai/courses/2/materials/" + courses[1]["materials"][0]["id"] + "/favorite"
    api(client, url, "PUT", favorite, student)
    return courses


def check_files(client, url, env, courses):
    token = login(client, url, env, "student")
    result = []
    for course in courses:
        for m in course["materials"]:
            p = f"/campusai/courses/{course['courseId']}/rag/materials/{m['id']}"
            raw = client.get(url + p + "/file", headers={"Authorization": "Bearer " + token},
                             params={"version": m["version"]}, timeout=15)
            raw.raise_for_status()
            assert hashlib.sha256(raw.content).hexdigest() == m["sha256"]
            source = api(client, url, "GET", p + "/preview", token, params={"version": m["version"]})["data"]["sources"][0]
            assert source["materialId"] == m["id"] and source["version"] == m["version"]
            origin = api(client, url, "GET", f"/campusai/courses/{course['courseId']}/rag/sources/" + source["chunkId"], token)["data"]
            assert source == origin and source["text"]
            result.append({"courseId": course["courseId"], "file": m["file"], "sha256": m["sha256"],
                           "chunkId": source["chunkId"], "page": source.get("pageNumber"),
                           "paragraph": source.get("paragraphStart")})
    favs = api(client, url, "GET", "/campusai/favorites", token)["data"]
    assert [f["materialId"] for f in favs] == [courses[1]["materials"][0]["id"]]
    return result


def table_snapshot(params):
    result = {}
    with psycopg.connect(**params) as cn:
        cn.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY")
        tables = cn.execute("SELECT tablename FROM pg_tables WHERE schemaname='campusai' ORDER BY 1").fetchall()
        for (table,) in tables:
            # Sort by the explicit text expression, with deterministic byte collation.
            statement = sql.SQL("SELECT to_jsonb(t)::text FROM campusai.{} t ORDER BY to_jsonb(t)::text COLLATE \"C\"")
            rows = cn.execute(statement.format(sql.Identifier(table))).fetchall()
            digest = hashlib.sha256()
            for (row,) in rows:
                digest.update(row.encode("utf8") + b"\n")
            result[table] = {"rows": len(rows), "sha256": digest.hexdigest()}
    return result


def evaluate(tool, holdout, courses, url, env, work, revision):
    questions = json.loads((ROOT / "docs/rag/evaluation/questions.json").read_text(encoding="utf8"))["questions"]
    questions = [q for q in questions if q["split"] == "development"] + json.loads(holdout.read_text(encoding="utf8"))
    assert len(questions) == len({q["id"] for q in questions}) == 40
    dataset = {"schemaVersion": 1, "datasetId": "F-W3-v1", "provenance": "Public E development set and separately frozen F task acceptance questions; AI-assisted annotation, awaiting human cross-review.",
               "courses": courses, "questions": []}
    materials = {(c["courseId"], m["file"]): m for c in courses for m in c["materials"]}
    for q in questions:
        row = {k: q[k] for k in ("id", "split", "courseId", "question", "supported")}
        if row["supported"]:
            mat = materials[q["courseId"], q["sourceFile"]]
            paragraph = q["expectedParagraph"]
            row["expectedSource"] = {"materialId": mat["id"], "version": mat["version"], "quote": q["expectedQuote"],
                                     "location": {"paragraphStart": paragraph, "paragraphEnd": paragraph}}
        dataset["questions"].append(row)
    write_json(work / "private-dataset.json", dataset)
    subprocess.run([sys.executable, str(tool), "--base-url", url, "--username", "student",
                    "--dataset", str(work / "private-dataset.json"), "--revision", revision,
                    "--operator", "F-AI-assisted", "--output", str(work / "private-first.json")],
                   env=dict(env, CAMPUSAI_EVALUATION_PASSWORD=env["CAMPUSAI_STUDENT_PASSWORD"]), check=True)


def main():
    par = argparse.ArgumentParser(description=__doc__)
    par.add_argument("work", type=Path, help="New private evidence directory outside the repository")
    par.add_argument("--jar", type=Path, required=True)
    par.add_argument("--evaluation-tool", type=Path)
    par.add_argument("--holdout", type=Path)
    par.add_argument("--revision", help="Source commit from the release manifest when running an exported ZIP")
    args = par.parse_args()
    if bool(args.evaluation_tool) != bool(args.holdout):
        par.error("--holdout and --evaluation-tool must be supplied together")
    work = args.work.resolve()
    jar = args.jar.resolve(strict=True)
    if work.is_relative_to(ROOT):
        par.error("Keep the database, dump and unreleased questions outside Git")
    work.mkdir(mode=0o700)
    cluster = work / "cluster"
    pgport = str(port())
    admin_pw, runtime_pw = secrets.token_hex(24), secrets.token_hex(24)
    pwfile = work / "init-password"
    pwfile.write_text(admin_pw + "\n", encoding="ascii")
    try:
        subprocess.run(["initdb", "-D", str(cluster), "-U", "lab_owner", "--auth=scram-sha-256", "--pwfile",
                        str(pwfile), "--no-locale", "--encoding=UTF8"], check=True, stdout=subprocess.DEVNULL)
    finally:
        pwfile.unlink()
    ctl = ["pg_ctl", "-D", str(cluster), "-w"]
    subprocess.run(ctl + ["-l", str(work / "postgres.log"), "-o", f"-p {pgport} -h 127.0.0.1", "start"], check=True)
    try:
        local = dict(host="127.0.0.1", port=int(pgport))
        with psycopg.connect(**local, dbname="postgres", user="lab_owner", password=admin_pw, autocommit=True) as cn:
            cn.execute(sql.SQL("CREATE ROLE campusai_backend LOGIN PASSWORD {}").format(sql.Literal(runtime_pw)))
            for db in ("source_lab", "restore_lab"):
                cn.execute(sql.SQL("CREATE DATABASE {} OWNER campusai_backend").format(sql.Identifier(db)))
        runtime = dict(local, user="campusai_backend", password=runtime_pw)
        with psycopg.connect(**runtime, dbname="source_lab") as cn:
            cn.execute("CREATE SCHEMA campusai")
            pg_version = cn.execute("SHOW server_version").fetchone()[0]
        env = {k: v for k, v in os.environ.items() if not k.startswith(("CAMPUSAI_", "SPRING_", "PG"))}
        env.update(SPRING_PROFILES_ACTIVE="postgresql,week2-qa", CAMPUSAI_ADDRESS="127.0.0.1",
                   CAMPUSAI_PUBLIC_DEMO="true",
                   CAMPUSAI_PORT=str(port()), CAMPUSAI_JDBC_USERNAME="campusai_backend", CAMPUSAI_JDBC_PASSWORD=runtime_pw,
                   PGHOST="127.0.0.1", PGPORT=pgport, PGUSER="campusai_backend", PGPASSWORD=runtime_pw,
                   NO_PROXY="localhost,127.0.0.1", PYTHONUTF8="1")
        for name in ("ADMIN", "TEACHER", "TEACHER2", "STUDENT", "STUDENT2"):
            env["CAMPUSAI_" + name + "_PASSWORD"] = secrets.token_hex(18)
        revision = args.revision or subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
        backups = [sys.executable, str(ROOT / "scripts/campusai-pg-backup.py")]
        for db in ("source_lab", "restore_lab"):
            env.update(PGDATABASE=db, CAMPUSAI_JDBC_URL=f"jdbc:postgresql://127.0.0.1:{pgport}/{db}",
                       SPRING_SQL_INIT_MODE="always" if db == "source_lab" else "never")
            if db == "restore_lab":
                subprocess.run(backups + ["restore", str(work / "backup")], env=env, check=True)
                after = table_snapshot(dict(runtime, dbname=db))
                assert before == after
                refused = subprocess.run(backups + ["restore", str(work / "backup")], env=env,
                                         capture_output=True, text=True)
                assert refused.returncode and "already has a campusai schema" in refused.stderr
            with backend(jar, env, work / (db + ".log")) as (client, url):
                if db == "source_lab":
                    courses = seed(client, url, env)
                    files = check_files(client, url, env, courses)
                    if args.holdout:
                        evaluate(args.evaluation_tool, args.holdout, courses, url, env, work, revision)
                else:
                    assert check_files(client, url, env, courses) == files
                    assert before == table_snapshot(dict(runtime, dbname=db))
                    token = login(client, url, env, "student")
                    answer = api(client, url, "POST", "/campusai/courses/2/rag/ask", token,
                                 json={"question": "数据库迁移新增字段要考虑什么？"})["data"]
                    assert answer["evidence"] and answer["status"] == "retrieval_only"
                    statuses = {"offlineAsk": answer["status"]}
                    statuses["existingSchemaRestoreRefused"] = True
                    # A parser upgrade on the disposable restore forces regeneration from original bytes.
                    m = courses[1]["materials"][0]
                    with psycopg.connect(**runtime, dbname=db) as cn:
                        previous = cn.execute("SELECT id FROM campusai.rag_chunk WHERE material_id=%s", (m["id"],)).fetchall()
                        assert previous
                        cn.execute("UPDATE campusai.rag_material SET parser_version='lab-prior-parser' WHERE id=%s", (m["id"],))
                    teacher = login(client, url, env, "teacher2")
                    path = "/campusai/courses/2/rag/materials/" + m["id"]
                    rebuilt = api(client, url, "POST", path + "/reprocess", teacher, params={"version": m["version"]})["data"]
                    assert rebuilt["parseStatus"] == "READY" and rebuilt["version"] > m["version"] and not rebuilt["published"]
                    api(client, url, "PATCH", path + "/publication", teacher,
                        json={"published": True, "expectedVersion": rebuilt["version"]})
                    search = api(client, url, "GET", "/campusai/courses/2/rag/search", token,
                                 params={"q": "数据库迁移", "topK": 3})["data"]
                    assert any(h["source"]["materialId"] == m["id"] and h["source"]["version"] == rebuilt["version"]
                               for h in search["hits"])
                    with psycopg.connect(**runtime, dbname=db) as cn:
                        old_count = cn.execute("SELECT count(*) FROM campusai.rag_chunk WHERE id = ANY(%s)",
                                               ([row[0] for row in previous],)).fetchone()[0]
                        assert old_count == 0
                    statuses["parserUpgrade"] = {"oldVersion": m["version"], "newVersion": rebuilt["version"],
                                                 "oldChunksRemaining": old_count, "newSearchHit": True}
                    # Run the existing business acceptance on this disposable copy only.
                    subprocess.run([sys.executable, str(ROOT / "scripts/verify-b-week2.py"), "--port",
                                    env["CAMPUSAI_PORT"], "--with-chapter-links"], env=env, cwd=ROOT, check=True)
            if db == "source_lab":
                before = table_snapshot(dict(runtime, dbname=db))
                subprocess.run(backups + ["backup", str(work / "backup")], env=env, check=True)
                damaged = work / "damaged-copy"
                shutil.copytree(work / "backup", damaged)
                with (damaged / "campusai.dump").open("ab") as stream:
                    stream.write(b"fixture corruption")
                refused = subprocess.run(backups + ["restore", str(damaged)], env=dict(env, PGDATABASE="restore_lab"),
                                         capture_output=True, text=True)
                assert refused.returncode and "does not match" in refused.stderr
        write_json(work / "recovery-result.json", {"revision": revision, "jarSha256": hashlib.sha256(jar.read_bytes()).hexdigest(),
                   "postgres": pg_version, "tables": before, "restoredTables": after, "filesVerifiedTwice": files,
                   "restoredStartupIdempotent": True, "savedFavoriteSurvived": True, "businessHttpSuite": "passed",
                   "damagedArchiveRefused": True, **statuses})
    finally:
        subprocess.run(ctl + ["-m", "fast", "stop"], check=True)


if __name__ == "__main__":
    main()
