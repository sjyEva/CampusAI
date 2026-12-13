"""Read-only retrieval evaluation against CampusAI's real HTTP interfaces.

The private dataset and output may contain course text. Keep them outside Git.
No upload, publication change or model request is made. Login creates a session.
"""
import argparse
import datetime as dt
import hashlib
import json
import math
import os
from pathlib import Path
import time
from urllib.parse import quote, urlsplit

import requests


class EvaluationError(ValueError):
    pass


def require(condition, message):
    if not condition:
        raise EvaluationError(message)


def positive_int(value):
    return type(value) is int and value > 0


def nonempty(value):
    return isinstance(value, str) and bool(value.strip())


def validate_dataset(data, split="all"):
    require(isinstance(data, dict) and type(data.get("schemaVersion")) is int
            and data["schemaVersion"] == 1, "schemaVersion must be 1")
    require(nonempty(data.get("datasetId")) and nonempty(data.get("provenance")),
            "datasetId and provenance are required")
    courses = data.get("courses")
    require(isinstance(courses, list) and courses, "courses must be nonempty")
    expected = {}
    for course in courses:
        require(isinstance(course, dict) and positive_int(course.get("courseId")), "Invalid courseId")
        cid = course["courseId"]
        require(cid not in expected, "Duplicate courseId")
        materials = course.get("materials")
        require(isinstance(materials, list) and materials, "Each course needs its complete published material list")
        expected[cid] = {}
        for material in materials:
            require(isinstance(material, dict) and nonempty(material.get("id"))
                    and positive_int(material.get("version")), "Invalid material id/version")
            require(material["id"] not in expected[cid], "Duplicate material id")
            expected[cid][material["id"]] = material["version"]
    questions = data.get("questions")
    require(isinstance(questions, list) and questions, "questions must be nonempty")
    ids = set()
    for item in questions:
        require(isinstance(item, dict) and nonempty(item.get("id")), "Question id is required")
        require(item["id"] not in ids, "Duplicate question id")
        ids.add(item["id"])
        require(item.get("split") in ("development", "acceptance"), "Unknown question split")
        require(positive_int(item.get("courseId")) and item["courseId"] in expected, "Unknown question course")
        require(nonempty(item.get("question")) and len(item["question"].encode("utf-16-le")) // 2 <= 500,
                "Question must contain 1-500 UTF-16 characters")
        require(type(item.get("supported")) is bool, "supported must be a boolean")
        if not item["supported"]:
            require(item.get("expectedSource") is None, "Unsupported question must not have a gold source")
            continue
        gold = item.get("expectedSource")
        require(isinstance(gold, dict), "Supported question needs expectedSource")
        require(nonempty(gold.get("materialId")) and gold["materialId"] in expected[item["courseId"]]
                and positive_int(gold.get("version"))
                and expected[item["courseId"]][gold["materialId"]] == gold["version"],
                "Gold material/version does not match frozen corpus")
        require(nonempty(gold.get("quote")) and len(gold["quote"]) >= 4, "Gold quote needs at least 4 characters")
        location = gold.get("location")
        require(isinstance(location, dict), "Gold location is required")
        keys = set(location)
        require(keys in ({"pageNumber"}, {"slideNumber"}, {"paragraphStart", "paragraphEnd"},
                         {"sheetName", "cellRange"}), "Use one complete PDF/paragraph/slide/sheet location")
        if keys == {"sheetName", "cellRange"}:
            require(all(nonempty(v) for v in location.values()), "Empty sheet location")
        else:
            require(all(positive_int(v) for v in location.values()), "Location numbers must be positive integers")
            if "paragraphStart" in location:
                require(location["paragraphStart"] <= location["paragraphEnd"], "Reversed paragraph range")
    selected = [q for q in questions if split == "all" or q["split"] == split]
    require(selected, "Requested split has no questions")
    selected_courses = {q["courseId"] for q in selected}
    return {cid: materials for cid, materials in expected.items() if cid in selected_courses}, selected


def matches_gold(source, gold):
    if source.get("materialId") != gold["materialId"] or source.get("version") != gold["version"]:
        return False
    if gold["quote"] not in source.get("text", ""):
        return False
    location = gold["location"]
    if "paragraphStart" in location:
        return (positive_int(source.get("paragraphStart")) and positive_int(source.get("paragraphEnd"))
                and source["paragraphStart"] <= location["paragraphStart"]
                and source["paragraphEnd"] >= location["paragraphEnd"])
    if "sheetName" in location:
        return all(isinstance(source.get(key), str) and source[key] == value
                   for key, value in location.items())
    return all(positive_int(source.get(key)) and source[key] == value
               for key, value in location.items())


class Client:
    def __init__(self, base_url, username, password):
        parsed = urlsplit(base_url)
        require(parsed.scheme in ("http", "https") and parsed.hostname and not parsed.username
                and not parsed.password and not parsed.query and not parsed.fragment,
                "base-url must be an HTTP(S) address without credentials, query or fragment")
        self.base = base_url.rstrip("/")
        self.session = requests.Session()
        self.token = None
        try:
            response = self.session.post(self.base + "/login", json={"username": username, "password": password},
                                         timeout=30, allow_redirects=False)
            payload = response.json()
            require(response.status_code == 200 and isinstance(payload, dict) and payload.get("code") == 200
                    and nonempty(payload.get("token")), "Login failed")
            self.token = payload["token"]
        except (requests.RequestException, ValueError) as error:
            self.session.close()
            raise EvaluationError("Login failed; check URL and account configuration") from error

    def get(self, path, **params):
        try:
            response = self.session.get(self.base + path, params=params,
                                        headers={"Authorization": "Bearer " + self.token},
                                        timeout=45, allow_redirects=False)
            payload = response.json()
            require(response.status_code == 200 and isinstance(payload, dict) and payload.get("code") == 200,
                    "HTTP/business request failed")
            return payload.get("data")
        except (requests.RequestException, ValueError) as error:
            # Do not persist arbitrary response bodies, credentials or exception URLs.
            raise EvaluationError("HTTP/business request failed at " + path) from error

    def close(self):
        self.session.close()


def prefix(course_id):
    return f"/campusai/courses/{course_id}/rag"


def snapshot(client, expected):
    result = {}
    for cid, frozen in expected.items():
        materials = client.get(prefix(cid) + "/materials")
        require(isinstance(materials, list), "Invalid materials response")
        current = {}
        for material in materials:
            require(isinstance(material, dict) and positive_int(material.get("courseId"))
                    and material["courseId"] == cid and type(material.get("published")) is bool,
                    "Wrong material course or publication field")
            if not material.get("published") or material.get("parseStatus") != "READY":
                continue
            require(nonempty(material.get("id")) and positive_int(material.get("version"))
                    and positive_int(material.get("chunkCount")), "Invalid published material metadata")
            require(material["id"] not in current, "Duplicate published material")
            current[material["id"]] = {key: material.get(key) for key in
                                      ("version", "filename", "chunkCount", "chapterId")}
        require({mid: row["version"] for mid, row in current.items()} == frozen,
                f"Course {cid} published corpus differs from dataset; freeze all material IDs/versions")
        result[str(cid)] = current
    return result


def validate_source(source, cid, expected):
    require(isinstance(source, dict) and positive_int(source.get("courseId")) and source["courseId"] == cid
            and nonempty(source.get("materialId")) and source["materialId"] in expected[cid]
            and positive_int(source.get("version")) and source["version"] == expected[cid][source["materialId"]]
            and nonempty(source.get("chunkId")) and nonempty(source.get("text")),
            "Returned source is outside frozen corpus or has invalid fields")


def preview(client, cid, mid, version, expected):
    chunks, ids, offset = [], set(), 0
    while True:
        page = client.get(prefix(cid) + "/materials/" + quote(mid, safe="") + "/preview",
                          version=version, offset=offset, limit=30)
        require(isinstance(page, dict) and isinstance(page.get("sources"), list)
                and "nextOffset" in page, "Invalid preview response")
        require(len(page["sources"]) <= 30, "Oversized preview page")
        for source in page["sources"]:
            validate_source(source, cid, expected)
            require(source["materialId"] == mid and source["chunkId"] not in ids, "Wrong/duplicate preview source")
            ids.add(source["chunkId"])
            chunks.append(source)
        following = page["nextOffset"]
        if following is None:
            return chunks
        require(page["sources"] and positive_int(following) and following > offset,
                "Preview cursor did not advance")
        offset = following
        require(len(chunks) <= 100000, "Preview exceeded evaluation safety limit")


def summaries(rows):
    result = {}
    for split in sorted({row["split"] for row in rows}):
        group = [row for row in rows if row["split"] == split]
        supported = [row for row in group if row["supported"]]
        unsupported = [row for row in group if not row["supported"]]
        first_hits = sum(row.get("hitAt1") is True for row in supported)
        hits = sum(row.get("hitAt3") is True for row in supported)
        reciprocal_sum = sum(1 / row["firstRelevantRank"] for row in supported if row.get("firstRelevantRank"))
        empty = sum(row.get("correctEmpty") is True for row in unsupported)
        result[split] = {"supportedQuestions": len(supported), "hitAt1Count": first_hits,
                         "hitAt1": first_hits / len(supported) if supported else None,
                         "hitAt3Count": hits,
                         "hitAt3": hits / len(supported) if supported else None,
                         "mrrAt3": reciprocal_sum / len(supported) if supported else None,
                         "unsupportedQuestions": len(unsupported), "unsupportedEmptyCount": empty,
                         "unsupportedFalsePositiveCount": sum(row.get("correctEmpty") is False for row in unsupported),
                         "requestErrors": sum("error" in row for row in group)}
    return result


def evaluate(client, data, split, report):
    expected, questions = validate_dataset(data, split)
    report.update({"validRun": False, "datasetId": data["datasetId"], "provenance": data["provenance"],
                   "stage": "preflight", "questions": []})
    before = snapshot(client, expected)
    report["corpusBefore"] = before
    cache = {}
    for question in questions:
        if not question["supported"]:
            continue
        gold, cid = question["expectedSource"], question["courseId"]
        key = (cid, gold["materialId"])
        if key not in cache:
            cache[key] = preview(client, cid, gold["materialId"], gold["version"], expected)
            require(len(cache[key]) == before[str(cid)][gold["materialId"]]["chunkCount"], "Preview count mismatch")
        require(any(matches_gold(source, gold) for source in cache[key]),
                "Gold quote/location missing for question " + question["id"])
    report["stage"] = "evaluating"
    for question in questions:
        row = {key: question[key] for key in ("id", "split", "courseId", "question", "supported")}
        row["expectedSource"] = question.get("expectedSource")
        started = time.perf_counter()
        try:
            result = client.get(prefix(question["courseId"]) + "/search", q=question["question"], topK=3)
            require(isinstance(result, dict) and result.get("status") in ("ok", "no_evidence")
                    and isinstance(result.get("hits"), list) and len(result["hits"]) <= 3,
                    "Invalid or changing search result")
            hits = result["hits"]
            require((result["status"] == "ok") == bool(hits), "Inconsistent search status/hits")
            seen = set()
            for hit in hits:
                require(isinstance(hit, dict), "Invalid hit")
                source = hit.get("source")
                validate_source(source, question["courseId"], expected)
                require(source["chunkId"] not in seen, "Duplicate search source")
                seen.add(source["chunkId"])
                require(all(type(hit.get(key)) in (int, float) and math.isfinite(hit[key])
                            for key in ("score", "coverage")) and 0 <= hit["coverage"] <= 1, "Invalid score/coverage")
                fresh = client.get(prefix(question["courseId"]) + "/sources/" + quote(source["chunkId"], safe=""))
                require(fresh == source, "Source changed between search and citation read")
            rank = None
            if question["supported"]:
                rank = next((index for index, hit in enumerate(hits, 1)
                             if matches_gold(hit["source"], question["expectedSource"])), None)
            row.update({"status": result["status"], "top3": hits,
                        "firstRelevantRank": rank,
                        "hitAt1": rank == 1 if question["supported"] else None,
                        "hitAt3": rank is not None if question["supported"] else None,
                        "correctEmpty": not hits if not question["supported"] else None})
        except EvaluationError as error:
            row["error"] = str(error)
        row["elapsedMs"] = round((time.perf_counter() - started) * 1000, 3)
        report["questions"].append(row)
    report["summary"] = summaries(report["questions"])
    report["stage"] = "postflight"
    report["corpusAfter"] = snapshot(client, expected)
    require(before == report["corpusAfter"], "Published corpus metadata changed during evaluation")
    require(not any("error" in row for row in report["questions"]), "Request/source errors invalidate this run")
    report.update({"stage": "complete", "validRun": True,
                   "allExpectationsMet": all(row["hitAt3"] if row["supported"] else row["correctEmpty"]
                                             for row in report["questions"])})


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--username", required=True)
    parser.add_argument("--password-env", default="CAMPUSAI_EVALUATION_PASSWORD")
    parser.add_argument("--dataset", type=Path, required=True)
    parser.add_argument("--split", choices=("all", "development", "acceptance"), default="all")
    parser.add_argument("--revision", required=True, help="Actual deployed revision, supplied by operator; not server-attested")
    parser.add_argument("--operator", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args(argv)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    # Reserve before any HTTP call: never overwrite a first result, including failed runs.
    with args.output.open("x", encoding="utf-8") as handle:
        report = {"startedUtc": dt.datetime.now(dt.timezone.utc).isoformat(), "validRun": False,
                  "stage": "dataset_validation", "topK": 3, "split": args.split,
                  "revision": args.revision, "revisionSource": "operator_supplied_not_server_verified",
                  "operator": args.operator, "username": args.username, "modelRequests": 0,
                  "independence": "Not certified by this tool; provenance is supplied by dataset author"}
        client = None
        try:
            raw = args.dataset.read_bytes()
            report["datasetSha256"] = hashlib.sha256(raw).hexdigest()
            data = json.loads(raw.decode("utf-8-sig"))
            validate_dataset(data, args.split)
            password = os.environ.get(args.password_env)
            require(nonempty(password), "Password environment variable is missing")
            client = Client(args.base_url, args.username, password)
            report["baseUrl"] = client.base
            evaluate(client, data, args.split, report)
        except (EvaluationError, OSError, UnicodeError, json.JSONDecodeError) as error:
            report["error"] = str(error)
        finally:
            if client:
                client.close()
            report["finishedUtc"] = dt.datetime.now(dt.timezone.utc).isoformat()
            json.dump(report, handle, ensure_ascii=False, indent=2, allow_nan=False)
            handle.write("\n")
    print(json.dumps({key: report.get(key) for key in ("validRun", "allExpectationsMet", "stage", "summary")}, ensure_ascii=False))
    return 0 if report["validRun"] else 2


if __name__ == "__main__":
    raise SystemExit(main())
