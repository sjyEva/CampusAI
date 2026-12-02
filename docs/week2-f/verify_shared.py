"""Verify a two-course M2 deployment after running E's fixture runner with --keep."""
import argparse
import hashlib
import json
import os
from pathlib import Path

import requests


def verify(base, repo, reports):
    tokens = {}
    observations = []
    scopes = {"admin": [1, 2], "teacher": [1], "teacher2": [2], "student": [1], "student2": [2]}
    session = requests.Session()

    def api(role, method, path, code=200, **kwargs):
        headers = {"Authorization": "Bearer " + tokens[role]} if role in tokens else {}
        response = session.request(method, base + path, headers=headers, timeout=30, **kwargs)
        result = response.json()
        if response.status_code not in (200, code) or result.get("code") != code:
            raise ValueError(f"{role} {method} {path}: expected {code}, got {response.status_code}/{result.get('code')}")
        if code != 200 and result.get("data") is not None:
            raise ValueError(f"{role} {method} {path}: rejected response returned data")
        return result

    def check(label, actual, expected):
        if actual != expected:
            raise AssertionError(f"{label}: expected {expected}, got {actual}")
        observations.append({"check": label, "expected": expected, "actual": actual})

    try:
        for role, courses in scopes.items():
            password = os.environ["CAMPUSAI_" + role.upper() + "_PASSWORD"]
            tokens[role] = api(role, "POST", "/login", json={"username": role, "password": password})["token"]
            visible = api(role, "GET", "/campusai/courses")["data"]
            check(role + " course IDs", sorted(item["id"] for item in visible), courses)

        courses = [(1, 102, "student", "student2", "teacher2"), (2, 201, "student2", "student", "teacher")]
        for report, (course, chapter, student, other, other_teacher) in zip(reports, courses):
            fixture = json.loads(report.read_text(encoding="utf-8-sig"))
            check(f"course {course} fixture", [fixture["courseId"], fixture["chapterId"], fixture["success"]],
                  [course, chapter, True])
            prefix = f"/campusai/courses/{course}/rag"
            formats = []
            for row in fixture["keptMaterials"]:
                material, source = row["material"], row["firstSource"]
                material_id, version = material["id"], material["version"]
                doc = prefix + "/materials/" + material_id
                citation = prefix + "/sources/" + source["chunkId"]
                detail = api(student, "GET", doc)["data"]
                check(material_id + " scope and state", [detail["courseId"], detail["chapterId"],
                      detail["published"], detail["version"]], [course, chapter, True, version])
                ext = Path(material["filename"]).suffix
                formats.append(ext)
                original = (repo / "docs/rag/week2/samples" / ("lesson" + ext)).read_bytes()
                response = session.get(base + doc + "/file", headers={"Authorization": "Bearer " + tokens[student]},
                                       params={"version": version}, timeout=30)
                response.raise_for_status()
                check(material_id + " file SHA-256", hashlib.sha256(response.content).hexdigest(),
                      hashlib.sha256(original).hexdigest())
                preview = api(student, "GET", doc + "/preview", params={"version": version, "limit": 1})["data"]
                check(material_id + " first preview source", preview["sources"][0]["chunkId"], source["chunkId"])
                check(material_id + " citation version", api(student, "GET", citation)["data"]["version"], version)
                for path, params in [(doc, {}), (doc + "/file", {"version": version}),
                                     (doc + "/preview", {"version": version, "limit": 1}), (citation, {})]:
                    result = api(other, "GET", path, 404, params=params)
                    check(other + " GET " + path, result["code"], 404)
                rejected = api(other_teacher, "POST", doc + "/reprocess", 404, params={"version": version})
                check(other_teacher + " reprocess " + material_id, rejected["code"], 404)
            check(f"course {course} formats", sorted(formats), [".docx", ".pdf", ".txt"])
    finally:
        try:
            for role in tokens:
                api(role, "POST", "/logout")
        finally:
            session.close()
    return observations


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True)
    parser.add_argument("--repo", required=True, type=Path)
    parser.add_argument("--reports", required=True, nargs=2, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    results = verify(args.base.rstrip("/"), args.repo, args.reports)
    args.output.write_text(json.dumps(results, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"PASS {len(results)} assertions")
