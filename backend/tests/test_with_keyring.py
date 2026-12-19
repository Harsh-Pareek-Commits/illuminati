"""Antigravity's sign-in must survive between calls: one call stores a secret, the next reads it."""
import pathlib
import shutil
import subprocess

import pytest

WRAPPER = pathlib.Path(__file__).resolve().parents[2] / "android/spike/app/src/main/assets/with-keyring"
needed = ("dbus-daemon", "gnome-keyring-daemon", "secret-tool", "dbus-send")


@pytest.mark.skipif(not all(shutil.which(t) for t in needed), reason="keyring packages not installed")
def test_secret_persists_and_daemons_stop(tmp_path):
    env = {"HOME": str(tmp_path), "PATH": "/usr/bin:/bin"}
    store = 'printf tok-123 | secret-tool store --label=t service illum user me'
    subprocess.run(["sh", str(WRAPPER), "sh", "-c", store], env=env, check=True, timeout=30)
    out = subprocess.run(["sh", str(WRAPPER), "secret-tool", "lookup", "service", "illum", "user", "me"],
                         env=env, capture_output=True, text=True, timeout=30).stdout
    assert out == "tok-123"
    left = subprocess.run(["pgrep", "-f", str(tmp_path)], capture_output=True, text=True).stdout
    assert left == ""


def test_exit_code_passes_through(tmp_path):
    if not all(shutil.which(t) for t in needed):
        pytest.skip("keyring packages not installed")
    rc = subprocess.run(["sh", str(WRAPPER), "sh", "-c", "exit 7"], env={"HOME": str(tmp_path), "PATH": "/usr/bin:/bin"},
                        timeout=30).returncode
    assert rc == 7
