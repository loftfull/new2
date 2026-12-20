"""Capability audit for the shipped Recovery application.

The application is large enough that "is every section, setting and pipeline
stage actually wired?" cannot be answered by reading. This module turns that
question into a machine-checked inventory:

* **sections** - the five bottom-navigation destinations and the screen each
  one renders;
* **settings** - every entry of the settings drawer and the handler it calls;
* **pipeline** - the end-to-end technological process of the product
  (share -> local record -> background import -> recognition -> organisation ->
  reading -> editing -> export) and where each stage is implemented.

The inventory is cross-checked against the source in both directions:

* every ``SettingsRow(...)`` and every bottom-navigation label found in the
  code must be declared here - a setting that is not declared is an
  undocumented surface, and a declared setting without a row is dead weight;
* every declared capability must have its implementation symbols present in
  the source - a capability whose implementation disappeared is a silent hole.

Run it directly to get a report, or use it from the test suite::

    python -m tools.audit.app_audit --repo-root .
"""

from __future__ import annotations

import argparse
import json
import re
from dataclasses import dataclass, field
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
RECOVERY = "app/src/main/java/com/inspira/app/recovery"

DRAWER = f"{RECOVERY}/LibrarySettingsDrawer.kt"
CATALOG = f"{RECOVERY}/RecoveryCatalog.kt"
DESTINATIONS = f"{RECOVERY}/RecoveryDestination.kt"
APP = f"{RECOVERY}/RecoveryApp.kt"
DETAIL = f"{RECOVERY}/RecoveryDetail.kt"
STORE = f"{RECOVERY}/LibraryStore.kt"
IMPORT = f"{RECOVERY}/PublicationImport.kt"
ARCHIVE = f"{RECOVERY}/ArchivePortability.kt"
DERIVATIONS = f"{RECOVERY}/MediaDerivations.kt"
AI_CENTER = f"{RECOVERY}/RecoveryAiCenter.kt"
AI_CHAT = f"{RECOVERY}/RecoveryAiChat.kt"
AI_SETTINGS = f"{RECOVERY}/RecoveryAiSettings.kt"
AI_TASKS = f"{RECOVERY}/AiCenterTasks.kt"
AI_HISTORY = f"{RECOVERY}/RecoveryAiChatHistory.kt"
PROCESSING = f"{RECOVERY}/RecoveryProcessingSettings.kt"
IMPORT_STATUS = f"{RECOVERY}/ImportStatus.kt"
PROCESSING_SHEET = f"{RECOVERY}/ProcessingSettingsSheet.kt"
AI_VISION = f"{RECOVERY}/AiCenterVision.kt"
AI_IMAGE = f"{RECOVERY}/AiImageEdit.kt"
AI_TRANSCRIPT = f"{RECOVERY}/AiTranscript.kt"
GLASS = f"{RECOVERY}/CatalogGlass.kt"
CATALOG_SOURCES = f"{RECOVERY}/CatalogSources.kt"
CLASSIC_ICO = f"{RECOVERY}/ClassicIco.kt"
COLLECTION_ARTWORK = f"{RECOVERY}/CollectionArtwork.kt"
COLLECTION_COVER = f"{RECOVERY}/CollectionCover.kt"
COLLECTION_FORMS = f"{RECOVERY}/CollectionForms.kt"
COLLECTION_SETTINGS = f"{RECOVERY}/CollectionSettings.kt"
DATE_RANGE = f"{RECOVERY}/DateRangeSheet.kt"
DOCUMENT_CORRECTION = f"{RECOVERY}/DocumentCorrection.kt"
DOCUMENT_FRAME = f"{RECOVERY}/DocumentFrameEditor.kt"
DOWNLOAD_HISTORY = f"{RECOVERY}/DownloadHistory.kt"
IMPORT_STATE = f"{RECOVERY}/ImportState.kt"
IMAGE_CROP = f"{RECOVERY}/ImageCropFrame.kt"
IMAGE_ERASE = f"{RECOVERY}/ImageEraseMask.kt"
IMAGE_FRAMING = f"{RECOVERY}/ImageFraming.kt"
INLINE_FILTERS = f"{RECOVERY}/InlineMaterialFilters.kt"
INSTAGRAM_MEDIA = f"{RECOVERY}/InstagramPublicMedia.kt"
INSTAGRAM_SEARCH = f"{RECOVERY}/InstagramSearch.kt"
LIBRARIAN = f"{RECOVERY}/LibraryLibrarian.kt"
SEARCH_RANKING = f"{RECOVERY}/LibrarySearchRanking.kt"
LINK_ORGANIZATION = f"{RECOVERY}/LinkOrganization.kt"
LOCAL_PHOTOS = f"{RECOVERY}/LocalPhotoSelection.kt"
MATERIAL_FILTERS = f"{RECOVERY}/MaterialFilters.kt"
MATERIAL_PANELS = f"{RECOVERY}/MaterialPanels.kt"
MEDIA_BACKDROP = f"{RECOVERY}/MediaBackdrop.kt"
MEDIA_CONTROLS = f"{RECOVERY}/MediaControls.kt"
MEDIA_DOWNLOADER = f"{RECOVERY}/MediaDownloader.kt"
OCR_PROOFREADER = f"{RECOVERY}/OcrProofreader.kt"
OCR_ORDER = f"{RECOVERY}/OcrReadingOrder.kt"
PHOTO_CAROUSEL = f"{RECOVERY}/PhotoCarousel.kt"
PHOTO_CAROUSEL_SHEET = f"{RECOVERY}/PhotoCarouselSheet.kt"
PHOTO_LINEAGE = f"{RECOVERY}/PhotoLineage.kt"
PHOTO_RESULT = f"{RECOVERY}/PhotoResultPreview.kt"
PHOTO_VERSIONS = f"{RECOVERY}/PhotoVersionSheet.kt"
PINTEREST = f"{RECOVERY}/PinterestImport.kt"
POST_PART = f"{RECOVERY}/PostPart.kt"
POST_PART_SHEETS = f"{RECOVERY}/PostPartSheets.kt"
POST_PROOFREADING = f"{RECOVERY}/PostProofreading.kt"
POST_PROOFREADING_SHEET = f"{RECOVERY}/PostProofreadingSheet.kt"
PUBLIC_VIDEO = f"{RECOVERY}/PublicVideo.kt"
RAPID_OCR = f"{RECOVERY}/RapidPhotoOcr.kt"
READER_PRESENTATION = f"{RECOVERY}/ReaderPresentation.kt"
READING_FORMAT = f"{RECOVERY}/ReadingFormat.kt"
AI_PROVIDERS = f"{RECOVERY}/RecoveryAiProviders.kt"
RECOVERY_MEDIA = f"{RECOVERY}/RecoveryMedia.kt"
RECOVERY_MOTION = f"{RECOVERY}/RecoveryMotion.kt"
RECOVERY_SHEET = f"{RECOVERY}/RecoverySheet.kt"
RECOVERY_THEME = f"{RECOVERY}/RecoveryTheme.kt"
REELS = f"{RECOVERY}/ReelsViewer.kt"
SAVE_ORGANIZATION = f"{RECOVERY}/SaveOrganization.kt"
SAVED_DAYS = f"{RECOVERY}/SavedDays.kt"
SOURCE_ICON = f"{RECOVERY}/SourceIcon.kt"
SOURCE_ICON_CACHE = f"{RECOVERY}/SourceIconCache.kt"
TAG_ALIASES = f"{RECOVERY}/TagAliases.kt"
TAG_MANAGER = f"{RECOVERY}/TagManager.kt"
TOPIC_COVERS = f"{RECOVERY}/TopicCovers.kt"
TOPIC_ICON = f"{RECOVERY}/TopicIcon.kt"
TOPIC_ICON_PICKER = f"{RECOVERY}/TopicIconPicker.kt"
TOPIC_PHOTOS = f"{RECOVERY}/TopicPhotoPreferences.kt"
TOPIC_SECTION_SHEETS = f"{RECOVERY}/TopicSectionSheets.kt"
TOPIC_SECTIONS = f"{RECOVERY}/TopicSections.kt"
WEB_ARTICLE = f"{RECOVERY}/WebArticle.kt"
X_PUBLICATION = f"{RECOVERY}/XPublication.kt"
SEARCH = f"{RECOVERY}/RecoverySearch.kt"
COLLECTIONS = f"{RECOVERY}/CollectionBoard.kt"
COLLECTION_GALLERY = f"{RECOVERY}/CollectionGallery.kt"
PROJECTS = f"{RECOVERY}/LibraryProjects.kt"
MANAGEMENT = f"{RECOVERY}/LibraryManagement.kt"
WORKBENCH = f"{RECOVERY}/MediaWorkbench.kt"
MAIN_ACTIVITY = "app/src/main/java/com/inspira/app/MainActivity.kt"
MANIFEST = "app/src/main/AndroidManifest.xml"


@dataclass(frozen=True)
class Capability:
    """One audited surface of the application."""

    id: str
    group: str
    title: str
    file: str
    symbols: tuple[str, ...] = ()
    note: str = ""


@dataclass
class AuditReport:
    """The outcome of one audit run."""

    capabilities: list[Capability] = field(default_factory=list)
    missing_files: list[str] = field(default_factory=list)
    missing_symbols: list[str] = field(default_factory=list)
    undeclared_settings: list[str] = field(default_factory=list)
    undeclared_sections: list[str] = field(default_factory=list)
    orphan_declarations: list[str] = field(default_factory=list)
    unaudited_files: list[str] = field(default_factory=list)

    @property
    def ok(self) -> bool:
        return not (
            self.missing_files
            or self.missing_symbols
            or self.undeclared_settings
            or self.undeclared_sections
            or self.orphan_declarations
            or self.unaudited_files
        )

    def to_dict(self) -> dict:
        return {
            "ok": self.ok,
            "capabilities": [
                {
                    "id": capability.id,
                    "group": capability.group,
                    "title": capability.title,
                    "file": capability.file,
                    "symbols": list(capability.symbols),
                    "note": capability.note,
                }
                for capability in self.capabilities
            ],
            "missingFiles": sorted(self.missing_files),
            "missingSymbols": sorted(self.missing_symbols),
            "undeclaredSettings": sorted(self.undeclared_settings),
            "undeclaredSections": sorted(self.undeclared_sections),
            "orphanDeclarations": sorted(self.orphan_declarations),
            "unauditedFiles": sorted(self.unaudited_files),
        }


def capabilities() -> list[Capability]:
    """The declared inventory of the shipped application."""
    return [
        # ---------------------------------------------------------------- sections
        Capability("section.library", "section", "Библиотека", CATALOG,
                   ("internal fun LibraryCatalog(", "internal fun MaterialTile(",
                    "private fun TopicRails(", "internal fun CatalogSourceRail(",
                    "pendingImports: Int = 0", "onOpenImports: (() -> Unit)? = null")),
        Capability("section.collections", "section", "Коллекции", COLLECTIONS,
                   ("internal fun CollectionBoard(", "onCreate", "onSettings")),
        Capability("section.collection", "section", "Коллекция (вложенная)", COLLECTION_GALLERY,
                   ("internal fun CollectionGallery(", "internal enum class CollectionMediaFilter")),
        Capability("section.add", "section", "Добавить", APP,
                   ("private fun AddMaterialSheet(", "fun sharedPayloadText(",
                    "internal fun readSharedAttachments(")),
        Capability("section.search", "section", "Поиск", SEARCH,
                   ("internal fun LibrarySearchSheet(", "internal class SearchHistory(")),
        Capability("section.ai", "section", "AI", AI_CENTER,
                   ("internal fun RecoveryAiCenter(",)),
        Capability("section.ai.chat", "section", "AI-чат", AI_CHAT,
                   ("internal class RecoveryAiChatSession(", "internal fun RecoveryAiChat(",
                    "private data class AiConsent(", "internal fun RecoveryAiSettingsSheet(")),
        Capability("section.detail", "section", "Материал", DETAIL,
                   ("internal fun RecoveryDetail(", "internal fun MaterialEditor(")),
        Capability("section.management", "section", "История загрузок и корзина", MANAGEMENT,
                   ("internal fun DownloadHistoryScreen(", "internal fun LibraryTrashScreen(",
                    "openQueueInitially: Boolean = false")),
        Capability("section.processing", "section", "Фоновая обработка", PROCESSING_SHEET,
                   ("internal fun BackgroundProcessingSheet(", "private fun ProcessingStatusCard(")),
        Capability("section.recognition", "section", "Распознавание текста", PROCESSING_SHEET,
                   ("internal fun RecognitionSettingsSheet(",)),
        # --------------------------------------------------------------- settings
        Capability("settings.profiles", "settings", "Профили", DRAWER,
                   ("SettingsGroup(\"Профили\")", "onActivate", "onEditProfile", "onAddProfile")),
        Capability("settings.layout", "settings", "Вид каталога", DRAWER,
                   ("SettingsRow(\"grid2\", \"Вид каталога\"", "onLayout")),
        Capability("settings.sources", "settings", "Настройки источников", DRAWER,
                   ("SettingsRow(\"tune\", \"Настройки источников\"", "onSources")),
        Capability("settings.topicDesign", "settings", "Оформление тем", DRAWER,
                   ("SettingsRow(\"image\", \"Оформление тем\"", "onTopicDesign")),
        Capability("settings.ai", "settings", "Подключение ИИ", DRAWER,
                   ("SettingsRow(\"star\", \"Подключение ИИ\"", "onAi")),
        Capability("settings.history", "settings", "История загрузок", DRAWER,
                   ("SettingsRow(\"clock\", \"История загрузок\"", "onHistory")),
        Capability("settings.backup", "settings", "Резервная копия и перенос", DRAWER,
                   ("SettingsRow(\"download\", \"Резервная копия и перенос\"", "onBackup")),
        Capability("settings.trash", "settings", "Корзина", DRAWER,
                   ("SettingsRow(\"trash\", \"Корзина\"", "onTrash")),
        Capability("settings.processing", "settings", "Фоновая обработка", DRAWER,
                   ("SettingsRow(\"stack\", \"Фоновая обработка\"", "onProcessing")),
        Capability("settings.recognition", "settings", "Распознавание текста", DRAWER,
                   ("SettingsRow(\"scan\", \"Распознавание текста\"", "onRecognition")),
        # ---------------------------------------------------------------- pipeline
        Capability("pipeline.shareIntake", "pipeline", "Приём системного Share", MAIN_ACTIVITY,
                   ("ACTION_SEND", "ACTION_SEND_MULTIPLE", "incomingShare")),
        Capability("pipeline.sharePersist", "pipeline", "Сохранение ссылки до сети", STORE,
                   ("fun saveLinks(", "fun saveSharedContent(", "fun saveUrl(")),
        Capability("pipeline.queue", "pipeline", "Очередь и повтор импорта", STORE,
                   ("fun enqueuePendingImports(", "fun requestImportRetry(",
                    "fun cancelPendingImport(", "fun retryExistingImports(")),
        Capability("pipeline.backgroundImport", "pipeline", "Фоновый сетевой импорт", IMPORT,
                   ("class PublicationImportWorker(", "internal fun scheduleImport(",
                    "ExistingWorkPolicy.KEEP", "setRequiredNetworkType")),
        Capability("pipeline.mediaDownload", "pipeline", "Скачивание медиа", IMPORT,
                   ("sha256", "retryMedia")),
        Capability("pipeline.extraction", "pipeline", "Разбор публикации и статьи", IMPORT,
                   ("readabilityArticleRoot", "readability")),
        Capability("pipeline.recognition", "pipeline", "Распознавание текста", DERIVATIONS,
                   ("internal fun scanLocalText(", "internal enum class OcrMode")),
        Capability("pipeline.ocrPersist", "pipeline", "Сохранение OCR в материал", STORE,
                   ("fun saveMediaOcr(", "fun editMediaOcr(")),
        Capability("pipeline.organisation", "pipeline", "Темы, теги и разделы", STORE,
                   ("fun setMaterialTopic(", "fun setMaterialTags(", "fun saveTopicSection(",
                    "fun mergeTagsAsAliases(")),
        Capability("pipeline.collections", "pipeline", "Коллекции и правила", STORE,
                   ("fun createCollection(", "fun setCollectionRule(",
                    "fun setCollectionPinned(", "fun savePartToCollection(")),
        Capability("pipeline.reading", "pipeline", "Чтение и правка текста", STORE,
                   ("fun setReaderBody(", "fun replaceImage(", "fun addDerivedMedia(")),
        Capability("pipeline.mediaWorkbench", "pipeline", "Редактор изображений и документов", WORKBENCH,
                   ("internal fun MediaTools(",)),
        Capability("pipeline.ai", "pipeline", "AI-обработка с подтверждением", AI_CENTER,
                   ("internal fun RecoveryAiCenter(", "private fun CenterSourcePicker(",
                    "private fun centerVideo(")),
        Capability("pipeline.aiProviders", "pipeline", "Провайдеры ИИ и хранение ключа", AI_SETTINGS,
                   ("internal class RecoveryAiSettings(", "AES/GCM/NoPadding",
                    "KeyGenParameterSpec")),
        Capability("pipeline.aiPersist", "pipeline", "Сохранение результата ИИ", AI_TASKS,
                   ("fun LibraryStore.saveAiCenterResult(", "internal data class AiCenterResult")),
        Capability("pipeline.search", "pipeline", "Полнотекстовый поиск", STORE,
                   ("material_fts", "fun rankedSearch(", "fun search(")),
        Capability("pipeline.archiveExport", "pipeline", "Экспорт архива", STORE,
                   ("fun prepareArchiveExport(", "fun exportArchive(")),
        Capability("pipeline.archiveImport", "pipeline", "Импорт и слияние архива", STORE,
                   ("fun importArchive(", "fun importPortableArchive(")),
        Capability("pipeline.archiveConflicts", "pipeline", "Слияние архива и конфликты", ARCHIVE,
                   ("internal data class ArchiveImportReport",
                    "internal fun portableArchiveConflicts(")),
        Capability("pipeline.trash", "pipeline", "Корзина с восстановлением", STORE,
                   ("fun setDeleted(", "fun restoreDeleted(", "fun deletedEntries(")),
        Capability("pipeline.projects", "pipeline", "Профили проектов", PROJECTS,
                   ("internal class LibraryProjectSettings(", "internal fun LibraryProjectSheet(")),
        Capability("pipeline.aiHistory", "pipeline", "История диалога ИИ", AI_HISTORY,
                   ("internal class RecoveryAiChatHistory(", "fun load()", "fun save(",
                    "internal fun aiHistoryPreferencesName(")),
        Capability("pipeline.processingSettings", "pipeline", "Настройки обработки", PROCESSING,
                   ("internal class RecoveryProcessingSettings(", "var notifyOnImport", "var unmeteredOnly")),
        Capability("pipeline.importStatus", "pipeline", "Статус фонового импорта", IMPORT_STATUS,
                   ("internal class ImportStatus(", "fun foregroundInfo(", "fun finished(")),
        # ------------------------------------------------------------- runtime
        Capability("runtime.screens", "runtime", "Экраны и диалоги", RECOVERY_SHEET,
                   ("internal fun RecoverySheet(", "internal fun RecoverySheetHeader(")),
        Capability("runtime.filters", "runtime", "Фильтры материалов", MATERIAL_FILTERS,
                   ("internal data class MaterialFilters(", "internal fun LibraryEntry.filterFormat()")),
        Capability("runtime.inlineFilters", "runtime", "Встроенные фильтры", INLINE_FILTERS,
                   ("internal fun InlinePeriodCalendar(",)),
        Capability("runtime.dateRange", "runtime", "Выбор периода", DATE_RANGE,
                   ("internal fun DateRangeSheet(", "internal fun utcMonth(")),
        Capability("runtime.tagPanels", "runtime", "Панели тегов", MATERIAL_PANELS,
                   ("internal fun MaterialTagSheet(",)),
        Capability("runtime.tagManager", "runtime", "Менеджер тегов", TAG_MANAGER,
                   ("internal fun TagManager(",)),
        Capability("runtime.tagAliases", "runtime", "Псевдонимы тегов", TAG_ALIASES,
                   ("internal class TagAliases(",)),
        Capability("runtime.topicSections", "runtime", "Разделы тем", TOPIC_SECTIONS,
                   ("internal data class TopicSection(", "internal fun cleanTopicSectionName(")),
        Capability("runtime.topicSectionSheets", "runtime", "Редактор разделов", TOPIC_SECTION_SHEETS,
                   ("internal fun TopicSectionsSheet(",)),
        Capability("runtime.topicIcons", "runtime", "Иконки тем", TOPIC_ICON,
                   ("internal enum class TopicColor(", "internal enum class TopicIcon(")),
        Capability("runtime.topicIconPicker", "runtime", "Выбор иконки темы", TOPIC_ICON_PICKER,
                   ("internal class TopicIconPreferences(", "internal fun TopicIconPicker(")),
        Capability("runtime.topicCovers", "runtime", "Обложки тем", TOPIC_COVERS,
                   ("internal enum class TopicCoverPreset",)),
        Capability("runtime.topicPhotos", "runtime", "Фото тем", TOPIC_PHOTOS,
                   ("internal class TopicPhotoPreferences(",)),
        Capability("runtime.collectionRules", "runtime", "Правила коллекций", COLLECTION_SETTINGS,
                   ("internal data class CollectionRule(", "internal data class CollectionSettings(")),
        Capability("runtime.collectionForms", "runtime", "Форма коллекции", COLLECTION_FORMS,
                   ("internal fun CollectionForm(",)),
        Capability("runtime.collectionCover", "runtime", "Обложка коллекции", COLLECTION_COVER,
                   ("internal enum class CoverPreset", "internal enum class CoverStyle(")),
        Capability("runtime.collectionArtwork", "runtime", "Плитки коллекции", COLLECTION_ARTWORK,
                   ("internal data class CollectionArtworkTile(", "internal fun collectionArtworkTiles(")),
        Capability("runtime.catalogSources", "runtime", "Источники каталога", CATALOG_SOURCES,
                   ("internal data class CatalogSource(", "internal fun catalogSourceKey(")),
        Capability("runtime.sourceIcons", "runtime", "Значки источников", SOURCE_ICON,
                   ("internal enum class SourceBrand",)),
        Capability("runtime.sourceIconCache", "runtime", "Кэш значков источников", SOURCE_ICON_CACHE,
                   ("internal fun sourceIconOrigin(",)),
        Capability("runtime.glass", "runtime", "Стеклянные поверхности", GLASS,
                   ("internal fun Modifier.catalogGlass(", "internal fun Modifier.catalogSelectionGlass(")),
        Capability("runtime.theme", "runtime", "Палитра и типографика", RECOVERY_THEME,
                   ("internal object HubPalette {", "internal object HubFont {")),
        Capability("runtime.motion", "runtime", "Анимации каталога", RECOVERY_MOTION,
                   ("internal class CatalogCoverMotion(",)),
        Capability("runtime.icons", "runtime", "Векторные иконки", CLASSIC_ICO,
                   ("internal fun classicIcoPng(",)),
        Capability("runtime.mediaControls", "runtime", "Плеер и слайдеры", MEDIA_CONTROLS,
                   ("internal fun MediaSlider(",)),
        Capability("runtime.mediaBackdrop", "runtime", "Фон медиа", MEDIA_BACKDROP,
                   ("internal data class MediaBackdrop(",)),
        Capability("runtime.media", "runtime", "Отображение медиа", RECOVERY_MEDIA,
                   ("internal fun LocalPicture(",)),
        Capability("runtime.reels", "runtime", "Просмотр коротких видео", REELS,
                   ("internal fun LibraryEntry.isReel(",)),
        Capability("runtime.reader", "runtime", "Представление текста", READER_PRESENTATION,
                   ("internal fun splitInstagramHeading(", "internal fun instagramCaption(")),
        Capability("runtime.readingFormat", "runtime", "Разбор абзацев", READING_FORMAT,
                   ("internal data class ReadingParagraph(",)),
        Capability("runtime.postParts", "runtime", "Части публикации", POST_PART,
                   ("internal fun partFile(", "internal fun partDocument(")),
        Capability("runtime.postActionSheets", "runtime", "Действия публикации", POST_PART_SHEETS,
                   ("internal fun PostActionSheet(",)),
        Capability("runtime.postProofreading", "runtime", "Вычитка публикации", POST_PROOFREADING,
                   ("internal data class ProofreadRun(",)),
        Capability("runtime.postProofreadingSheet", "runtime", "Лист вычитки", POST_PROOFREADING_SHEET,
                   ("internal fun PostProofreadingSheet(",)),
        Capability("runtime.photoCarousel", "runtime", "Карусель фотографий", PHOTO_CAROUSEL,
                   ("internal data class CarouselPhotoSelection(",)),
        Capability("runtime.photoCarouselSheet", "runtime", "Лист карусели", PHOTO_CAROUSEL_SHEET,
                   ("internal fun PhotoCarouselSheet(",)),
        Capability("runtime.photoLineage", "runtime", "История версий фото", PHOTO_LINEAGE,
                   ("internal class PhotoLineage(",)),
        Capability("runtime.photoVersions", "runtime", "Лист версий фото", PHOTO_VERSIONS,
                   ("internal fun PhotoVersionSheet(",)),
        Capability("runtime.photoResult", "runtime", "Сравнение фото", PHOTO_RESULT,
                   ("internal fun materialPhotoSource(",)),
        Capability("runtime.localPhotos", "runtime", "Выбор локальных фото", LOCAL_PHOTOS,
                   ("internal class LocalPhotoSelection(",)),
        Capability("runtime.imageCrop", "runtime", "Кадрирование", IMAGE_CROP,
                   ("internal fun ImageEdit.displayFrame(",)),
        Capability("runtime.imageErase", "runtime", "Удаление на фото", IMAGE_ERASE,
                   ("internal data class ErasePoint(",)),
        Capability("runtime.imageFraming", "runtime", "Обрамление фото", IMAGE_FRAMING,
                   ("internal data class ImageFraming(",)),
        Capability("runtime.documentCorrection", "runtime", "Исправление документа", DOCUMENT_CORRECTION,
                   ("internal data class DocumentPoint(", "internal data class DocumentFrame(")),
        Capability("runtime.documentFrame", "runtime", "Рамка документа", DOCUMENT_FRAME,
                   ("internal fun DocumentFrameEditor(",)),
        Capability("runtime.ocrProofreader", "runtime", "Вычитка распознавания", OCR_PROOFREADER,
                   ("internal fun ambiguousOcrUnits(",)),
        Capability("runtime.ocrOrder", "runtime", "Порядок чтения", OCR_ORDER,
                   ("internal data class OcrFragment(", "internal fun arrangeOcrTable(")),
        Capability("runtime.rapidOcr", "runtime", "Быстрое распознавание", RAPID_OCR,
                   ("internal data class MediaOcrResult(",)),
        Capability("runtime.mediaDownloader", "runtime", "Внешние загрузчики", MEDIA_DOWNLOADER,
                   ("internal enum class MediaDownloader",)),
        Capability("runtime.publicVideo", "runtime", "Проверка видеофайлов", PUBLIC_VIDEO,
                   ("internal fun LibraryStore.usableVideoFile(",)),
        Capability("runtime.downloadHistory", "runtime", "Журнал загрузок", DOWNLOAD_HISTORY,
                   ("internal enum class DownloadOutcome", "internal data class DownloadContents(")),
        Capability("runtime.importState", "runtime", "Состояния импорта", IMPORT_STATE,
                   ("internal enum class ImportState", "fun of(")),
        Capability("runtime.searchRanking", "runtime", "Ранжирование поиска", SEARCH_RANKING,
                   ("internal enum class LibrarySearchField", "internal data class LibrarySearchHit(")),
        Capability("runtime.linkOrganization", "runtime", "Разбор ссылок", LINK_ORGANIZATION,
                   ("internal fun linksFromText(", "internal fun extractSharedUrl(")),
        Capability("runtime.saveOrganization", "runtime", "Сохранение по разделам", SAVE_ORGANIZATION,
                   ("internal enum class SaveDestination", "internal enum class OrganizationSection")),
        Capability("runtime.savedDays", "runtime", "Границы сохранённых дней", SAVED_DAYS,
                   ("internal fun savedDayBounds(",)),
        Capability("runtime.librarian", "runtime", "Библиотекарь тем", LIBRARIAN,
                   ("internal data class TopicProposal(",)),
        Capability("runtime.pinterest", "runtime", "Импорт Pinterest", PINTEREST,
                   ("internal fun pinterestPinId(",)),
        Capability("runtime.instagramMedia", "runtime", "Публичные медиа Instagram", INSTAGRAM_MEDIA,
                   ("internal data class InstagramPublicMedia(",)),
        Capability("runtime.instagramSearch", "runtime", "Поиск Instagram", INSTAGRAM_SEARCH,
                   ("internal enum class InstagramSearchKind",)),
        Capability("runtime.xPublication", "runtime", "Публикации X", X_PUBLICATION,
                   ("internal fun xPostId(",)),
        Capability("runtime.webArticle", "runtime", "Разбор статьи", WEB_ARTICLE,
                   ("internal fun readabilityArticleRoot(",)),
        Capability("runtime.aiVision", "runtime", "Распознавание для ИИ", AI_VISION,
                   ("internal class AiCenterVisionConsent",)),
        Capability("runtime.aiImage", "runtime", "Правка фото средствами ИИ", AI_IMAGE,
                   ("internal object AiImageEdit {",)),
        Capability("runtime.aiTranscript", "runtime", "Расшифровка видео", AI_TRANSCRIPT,
                   ("internal enum class TranscriptFormat", "internal data class TranscriptCue(")),
        Capability("runtime.aiProviders", "runtime", "Провайдеры ИИ", AI_PROVIDERS,
                   ("internal enum class RecoveryAiProvider(",)),
        Capability("runtime.navigation", "runtime", "Типизированная навигация", DESTINATIONS,
                   ("internal enum class RecoveryDestination", "fun ofLabel(",
                    "val isAction: Boolean")),
        Capability("runtime.bottomBar", "runtime", "Нижняя панель навигации", CATALOG,
                   ("internal fun RecoveryBottomBar(current: RecoveryDestination",
                    "val destinations = RecoveryDestination.entries")),
    ]


def _read(root: Path, relative: str) -> str:
    path = root / relative
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def _declared_setting_labels(drawer_source: str) -> set[str]:
    return set(re.findall(r'SettingsRow\(\s*"[^"]+",\s*"([^"]+)"', drawer_source))


def _declared_nav_labels(destination_source: str) -> set[str]:
    """The labels of the bottom bar, read from the typed destinations."""
    return set(re.findall(r'^\s*[A-Z][A-Za-z0-9_]*\("([^"]+)",\s*"[^"]+"\)', destination_source, re.M))


def audit(root: Path) -> AuditReport:
    """Audit the repository at ``root``."""
    report = AuditReport()
    inventory = capabilities()
    report.capabilities = inventory

    sources: dict[str, str] = {}
    for capability in inventory:
        if capability.file not in sources:
            sources[capability.file] = _read(root, capability.file)
        source = sources[capability.file]
        if not source:
            report.missing_files.append(capability.file)
            continue
        for symbol in capability.symbols:
            if symbol not in source:
                report.missing_symbols.append(f"{capability.id}: {symbol} in {capability.file}")

    drawer_source = sources.get(DRAWER, "")
    catalog_source = sources.get(CATALOG, "")

    actual_settings = _declared_setting_labels(drawer_source)
    declared_settings = {
        capability.title for capability in inventory if capability.group == "settings"
    } | {"Новый профиль"}
    for label in sorted(actual_settings - declared_settings):
        report.undeclared_settings.append(label)

    actual_sections = _declared_nav_labels(sources.get(DESTINATIONS, ""))
    declared_sections = {
        capability.title for capability in inventory if capability.group == "section"
    }
    for label in sorted(actual_sections - declared_sections):
        report.undeclared_sections.append(label)

    # A declared capability that names a file the audit never opened is a
    # declaration without an implementation.
    for capability in inventory:
        if capability.file in sources and not sources[capability.file]:
            report.orphan_declarations.append(capability.id)

    # Every file of the shipped runtime has to belong to the inventory. A file
    # that no capability mentions is never audited and could break silently.
    audited = {capability.file for capability in inventory}
    runtime = root / RECOVERY
    if runtime.is_dir():
        for path in sorted(runtime.glob("*.kt")):
            relative = path.relative_to(root).as_posix()
            if relative not in audited:
                report.unaudited_files.append(relative)

    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path.cwd())
    parser.add_argument("--evidence", type=Path, default=None)
    args = parser.parse_args()

    report = audit(args.repo_root.resolve())
    payload = report.to_dict()

    if args.evidence is not None:
        args.evidence.parent.mkdir(parents=True, exist_ok=True)
        args.evidence.write_text(
            json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )

    groups: dict[str, int] = {}
    for capability in report.capabilities:
        groups[capability.group] = groups.get(capability.group, 0) + 1
    summary = ", ".join(f"{group}: {count}" for group, count in sorted(groups.items()))
    print(f"capability audit: {summary}")

    if not report.ok:
        for label, values in (
            ("missing files", report.missing_files),
            ("missing symbols", report.missing_symbols),
            ("undeclared settings", report.undeclared_settings),
            ("undeclared sections", report.undeclared_sections),
            ("orphan declarations", report.orphan_declarations),
            ("unaudited files", report.unaudited_files),
        ):
            for value in values:
                print(f"  {label}: {value}")
        raise SystemExit(1)

    print("capability audit: every declared surface is implemented and no surface is undeclared")


if __name__ == "__main__":
    main()
