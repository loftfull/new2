"""Summarize existing import audit results without publishing any source data."""

import argparse
from collections import Counter
import json
from pathlib import Path

MAX_REPORT_BYTES = 2 * 1024 * 1024
MAX_ROWS = 1_000
IMPORT_STATES = (
    "READY", "PARTIAL", "LINK_ONLY_UNSUPPORTED", "FAILED", "ERROR", "CANCELLED",
    "QUEUED", "PROCESSING", "UNKNOWN",
)
CHECK_STATES = ("PASS", "FAIL", "NOT_RUN", "UNRECORDED")
FORMATS = {
    "Фото": "photo",
    "Видео": "video",
    "Reels": "reels",
    "Карусель": "carousel",
    "Ссылка": "link",
}


def read_report(path):
    with path.open("rb") as stream:
        data = stream.read(MAX_REPORT_BYTES + 1)
    if len(data) > MAX_REPORT_BYTES:
        raise ValueError("The audit report exceeds the size limit.")
    return json.loads(data)


def known_state(primary, legacy):
    value = primary if primary is not None else legacy
    return value if isinstance(value, str) and value in IMPORT_STATES else "UNKNOWN"


def case_check(row):
    status = row.get("checks")
    if status == "FAIL" or "failure" in row:
        return "FAIL"
    if status == "PASS" or (row.get("verified") is True and status is None):
        return "PASS"
    if status in ("NOT_RUN", "NOT RUN"):
        return "NOT_RUN"
    return "UNRECORDED"


def asset_check(value):
    if value == "PASS":
        return "PASS"
    if value is None:
        return "UNRECORDED"
    if value in ("NOT_RUN", "NOT RUN"):
        return "NOT_RUN"
    return "FAIL"


def nonnegative_count(value):
    return value if type(value) is int and 0 <= value <= 10_000 else None


def original_count(row):
    images = nonnegative_count(row.get("originalImages", row.get("images")))
    videos = nonnegative_count(row.get("originalVideos", row.get("videos")))
    return images + videos if images is not None and videos is not None else None


def summarize(rows):
    if not isinstance(rows, list) or not rows or len(rows) > MAX_ROWS:
        raise ValueError("Expected a nonempty array of audit cases within the size limit.")
    if any(not isinstance(row, dict) for row in rows):
        raise ValueError("Every audit case must be an object.")

    counts = Counter()
    case_checks = Counter()
    playback = Counter()
    decode = Counter()
    decode_posters = Counter()
    by_format = Counter()
    ready_no_count = ready_no_originals = below_expected = ready_below_expected = 0
    for row in rows:
        state = known_state(row.get("state"), row.get("outcome"))
        counts[state] += 1
        case_checks[case_check(row)] += 1
        media_format = row.get("format")
        if isinstance(media_format, str):
            by_format[FORMATS.get(media_format, "other")] += 1
        else:
            by_format["other"] += 1

        stored = original_count(row)
        expected = nonnegative_count(row.get("expected"))
        if state == "READY":
            ready_no_count += stored is None
            ready_no_originals += stored == 0
        if expected and stored is not None and stored < expected:
            below_expected += 1
            ready_below_expected += state == "READY"

        media = row.get("media")
        if not isinstance(media, list):
            continue
        for asset in media:
            if not isinstance(asset, dict) or not isinstance(asset.get("type"), str):
                continue
            if asset["type"].startswith("video/"):
                playback[asset_check(asset.get("playback"))] += 1
            elif asset["type"].startswith("image/"):
                outcome = asset_check(asset.get("decode"))
                decode[outcome] += 1
                if asset.get("role") in ("COVER", "POSTER"):
                    decode_posters[outcome] += 1

    return {
        "cases": len(rows),
        "import_states": {key: counts[key] for key in IMPORT_STATES},
        "case_checks": {key: case_checks[key] for key in CHECK_STATES},
        "formats": {key: by_format[key] for key in (*FORMATS.values(), "other")},
        "video_playback": {key: playback[key] for key in CHECK_STATES},
        "image_decode": {key: decode[key] for key in CHECK_STATES},
        "image_decode_posters_included": {key: decode_posters[key] for key in CHECK_STATES},
        "validation": {
            "ready_without_original_counts": ready_no_count,
            "ready_with_zero_originals": ready_no_originals,
            "ready_below_known_expected": ready_below_expected,
            "saved_below_known_expected": below_expected,
        },
    }


class SummaryArgumentParser(argparse.ArgumentParser):
    def error(self, message):
        self.exit(2, "Expected one import audit report path. Use --help for usage.\n")


def main():
    parser = SummaryArgumentParser(prog="summarize.py", description=__doc__)
    parser.add_argument("report", type=Path, help="An existing native or saved-response audit result.json")
    args = parser.parse_args()
    try:
        result = summarize(read_report(args.report))
    except (OSError, ValueError, RecursionError):
        parser.exit(2, "Could not read a valid import audit report.\n")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
