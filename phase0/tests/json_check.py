"""Phase 0 helper: does a CLI output file contain a JSON object with "ok": true?

Handles a plain JSON object, CLI envelopes whose fields hold the answer as a
string (e.g. Claude's "result"), and JSON Lines event streams (Codex --json).
Prints the path where the answer was found. Exit 0 = found, 1 = not found.
"""
import json
import sys


def candidates(value, path="$"):
    if isinstance(value, dict):
        yield path, value
        for key, child in value.items():
            yield from candidates(child, f"{path}.{key}")
    elif isinstance(value, list):
        for i, child in enumerate(value):
            yield from candidates(child, f"{path}[{i}]")
    elif isinstance(value, str):
        text = value.strip().removeprefix("```json").removeprefix("```").removesuffix("```").strip()
        if text.startswith("{"):
            try:
                yield from candidates(json.loads(text), f"{path}<json>")
            except json.JSONDecodeError:
                pass


def main(file_name):
    raw = open(file_name, encoding="utf-8", errors="replace").read()
    docs = []
    try:
        docs.append(json.loads(raw))
    except json.JSONDecodeError:
        for line in raw.splitlines():
            line = line.strip()
            if line.startswith("{"):
                try:
                    docs.append(json.loads(line))
                except json.JSONDecodeError:
                    pass
    for i, doc in enumerate(docs):
        for path, obj in candidates(doc, f"$doc{i}"):
            if obj.get("ok") is True:
                print(path)
                return 0
    print("not found")
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
