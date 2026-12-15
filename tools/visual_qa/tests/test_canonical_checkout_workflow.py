from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
WORKFLOW = ROOT / ".github/workflows/android-foundation.yml"


def test_android_workflow_verifies_persisted_canonical_and_android_media_before_runtime() -> None:
    text = WORKFLOW.read_text(encoding="utf-8")

    checkout_verifier = "python -m tools.visual_qa.verify_canonical_checkout"
    checkout_evidence = "--evidence build/visual-qa/canonical-checkout.json"
    media_verifier = "python -m tools.visual_qa.verify_android_media_resources"
    media_evidence = "--evidence build/visual-qa/android-media-resources.json"
    android_tests = "./gradlew --no-daemon :app:testHarnessUnitTest"

    assert checkout_verifier in text
    assert checkout_evidence in text
    assert media_verifier in text
    assert media_evidence in text
    assert text.index(checkout_verifier) < text.index(media_verifier) < text.index(android_tests)
    assert "build/visual-qa/**" in text
