import json
import os
import secrets
import shutil
import socket
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.error import URLError
from urllib.request import Request, urlopen


ROOT = Path(__file__).resolve().parents[1]
TARGET = ROOT / "backend/target"


def verify(base, passwords):
    tokens = {}

    def call(user, method, path, body=None, code=200):
        headers = {"Content-Type": "application/json"}
        if user in tokens:
            headers["Authorization"] = "Bearer " + tokens[user]
        request = Request(base + path, method=method, headers=headers,
                          data=None if body is None else json.dumps(body).encode())
        with urlopen(request, timeout=10) as response:
            payload = json.load(response)
        assert payload["code"] == code, (path, payload.get("msg"), payload["code"], code)
        return payload

    for user, password in passwords.items():
        tokens[user] = call(user, "POST", "/login", {"username": user, "password": password})["token"]
    courses = "/campusai/courses"
    invitation = call("teacher2", "POST", courses + "/2/join-code")["data"]
    call("student", "POST", courses + "/join", invitation)
    fixture = json.loads((ROOT / "docs/f-acceptance/exercise-fixture.json").read_text(encoding="utf-8"))
    cases = {row["id"]: row for row in fixture["submissions"]}
    chapter_ids = {"A1": 101, "A2": 201}
    chapter_ids["B1"] = call("teacher2", "POST", courses + "/2/chapters",
                             {"title": "练习复核", "sortOrder": 3})["data"]["id"]
    ids = {}
    forms = {}

    def index(qtype, letter):
        return ("TF" if qtype == "boolean" else "ABCDEFGHIJ").index(letter)

    for q in fixture["questions"]:
        course = q["course"]
        author = "teacher" if course == 1 else "teacher2"
        chapter = next((cid for label, cid in chapter_ids.items() if q["id"] in cases[label]["answers"]), None)
        form = {"type": q["type"], "chapterId": chapter, "prompt": q["prompt"],
                "options": q.get("choices", ["正确", "错误"]), "correct": index(q["type"], q["answer"])}
        ids[q["id"]] = call(author, "POST", f"{courses}/{course}/questions", form)["data"]["id"]
        forms[q["id"]] = form

    first = courses + "/1"
    second = courses + "/2"
    call("student2", "GET", first + "/practice", code=404)
    call("teacher2", "GET", first + "/questions", code=404)
    call("student", "GET", first + "/questions", code=403)
    call("teacher", "POST", first + "/questions", dict(forms["CS01"], chapterId=201), 404)
    call("teacher", "POST", first + "/questions", dict(forms["CS01"], correct=99), 400)
    for course in (1, 2):
        questions = call("student", "GET", f"{courses}/{course}/practice")["data"]["questions"]
        assert len(questions) == 10 and all(set(q) == {"id", "type", "prompt", "options"} for q in questions)

    for label, expected in [("A1", 3), ("A2", 2), ("B1", 2)]:
        case = cases[label]
        user = "student2" if label == "B1" else "student"
        path = f"{courses}/{case['course']}"
        issued = call(user, "GET", path + "/practice?chapterId=" + str(chapter_ids[label]))["data"]
        answers = {ids[key]: index(forms[key]["type"], value) for key, value in case["answers"].items()}
        assert set(answers) == {q["id"] for q in issued["questions"]}
        submit = path + "/practice-attempts"
        body = {"practiceId": issued["id"], "answers": answers}
        call(user, "POST", submit, dict(body, answers={}), 400)
        invalid = dict(answers)
        invalid[next(iter(invalid))] = 0.5
        call(user, "POST", submit, dict(body, answers=invalid), 400)
        if label == "A2":
            call("student2", "POST", submit, body, 404)
        if label == "A1":
            # An unenrolled student cannot submit even with a valid practice ID and answers.
            call("student2", "POST", submit, body, 404)
            call("teacher", "PUT", first + "/questions/" + ids["CS01"], dict(forms["CS01"], correct=0))
            call("teacher", "DELETE", first + "/questions/" + ids["CS08"])
        with ThreadPoolExecutor(max_workers=4) as pool:
            results = list(pool.map(lambda _: call(user, "POST", submit, body)["data"], range(4)))
        result = results[0]
        assert all(r == result for r in results)
        assert (result["correct"], result["total"]) == (expected, len(answers))
        assert result["score"] == round(100 * expected / len(answers))
    rows = call("teacher", "GET", first + "/practice-attempts")["data"]
    assert call("admin", "GET", first + "/practice-attempts")["data"] == rows
    call("teacher2", "GET", first + "/practice-attempts", code=404)
    call("student", "GET", first + "/practice-attempts", code=403)
    rows += call("teacher2", "GET", second + "/practice-attempts")["data"]
    assert len(rows) == 3 and sum(r["correct"] for r in rows) == 7 and sum(r["total"] for r in rows) == 10
    window = "/statistics?from=2000-01-01T00:00:00&until=2100-01-01T00:00:00"
    for path, expected in [(first, (1, 3, 4)), (second, (2, 4, 6))]:
        practice = call("admin", "GET", path + window)["data"]["practice"]
        assert (practice["submissionCount"], practice["correctCount"], practice["answeredCount"]) == expected
    for user, expected, count in [("student", ["CS07", "SE03"], 2), ("student2", ["SE07"], 1)]:
        history = call(user, "GET", "/campusai/practice-attempts")["data"]
        assert len(history) == count and all(r["studentUsername"] == user for r in history)
        wrong = call(user, "GET", "/campusai/wrong-questions")["data"]
        assert {r["item"]["id"] for r in wrong} == {ids[k] for k in expected}
    updated = call("student", "GET", first + "/practice?chapterId=101")["data"]
    assert len(updated["questions"]) == 3
    answers = {ids[k]: forms[k]["correct"] for k in ("CS01", "CS02", "CS07")}
    answers[ids["CS01"]] = 0
    result = call("student", "POST", first + "/practice-attempts", {"practiceId": updated["id"], "answers": answers})
    assert result["data"]["score"] == 100
    assert call("student", "GET", "/campusai/wrong-questions?courseId=1")["data"] == []
    print("两课各 10 题。A1、A2、B1 分别答对 3/4、2/3、2/3，并发重复提交后共 7/10。")
    print("权限、答案隐藏、章节筛选、空答案、题目变更、个人历史、错题订正均通过。")


def main():
    java_home = os.environ.get("JAVA_HOME")
    java = str(Path(java_home) / "bin/java") if java_home else shutil.which("java")
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    passwords = {u: secrets.token_urlsafe(24) for u in ("admin", "teacher", "teacher2", "student", "student2")}
    env = {k: v for k, v in os.environ.items() if not k.startswith(("SPRING_", "CAMPUSAI_"))}
    env.update({f"CAMPUSAI_{u.upper()}_PASSWORD": pw for u, pw in passwords.items()})
    base = f"http://127.0.0.1:{port}"
    log = TARGET / "b-week3-http.log"
    with log.open("wb") as output:
        server = subprocess.Popen([java, "-jar", str(TARGET / "campusai-backend-0.1.0-SNAPSHOT.jar"),
                                   "--spring.profiles.active=week2-qa", f"--server.port={port}",
                                   "--spring.datasource.url=jdbc:h2:mem:bweek3;MODE=MySQL"],
                                  env=env, cwd=TARGET, stdout=output, stderr=subprocess.STDOUT)
        try:
            for _ in range(120):
                if server.poll() is not None:
                    raise RuntimeError(f"服务启动失败，日志位于 {log}")
                try:
                    with urlopen(base + "/readyz", timeout=2) as response:
                        if response.status == 200:
                            break
                except URLError:
                    time.sleep(0.5)
            else:
                raise TimeoutError(f"服务启动超时，日志位于 {log}")
            verify(base, passwords)
        finally:
            if server.poll() is None:
                server.terminate()
            server.wait(timeout=30)


if __name__ == "__main__":
    main()
