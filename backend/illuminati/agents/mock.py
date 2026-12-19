"""Mock adapter: replays recorded responses so development never spends quota."""
import json
from pathlib import Path

from .base import AgentError, AgentResult, ErrorKind


class MockAdapter:
    """Returns queued responses in order. A queued AgentError is raised instead of returned.

    Use from_fixture() to replay a recorded JSON file:
        {"responses": [{"text": "..."}, {"error": "quota", "message": "..."}]}
    """

    def __init__(self, name: str, responses: list[str | AgentError]):
        self.name = name
        self._queue = list(responses)
        self.prompts: list[str] = []

    @classmethod
    def from_fixture(cls, name: str, path: str | Path) -> "MockAdapter":
        data = json.loads(Path(path).read_text(encoding="utf-8"))
        queue: list[str | AgentError] = []
        for item in data["responses"]:
            if "error" in item:
                queue.append(AgentError(ErrorKind(item["error"]), item.get("message", "")))
            else:
                queue.append(item["text"])
        return cls(name, queue)

    @property
    def calls_made(self) -> int:
        return len(self.prompts)

    def call(self, prompt: str, *, effort: str = "medium", timeout_s: int = 300) -> AgentResult:
        self.prompts.append(prompt)
        if not self._queue:
            raise AssertionError(f"mock {self.name}: no recorded response left for call {self.calls_made}")
        item = self._queue.pop(0)
        if isinstance(item, AgentError):
            raise item
        return AgentResult(text=item)  # mocks report no token counts, like a CLI that doesn't
