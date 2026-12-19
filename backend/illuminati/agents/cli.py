"""Generic adapter: runs whichever CLI a registry entry describes. No model-specific code."""
import re
import subprocess
import time

from ..registry import ModelEntry
from .base import AgentError, AgentResult, ErrorKind

NETWORK_PATTERNS = [r"ENOTFOUND", r"ECONNREFUSED", r"ECONNRESET", r"network is unreachable",
                    r"temporary failure in name resolution", r"getaddrinfo"]


class CliAdapter:
    def __init__(self, entry: ModelEntry, workdir: str, runner=subprocess.run):
        self.entry = entry
        self.name = entry.id
        self.workdir = workdir
        self._run = runner  # injectable, so tests never start a real model

    def build_argv(self, prompt: str, effort: str) -> list[str]:
        argv = list(self.entry.command)
        argv[1:1] = self.entry.effort_args.get(effort, [])  # effort flags go right after the program
        if "{prompt}" in argv:
            return [prompt if a == "{prompt}" else a for a in argv]
        return argv + [prompt]

    def call(self, prompt: str, *, effort: str = "medium", timeout_s: int = 300) -> AgentResult:
        if not self.entry.enabled:
            raise AgentError(ErrorKind.OTHER, f"{self.entry.name} is disabled")
        t0 = time.monotonic()
        try:
            proc = self._run(self.build_argv(prompt, effort), cwd=self.workdir, capture_output=True,
                             text=True, timeout=timeout_s)
        except subprocess.TimeoutExpired as e:
            raise AgentError(ErrorKind.TIMEOUT, f"no answer in {timeout_s} s") from e
        out = (proc.stdout or "") + (proc.stderr or "")
        if proc.returncode != 0:
            raise AgentError(self.classify(out), out[-500:])
        return AgentResult(text=proc.stdout, seconds=time.monotonic() - t0)

    def classify(self, output: str) -> ErrorKind:
        """Auth and quota first: each pauses the run differently. Patterns come from Phase 0 results."""
        for kind, patterns in ((ErrorKind.AUTH_EXPIRED, self.entry.auth_error_patterns),
                               (ErrorKind.QUOTA, self.entry.quota_error_patterns),
                               (ErrorKind.NETWORK, NETWORK_PATTERNS)):
            if any(re.search(p, output, re.IGNORECASE) for p in patterns):
                return kind
        return ErrorKind.OTHER
