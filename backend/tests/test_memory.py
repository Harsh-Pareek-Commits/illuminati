"""Chat memory (a short index of earlier turns, kept by Python, no model calls) and the choices format."""
import json

from illuminati import engine as E

from test_engine import run, done


def test_gist_keeps_headings_and_first_words_without_markup():
    md = "# Plan\n\nUse **Postgres** for the store. It is simple.\n\n## Risks\n\n| a | b |\n|---|---|\n| x | y |\n" \
         "```py\nprint(1)\n```\n" + "More words. " * 60
    g = E.gist(md)
    assert g.startswith("Covers: Plan; Risks. Use Postgres for the store.")
    assert "print(1)" not in g and "|" not in g and "**" not in g and len(g) <= 281


def test_gist_names_the_options():
    md = 'Pick one.\n```choices\n[{"title": "Goa"}, {"title": "Manali", "pick": true}]\n```'
    assert E.gist(md) == "Pick one. Options: Goa, Manali."


def test_memory_keeps_newest_turns_within_budget():
    earlier = [{"q": f"question {i}", "a": "answer " + "x" * 200} for i in range(40)]
    text = E.memory_text({"earlier": earlier})
    assert "older topics left out" in text and "question 39" in text and "question 0 " not in text
    assert len(text) < E.MEMORY_MAX + 200
    proj = E.memory_text({"project_memory": [{"title": "Trip", "gist": "Goa in March"}]})
    assert proj == "Other chats in this project (for context only):\n- Trip: Goa in March"
    assert E.memory_text({}) == ""


def test_architect_reads_memory_and_choices_and_done_carries_gist(tmp_path):
    log = tmp_path / "p.log"
    ev = run(tmp_path, {"task": "plan a trip", "architect": "a",
                        "earlier": [{"q": "budget?", "a": "About 40,000 rupees."}],
                        "project_memory": [{"title": "Visa", "gist": "No visa needed."}]},
             env_extra={"FAKE_LOG": str(log)})
    d = done(ev)
    assert d["state"] == "CONVERGED" and d["gist"] == E.gist(d["final"])
    prompts = log.read_text().split("<<<END>>>")
    draft = next(p for p in prompts if "You are the architect" in p)
    assert "Asked: budget? | Answer: About 40,000 rupees." in draft and "- Visa: No visa needed." in draft
    assert "```choices" in draft
    review = next(p for p in prompts if "a critic in a small council" in p)
    assert "budget?" not in review  # critics don't get the memory (tokens)


def test_direct_reply_reads_memory(tmp_path):
    log = tmp_path / "p.log"
    ev = run(tmp_path, {"task": "hi", "direct": ["b"], "earlier": [{"q": "old topic", "a": "old answer"}]},
             env_extra={"FAKE_LOG": str(log)})
    assert "Asked: old topic" in log.read_text()
    assert done(ev).get("gist")
