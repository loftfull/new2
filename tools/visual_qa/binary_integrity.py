from __future__ import annotations

from hashlib import sha1, sha256
from pathlib import Path


def git_blob_sha1(data: bytes) -> str:
    """Return the canonical Git blob object id for the exact byte sequence."""
    header = f"blob {len(data)}\0".encode("ascii")
    return sha1(header + data).hexdigest()


def describe_binary(path: Path) -> dict:
    """Describe a binary with all values required before Git tree promotion."""
    data = Path(path).read_bytes()
    return {
        "byteLength": len(data),
        "sha256": sha256(data).hexdigest(),
        "gitBlobSha1": git_blob_sha1(data),
    }
