"""Guards for the gaps the section audit found in the shipped application.

The audit in ``tools/audit/app_audit.py`` proves that every documented
surface exists. These guards prove the opposite direction: that the fixes
which closed the gaps of the technological process stay closed.

Every check is a static contract on the production source, because the
repository is verified without an Android toolchain. A check fails as soon as
a behaviour is wired to nothing.
"""

from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
RECOVERY = ROOT / "app/src/main/java/com/inspira/app/recovery"
MANIFEST = ROOT / "app/src/main/AndroidManifest.xml"


def _source(name: str) -> str:
    return (RECOVERY / name).read_text(encoding="utf-8")


# --------------------------------------------------------------- AI transcript
def test_ai_transcript_outlives_the_process() -> None:
    """The dialogue must not disappear with the process."""
    history = _source("RecoveryAiChatHistory.kt")
    assert "internal class RecoveryAiChatHistory" in history
    assert "fun load()" in history
    assert "fun save(" in history

    chat = _source("RecoveryAiChat.kt")
    assert "RecoveryAiChatHistory(appContext, projectId)" in chat
    assert "session.restore()" in chat
    assert "chatHistory.save(transcript)" in chat
    # The transcript must survive a configuration change, not only the answer.
    assert "takeLast(AiHistoryTurnLimit)" in chat


def test_ai_transcript_belongs_to_the_project() -> None:
    """Two projects must not share one dialogue."""
    history = _source("RecoveryAiChatHistory.kt")
    assert "internal fun aiHistoryPreferencesName(projectId: String)" in history
    assert "getSharedPreferences(aiHistoryPreferencesName(projectId)" in history

    chat = _source("RecoveryAiChat.kt")
    assert "rememberRecoveryAiChatSession(projectId: String = \"\")" in chat
    # The session has to be rebuilt when the project changes.
    assert "remember(appContext, scope, projectId)" in chat

    app = _source("RecoveryApp.kt")
    assert "rememberRecoveryAiChatSession(project.id)" in app


def test_ai_transcript_never_stores_the_material_body() -> None:
    """Only the pointer to the material may be stored outside the library."""
    history = _source("RecoveryAiChatHistory.kt")
    saved = history.split("fun save(")[1].split("fun clear(")[0]
    assert ".put(\"text\"" not in saved
    assert "RecoveryAiContext(title, source.optString(\"url\"), \"\")" in history


# ------------------------------------------------------------ background import
def test_background_import_runs_as_a_visible_foreground_job() -> None:
    """The import must be visible and must not be killed silently."""
    importer = _source("PublicationImport.kt")
    assert "setForeground(status.foregroundInfo(entry.title))" in importer
    assert "status.finished(entry.title" in importer
    # A refused foreground service must never cost the import.
    assert "catch (failure: Exception)" in importer


def test_manifest_declares_the_foreground_service_type() -> None:
    """Android 14 refuses a foreground service without a declared type."""
    manifest = MANIFEST.read_text(encoding="utf-8")
    assert "android.permission.POST_NOTIFICATIONS" in manifest
    assert "android.permission.FOREGROUND_SERVICE" in manifest
    assert "android.permission.FOREGROUND_SERVICE_DATA_SYNC" in manifest
    assert 'android:name="androidx.work.impl.foreground.SystemForegroundService"' in manifest
    assert 'android:foregroundServiceType="dataSync"' in manifest
    assert 'tools:node="merge"' in manifest


def test_background_import_honours_the_network_setting() -> None:
    """The user decides whether mobile traffic may be spent."""
    importer = _source("PublicationImport.kt")
    assert "processing.unmeteredOnly" in importer
    assert "NetworkType.UNMETERED" in importer
    assert "NetworkType.CONNECTED" in importer

    settings = _source("RecoveryProcessingSettings.kt")
    assert "var unmeteredOnly" in settings
    assert "var notifyOnImport" in settings


def test_import_status_survives_a_refused_notification() -> None:
    """A device that blocks notifications must still finish the import."""
    status = _source("ImportStatus.kt")
    assert "runCatching { service.notify(" in status
    assert "fun foregroundInfo(" in status
    assert "fun finished(" in status
    # A revoked permission must degrade into silence, not into a crash.
    assert "if (!notificationsAllowed()) return" in status


def test_a_retry_is_announced_as_a_continuation() -> None:
    """A retried import continues; the user must not see it as abandoned."""
    status = _source("ImportStatus.kt")
    assert "ImportState.Queued -> \"Импорт будет повторён\"" in status
    assert "ImportState.Cancelled -> \"Импорт отменён\"" in status
    assert "ImportState.Failed, ImportState.Error -> \"Импорт не удался\"" in status
    # A running import is not a finished one.
    assert "ImportState.Processing" not in status.split("fun finished(")[1].split("private fun build(")[0]


def test_a_retryable_failure_reaches_the_queue_and_the_notification() -> None:
    """The retry and the summary have to be one chain, not two intentions.

    A retryable failure puts the material back into the queue, the worker
    reports the state that is stored afterwards, and the summary turns that
    state into the sentence the user reads.
    """
    importer = _source("PublicationImport.kt")
    # The failure path writes the queue state and asks for a retry.
    assert "put(\"state\", (if (retry) ImportState.Queued else ImportState.Partial).value)" in importer
    assert "Result.retry()" in importer
    # The worker closes the work with the state that is really stored.
    assert "status.finished(entry.title, store.find(entry.id)?.importState?.value.orEmpty())" in importer
    # The queue state is the one the summary knows.
    status = _source("ImportStatus.kt")
    assert 'internal fun importOutcomeHeadline(state: String): String?' in status
    assert "ImportState.Queued -> \"Импорт будет повторён\"" in status
    assert "importOutcomeHeadline(state) ?: return" in status


def test_the_notification_contract_is_covered_by_a_test() -> None:
    """The retry and the degradation need an executable proof."""
    test = ROOT / "app/src/test/java/com/inspira/app/recovery/ImportStatusTest.kt"
    assert test.is_file()
    source = test.read_text(encoding="utf-8")
    assert "Импорт будет повторён" in source
    assert "setNotificationsEnabled(false)" in source
    assert "FOREGROUND_SERVICE_TYPE_DATA_SYNC" in source
    assert "claimImport(" in source
    # The outcome mapping itself is covered, not only the notification.
    assert "importOutcomeHeadline(" in source


# ------------------------------------------------------------------ catalogue
def test_favorite_context_can_be_left() -> None:
    """"Избранное" must offer a visible way out."""
    catalog = _source("RecoveryCatalog.kt")
    assert "onClearContext: (() -> Unit)? = null" in catalog
    assert 'contentDescription = "Выйти из «$name»"' in catalog

    app = _source("RecoveryApp.kt")
    assert "onClearContext = if (favoritesOnly) ({ favoritesOnly = false }) else null" in app


# ------------------------------------------------------------------- catalogue
def test_the_catalogue_shows_the_pending_background_work() -> None:
    """The background pipeline must be visible where the user works."""
    app = _source("RecoveryApp.kt")
    assert "val pendingImports = remember(all) { all.count { !it.collectionOnly && it.needsImport } }" in app
    assert "pendingImports = pendingImports," in app
    assert "onOpenImports = {" in app

    catalog = _source("RecoveryCatalog.kt")
    assert "pendingImports: Int = 0" in catalog
    assert "onOpenImports: (() -> Unit)? = null" in catalog
    assert 'testTag("pending-import-count")' in catalog

    management = _source("LibraryManagement.kt")
    assert "openQueueInitially: Boolean = false" in management


# ------------------------------------------------------------------- settings
def test_settings_expose_the_processing_decisions() -> None:
    """The drawer must offer both new settings groups."""
    drawer = _source("LibrarySettingsDrawer.kt")
    assert 'SettingsRow("stack", "Фоновая обработка"' in drawer
    assert 'SettingsRow("scan", "Распознавание текста"' in drawer
    assert "onProcessing: () -> Unit" in drawer
    assert "onRecognition: () -> Unit" in drawer

    app = _source("RecoveryApp.kt")
    assert "onProcessing = { leaveSettings { processingOpen = true } }" in app
    assert "onRecognition = { leaveSettings { recognitionOpen = true } }" in app
    assert "BackgroundProcessingSheet(" in app
    assert "RecognitionSettingsSheet(" in app


def test_notification_permission_is_requested_at_the_right_moment() -> None:
    """The system permission is asked for when the user asks for the status."""
    app = _source("RecoveryApp.kt")
    assert 'notificationPermission.launch("android.permission.POST_NOTIFICATIONS")' in app
    assert "Build.VERSION_CODES.TIRAMISU" in app
    assert "Settings.ACTION_APP_NOTIFICATION_SETTINGS" in app


def test_recognition_default_mode_reaches_the_editor() -> None:
    """The profile default has to reach the place where the mode is chosen."""
    workbench = _source("MediaWorkbench.kt")
    assert "initialMode: OcrMode = OcrMode.Automatic" in workbench
    assert "if (initialMode == OcrMode.Document) 1 else 0" in workbench

    detail = _source("RecoveryDetail.kt")
    assert "RecoveryProcessingSettings(context, store.projectId).ocrMode" in detail
    assert "initialMode = defaultOcrMode" in detail


def test_processing_settings_are_stored_per_profile() -> None:
    """A personal library and a work library must not share the settings."""
    settings = _source("RecoveryProcessingSettings.kt")
    assert 'getSharedPreferences("recovery_processing_v1"' in settings
    assert "private fun key(name: String) = if (projectId.isEmpty()) name" in settings
