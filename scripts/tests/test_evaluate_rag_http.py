import copy
import importlib.util
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


SPEC = importlib.util.spec_from_file_location("evaluate_rag_http", Path(__file__).parents[1] / "evaluate-rag-http.py")
runner = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(runner)


def source(chunk="chunk-1", text="事务通过原子性保证操作全部成功或全部失败。", start=2, end=4):
    return {"chunkId": chunk, "materialId": "material-1", "courseId": 1, "version": 1,
            "filename": "lecture.txt", "text": text, "paragraphStart": start, "paragraphEnd": end,
            "pageNumber": None, "slideNumber": None, "sheetName": None, "cellRange": None, "heading": None}


def dataset():
    return {"schemaVersion": 1, "datasetId": "unit-only", "provenance": "Developer-authored unit fixtures",
            "courses": [{"courseId": 1, "materials": [{"id": "material-1", "version": 1}]}],
            "questions": [{"id": "S1", "split": "development", "courseId": 1,
                           "question": "事务的原子性是什么？", "supported": True,
                           "expectedSource": {"materialId": "material-1", "version": 1,
                                              "quote": "全部成功或全部失败",
                                              "location": {"paragraphStart": 3, "paragraphEnd": 3}}},
                          {"id": "U1", "split": "development", "courseId": 1,
                           "question": "量子纠缠如何计算？", "supported": False}]}


class FakeClient:
    def __init__(self):
        self.calls = []
        self.material = {"id": "material-1", "courseId": 1, "version": 1, "filename": "lecture.txt",
                         "chunkCount": 1, "chapterId": None, "parseStatus": "READY", "published": True}
        self.hit = {"source": source(), "score": 2.5, "coverage": 0.75}
        self.extra_hits = []
        self.negative_hit = False
        self.change_after = False
        self.change_source = False
        self.fail_search = False
        self.extra_material = False
        self.paged = False
        self.bad_cursor = False
        self.lists = 0
        self.base = "http://127.0.0.1:18081"

    def get(self, path, **params):
        self.calls.append((path, params))
        if path.endswith("/materials"):
            self.lists += 1
            result = [copy.deepcopy(self.material)]
            if self.change_after and self.lists > 1:
                result[0]["version"] = 2
            if self.extra_material:
                result.append(dict(self.material, id="unexpected"))
            return result
        if path.endswith("/preview"):
            if self.bad_cursor:
                return {"sources": [source()], "nextOffset": 0}
            if self.paged and params["offset"] == 0:
                return {"sources": [source("intro", "导论介绍课程范围。", 1, 1)], "nextOffset": 4}
            return {"sources": [source()] + [hit["source"] for hit in self.extra_hits], "nextOffset": None}
        if path.endswith("/search"):
            if self.fail_search:
                raise runner.EvaluationError("network failure")
            hits = copy.deepcopy(self.extra_hits + [self.hit]) if "原子性" in params["q"] or self.negative_hit else []
            return {"status": "ok" if hits else "no_evidence", "hits": hits}
        if "/sources/" in path:
            for hit in self.extra_hits:
                if path.endswith("/" + hit["source"]["chunkId"]):
                    return copy.deepcopy(hit["source"])
            return source(text="changed text") if self.change_source else copy.deepcopy(self.hit["source"])
        raise AssertionError(path)

    def close(self):
        pass


class EvaluationTests(unittest.TestCase):
    def run_report(self, client=None, data=None):
        report = {"validRun": False}
        runner.evaluate(client or FakeClient(), data or dataset(), "all", report)
        return report

    def test_real_source_checks_and_separate_denominators(self):
        client = FakeClient()
        report = self.run_report(client)
        self.assertTrue(report["validRun"])
        self.assertTrue(report["allExpectationsMet"])
        self.assertEqual(report["questions"][0]["firstRelevantRank"], 1)
        self.assertTrue(report["questions"][0]["hitAt1"])
        self.assertEqual(report["summary"]["development"], {"supportedQuestions": 1,
                         "hitAt1Count": 1, "hitAt1": 1.0, "mrrAt3": 1.0, "hitAt3Count": 1,
                         "hitAt3": 1.0, "unsupportedQuestions": 1, "unsupportedEmptyCount": 1,
                         "unsupportedFalsePositiveCount": 0, "requestErrors": 0})
        self.assertTrue(any("/sources/" in path for path, _ in client.calls))
        self.assertTrue(all(path.endswith(("/materials", "/preview", "/search")) or "/sources/" in path
                            for path, _ in client.calls))

    def test_first_matching_rank_uses_order_and_only_counts_once(self):
        for rank in (2, 3):
            with self.subTest(rank=rank):
                client = FakeClient()
                client.material["chunkCount"] = 3
                client.extra_hits = [dict(client.hit, source=source("wrong-page", start=9, end=10)),
                                     dict(client.hit, source=source("other-gold") if rank == 2
                                          else source("wrong-text", "导论介绍课程范围。"))]
                report = self.run_report(client)
                self.assertTrue(report["allExpectationsMet"])
                row = report["questions"][0]
                self.assertEqual(row["firstRelevantRank"], rank)
                self.assertFalse(row["hitAt1"])
                self.assertTrue(row["hitAt3"])
                summary = report["summary"]["development"]
                self.assertEqual(summary["hitAt1"], 0)
                self.assertAlmostEqual(summary["mrrAt3"], 1 / rank)

    def test_misses_lower_mean_and_unsupported_questions_do_not(self):
        client = FakeClient()
        client.material["chunkCount"] = 2
        client.extra_hits = [dict(client.hit, source=source("intro", "导论介绍课程范围。", 1, 1))]
        data = dataset()
        data["questions"].append(dict(data["questions"][0], id="S2", question="怎样避免部分提交？"))
        report = self.run_report(client, data)
        self.assertFalse(report["allExpectationsMet"])
        self.assertIsNone(report["questions"][2]["firstRelevantRank"])
        summary = report["summary"]["development"]
        self.assertEqual(summary["hitAt3"], 0.5)
        self.assertEqual(summary["mrrAt3"], 0.25)

    def test_no_evidence_false_positive_is_preserved(self):
        client = FakeClient()
        client.negative_hit = True
        report = self.run_report(client)
        self.assertTrue(report["validRun"])
        self.assertFalse(report["allExpectationsMet"])
        self.assertIsNone(report["questions"][1]["firstRelevantRank"])
        self.assertIsNone(report["questions"][1]["hitAt1"])
        self.assertEqual(report["summary"]["development"]["mrrAt3"], 1)
        self.assertEqual(report["summary"]["development"]["unsupportedFalsePositiveCount"], 1)

    def test_quote_without_correct_location_is_not_a_hit(self):
        client = FakeClient()
        client.hit["source"] = source(start=9, end=10)
        report = self.run_report(client)
        self.assertIsNone(report["questions"][0]["firstRelevantRank"])
        self.assertFalse(report["questions"][0]["hitAt1"])
        self.assertEqual(report["summary"]["development"]["mrrAt3"], 0)
        self.assertFalse(report["questions"][0]["hitAt3"])

    def test_boolean_page_or_slide_is_not_a_numeric_gold_location(self):
        gold = dataset()["questions"][0]["expectedSource"]
        for field in ("pageNumber", "slideNumber"):
            with self.subTest(field=field):
                gold["location"] = {field: 1}
                candidate = source()
                candidate[field] = True
                self.assertFalse(runner.matches_gold(candidate, gold))
                candidate[field] = 1
                self.assertTrue(runner.matches_gold(candidate, gold))

    def test_sheet_location_requires_strings(self):
        gold = dataset()["questions"][0]["expectedSource"]
        gold["location"] = {"sheetName": "1", "cellRange": "B3:D8"}
        candidate = source()
        candidate.update(sheetName=1, cellRange="B3:D8")
        self.assertFalse(runner.matches_gold(candidate, gold))
        candidate["sheetName"] = "1"
        self.assertTrue(runner.matches_gold(candidate, gold))

    def test_gold_missing_stops_before_any_question(self):
        data = dataset()
        data["questions"][0]["expectedSource"]["quote"] = "原文中不存在的标注"
        client = FakeClient()
        with self.assertRaisesRegex(runner.EvaluationError, "Gold quote/location"):
            self.run_report(client, data)
        self.assertFalse(any(path.endswith("/search") for path, _ in client.calls))

    def test_extra_published_material_rejects_contaminated_corpus(self):
        client = FakeClient()
        client.extra_material = True
        with self.assertRaisesRegex(runner.EvaluationError, "corpus differs"):
            self.run_report(client)

    def test_postflight_version_change_invalidates_results(self):
        client = FakeClient()
        client.change_after = True
        report = {"validRun": False}
        with self.assertRaisesRegex(runner.EvaluationError, "corpus differs"):
            runner.evaluate(client, dataset(), "all", report)
        self.assertFalse(report["validRun"])
        self.assertEqual(len(report["questions"]), 2)

    def test_stale_citation_invalidates_run(self):
        client = FakeClient()
        client.change_source = True
        report = {"validRun": False}
        with self.assertRaisesRegex(runner.EvaluationError, "Request/source"):
            runner.evaluate(client, dataset(), "all", report)
        self.assertIn("Source changed", report["questions"][0]["error"])
        self.assertNotIn("firstRelevantRank", report["questions"][0])
        self.assertEqual(report["summary"]["development"]["mrrAt3"], 0)

    def test_request_error_is_not_correct_empty_or_false_positive(self):
        client = FakeClient()
        client.fail_search = True
        report = {"validRun": False}
        with self.assertRaises(runner.EvaluationError):
            runner.evaluate(client, dataset(), "all", report)
        summary = report["summary"]["development"]
        self.assertEqual((summary["supportedQuestions"], summary["hitAt1"], summary["mrrAt3"]), (1, 0, 0))
        self.assertEqual((summary["unsupportedEmptyCount"], summary["unsupportedFalsePositiveCount"],
                          summary["requestErrors"]), (0, 0, 2))

    def test_preview_follows_server_cursor_not_page_size(self):
        client = FakeClient()
        client.paged = True
        client.material["chunkCount"] = 2
        self.run_report(client)
        offsets = [params["offset"] for path, params in client.calls if path.endswith("/preview")]
        self.assertEqual(offsets, [0, 4])

    def test_bad_cursor_is_rejected(self):
        client = FakeClient()
        client.bad_cursor = True
        with self.assertRaisesRegex(runner.EvaluationError, "cursor"):
            self.run_report(client)

    def test_dataset_rejects_invalid_types_duplicates_and_gold_version(self):
        mutations = [lambda d: d["questions"].append(copy.deepcopy(d["questions"][0])),
                     lambda d: d["questions"][0].update(supported="true"),
                     lambda d: d["questions"][0]["expectedSource"].update(version=2),
                     lambda d: d["questions"][0]["expectedSource"].update(materialId=[]),
                     lambda d: d.update(schemaVersion=True),
                     lambda d: d["questions"][0]["expectedSource"].update(location={"pageNumber": True})]
        for mutation in mutations:
            with self.subTest(mutation=mutation):
                data = dataset()
                mutation(data)
                with self.assertRaises(runner.EvaluationError):
                    runner.validate_dataset(data)

    def test_split_selection_keeps_actual_counts(self):
        data = dataset()
        data["questions"][1]["split"] = "acceptance"
        report = {"validRun": False}
        runner.evaluate(FakeClient(), data, "acceptance", report)
        self.assertIsNone(report["summary"]["acceptance"]["hitAt1"])
        self.assertIsNone(report["summary"]["acceptance"]["mrrAt3"])
        self.assertIsNone(report["summary"]["acceptance"]["hitAt3"])
        self.assertEqual(report["summary"]["acceptance"]["unsupportedQuestions"], 1)
        with self.assertRaisesRegex(runner.EvaluationError, "no questions"):
            runner.validate_dataset(dataset(), "acceptance")

    def test_output_is_exclusive_before_network_and_excludes_password(self):
        with tempfile.TemporaryDirectory() as directory:
            data_path, result_path = Path(directory) / "private.json", Path(directory) / "result.json"
            data_path.write_text(json.dumps(dataset()), encoding="utf-8")
            args = ["--base-url", "http://127.0.0.1:18081", "--username", "student", "--dataset", str(data_path),
                    "--revision", "test-revision", "--operator", "unit-test", "--output", str(result_path)]
            with patch.object(runner, "Client", return_value=FakeClient()) as constructor, \
                    patch.dict(os.environ, {"CAMPUSAI_EVALUATION_PASSWORD": "private-test-password"}), \
                    patch("sys.stdout", new_callable=io.StringIO):
                self.assertEqual(runner.main(args), 0)
                saved = result_path.read_bytes()
                self.assertNotIn(b"private-test-password", saved)
                self.assertIn(b"datasetSha256", saved)
                with self.assertRaises(FileExistsError):
                    runner.main(args)
                self.assertEqual(constructor.call_count, 1)
                self.assertEqual(result_path.read_bytes(), saved)

    def test_http_business_error_and_redirect_are_rejected(self):
        for http, body in [(200, {"code": 409, "msg": "private arbitrary content"}),
                           (302, {"code": 200, "data": []})]:
            with self.subTest(http=http), patch.object(runner.requests, "Session") as session:
                session.return_value.post.return_value.status_code = 200
                session.return_value.post.return_value.json.return_value = {"code": 200, "token": "private-token"}
                session.return_value.get.return_value.status_code = http
                session.return_value.get.return_value.json.return_value = body
                client = runner.Client("http://localhost:8080", "student", "password")
                with self.assertRaises(runner.EvaluationError) as raised:
                    client.get("/test")
                self.assertNotIn("private", str(raised.exception))
                self.assertFalse(session.return_value.get.call_args.kwargs["allow_redirects"])


if __name__ == "__main__":
    unittest.main()
