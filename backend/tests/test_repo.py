"""Repo mode: edit blocks are parsed and applied all-or-nothing, never outside the repo."""
import os
import subprocess

import pytest

from illuminati import repo as R

REPLY = """I fixed the strike filter and added a note.

<<<EDIT app/src/Strikes.kt
<<<<<<< SEARCH
val step = 50
=======
val step = 100
>>>>>>> REPLACE
>>>

<<<NEW docs/NOTES.md
Strikes step is 100 for BANKNIFTY.
>>>

<<<DELETE old.txt>>>

Not changed: kept the cache because it is cheap."""


@pytest.fixture
def repo(tmp_path):
    r = tmp_path / "r"
    (r / "app/src").mkdir(parents=True)
    (r / "app/src/Strikes.kt").write_text("fun f() {\n    val step = 50\n}\n")
    (r / "old.txt").write_text("bye\n")
    (r / "README.md").write_text("# NIFTY Desk\n")
    env = {**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t",
           "GIT_COMMITTER_EMAIL": "t@t"}
    for c in (["init", "-q", "-b", "main"], ["add", "-A"], ["commit", "-q", "-m", "init"]):
        subprocess.run(["git", "-C", str(r), *c], check=True, env=env)
    return str(r)


def test_split_and_apply(repo):
    prose, edits = R.split_edits(REPLY)
    assert prose.startswith("I fixed the strike filter") and "Not changed" in prose and "<<<" not in prose
    assert [e["op"] for e in edits] == ["edit", "new", "delete"]
    base = R.start_branch(repo, "illuminati/t1")
    changed = R.apply_edits(repo, edits)
    assert sorted(changed) == ["app/src/Strikes.kt", "docs/NOTES.md", "old.txt"]
    assert "val step = 100" in open(os.path.join(repo, "app/src/Strikes.kt")).read()
    d, files = R.diff(repo, base)
    assert "+    val step = 100" in d and {f["path"] for f in files} == set(changed)


def test_all_or_nothing(repo):
    edits = [{"op": "new", "path": "a.txt", "content": "x"},
             {"op": "edit", "path": "README.md", "pairs": [("not there", "y")]}]
    with pytest.raises(R.EditError, match="not found"):
        R.apply_edits(repo, edits)
    assert not os.path.exists(os.path.join(repo, "a.txt"))  # nothing written


@pytest.mark.parametrize("bad", ["../x", "/etc/passwd", ".git/config", "a/../../x", "C:/x"])
def test_paths_outside_repo_are_refused(repo, bad):
    with pytest.raises(R.EditError):
        R.apply_edits(repo, [{"op": "new", "path": bad, "content": "x"}])


def test_symlink_escape_refused(repo, tmp_path):
    os.symlink(str(tmp_path), os.path.join(repo, "link"))
    with pytest.raises(R.EditError, match="outside"):
        R.apply_edits(repo, [{"op": "new", "path": "link/evil.txt", "content": "x"}])


def test_ambiguous_search_is_refused(repo):
    with open(os.path.join(repo, "dup.txt"), "w") as f:
        f.write("a\na\n")
    with pytest.raises(R.EditError, match="2 times"):
        R.apply_edits(repo, [{"op": "edit", "path": "dup.txt", "pairs": [("a\n", "b\n")]}])


def test_context_bundle_and_list(repo):
    text, used = R.file_bundle(repo, ["README.md", "../etc", "missing.kt", "app/src/Strikes.kt"])
    assert used == ["README.md", "app/src/Strikes.kt"] and "=== README.md ===" in text
    assert "README.md" in R.docs(repo) and "app/src/Strikes.kt" in R.tree(repo)
    files, msg = R.parse_file_list('```json\n{"files": ["a.kt", "b.kt"], "message": "I need these."}\n```')
    assert files == ["a.kt", "b.kt"] and msg == "I need these."
