"""Run states: Paused states resume, Finished states end the run."""
from enum import Enum


class RunState(str, Enum):
    NEEDS_DECISION = "NEEDS_DECISION"
    PAUSED_AUTH = "PAUSED_AUTH"
    PAUSED_QUOTA = "PAUSED_QUOTA"
    PAUSED_BATTERY = "PAUSED_BATTERY"  # battery or heat rule
    PAUSED_MANUAL = "PAUSED_MANUAL"
    CONVERGED = "CONVERGED"
    ROUND_LIMIT_REACHED = "ROUND_LIMIT_REACHED"
    PARTIAL_REVIEW = "PARTIAL_REVIEW"
    FAILED = "FAILED"
    CANCELLED = "CANCELLED"
    ANSWERED = "ANSWERED"  # direct @mention: the named model(s) replied, no debate

    @property
    def is_paused(self) -> bool:
        return self in PAUSED

    @property
    def is_finished(self) -> bool:
        return not self.is_paused

    @property
    def writes_final_pack(self) -> bool:
        return self.is_finished and self is not RunState.CANCELLED


PAUSED = frozenset({
    RunState.NEEDS_DECISION,
    RunState.PAUSED_AUTH,
    RunState.PAUSED_QUOTA,
    RunState.PAUSED_BATTERY,
    RunState.PAUSED_MANUAL,
})
