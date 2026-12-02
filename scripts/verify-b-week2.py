import argparse
import os
from concurrent.futures import ThreadPoolExecutor
from uuid import uuid4

import requests


def main():
    parser = argparse.ArgumentParser(description="在本机测试库创建独立课程并检查第二周业务接口")
    parser.add_argument("--port", default=8080, type=int)
    parser.add_argument("--with-chapter-links", action="store_true", help="验证 E 的第二周章节资料接口")
    args = parser.parse_args()
    base = f"http://127.0.0.1:{args.port}"
    tokens = {}

    def call(user, method, path, expected=200, **kwargs):
        response = requests.request(method, base + path, timeout=20,
                                    headers={"Authorization": "Bearer " + tokens[user]}, **kwargs)
        response.raise_for_status()
        payload = response.json()
        assert payload["code"] == expected, (method, path, expected, payload)
        return payload.get("data")

    def login(user):
        password = os.environ.get(f"CAMPUSAI_{user.upper()}_PASSWORD",
                                  os.environ.get("CAMPUSAI_DEV_PASSWORD", "CampusAI-Dev-2026"))
        result = requests.post(base + "/login", json={"username": user, "password": password}, timeout=10)
        result.raise_for_status()
        tokens[user] = result.json()["token"]

    for user in ("admin", "teacher", "student", "student2"):
        login(user)
    courses = "/campusai/courses"
    form = {"courseCode": "B-" + uuid4().hex[:12], "name": "课程资料联调", "teacherUsername": "teacher"}
    call("student", "POST", courses, 403, json=form)
    course = call("admin", "POST", courses, json=form)
    cid = course["id"]
    path = f"{courses}/{cid}"
    call("admin", "POST", courses, 409, json=form)
    assert call("teacher", "PATCH", path, json={"description": "第二周测试"})["description"] == "第二周测试"
    assert call("admin", "GET", path + "/management")["teacherUsername"] == "teacher"
    if os.environ.get("CAMPUSAI_TEACHER2_PASSWORD"):
        login("teacher2")
        call("teacher2", "POST", path + "/join-code", 404)
        call("admin", "PATCH", path, json={"teacherUsername": "teacher2"})
        call("teacher", "PATCH", path, 404, json={"name": "越权修改"})
        call("admin", "PATCH", path, json={"teacherUsername": "teacher"})
    old = call("teacher", "POST", path + "/join-code")
    code = call("teacher", "POST", path + "/join-code")
    call("student", "POST", courses + "/join", 404, json=old)
    call("student", "GET", path, 404)
    with ThreadPoolExecutor(max_workers=4) as pool:
        joins = list(pool.map(lambda _: call("student", "POST", courses + "/join", json=code), range(4)))
    assert sum(not item["alreadyJoined"] for item in joins) == 1
    assert all(item["course"]["id"] == cid for item in joins)
    assert sum(c["id"] == cid for c in call("student", "GET", courses)) == 1
    assert call("student", "GET", path + "/chapters") == []
    chapter = call("teacher", "POST", path + "/chapters", json={"title": "课程导读", "sortOrder": 2})
    chapter_path = path + "/chapters/" + str(chapter["id"])
    call("teacher", "PATCH", path + "/chapters/101", 404, json={"sortOrder": 0})
    call("student", "PATCH", chapter_path, 403, json={"sortOrder": 0})
    call("teacher", "PATCH", chapter_path, json={"sortOrder": 1})
    assert call("student", "GET", path + "/chapters")[0]["sortOrder"] == 1
    materials = path + "/rag/materials"
    file = {"file": ("lesson.txt", "课程章节保存讲义，学生加入课程后可以阅读已发布的讲义。".encode(), "text/plain")}
    params = {"chapterId": chapter["id"]} if args.with_chapter_links else {}
    broken = call("teacher", "POST", materials, files={"file": ("broken.pdf", b"%PDF-invalid", "application/pdf")})
    failed_path = materials + "/" + broken["id"]
    assert broken["parseStatus"] == "FAILED" and broken["errorMessage"]
    call("teacher", "PATCH", failed_path + "/publication", 409,
         json={"published": True, "expectedVersion": broken["version"]})
    retried = call("teacher", "POST", failed_path + "/reprocess", params={"version": broken["version"]})
    assert retried["parseStatus"] == "FAILED"
    repaired = call("teacher", "PUT", failed_path, files=file, params={"version": retried["version"]})
    assert repaired["parseStatus"] == "READY" and not repaired["published"]
    if args.with_chapter_links:
        call("teacher", "POST", materials, 404, files=file, params={"chapterId": 101})
    mat = call("teacher", "POST", materials, files=file, params=params)
    mid = mat["id"]
    detail = materials + "/" + mid
    favorite = f"{path}/materials/{mid}/favorite"
    assert mat["parseStatus"] == "READY" and not mat["published"]
    call("student", "PUT", favorite, 404)
    version = mat["version"]

    def publish(enabled):
        call("teacher", "PATCH", detail + "/publication",
             json={"published": enabled, "expectedVersion": version})

    def mine(user):
        return [f for f in call(user, "GET", "/campusai/favorites") if f["materialId"] == mid]

    publish(True)
    if args.with_chapter_links:
        listing = call("student", "GET", materials, params=params)
        assert [(m["id"], m["chapterId"]) for m in listing] == [(mid, chapter["id"])]
    call("student2", "PUT", favorite, 404)
    with ThreadPoolExecutor(max_workers=4) as pool:
        list(pool.map(lambda _: call("student", "PUT", favorite), range(4)))
    login("student")
    assert mine("student") == [{"courseId": cid, "materialId": mid, "filename": "lesson.txt", "version": version}]
    assert mine("student2") == []
    for _ in range(2):
        call("student", "DELETE", favorite)
    assert mine("student") == []
    call("student", "PUT", favorite)
    publish(False)
    assert mine("student") == []
    call("student", "GET", detail, 404)
    call("student", "GET", detail + "/file", 404, params={"version": version})
    revision = {"file": ("lesson.txt", "第二版讲义增加了收藏的练习。".encode(), "text/plain")}
    updated = call("teacher", "PUT", detail, files=revision, params={"version": version})
    assert updated["version"] > version and mine("student") == []
    call("teacher", "PATCH", detail + "/publication", 409,
         json={"published": True, "expectedVersion": version})
    version = updated["version"]
    publish(True)
    assert mine("student")[0]["version"] == version
    print(f"通过：课程 {cid}，章节 {chapter['id']}，资料 {mid}，版本 {version}")


if __name__ == "__main__":
    main()
