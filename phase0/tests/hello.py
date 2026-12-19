"""Minimal backend for Phase 0 tests T-5 and T-6. Listens on 127.0.0.1 only."""
from fastapi import FastAPI

app = FastAPI()


@app.get("/health")
def health():
    return {"ok": True}
