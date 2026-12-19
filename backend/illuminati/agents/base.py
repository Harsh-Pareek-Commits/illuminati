"""Agent adapter interface. Real CLI adapters arrive in Phase 1, built on Phase 0 results."""
from dataclasses import dataclass
from enum import Enum
from typing import Protocol


class ErrorKind(str, Enum):
    """Kept apart on purpose: each leads to a different run state."""

    AUTH_EXPIRED = "auth_expired"    # -> PAUSED_AUTH
    QUOTA = "quota"                  # -> PAUSED_QUOTA
    NETWORK = "network"              # -> retry, then pause
    TIMEOUT = "timeout"              # -> retry
    OTHER = "other"                  # -> retry, then FAILED / PARTIAL_REVIEW


class AgentError(Exception):
    def __init__(self, kind: ErrorKind, message: str):
        super().__init__(message)
        self.kind = kind


@dataclass(frozen=True)
class AgentResult:
    text: str
    input_tokens: int | None = None   # None = not reported by the CLI; never guessed here
    output_tokens: int | None = None
    seconds: float = 0.0


class AgentAdapter(Protocol):
    name: str

    def call(self, prompt: str, *, effort: str = "medium", timeout_s: int = 300) -> AgentResult:
        """Run one non-interactive call. Raises AgentError with a classified kind."""
        ...
