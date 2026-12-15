from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
HOSTED_WORKFLOWS = (
    ROOT / ".github/workflows/android-foundation.yml",
    ROOT / ".github/workflows/visual-qa-tools.yml",
)


def _event_block(text: str) -> str:
    start = text.index("on:\n")
    end = text.index("\npermissions:", start)
    return text[start:end]


def test_hosted_fallback_workflows_are_manual_only() -> None:
    for workflow in HOSTED_WORKFLOWS:
        text = workflow.read_text(encoding="utf-8")
        event_block = _event_block(text)

        assert "Hosted Fallback" in text.splitlines()[0]
        assert "workflow_dispatch:" in event_block
        assert "push:" not in event_block
        assert "pull_request:" not in event_block
