"""Verify the two-course M2 deployment after E's fixture runner --keep (no model calls)."""
import argparse
import hashlib
import json
import os
from pathlib import Path

import requests

def verify(base, repo, reports):
    session = requests.Session()
    tokens = {}
    observed = []
    def api(role, method, path, code=200, **kwargs):
        headers = {"Authorization": "Bearer " + tokens[role]} if role in tokens else {}
        r = session.request(method, base + path, headers=headers, timeout=30, **kwargs)
        result = r.json()
        if r.status_code not in (200, code) or result.get("code") != code:
            raise ValueError(f"{role} {method} {path}: expected {code}, got {r.status_code}/{result.get('code')}")
        if code != 200 and result.get("data") is not None:
            raise ValueError(f"{role}: rejected response returned data")
        return result
    def equal(name, got, want):
        if got != want:
            raise AssertionError(f"{name}: expected {want}, got {got}")
        observed.append({"check":name, "actual":got})
    expected = {"admin":[1,2], "teacher":[1], "teacher2":[2], "student":[1], "student2":[2]}
    try:
        for role, courses in expected.items():
            login = api(role,"POST","/login",json={"username":role,"password":os.environ["CAMPUSAI_"+role.upper()+"_PASSWORD"]})
            tokens[role] = login["token"]
            items = api(role,"GET","/campusai/courses")["data"]
            equal(role+" course IDs", sorted(x["id"] for x in items), courses)
        for report, course, chapter, student, other, other_teacher in zip(
                reports,(1,2),(102,201),("student","student2"),("student2","student"),("teacher2","teacher")):
            fixture = json.loads(report.read_text(encoding="utf-8-sig"))
            equal(f"course {course} owner report", [fixture["courseId"],fixture["chapterId"],fixture["success"]],[course,chapter,True])
            prefix = f"/campusai/courses/{course}/rag"
            formats = []
            for row in fixture["keptMaterials"]:
                m, source = row["material"],row["firstSource"]
                mid=m["id"]; doc=prefix+"/materials/"+mid
                detail = api(student,"GET",doc)["data"]
                equal(mid+" scope and state",[detail["courseId"],detail["chapterId"],detail["published"],detail["version"]],[course,chapter,True,m["version"]])
                ext=m["filename"].rsplit(".",1)[1]
                formats.append(ext)
                original=(repo/"docs/rag/week2/samples"/("lesson."+ext)).read_bytes()
                r=session.get(base+doc+"/file",headers={"Authorization":"Bearer "+tokens[student]},timeout=30)
                r.raise_for_status()
                equal(mid+" file sha256",hashlib.sha256(r.content).hexdigest(),hashlib.sha256(original).hexdigest())
                for suffix in ("","/file","/preview"):
                    api(other,"GET",doc+suffix,404)
                api(other,"GET",prefix+"/sources/"+source["chunkId"],404)
                api(other_teacher,"POST",doc+"/reprocess",404,params={"version":m["version"]})
                observed.append({"check":mid+" other-student detail/file/preview/source and other-teacher reprocess","actual":[404]*5})
            equal(f"course {course} published fixture formats",sorted(formats),["docx","pdf","txt"])
    finally:
        for role in list(tokens):
            api(role,"POST","/logout")
        session.close()
    return observed

if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base",required=True)
    parser.add_argument("--repo",required=True,type=Path)
    parser.add_argument("--reports",required=True,nargs=2,type=Path)
    parser.add_argument("--output",required=True,type=Path)
    a=parser.parse_args()
    results=verify(a.base.rstrip("/"),a.repo,a.reports)
    a.output.write_text(json.dumps(results,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(f"PASS {len(results)} grouped assertions")
