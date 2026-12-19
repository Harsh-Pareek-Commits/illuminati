"""Structured agent responses. Pydantic checks shape; validator.check_state checks meaning."""
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

Severity = Literal["P1", "P2", "P3"]


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid")


class Verification(Strict):
    issue_id: str
    result: Literal["passed", "failed"]
    note: str = Field(default="", max_length=500)


class NewIssue(Strict):
    duplicate_of: str | None = None
    section: str
    severity: Severity
    problem: str = Field(max_length=500)
    fix: str = Field(max_length=500)


class CoverageConfirmation(Strict):
    requirement: str
    section: str
    verdict: Literal["covered", "missing", "unclear"]


class MergeConfirmation(Strict):
    absorbed: str
    into: str
    accept: bool


class ReviewResponse(Strict):
    run_id: str
    round: int = Field(ge=1)
    agent: str
    type: Literal["review"]
    doc_version: int = Field(ge=1)
    verdict: Literal["approved", "changes_required"]
    verified: list[Verification] = []
    issues: list[NewIssue] = []
    coverage_confirmations: list[CoverageConfirmation] = []
    merge_confirmations: list[MergeConfirmation] = []
