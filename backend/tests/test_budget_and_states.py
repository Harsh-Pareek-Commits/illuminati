import pytest

from illuminati.budget import LIMITS, Budget, BudgetExceeded, Mode
from illuminati.states import RunState


@pytest.mark.parametrize(
    "mode,software,expected",
    [
        (Mode.QUICK, True, 6), (Mode.STANDARD, True, 12), (Mode.DEEP, True, 18),
        (Mode.QUICK, False, 5), (Mode.STANDARD, False, 10), (Mode.DEEP, False, 16),
    ],
)
def test_call_budgets_match_frozen_architecture(mode, software, expected):
    assert LIMITS[mode].max_calls(software) == expected


def test_budget_refuses_the_call_that_would_exceed_it():
    b = Budget(Mode.QUICK, software=False)
    for _ in range(5):
        b.charge_call()
    assert b.calls_left == 0
    with pytest.raises(BudgetExceeded):
        b.charge_call()


def test_retry_and_token_caps():
    b = Budget(Mode.QUICK, software=True, token_cap=1000)
    b.charge_retry(); b.charge_retry()
    with pytest.raises(BudgetExceeded):
        b.charge_retry()
    b.charge_tokens(900)
    with pytest.raises(BudgetExceeded):
        b.charge_tokens(200)


def test_paused_and_finished_states():
    paused = {s for s in RunState if s.is_paused}
    assert paused == {
        RunState.NEEDS_DECISION, RunState.PAUSED_AUTH, RunState.PAUSED_QUOTA,
        RunState.PAUSED_BATTERY, RunState.PAUSED_MANUAL,
    }
    assert RunState.ROUND_LIMIT_REACHED.writes_final_pack
    assert not RunState.CANCELLED.writes_final_pack
    assert not RunState.PAUSED_QUOTA.writes_final_pack
