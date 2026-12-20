"""Plan and limits are parsed from each tool's own output; unknown stays unknown."""
from illuminati import usage as U


def test_codex_app_server_shape():
    account = {"account": {"type": "chatgpt", "email": "h@x.com", "planType": "plus"}}
    limits = {"rateLimits": {"limitId": "codex", "planType": "plus",
                             "primary": {"usedPercent": 27, "windowDurationMins": 300, "resetsAt": 1766300000},
                             "secondary": {"usedPercent": 8, "windowDurationMins": 10080, "resetsAt": 1766800000}}}
    r = U.parse_codex(account, limits)
    assert r["plan"] == "Plus"
    assert r["limits"] == [{"name": "5-hour limit", "left": 73, "resets_at": 1766300000, "detail": ""},
                           {"name": "Weekly limit", "left": 92, "resets_at": 1766800000, "detail": ""}]


def test_codex_multi_bucket_names_each_bucket():
    limits = {"rateLimitsByLimitId": {
        "codex": {"limitName": "Codex", "primary": {"usedPercent": 10, "windowDurationMins": 300}},
        "other": {"limitName": "GPT-5.5", "primary": {"usedPercent": 50, "windowDurationMins": 300}}}}
    names = [l["name"] for l in U.parse_codex({}, limits)["limits"]]
    assert names == ["Codex · 5-hour limit", "GPT-5.5 · 5-hour limit"]


def test_generic_quota_json():
    doc = {"tier": "google_ai_pro", "quotas": [
        {"modelGroup": "Gemini models", "window": "FIVE_HOUR", "remainingFraction": 0.64, "resetTime": "2026-12-20T15:00:00Z"},
        {"modelGroup": "Gemini models", "window": "WEEKLY", "remainingPercent": 88}]}
    r = U.parse_quota_json(doc)
    assert r["plan"] == "Google ai pro"
    assert [(l["name"], l["left"]) for l in r["limits"]] == [("Gemini models · 5-hour", 64), ("Gemini models · weekly", 88)]
    from datetime import datetime, timezone
    assert r["limits"][0]["resets_at"] == int(datetime(2026, 12, 20, 15, tzinfo=timezone.utc).timestamp())


def test_claude_usage_screen():
    screen = ("\x1b[1mSettings: Status\x1b[0m\n  Login method: Claude Max Account\n"
              "  Current session\n  ████████░░░░  23% used\n  Resets 3:10pm (Asia/Calcutta)\n"
              "  Current week (all models)\n  ██░░░░░░░░  41% used\n  Resets Dec 24, 9am\n")
    r = U.parse_claude_screen(screen)
    assert r["plan"] == "Max"
    assert [(l["name"], l["left"]) for l in r["limits"]] == [("Current session", 77), ("Current week (all models)", 59)]
    assert r["limits"][0]["detail"].startswith("Resets 3:10pm")


def test_nothing_reported_stays_empty():
    assert U.parse_quota_json({"foo": 1}) == {"plan": None, "limits": []}
    assert U.parse_claude_screen("hello")["limits"] == []


def test_antigravity_labels_are_tidy():
    assert U.tidy_label("Weekly Limit Remaining", "weekly") == "Weekly limit"
    assert U.tidy_label("Five Hour Limit Remaining", "5h") == "5-hour limit"
    assert U.tidy_label("", "FIVE_HOUR") == "5-hour limit"


def test_claude_commands_never_send_text_and_enter_together():
    for _, keys in U.CLAUDE_STEPS:
        assert keys in ("\r", "\x1b") or "\r" not in keys
