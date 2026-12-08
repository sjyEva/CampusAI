"""Recalculate the F fixture's hand-scored answers and statistics, without a server."""
from collections import Counter
from datetime import datetime, timedelta
import json
from pathlib import Path


def calculate(data, start, end):
    bank = {item["id"]: item for item in data["questions"]}
    assert len(bank) == len(data["questions"]) == 20
    for course in (1, 2):
        assert Counter(q["type"] for q in bank.values() if q["course"] == course) == {"single": 5, "boolean": 5}
    for q in bank.values():
        if q["type"] == "single":
            assert len(set(q["choices"])) == 4 and q["answer"] in ("A", "B", "C", "D")
        else:
            assert q["answer"] in ("T", "F")
    def eligible(user, course, at):
        return course in data["enrollments"][user] and start <= datetime.fromisoformat(at) < end

    totals = {str(c): dict(visits=0, correct=0, answered=0, popular=Counter(),
                           feedback={"useful": 0, "unhelpful": 0}) for c in (1, 2)}
    scores, wrong, accepted = {}, {user: [] for user in data["enrollments"]}, {}
    for event in data["submissions"]:
        sid, user, course = event["id"], event["user"], event["course"]
        if sid in accepted:
            assert accepted[sid] == event, "Conflicting submission fixture ID"
            continue
        if not event["answers"] or not eligible(user, course, event["at"]):
            continue
        hits = 0
        for qid, answer in event["answers"].items():
            assert bank[qid]["course"] == course
            if bank[qid]["answer"] == answer:
                hits += 1
            else:
                wrong[user].append(qid)
        count = len(event["answers"])
        scores[sid] = [hits, count]
        accepted[sid] = event
        totals[str(course)]["correct"] += hits
        totals[str(course)]["answered"] += count
    visits, asks = {}, {}
    for event in data["visits"]:
        eid, user, course, at = event
        if eid in visits:
            assert visits[eid] == event
        elif eligible(user, course, at):
            visits[eid] = event
            totals[str(course)]["visits"] += 1
    for event in data["asks"]:
        eid, user, course, at, question = event
        if eid in asks:
            assert asks[eid] == event
        elif eligible(user, course, at):
            asks[eid] = event
            totals[str(course)]["popular"][" ".join(question.split())] += 1
    for qid, user, rating in data["feedback"]:
        if qid in asks:
            assert asks[qid][1] == user
            totals[str(asks[qid][2])]["feedback"][rating] += 1
    overall = [sum(x[key] for x in totals.values()) for key in ("correct", "answered")]
    return dict(scores=scores, wrong=wrong, courses=totals, overall=overall)


def main():
    path = Path(__file__).resolve().parents[1] / "docs/f-acceptance/exercise-fixture.json"
    data = json.loads(path.read_text(encoding="utf8"))
    start, end = (datetime.fromisoformat(data["window"][k]) for k in ("from", "until"))
    actual = calculate(data, start, end)
    assert actual == data["expected"], actual
    empty = calculate(data, start - timedelta(days=7), start)
    assert empty["overall"] == [0, 0] and not empty["scores"]
    for stats in empty["courses"].values():
        assert stats["answered"] == stats["visits"] == 0 and not stats["popular"]
    print(json.dumps(actual, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
