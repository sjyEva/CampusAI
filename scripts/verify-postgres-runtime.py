"""Verify CampusAI startup and account/course writes on a fresh local PostgreSQL cluster."""

import argparse
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import time
from contextlib import contextmanager
from urllib.error import URLError
from urllib.request import ProxyHandler, Request, build_opener

CLIENT = build_opener(ProxyHandler({}))
OWNER = "campusai_backend"
READ_ONLY = "campusai_readonly"


def free_port():
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        return listener.getsockname()[1]


def http(url, path, payload=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None if payload is None else json.dumps(payload).encode()
    with CLIENT.open(Request(url + path, data=data, headers=headers), timeout=4) as response:
        return json.load(response)


@contextmanager
def java_backend(jar, env, log):
    env = {**env, "CAMPUSAI_PORT": str(free_port())}
    url = "http://127.0.0.1:" + env["CAMPUSAI_PORT"]
    with log.open("wb") as output:
        process = subprocess.Popen(
            ["java", "-jar", str(jar)], env=env, cwd=log.parent,
            stdout=output, stderr=subprocess.STDOUT
        )
        try:
            yield process, url
        finally:
            if process.poll() is None:
                process.terminate()
                process.wait(timeout=20)


def outcome(process, url):
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        if process.poll() is not None:
            return "stopped"
        try:
            if http(url, "/captchaImage")["code"] == 200:
                return "ready"
        except URLError:
            pass
        time.sleep(0.25)
    return "timed out"


def expect_start(jar, env, log, failure=None):
    with java_backend(jar, env, log) as (process, url):
        result = outcome(process, url)
    if failure:
        diagnostics = log.read_text(encoding="utf-8", errors="replace")
        if result != "stopped" or any(message not in diagnostics for message in failure):
            raise RuntimeError(f"Expected PostgreSQL startup check to fail, got {result}. See {log.name}.")
    elif result != "ready":
        raise RuntimeError(f"Expected PostgreSQL startup to succeed, got {result}. See {log.name}.")


def token(url, username, password):
    result = http(url, "/login", {"username": username, "password": password})
    assert result["code"] == 200 and result["token"]
    return result["token"]


def exercise_writes(url, admin_password):
    student_password = secrets.token_urlsafe(24)
    result = http(url, "/register", {"username": "student3", "nickName": "Student 3", "password": student_password})
    assert result["code"] == 200
    student = token(url, "student3", student_password)
    assert http(url, "/getInfo", token=student)["roles"] == ["student"]

    admin = token(url, "admin", admin_password)
    course = http(url, "/campusai/courses", {
        "courseCode": "DB2026", "name": "Database Systems", "teacherUsername": "teacher"
    }, admin)["data"]
    saved = http(url, f"/campusai/courses/{course['id']}/management", token=admin)["data"]
    assert saved["courseCode"] == "DB2026" and saved["teacherUsername"] == "teacher"
    return {"studentRegisteredAndLoggedIn": True, "adminCreatedAndReadCourse": True}


def exercise_fixture_logins(url, password, unused_bootstrap_password):
    for username, user_id, role in [
        ("admin", 1, "admin"), ("teacher", 2, "teacher"), ("student", 3, "student"),
        ("student2", 4, "student"), ("teacher2", 5, "teacher"),
    ]:
        session = token(url, username, password)
        profile = http(url, "/getInfo", token=session)
        assert profile["user"]["userId"] == user_id and profile["roles"] == [role]
        assert http(url, "/login", {"username": username, "password": unused_bootstrap_password})["code"] == 401


def verify(jar, work, upload_concurrency=False):
    # A disposable, loopback-only cluster. No connection to an existing database.
    pg_port = free_port()
    cluster = work / "postgres"
    tool_env = {key: os.environ[key] for key in (
        "PATH", "SYSTEMROOT", "WINDIR", "COMSPEC", "JAVA_HOME", "TEMP", "TMP",
        "USERPROFILE", "APPDATA", "LOCALAPPDATA", "LANG", "HOME"
    ) if key in os.environ}
    subprocess.run([
        "initdb", "-D", str(cluster), "-U", "postgres", "--auth=trust",
        "--no-locale", "--encoding=UTF8"
    ], env=tool_env, check=True, stdout=subprocess.DEVNULL)
    # The Ubuntu runner cannot write to the system PostgreSQL socket directory.
    # This disposable instance is accessed exclusively via loopback TCP.
    if os.name != "nt":
        with (cluster / "postgresql.auto.conf").open("a", encoding="utf-8") as conf:
            conf.write("\nunix_socket_directories = ''\n")
    ctl = ["pg_ctl", "-D", str(cluster), "-w"]
    subprocess.run(ctl + ["-l", str(work / "postgres.log"), "-o", f"-p {pg_port} -h 127.0.0.1", "start"],
                   env=tool_env, check=True, stdout=subprocess.DEVNULL)
    try:
        def sql(statement):
            subprocess.run(["psql", "-X", "-q", "-v", "ON_ERROR_STOP=1", "-h", "127.0.0.1", "-p", str(pg_port),
                            "-U", "postgres", "-d", "postgres", "-c", statement],
                           env=tool_env, check=True)

        sql(f"CREATE ROLE {OWNER} LOGIN; CREATE ROLE {READ_ONLY} LOGIN;")
        fixture_password = secrets.token_urlsafe(24)
        env = {
            **tool_env, "SPRING_PROFILES_ACTIVE": "postgresql", "CAMPUSAI_ADDRESS": "127.0.0.1",
            "CAMPUSAI_JDBC_URL": f"jdbc:postgresql://127.0.0.1:{pg_port}/postgres",
            "CAMPUSAI_JDBC_USERNAME": OWNER, "CAMPUSAI_JDBC_PASSWORD": "",
            "CAMPUSAI_DEV_PASSWORD": fixture_password,
        }
        sql(f"CREATE SCHEMA campusai AUTHORIZATION {OWNER};")
        if upload_concurrency:
            verify_upload_concurrency(pg_port, tool_env, fixture_password, work / "upload-concurrency.log")
            return
        expect_start(jar, env, work / "missing-tables.log", ("campus_account is missing", "campus_course is missing"))
        expect_start(jar, {**env, "SPRING_SQL_INIT_MODE": "always"}, work / "bootstrap.log")
        sql(f"GRANT USAGE ON SCHEMA campusai TO {READ_ONLY};"
            f"GRANT SELECT ON ALL TABLES IN SCHEMA campusai TO {READ_ONLY};")
        expect_start(jar, {**env, "SPRING_SQL_INIT_MODE": "never", "CAMPUSAI_JDBC_USERNAME": READ_ONLY},
                     work / "read-only.log", ("campus_account requires INSERT", "campus_course requires INSERT",
                                               "rag_material_first_page requires INSERT"))
        unused_bootstrap_password = secrets.token_urlsafe(24)
        with java_backend(jar, {**env, "CAMPUSAI_DEV_PASSWORD": unused_bootstrap_password},
                          work / "runtime.log") as (process, url):
            if outcome(process, url) != "ready":
                raise RuntimeError("Writable PostgreSQL runtime did not start. See runtime.log.")
            exercise_fixture_logins(url, fixture_password, unused_bootstrap_password)
            checks = exercise_writes(url, fixture_password)
        print(json.dumps({"missingTablesRejected": True, "readOnlyStartupRejected": True,
                          "fixtureLoginsPreservedAfterRestart": 5, **checks}, indent=2))
    finally:
        subprocess.run(ctl + ["-m", "fast", "stop"], env=tool_env, check=True, stdout=subprocess.DEVNULL)


def verify_upload_concurrency(pg_port, env, password, log):
    repo = Path(__file__).resolve().parents[1]
    maven = "mvn.cmd" if os.name == "nt" else "mvn"
    command = [maven, "-B", "-f", str(repo / "backend" / "pom.xml"),
               "-Dtest=RagUploadPostgresConcurrencyTest", f"-Dcampusai.test.postgres.port={pg_port}", "test"]
    with log.open("wb") as output:
        result = subprocess.run(command, cwd=repo, env={**env, "CAMPUSAI_DEV_PASSWORD": password},
                                stdout=output, stderr=subprocess.STDOUT)
    print(f"PostgreSQL upload concurrency test exit code: {result.returncode}. Log: {log}")
    result.check_returncode()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("work", type=Path, help="new directory outside the repository for test evidence")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--jar", type=Path)
    mode.add_argument("--upload-concurrency", action="store_true",
                      help="verify upload races against real HTTP endpoints in the disposable database")
    args = parser.parse_args()
    work = args.work.resolve()
    if work.is_relative_to(Path(__file__).resolve().parents[1]):
        parser.error("keep the PostgreSQL cluster and logs outside the repository")
    work.mkdir()
    jar = args.jar.resolve(strict=True) if args.jar else None
    verify(jar, work, args.upload_concurrency)


if __name__ == "__main__":
    main()
