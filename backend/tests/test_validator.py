import json
from pathlib import Path

import pytest

from illuminati.agents import AgentError, ErrorKind, MockAdapter
from illuminati.validator import Expected, InvalidResponse, extract_single_json, parse_review

FIXTURES = Path(__file__).parent / "fixtures"

EXP = Expected(
    run_id="run_7",
    round=2,
    agent="codex",
    doc_version=3,
    known_issue_ids=frozenset({"ISS-004", "ISS-005", "ISS-007"}),
    pending_for_agent=frozenset({"ISS-004"}),
    requirement_ids=frozenset({"R-01", "R-02", "R-03"}),
    proposed_merges=frozenset({("ISS-007", "ISS-005")}),
)


def recorded_review() -> str:
    return MockAdapter.from_fixture("codex", FIXTURES / "review_round2_codex.json").call("p").text


def test_recorded_review_passes_all_three_steps():
    resp = parse_review(recorded_review(), EXP)
    assert resp.verified[0].result == "failed"
    assert resp.coverage_confirmations[0].requirement == "R-03"


@pytest.mark.parametrize("text", ['{"a": 1} {"b": 2}', "no json at all", "{broken"])
def test_extract_requires_exactly_one_object(text):
    with pytest.raises(InvalidResponse):
        extract_single_json(text)


def test_extract_ignores_prose_around_one_object():
    assert extract_single_json('Sure! {"ok": true} Hope this helps.') == {"ok": True}


@pytest.mark.parametrize(
    "field,value",
    [("run_id", "run_8"), ("round", 1), ("agent", "gemini"), ("doc_version", 2)],
)
def test_wrong_call_identity_is_rejected(field, value):
    data = extract_single_json(recorded_review())
    data[field] = value
    with pytest.raises(InvalidResponse, match=f"{field} is"):
        parse_review(json.dumps(data), EXP)


def test_verifying_an_issue_not_assigned_is_rejected():
    exp = Expected(**{**EXP.__dict__, "pending_for_agent": frozenset()})
    with pytest.raises(InvalidResponse, match="not asked to verify"):
        parse_review(recorded_review(), exp)


def test_unproposed_merge_is_rejected():
    exp = Expected(**{**EXP.__dict__, "proposed_merges": frozenset()})
    with pytest.raises(InvalidResponse, match="was not proposed"):
        parse_review(recorded_review(), exp)


def test_approved_with_p1_is_rejected():
    text = recorded_review().replace('"changes_required"', '"approved"')
    with pytest.raises(InvalidResponse, match="approved"):
        parse_review(text, EXP)


def test_extra_fields_are_rejected():
    text = recorded_review().replace('"verdict":', '"chatty_summary": "great doc", "verdict":')
    with pytest.raises(InvalidResponse, match="shape"):
        parse_review(text, EXP)


def test_mock_replays_classified_errors():
    mock = MockAdapter.from_fixture("codex", FIXTURES / "review_round2_codex.json")
    mock.call("first")
    with pytest.raises(AgentError) as err:
        mock.call("second")
    assert err.value.kind is ErrorKind.QUOTA
    assert mock.calls_made == 2
