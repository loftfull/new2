"""The gate must never certify a comparison of a reference against itself.

`evaluate_gate` takes a reference path and an actual path with no relationship
between them. Nothing checks that they are different artefacts, so an ordinary
CI templating mistake - a wrong matrix variable, a copy-paste, a defaulted
argument - that points `--actual` at the reference produces:

    passed          = True
    acceptanceGrade = True
    status          = passed
    ssim            = 1.0
    significant     = 0

That is the most dangerous shape a false green can take: perfect, clean,
acceptance-grade, and carrying no diagnostic hint that anything is wrong. It is
indistinguishable in the payload from a genuinely pixel-perfect implementation.

A reference compared with itself proves nothing about the app, so the gate
refuses to score it at all rather than reporting a PASS nobody can audit.
"""

from __future__ import annotations

import shutil
from pathlib import Path

import numpy as np
import pytest
from PIL import Image

from tools.visual_qa.gate import evaluate_gate


ROOT = Path(__file__).resolve().parents[3]
CANONICAL = ROOT / "design/reference/derived/saved-grid-reference.png"


def test_the_same_file_passed_twice_is_refused(tmp_path: Path) -> None:
    with pytest.raises(ValueError, match="same file"):
        evaluate_gate(CANONICAL, CANONICAL, tmp_path / "out")


def test_identical_content_in_two_distinct_files_is_still_scored(tmp_path: Path) -> None:
    """Byte identity is NOT refused - it is a deliberate pattern in this suite.

    test_gate_writes_evidence_and_passes_identical_images and several phase1
    tests hold the raster perfectly clean to isolate the geometry stage. An
    earlier draft of this guard also rejected identical bytes and broke all six;
    those tests are the design, not stale fixtures, so the guard is narrowed to
    the one case that can never be legitimate: the same file passed twice.
    """
    duplicate = tmp_path / "actual.png"
    shutil.copyfile(CANONICAL, duplicate)

    passed, payload = evaluate_gate(CANONICAL, duplicate, tmp_path / "out")

    assert passed is True
    assert payload["acceptanceGrade"] is True


def test_a_genuinely_different_actual_is_still_scored(tmp_path: Path) -> None:
    """The guard must not block real comparisons, including near-perfect ones."""
    reference = np.full((1480, 768, 3), 255, dtype=np.uint8)
    actual = reference.copy()
    actual[10, 10] = 254  # a single sub-threshold pixel: different bytes, still a PASS

    ref_path, act_path = tmp_path / "r.png", tmp_path / "a.png"
    Image.fromarray(reference).save(ref_path)
    Image.fromarray(actual).save(act_path)

    passed, payload = evaluate_gate(ref_path, act_path, tmp_path / "out")

    assert passed is True
    assert payload["acceptanceGrade"] is True


def test_a_failing_comparison_is_unaffected(tmp_path: Path) -> None:
    reference = np.full((1480, 768, 3), 255, dtype=np.uint8)
    actual = reference.copy()
    actual[300:700, 100:500] = 0

    ref_path, act_path = tmp_path / "r.png", tmp_path / "a.png"
    Image.fromarray(reference).save(ref_path)
    Image.fromarray(actual).save(act_path)

    passed, _ = evaluate_gate(ref_path, act_path, tmp_path / "out")
    assert passed is False


def test_the_same_file_reached_by_a_different_path_spelling_is_refused(tmp_path: Path) -> None:
    """The aliasing case, which is the likelier CI bug.

    A workflow rarely passes one identical string twice; it passes the same file
    under two spellings - an absolute path on one side and a relative or
    symlinked one on the other. Comparing raw strings would miss that, so this
    pins the path resolution rather than the string equality.
    """
    aliased = tmp_path / "link.png"
    aliased.symlink_to(CANONICAL)

    with pytest.raises(ValueError, match="same file"):
        evaluate_gate(CANONICAL, aliased, tmp_path / "out")


def test_the_same_file_reached_through_a_dotdot_path_is_refused(tmp_path: Path) -> None:
    indirect = CANONICAL.parent / ".." / "derived" / CANONICAL.name

    with pytest.raises(ValueError, match="same file"):
        evaluate_gate(CANONICAL, indirect, tmp_path / "out")
