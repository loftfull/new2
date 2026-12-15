"""Shared fixtures for the visual-QA suite."""

from __future__ import annotations

import hashlib
import json
from pathlib import Path
from types import SimpleNamespace

import pytest


@pytest.fixture
def register_canonical_reference(monkeypatch, tmp_path: Path):
    """Register a synthetic reference without weakening production identity roots.

    Production phase1_gate resolves references through the immutable protected
    registry. Synthetic unit tests need arbitrary tiny PNGs, so this fixture
    replaces that resolver only inside the requesting test while preserving the
    same manifest/hash/screen invariants exercised by production code.

    Returns a callable: register(declared_path, reference_file, screen_id="topics").
    """
    from tools.visual_qa import phase1_gate as module

    entries: list[dict[str, str]] = []
    protected: dict[str, SimpleNamespace] = {}
    manifest = tmp_path / "canonical-manifest.json"

    def resolve(declared: str):
        try:
            return protected[declared]
        except KeyError as exc:
            raise ValueError(
                f"{declared} is not a registered canonical reference"
            ) from exc

    monkeypatch.setattr(module, "protected_canonical_reference", resolve)

    def register(
        declared: str,
        reference: Path,
        screen_id: str = "topics",
    ) -> str:
        digest = hashlib.sha256(Path(reference).read_bytes()).hexdigest()
        protected[declared] = SimpleNamespace(
            contract_name=f"synthetic-{len(protected)}.json",
            screen_id=screen_id,
            sha256=digest,
        )
        entries.append(
            {
                "kind": "reference",
                "path": declared,
                "screenId": screen_id,
                "sha256": digest,
            }
        )
        manifest.write_text(
            json.dumps({"schemaVersion": 1, "assets": entries}),
            encoding="utf-8",
        )
        monkeypatch.setattr(module, "_REFERENCE_MANIFEST", manifest)
        return declared

    return register
