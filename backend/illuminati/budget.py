"""Call budgets per debate mode. Ceilings, not targets: a run stops as soon as it converges."""
from dataclasses import dataclass
from enum import Enum


class Mode(str, Enum):
    QUICK = "quick"
    STANDARD = "standard"
    DEEP = "deep"


@dataclass(frozen=True)
class ModeLimits:
    critics: int
    max_rounds: int
    max_retries: int
    final_pack_check: bool

    def max_calls(self, software: bool) -> int:
        clarify = 1
        draft = 1
        reviews = self.critics * self.max_rounds
        revisions = self.max_rounds - 1
        if not software:
            # Non-software task types: Python assembles the single output file.
            return clarify + draft + reviews + revisions
        writing = 1
        check = 1 if self.final_pack_check else 0
        return clarify + draft + reviews + revisions + writing + check


LIMITS = {
    Mode.QUICK: ModeLimits(critics=1, max_rounds=2, max_retries=2, final_pack_check=False),
    Mode.STANDARD: ModeLimits(critics=2, max_rounds=3, max_retries=3, final_pack_check=True),
    Mode.DEEP: ModeLimits(critics=2, max_rounds=5, max_retries=4, final_pack_check=True),
}


class BudgetExceeded(Exception):
    """Raised before a call that would exceed the run's budget. The run then ends as ROUND_LIMIT_REACHED."""


class Budget:
    """Tracks cumulative calls, retries and tokens for one run."""

    def __init__(self, mode: Mode, software: bool, token_cap: int | None = None):
        limits = LIMITS[mode]
        self.max_calls = limits.max_calls(software)
        self.max_retries = limits.max_retries
        self.token_cap = token_cap
        self.calls = 0
        self.retries = 0
        self.tokens = 0

    @property
    def calls_left(self) -> int:
        return self.max_calls - self.calls

    def can_afford(self, calls: int) -> bool:
        return self.calls + calls <= self.max_calls

    def charge_call(self) -> None:
        if not self.can_afford(1):
            raise BudgetExceeded(f"call budget of {self.max_calls} used up")
        self.calls += 1

    def charge_retry(self) -> None:
        if self.retries + 1 > self.max_retries:
            raise BudgetExceeded(f"retry budget of {self.max_retries} used up")
        self.retries += 1

    def charge_tokens(self, tokens: int) -> None:
        self.tokens += tokens
        if self.token_cap is not None and self.tokens > self.token_cap:
            raise BudgetExceeded(f"token budget of {self.token_cap} used up")
