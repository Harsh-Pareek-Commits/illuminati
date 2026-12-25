"""Model registry: any model is a data entry, not code. Roles are assigned per task type,
overridden per project, overridden per council.

A model can be enabled only when its capability test results allow it:
it must enforce no-tools mode (security, fail closed), give parseable JSON,
and cost nothing beyond a subscription or free tier.
"""
import json
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Literal

CostType = Literal["subscription", "free", "local", "api_key"]
ALLOWED_COSTS = {"subscription", "free", "local"}  # zero-spend rule: never api_key


@dataclass
class Capabilities:
    """Filled from real test results. None = not tested yet (never assumed)."""

    no_tools: bool | None = None       # security tests S-1..S-4 passed in restricted mode
    json_output: bool | None = None    # structured-output test passed
    reasoning_effort: bool | None = None
    web_search: bool | None = None
    tested_version: str = ""


@dataclass
class ModelEntry:
    id: str                            # short unique slug, e.g. "claude"
    name: str                          # shown in Settings
    install: str                       # shell command run in the runtime
    command: list[str]                 # restricted call; "{prompt}" is replaced, or the prompt is appended
    version_command: list[str]
    login_command: list[str]           # interactive sign-in, driven by the app's sign-in screen
    login_check: list[str]             # exit 0 = signed in
    cost: CostType = "subscription"
    account: str = ""                  # shown on the sign-in row, e.g. "ChatGPT account"
    version: str = ""                  # pinned, known-good version (install uses it)
    install_note: str = ""             # why the install command is unusual, if it is
    focus: str = ""                    # one line used in the role prompt
    # Sign-in behaviour, all data (the helper has no model-specific code):
    login_env: dict[str, str] = field(default_factory=dict)  # extra env for the login
    login_prepare: str = ""            # shell run before the login
    login_quit: str = ""               # typed once signed in, for CLIs that stay open
    prompt_via: str = "arg"            # "stdin" (no size limit) or "arg" (one argument, kept under ~120 KB)
    mentions: list[str] = field(default_factory=list)  # @names that reach this model directly in a chat
    kind: str = "model"                # "model" takes part in the council; "tool" is used by the app only
    login_auto_enter: list[str] = field(default_factory=list)  # prompts answered with Enter during sign-in
    color: str = ""                    # avatar color in the app, e.g. "#D97757"
    login_marker: str = ""             # file created when the login exits 0 (for CLIs with no status command)
    logout: str = ""                   # shell that removes this model's sign-in (Sign out)
    setting: dict[str, str] = field(default_factory=dict)  # optional user value: env, label, file, pattern
    login_token_pattern: str = ""      # regex of a token the login prints (saved, never shown)
    login_token_file: str = ""         # where that token is saved, 0600
    token_env: str = ""                # env var the shell profile exports the token as
    effort_args: dict[str, list[str]] = field(default_factory=dict)  # "low"/"medium"/"high" -> extra args
    auth_error_patterns: list[str] = field(default_factory=list)
    quota_error_patterns: list[str] = field(default_factory=list)
    # Free-key models (freeapi.py): the provider's free tier may keep prompts, so repo code stays away by default
    shares_prompts: bool = False       # True: left out of code chats unless code_ok
    code_ok: bool = False              # set in Settings: this model may see repo code anyway
    free_limits: str = ""              # the provider's published free limits, one line for the Usage screen
    limit_window: str = ""             # name for the provider's request-limit headers, e.g. "Daily limit"
    sign_in_note: str = ""             # shown above the sign-in steps (e.g. "needs a paid plan")
    image_args: list[str] = field(default_factory=list)  # e.g. ["--image", "{file}"]: how to pass a picture
    image_tool: bool = False           # its app has an image tool: tried for pictures until its picture test says no
    enabled: bool = False
    capabilities: Capabilities = field(default_factory=Capabilities)

    def enable_blockers(self) -> list[str]:
        """Why this model can't be enabled yet. Empty list = it can."""
        reasons = []
        if self.cost not in ALLOWED_COSTS:
            reasons.append("needs a paid API key (zero-spend rule)")
        if self.capabilities.no_tools is not True:
            reasons.append("has not passed the security tests"
                           if self.capabilities.no_tools is False else "security not tested yet")
        if self.capabilities.json_output is not True:
            reasons.append("structured output not confirmed")
        return reasons


class RegistryError(Exception):
    pass


class Registry:
    def __init__(self, models: dict[str, ModelEntry] | None = None):
        self.models: dict[str, ModelEntry] = models or {}

    # --- persistence ---
    @classmethod
    def load(cls, path: str | Path) -> "Registry":
        raw = json.loads(Path(path).read_text(encoding="utf-8"))
        models = {}
        for m in raw["models"]:
            caps = Capabilities(**m.pop("capabilities", {}))
            entry = ModelEntry(**m, capabilities=caps)
            models[entry.id] = entry
        return cls(models)

    def save(self, path: str | Path) -> None:
        data = {"models": [asdict(m) for m in self.models.values()]}
        Path(path).write_text(json.dumps(data, indent=2), encoding="utf-8")

    # --- changes from Settings > Models ---
    def add(self, entry: ModelEntry) -> None:
        if entry.id in self.models:
            raise RegistryError(f"model '{entry.id}' already exists")
        entry.enabled = False  # every new model starts disabled until tested
        self.models[entry.id] = entry

    def remove(self, model_id: str) -> None:
        self._get(model_id)
        del self.models[model_id]

    def enable(self, model_id: str) -> None:
        m = self._get(model_id)
        blockers = m.enable_blockers()
        if blockers:
            raise RegistryError(f"can't enable {m.name}: " + "; ".join(blockers))
        m.enabled = True

    def disable(self, model_id: str) -> None:
        self._get(model_id).enabled = False

    def record_test(self, model_id: str, **results) -> None:
        """Store capability test results. A failed security test disables the model at once."""
        m = self._get(model_id)
        for k, v in results.items():
            if not hasattr(m.capabilities, k):
                raise RegistryError(f"unknown capability '{k}'")
            setattr(m.capabilities, k, v)
        if m.enabled and m.enable_blockers():
            m.enabled = False

    def enabled_ids(self) -> list[str]:
        return [m.id for m in self.models.values() if m.enabled]

    def _get(self, model_id: str) -> ModelEntry:
        if model_id not in self.models:
            raise RegistryError(f"unknown model '{model_id}'")
        return self.models[model_id]


@dataclass(frozen=True)
class Roles:
    architect: str
    critics: tuple[str, ...]


@dataclass
class RoleSettings:
    """Defaults per task type; a project or council can override any of them."""

    defaults: dict[str, Roles]                 # task type -> roles
    project: dict[str, Roles] = field(default_factory=dict)   # project id -> roles
    council: dict[str, Roles] = field(default_factory=dict)   # council id -> roles

    def resolve(self, task_type: str, project_id: str, council_id: str) -> Roles:
        if council_id in self.council:
            return self.council[council_id]
        if project_id in self.project:
            return self.project[project_id]
        if task_type in self.defaults:
            return self.defaults[task_type]
        raise RegistryError(f"no roles set for task type '{task_type}'")


def check_roles(roles: Roles, registry: Registry, critics_needed: int) -> tuple[list[str], list[str]]:
    """Returns (errors, warnings). Errors block the run; warnings are shown."""
    errors, warnings = [], []
    enabled = set(registry.enabled_ids())
    for mid in (roles.architect, *roles.critics):
        if mid not in registry.models:
            errors.append(f"'{mid}' is not in the model list")
        elif mid not in enabled:
            errors.append(f"{registry.models[mid].name} is disabled")
    if len(roles.critics) < critics_needed:
        errors.append(f"this mode needs {critics_needed} critic(s), {len(roles.critics)} set")
    if len(set(roles.critics)) != len(roles.critics):
        errors.append("the same model is listed twice as a critic")
    if roles.architect in roles.critics:
        warnings.append("the Architect also reviews its own proposal; that's a weaker check")
    return errors, warnings
