from __future__ import annotations

import argparse
import base64
import json
from pathlib import Path

try:
    from tools.visual_qa.binary_integrity import describe_binary
except ModuleNotFoundError:  # Direct checked-in script execution from repository root.
    from binary_integrity import describe_binary


def build_create_blob_payload(path: Path) -> dict:
    """Build the exact GitHub.create_blob(base64) payload without stdout truncation."""
    path = Path(path)
    data = path.read_bytes()
    evidence = describe_binary(path)
    return {
        "path": str(path),
        "encoding": "base64",
        "content": base64.b64encode(data).decode("ascii"),
        **evidence,
        "expectedGitBlobSha1": evidence["gitBlobSha1"],
    }


def verify_created_blob(expected_git_blob_sha1: str, returned_git_blob_sha1: str) -> None:
    """Fail closed: a tree must never reference a connector-returned mismatched blob."""
    if returned_git_blob_sha1 != expected_git_blob_sha1:
        raise ValueError(
            "Git blob SHA mismatch: "
            f"returned {returned_git_blob_sha1}, expected {expected_git_blob_sha1}"
        )


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Write full, exact GitHub.create_blob payload JSON for canonical binary assets."
    )
    parser.add_argument("binary", type=Path)
    parser.add_argument(
        "--output",
        type=Path,
        required=True,
        help="File destination; payload is deliberately not printed to avoid transport truncation.",
    )
    args = parser.parse_args()

    payload = build_create_blob_payload(args.binary)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(payload, separators=(",", ":")) + "\n", encoding="utf-8")
    summary = {key: value for key, value in payload.items() if key != "content"}
    print(json.dumps(summary, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
