# Inspira Product & Architecture Design

**Date:** 2026-09-09
**Repository:** `loftfull/INSTA`
**Platform:** Android
**UI language:** Russian
**Visual direction:** modern Material, light, clean, soft lavender accent, high-quality Cyrillic.

## 1. Product purpose
Inspira saves user-selected Instagram posts through Android Share and turns the received material into a structured private knowledge library. It automatically organizes material by topics and tags, extracts text/links/objects, analyzes images and video, creates editable notes and fragments, discovers relationships with previously saved material, and can reuse selected content in structured notes or presentations.

Instagram is an input source, not the product data model. The domain object is **Material**.

## 2. Product boundary
Core loop:
`Share -> Import -> Analyze -> Organize -> Inspect -> Extract -> Edit -> Connect -> Reuse`.

In scope:
- Android share receiver for URL/text/media actually supplied by the source app.
- Source URL preservation.
- Image, video and carousel representation when available.
- Topics and automatic tags.
- OCR for images and selected video frames.
- Editable AI notes and AI analysis.
- Video transcript/key moments when supported by the configured provider.
- Extracted links, QR targets, account handles, contacts, places, product/app names and text candidates.
- Fragments with provenance.
- Semantic search and related-material discovery across the local library.
- Multi-material reuse into notes/presentations.
- Notifications and processing history.

Out of scope for the initial product:
- Generic social feed/social network.
- Full professional image/video editing suite.
- Background scraping of arbitrary Instagram accounts.
- A standalone general-purpose AI chatbot as primary navigation.

## 3. Primary navigation
Bottom navigation is fixed to four destinations:
1. **Темы** — topic-oriented entry point and recent material.
2. **Сохранённое** — complete saved-material library/grid/list.
3. **Создать** — note/presentation creation from selected or existing material.
4. **Поиск** — semantic search, tags and recommendations.

`Теги` is a secondary organization/filter view reachable from topic/search contexts.
`Уведомления` and processing history are opened from the top app bar.

## 4. Core entities
### Material
- id
- sourceType
- sourceUrl
- sourceAccount (optional)
- title
- originalCaption (optional)
- mediaItems[]
- topicId
- tags[]
- createdAt
- savedAt
- processingState
- aiSummary (optional)

### MediaItem
- id
- materialId
- type: IMAGE | VIDEO
- order
- localUri/cache reference
- sourceUri when available
- thumbnail
- metadata

### Topic
- id
- name
- iconKey
- manual/automatic origin

### Tag
- id
- value
- confidence (optional)
- origin: USER | AI | OCR

### OCRBlock
- id
- mediaItemId
- text
- language
- bounding geometry when available
- confidence
- source timestamp for video frames when applicable

### TranscriptSegment
- id
- mediaItemId
- startMs
- endMs
- text

### ExtractedObject
- id
- materialId/mediaItemId
- type: URL | QR_URL | ACCOUNT | EMAIL | PHONE | PLACE | PRODUCT | APP | TEXT | OTHER
- label
- normalizedValue
- confidence
- source reference

### Fragment
A reusable knowledge unit from an image crop, video timestamp/range, OCR block, caption range, transcript segment, link/object or AI-derived statement.
- id
- materialId
- source locator
- type
- title
- content
- note
- topic/tags

### Note
Editable structured document whose blocks keep provenance to one or more source materials/fragments.

### Presentation
Editable ordered slide document. Slides may reference one or more source materials/fragments and must preserve source attribution metadata.

## 5. Import flow
1. User chooses `Поделиться` in Instagram and selects Inspira.
2. Share receiver accepts the payload Android actually provides: URL/text and/or media URI(s).
3. A Material shell is persisted immediately with `RECEIVED` state.
4. Background pipeline processes available inputs:
   - normalize source link
   - ingest media metadata
   - OCR images
   - optional video transcript / sampled-frame OCR
   - AI topic/tag suggestion
   - AI summary
   - extracted objects
   - related-material index update
5. UI reports partial progress; user can leave the import surface without cancelling processing.
6. Completion state is persisted before a success notification is emitted.

If only a link is supplied, the material remains valid. The UI must not pretend original media was obtained.

## 6. Material detail UX
Material detail is the central workspace:
- hero media/carousel
- title
- source/type/topic metadata
- tags
- AI summary/concept
- original author caption/comment when available
- contextual actions: `AI`, `OCR`, `Заметка`, `Фрагмент`, `Ещё`
- related materials

AI is contextual to this material. Generated outputs are editable and retain provenance.

## 7. Image workflow
Image viewer supports zoom/pan, carousel position, source metadata and quick actions.
Knowledge-oriented editing:
- crop/rotate
- select region
- markup/highlight/text annotation
- blur when useful
- OCR selected region
- AI readability cleanup where supported
- create fragment

Original media is immutable; edits produce derived versions.

## 8. OCR workflow
OCR scanner shows detected regions and selected language/mode.
OCR result supports:
- editable blocks
- copy
- convert to note
- add to topic
- tag suggestions
- provenance back to image/frame

OCR failure/empty result is an explicit state.

## 9. Video workflow
Video surface combines:
- player
- transcript/text tab
- key moments
- save frame
- create fragment from timestamp/range
- OCR subtitles/frame text
- AI summary and ideas

Transcript text should seek the player when a segment is selected.

## 10. AI actions
Contextual AI action set:
- Составить заметку
- Кратко объяснить
- Подробно разобрать
- Извлечь информацию
- Изучить изображения
- Разобрать видео
- Найти полезное
- Найти похожее
- Создать презентацию
- Спросить AI

The UI can adapt the available actions to the selected media/context.

## 11. AI note
AI note is not a chat response. It is an editable structured document. Suggested modes:
- concise summary
- detailed notes
- instruction
- list
- ideas
- research-style synthesis

Every generated block can retain citations/provenance to source media, OCR text, caption or video timestamp.

## 12. AI analysis
Analysis surfaces:
- what the material is about
- main ideas
- practical value
- what can be applied
- mentioned tools/products/objects
- factual claims
- items worth verifying
- related topics
- similar items already saved

Library-aware analysis should distinguish genuinely new information from repetition when possible.

## 13. Similarity and duplicates
The library should support:
- semantic related-material retrieval
- likely duplicate detection
- `compare`/`merge notes` opportunities later
- similarity is a ranking signal, not an asserted factual percentage unless produced by an explicit deterministic similarity metric.

## 14. Search
Search spans:
- topics
- tags
- materials
- OCR text
- captions
- transcript
- notes
- extracted objects

Results can show locally related materials and, only through an explicitly supported external discovery provider, optional external recommendations. External Instagram discovery must not be implemented as unauthorized mass scraping.

## 15. Create/reuse
Multi-selection enables:
- structured note
- presentation
- move topic
- add/remove tags
- delete

Presentation creation begins with format, number of slides, selected sources and attribution options. Generated presentation remains editable before export.

## 16. Notifications / processing history
Notification center reports persisted states such as:
- material saved
- OCR completed
- AI analysis completed
- related materials found
- presentation ready
- processing failed/partial

Processing history allows users to inspect previously imported items and their state.

## 17. Required system states
Every main flow must account for:
- initial empty library
- loading/skeleton
- import in progress
- import success
- link-only import
- missing/unavailable media
- no network
- AI provider unavailable
- OCR no text found
- partial processing
- destructive-action confirmation
- undo/snackbar when appropriate

## 18. Visual system
Approved references under `design/approved/` define the hierarchy and look.
- light background
- dark navy/near-black primary typography
- cool lavender/indigo accent
- occasional semantic teal/orange/red only when functionally meaningful
- rounded 14–22dp card family
- thin low-contrast borders
- soft tinted surfaces, restrained gradients
- image-forward content cards
- compact but readable spacing
- no oversized empty decorative areas
- Cyrillic first

Bottom navigation and top-bar behavior must remain consistent across all screens.

## 19. Architecture
Recommended Android architecture:
- Kotlin
- Jetpack Compose + Material 3
- Navigation Compose
- Room for local metadata/knowledge graph
- WorkManager for resilient import/AI/OCR jobs
- Media3 for video playback
- Android Sharesheet receive intents
- provider interfaces for OCR, AI, transcript, embeddings/search

Feature-oriented modules/packages should isolate:
- share/import
- library/topics/tags
- material detail/media
- OCR
- AI
- search/related
- notes/fragments
- presentations
- notifications/settings

Do not couple UI directly to vendor SDKs.

## 20. Testing and quality gates
- Domain behavior follows TDD.
- Import state transitions tested independently of UI.
- Navigation routes tested.
- Compose screenshot/golden tests for approved high-value screens once project tooling is established.
- Background retry/partial-failure behavior tested.
- Provenance must be tested whenever derived knowledge is persisted.
- Accessibility labels and touch targets required for interactive controls.

## 21. Initial delivery phases
### Phase 1 — shell/local library
Navigation, design system, topics, saved library, material detail using local fixture data.

### Phase 2 — real Android Share/import
Share receiver, persisted Material shell, background processing state, notifications.

### Phase 3 — media/OCR
Image viewer, Media3 video, OCR interfaces/results, fragments.

### Phase 4 — AI knowledge layer
AI actions, editable AI notes, analysis, extracted objects, tags/topics suggestions.

### Phase 5 — search/relations/reuse
Semantic search, related materials, multi-selection, note/presentation flows.

## 22. Design handoff rule
When an approved mockup conflicts with an older mockup, the newest file named in `product/screen-manifest.json` wins. Older variants must not silently influence implementation.
