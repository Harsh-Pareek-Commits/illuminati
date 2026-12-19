"""Turn raw CLI output into a trusted response, or reject it.

Three steps, all required:
1. extract_single_json: strip code fences and accept exactly one top-level JSON object.
2. Pydantic shape check (models.py).
3. check_state: the response must belong to this run, round, agent, call type and
   doc version, and may only reference issues and requirements that exist.
"""
import json
from dataclasses import dataclass

from pydantic import ValidationError

from .models import ReviewResponse


class InvalidResponse(Exception):
    """The response is rejected; it never changes state."""


def extract_single_json(text: str) -> dict:
    """Return the one JSON object in text. Zero or several objects is an error."""
    cleaned = text.replace("```json", "```")
    if "```" in cleaned:
        parts = cleaned.split("```")
        fenced = [parts[i] for i in range(1, len(parts), 2)]
        cleaned = "\n".join(fenced) if fenced else cleaned
    decoder = json.JSONDecoder()
    found = []
    i = 0
    while i < len(cleaned):
        if cleaned[i] == "{":
            try:
                obj, end = decoder.raw_decode(cleaned, i)
            except json.JSONDecodeError:
                i += 1
                continue
            if isinstance(obj, dict):
                found.append(obj)
            i = end
        else:
            i += 1
    if len(found) != 1:
        raise InvalidResponse(f"expected exactly one JSON object, found {len(found)}")
    return found[0]


@dataclass(frozen=True)
class Expected:
    """What the orchestrator expects from this specific call."""

    run_id: str
    round: int
    agent: str
    doc_version: int
    known_issue_ids: frozenset[str]
    pending_for_agent: frozenset[str]  # issues this critic must verify
    requirement_ids: frozenset[str]
    proposed_merges: frozenset[tuple[str, str]]  # (absorbed, into) awaiting this critic


def check_state(resp: ReviewResponse, exp: Expected) -> None:
    problems = []
    for field in ("run_id", "round", "agent", "doc_version"):
        if getattr(resp, field) != getattr(exp, field):
            problems.append(f"{field} is {getattr(resp, field)!r}, expected {getattr(exp, field)!r}")
    for v in resp.verified:
        if v.issue_id not in exp.pending_for_agent:
            problems.append(f"verified {v.issue_id}, which this agent was not asked to verify")
    for issue in resp.issues:
        if issue.duplicate_of and issue.duplicate_of not in exp.known_issue_ids:
            problems.append(f"duplicate_of unknown issue {issue.duplicate_of}")
    for c in resp.coverage_confirmations:
        if c.requirement not in exp.requirement_ids:
            problems.append(f"coverage for unknown requirement {c.requirement}")
    for m in resp.merge_confirmations:
        if (m.absorbed, m.into) not in exp.proposed_merges:
            problems.append(f"merge {m.absorbed}->{m.into} was not proposed to this agent")
    if resp.verdict == "approved" and any(i.severity in ("P1", "P2") for i in resp.issues):
        problems.append("verdict 'approved' but P1/P2 issues raised")
    if problems:
        raise InvalidResponse("; ".join(problems))


def parse_review(text: str, exp: Expected) -> ReviewResponse:
    data = extract_single_json(text)
    try:
        resp = ReviewResponse.model_validate(data)
    except ValidationError as e:
        raise InvalidResponse(f"shape: {e.error_count()} errors: {e.errors()[0]['msg']}") from e
    check_state(resp, exp)
    return resp
