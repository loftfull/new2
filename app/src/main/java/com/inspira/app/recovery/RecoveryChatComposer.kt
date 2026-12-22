@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.pm.PackageManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


@Composable
internal fun RecoveryAiChat(
    context: RecoveryAiContext? = null,
    session: RecoveryAiChatSession = rememberRecoveryAiChatSession(),
    entries: List<LibraryEntry> = emptyList(),
    onBack: (() -> Unit)? = null,
    scopeLabel: String? = null,
    contextualSuggestions: List<MaterialAiAction> = emptyList(),
    materialContext: Boolean = false,
    materialSourceKind: String? = null,
    materialThumbnail: java.io.File? = null,
    materialVideo: java.io.File? = null,
    initialAction: MaterialAiAction? = null,
    resultStore: LibraryStore? = null,
    onOpenResultNote: ((String) -> Unit)? = null,
    onOpenResultSource: ((AiCenterSource) -> Unit)? = null,
    onOpenVideoMark: ((String, String, Long) -> Unit)? = null,
    referencesFor: (RecoveryChatAttachment?) -> List<AiCenterSource> = { emptyList() },
    researchSources: (suspend (String) -> Pair<RecoveryChatAttachment.Source, List<AiCenterSource>>?)? = null,
    requiresResearchSources: Boolean = false,
    libraryScope: Boolean = false,
    verifyMaterialSource: () -> Unit = {},
) {
    val app = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val inputFocus = remember { FocusRequester() }
    val chatScroll = rememberLazyListState()
    var settings by rememberSaveable { mutableStateOf(false) }
    var clear by rememberSaveable { mutableStateOf(false) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var attachMenu by remember { mutableStateOf(false) }
    var toolMenu by remember { mutableStateOf(false) }
    var action by rememberSaveable(initialAction) { mutableStateOf(initialAction) }
    var voiceConsentOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingVoiceOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var sourcePicker by rememberSaveable { mutableStateOf(false) }
    var notePicker by rememberSaveable { mutableStateOf(false) }
    var consent by remember { mutableStateOf<RecoveryChatRequest?>(null) }
    var missingSources by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    var inputFocused by remember { mutableStateOf(false) }
    var mentionIndex by remember { mutableIntStateOf(0) }
    var mentionDismissed by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val config = session.config
    val needsSetup = config.error != null || (!session.acrossConnectionsEnabled && config.provider != RecoveryAiProvider.Custom && !session.hasCredential)
    val busy = session.pending != null
    val routeBlocker = session.routeBlocker(session.attachment is RecoveryChatAttachment.Photo, requireZeroPrice = materialContext && !session.executionRules.paidEnabled)
    val draft = session.draft
    val turns = session.turns
    val entriesWithText = remember(entries) { entries.filter { it.hasResearchEvidence() } }
    val nextActions = remember(turns.lastOrNull()) {
        turns.lastOrNull()?.let { turn ->
            val options = if (turn.references.any { it.videoMarks.isNotEmpty() })
                listOf(MaterialAiAction.SoftwareGuide, MaterialAiAction.Translate, MaterialAiAction.Summary)
            else listOf(MaterialAiAction.Summary, MaterialAiAction.Improve, MaterialAiAction.Translate)
            options.filter { it != turn.action }.take(2)
        }.orEmpty()
    }
    val mention = remember(draft) { chatMentionAtCursor(draft) }
    val mentionOptions = remember(mention, entriesWithText) {
        if (mention == null) emptyList() else entriesWithText.asSequence().filter {
            it.readerTitle.contains(mention.query, true) || it.topic.contains(mention.query, true)
        }.take(5).toList()
    }
    val mentionOpen = !requiresResearchSources && inputFocused && !mentionDismissed && !busy && !reading && mentionOptions.isNotEmpty()
    val activeMention = mentionIndex.coerceIn(0, (mentionOptions.size - 1).coerceAtLeast(0))

    LaunchedEffect(turns.size, turns.lastOrNull(), busy) {
        val hasPending = session.pending != null
        if (turns.isNotEmpty() || hasPending) chatScroll.animateScrollToItem(if (hasPending) turns.size else turns.lastIndex)
    }
    fun changeDraft(value: TextFieldValue) {
        if (value.text != session.draft.text) {
            mentionIndex = 0
            mentionDismissed = false
        }
        val limited = recoveryAiPrefix(value.text, AiQuestionLimit)
        session.draft = if (limited == value.text) value else TextFieldValue(limited, TextRange(limited.length))
    }
    fun insert(value: String, from: Int = draft.selection.min, to: Int = draft.selection.max) {
        changeDraft(insertChatText(session.draft, value, from, to))
        inputFocus.requestFocus()
        keyboard?.show()
    }
    fun attachSource(source: RecoveryAiContext) {
        session.attachment = RecoveryChatAttachment.Source(source.copy(text = recoveryAiPrefix(source.text, AiSourceLimit + 1)))
        feedback = null
    }
    fun pickMention(index: Int) {
        val entry = mentionOptions[index]
        mention?.let {
            changeDraft(insertChatText(session.draft, "", it.start, it.end))
        }
        entry.defaultResearchSource()?.let { source -> attachSource(RecoveryAiContext(source.title, source.url, source.excerpt)) }
        mentionDismissed = true
    }
    fun prepareSend() {
        if (busy || reading || session.draft.text.isBlank() && action == null) return
        focus.clearFocus()
        keyboard?.hide()
        if (needsSetup) { settings = true; return }
        if (routeBlocker != null) return
        val attached = session.attachment
        if (action == MaterialAiAction.Scenes && (attached as? RecoveryChatAttachment.Photo)?.frameTimes.isNullOrEmpty()) {
            feedback = "Выберите анализ кадров в карточке видео."
            return
        }
        if (attached is RecoveryChatAttachment.Photo && !config.supportsChatVision && !session.acrossConnectionsEnabled) {
            feedback = "Выберите подключение с поддержкой изображений."
            return
        }
        feedback = null
        val draftText = session.draft.text.trim()
        val chosenAction = action
        val question = draftText.ifBlank { chosenAction?.label.orEmpty() }
        val prepare: (RecoveryChatAttachment?, List<AiCenterSource>, Boolean) -> Unit = { source, refs, researched ->
            try {
                consent = session.prepareRequest(config, question, source, retainAttachment = materialContext,
                    references = refs, indexedSources = researched, action = chosenAction, requireZeroPrice = materialContext && !session.executionRules.paidEnabled)
            } catch (problem: RecoveryAiServiceException) {
                feedback = problem.message
            }
        }
        if (researchSources != null && (attached == null || requiresResearchSources)) {
            reading = true
            scope.launch {
                try {
                    val pack = researchSources(question)
                    if (session.config == config && session.draft.text.trim() == draftText && session.attachment == attached && chosenAction == action) {
                        when {
                            pack != null -> prepare(pack.first, pack.second, true)
                            requiresResearchSources -> feedback = "Материалы для плана больше недоступны. Проверьте связи."
                            libraryScope -> missingSources = question
                            else -> prepare(null, emptyList(), false)
                        }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { feedback = "Не удалось подобрать источники. Повторите попытку." }
                finally { reading = false }
            }
        } else {
            prepare(attached, referencesFor(attached), false)
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !reading && !busy) {
            reading = true
            feedback = null
            scope.launch {
                try { session.attachment = readRecoveryChatAttachment(app, uri) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (problem: IllegalArgumentException) { feedback = problem.message ?: "Файл недоступен" }
                catch (problem: IllegalStateException) { feedback = problem.message ?: "Файл недоступен" }
                catch (_: Exception) { feedback = "Не удалось прочитать файл. Выберите другой." }
                finally { reading = false }
            }
        }
    }
    val voiceContract = remember { AiVoiceInput() }
    val voiceIntent = remember(app) { voiceContract.createIntent(app, Unit) }
    val voiceAvailable = session.executionRules.allowsCloud && remember(app) {
        app.packageManager.resolveActivity(voiceIntent, PackageManager.MATCH_DEFAULT_ONLY) != null
    }
    val voice = rememberLauncherForActivityResult(voiceContract) { result ->
        val owner = pendingVoiceOwner
        pendingVoiceOwner = null
        if (owner == session.voiceDraftOwner && !busy && session.executionRules.allowsCloud) result?.let { insert(it) }
    }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = HubDimensions.PagePadding).testTag("ai-chat")) {
        HubPageHeader(if (materialContext) "Спросить AI" else "AI-помощник", back = onBack,
            backLabel = if (materialContext) "К материалу" else "К AI-центру",
            supporting = scopeLabel.takeUnless { materialContext }) {
            if (turns.isNotEmpty()) HubIcon("add", "Новый диалог", { clear = true }, enabled = !busy)
            if (session.history.isNotEmpty()) HubIcon("history", "История диалогов", { historyOpen = true }, enabled = !busy)
            HubIcon("settings", "Настройки AI", { settings = true }, enabled = !busy)
        }
        if (materialContext && scopeLabel != null && session.attachment != null) {
            AiSourceCard(session.attachment?.title ?: scopeLabel, materialSourceKind, if (materialVideo != null) "play" else "document",
                materialThumbnail, materialVideo, Modifier.padding(vertical = 4.dp).testTag("ai-chat-material-kind"),
                remove = { session.attachment = null; feedback = null }, enabled = !busy && !reading)
        }

        if (turns.isEmpty() && !busy && !session.stopped) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (contextualSuggestions.isNotEmpty()) Text("Что сделать с материалом?", style = HubType.Section)
                contextualSuggestions.forEach { item ->
                    AiActionTile(item.label, item.icon, { action = item }, Modifier.fillMaxWidth(), selected = action == item)
                }
                if (needsSetup && session.executionRules.allowsCloud) {
                    TextButton(onClick = { settings = true }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                        Text("Подключить модель", style = HubType.Body)
                    }
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = chatScroll,
                contentPadding = PaddingValues(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(turns, key = RecoveryAiTurn::id) { turn ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ChatQuestion(turn.question, turn.source?.displayTitle ?: turn.photoTitle,
                            turn.photoTitle != null, Modifier.align(Alignment.End))
                        AiChatAnswer(turn, resultStore, onOpenResultNote, onOpenResultSource, onOpenVideoMark,
                            canRepeat = !busy && turn == turns.lastOrNull() && (turn.action != MaterialAiAction.Scenes ||
                                !(session.attachment as? RecoveryChatAttachment.Photo)?.frameTimes.isNullOrEmpty()),
                            onRate = { session.rateTurn(turn.id, it) }) {
                            action = turn.action
                            changeDraft(TextFieldValue(turn.question, TextRange(turn.question.length)))
                        }
                    }
                }
                if (!busy && nextActions.isNotEmpty()) item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        nextActions.forEach { next ->
                            AiActionTile(next.label, next.icon, { action = next }, Modifier.weight(1f), selected = action == next)
                        }
                    }
                }
                session.pending?.let { request ->
                    item {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChatQuestion(request.question, request.attachment?.title,
                                request.attachment is RecoveryChatAttachment.Photo, Modifier.align(Alignment.End))
                            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("Ждём ответ…", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    style = HubType.Metadata, color = HubPalette.Muted)
                            }
                        }
                    }
                }
                if (session.stopped && !busy) item {
                    Text("Ответ остановлен. Вопрос сохранён в поле ввода.", Modifier.padding(8.dp),
                        style = HubType.Metadata, color = HubPalette.Muted)
                }
            }
        }

        val error = feedback ?: session.error ?: routeBlocker.takeUnless { needsSetup }
        if (reading || error != null) Text(if (reading) "Читаем файл…" else error.orEmpty(),
            Modifier.padding(start = 4.dp, bottom = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = HubType.Metadata, color = if (reading) HubPalette.Muted else HubPalette.Danger)
        if (session.historyError) Text("Не удалось записать историю на устройство", style = HubType.Metadata, color = HubPalette.Danger)

        Surface(Modifier.fillMaxWidth().padding(bottom = HubDimensions.ItemGap), shape = RoundedCornerShape(HubDimensions.FieldRadius),
            color = HubPalette.Surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, if (inputFocused) HubPalette.Accent else HubPalette.Border)) {
            Column(Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 2.dp)) {
                AnimatedVisibility(mentionOpen, enter = fadeIn(tween(SelectionMotionMs)), exit = fadeOut(tween(SelectionMotionMs))) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 144.dp).verticalScroll(rememberScrollState())
                        .testTag("ai-chat-mention-results")) {
                        mentionOptions.forEachIndexed { index, entry ->
                            Surface(onClick = { pickMention(index) }, shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                color = if (index == activeMention) HubPalette.Selected else HubPalette.Surface) {
                                Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Glyph("article", HubPalette.Accent, 17.dp)
                                    Text(entry.readerTitle, style = HubType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                AnimatedVisibility(!materialContext && session.attachment != null, enter = fadeIn(), exit = fadeOut()) {
                    session.attachment?.let { attachment ->
                        Surface(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 2.dp).testTag("ai-chat-attachment"),
                            shape = RoundedCornerShape(12.dp), color = HubPalette.Soft) {
                            Row(Modifier.padding(start = 9.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Glyph(if (attachment is RecoveryChatAttachment.Photo) "image" else "article", HubPalette.Accent, 17.dp)
                                Text(attachment.title, Modifier.weight(1f), style = HubType.Metadata,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                HubIcon("close", "Удалить вложение", {
                                    session.attachment = null
                                    feedback = null
                                }, enabled = !busy && !reading, glyphSize = 15.dp)
                            }
                        }
                    }
                }
                action?.let { selected ->
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Glyph(selected.icon, HubPalette.Accent, 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(selected.label, Modifier.weight(1f).testTag("ai-chat-selected-tool"), style = HubType.Metadata)
                        HubIcon("close", "Убрать инструмент", { action = null }, enabled = !busy)
                    }
                }
                BasicTextField(draft, ::changeDraft, modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)
                    .padding(horizontal = 7.dp, vertical = 5.dp).focusRequester(inputFocus)
                    .onFocusChanged { inputFocused = it.isFocused }
                    .onPreviewKeyEvent { key ->
                        if (key.type != KeyEventType.KeyDown || session.draft.composition != null) false
                        else when {
                            mentionOpen && key.key == Key.DirectionDown -> { mentionIndex = (activeMention + 1) % mentionOptions.size; true }
                            mentionOpen && key.key == Key.DirectionUp -> { mentionIndex = (activeMention + mentionOptions.lastIndex) % mentionOptions.size; true }
                            mentionOpen && key.key == Key.Escape -> { mentionDismissed = true; true }
                            mentionOpen && (key.key == Key.Tab || key.key == Key.Enter && !key.isShiftPressed) -> { pickMention(activeMention); true }
                            key.key == Key.Enter && !key.isShiftPressed -> { prepareSend(); true }
                            else -> false
                        }
                    }.testTag("ai-chat-input").semantics { contentDescription = "Сообщение" },
                    enabled = !busy, maxLines = 4, textStyle = HubType.Body.copy(color = HubPalette.Ink),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(HubPalette.Accent),
                    decorationBox = { inner ->
                        Box {
                            if (draft.text.isEmpty()) Text(if (materialContext) "Спросите об этом материале…" else "Что хотите узнать или создать?",
                                style = HubType.Body, color = HubPalette.Muted)
                            inner()
                        }
                    })
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        if (!requiresResearchSources) HubIcon("attach", "Добавить вложение", { attachMenu = true }, enabled = !busy && !reading, glyphSize = 19.dp)
                        HubMenu(attachMenu, { attachMenu = false }) {
                            if (context?.available == true) DropdownMenuItem(text = { Text("Открытый материал") }, onClick = {
                                attachMenu = false; attachSource(context)
                            })
                            DropdownMenuItem(text = { Text("Из библиотеки") }, enabled = entriesWithText.isNotEmpty(), onClick = {
                                attachMenu = false; focus.clearFocus(); sourcePicker = true
                            })
                            DropdownMenuItem(text = { Text("Из заметок") }, enabled = entriesWithText.any(LibraryEntry::savedInNotes), onClick = {
                                attachMenu = false; focus.clearFocus(); notePicker = true
                            })
                            DropdownMenuItem(text = { Text("Текстовый файл") }, onClick = {
                                attachMenu = false; pickFile.launch(arrayOf("text/plain", "text/markdown"))
                            })
                            DropdownMenuItem(text = { Text("Изображение") }, onClick = {
                                attachMenu = false
                                if (config.supportsChatVision || session.acrossConnectionsEnabled) pickFile.launch(arrayOf("image/*"))
                                else feedback = "Выберите подключение с поддержкой изображений."
                            })
                        }
                    }
                    Box {
                        HubIcon("tune", "Инструменты диалога", { toolMenu = true }, enabled = !busy, glyphSize = 19.dp)
                        HubMenu(toolMenu, { toolMenu = false }) {
                            val tools = contextualSuggestions.ifEmpty { listOf(MaterialAiAction.Summary, MaterialAiAction.Improve, MaterialAiAction.Translate) }
                            tools.forEach { item -> HubMenuAction(item.label) { action = item; toolMenu = false } }
                            if (!requiresResearchSources) HubMenuAction("Упомянуть материал") {
                                toolMenu = false
                                val before = draft.text.getOrNull(draft.selection.min - 1)
                                mentionDismissed = false
                                insert(if (before != null && !before.isWhitespace()) " @" else "@")
                            }
                        }
                    }
                    if (voiceAvailable) HubIcon("mic", "Голосовой ввод", { voiceConsentOwner = session.voiceDraftOwner },
                        enabled = !busy && !reading && pendingVoiceOwner == null)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        TextButton(onClick = { focus.clearFocus(); settings = true }, enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("ai-provider-settings"), contentPadding = PaddingValues(4.dp)) {
                            val modelLabel = when {
                                session.executionRules.mode != AiExecutionMode.Automatic -> session.executionRules.mode.label
                                session.acrossConnectionsEnabled || config.provider == RecoveryAiProvider.OpenRouter && session.automaticTextModel -> "Авто"
                                config.model.isNotBlank() -> config.model
                                else -> "Модель"
                            }
                            Text(modelLabel, modifier = Modifier.semantics {
                                if (modelLabel == "Авто") contentDescription = "Автовыбор модели"
                            }.weight(1f, fill = false),
                                style = HubType.Metadata,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Glyph("down", HubPalette.Muted, 13.dp)
                        }
                    }
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        val enabled = busy || (draft.text.isNotBlank() || action != null) && !reading && (routeBlocker == null || needsSetup)
                        Surface(onClick = { if (busy) session.cancel() else prepareSend() }, enabled = enabled,
                            shape = CircleShape, color = if (enabled) HubPalette.Accent else HubPalette.Soft,
                            contentColor = if (enabled) HubPalette.Surface else HubPalette.Muted,
                            modifier = Modifier.size(48.dp).testTag("ai-chat-send").semantics {
                                contentDescription = if (busy) "Остановить ответ" else "Отправить сообщение"
                            }) {
                            Box(contentAlignment = Alignment.Center) {
                                AnimatedContent(busy, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "Отправка") {
                                    Glyph(if (it) "stop" else "send-up", if (enabled) HubPalette.Surface else HubPalette.Muted, 19.dp)
                                }
                            }
                        }
                    }
                }
                if (draft.text.length >= AiQuestionLimit * .85f) Text("${draft.text.length}/$AiQuestionLimit", Modifier.align(Alignment.End).padding(end = 11.dp, bottom = 4.dp),
                    style = HubType.Metadata, color = if (draft.text.length >= AiQuestionLimit * .9f) HubPalette.Danger else HubPalette.Muted)
            }
        }
    }
    if (sourcePicker) CenterSourcePicker(entriesWithText, emptyList(), 1, { sourcePicker = false }) { selected ->
        entriesWithText.firstOrNull { it.id == selected.firstOrNull() }?.defaultResearchSource()?.let {
            attachSource(RecoveryAiContext(it.title, it.url, it.excerpt))
        }
        sourcePicker = false
    }
    if (notePicker) CenterSourcePicker(entriesWithText.filter(LibraryEntry::savedInNotes), emptyList(), 1, { notePicker = false }) { selected ->
        entriesWithText.firstOrNull { it.id == selected.firstOrNull() && it.savedInNotes }?.defaultResearchSource()?.let {
            attachSource(RecoveryAiContext(it.title, it.url, it.excerpt))
        }
        notePicker = false
    }
    if (settings) RecoveryAiSettingsSheet(session) { settings = false }
    if (voiceConsentOwner == session.voiceDraftOwner && voiceAvailable) AlertDialog(onDismissRequest = { voiceConsentOwner = null }, title = { Text("Голосовой ввод") },
        text = { Text("Речь распознаёт выбранное Android приложение. Оно может отправлять аудио в свой сервис. В Knowledge Hub попадёт текст для редактирования.") },
        confirmButton = { TextButton(onClick = {
            val owner = voiceConsentOwner
            voiceConsentOwner = null
            if (owner == session.voiceDraftOwner && session.executionRules.allowsCloud) {
                pendingVoiceOwner = owner
                runCatching { voice.launch(Unit) }.onFailure {
                    pendingVoiceOwner = null
                    feedback = "Не удалось открыть голосовой ввод"
                }
            }
        }) { Text("Продолжить") } },
        dismissButton = { TextButton(onClick = { voiceConsentOwner = null }) { Text("Отмена") } })
    if (historyOpen) AiChatHistoryPanel(session.history, session.historyRecommendationsEnabled,
        session::toggleHistoryRecommendations) { historyOpen = false }
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Начать новый диалог?") },
        text = { Text("Текущая переписка останется в истории.") }, confirmButton = {
            TextButton(onClick = { session.startNewConversation(); clear = false }) { Text("Начать") }
        }, dismissButton = { TextButton(onClick = { clear = false }) { Text("Отмена") } })
    missingSources?.let { question ->
        AlertDialog(onDismissRequest = { missingSources = null }, title = { Text("Источники не найдены") },
            text = { Text("В выбранной области нет подходящих фрагментов. Можно изменить вопрос, добавить материал или задать общий вопрос без данных медиатеки.") },
            confirmButton = { TextButton(onClick = {
                missingSources = null
                try { consent = session.prepareRequest(config, question, null, action = action, includeHistory = false,
                    requireZeroPrice = materialContext && !session.executionRules.paidEnabled) }
                catch (problem: RecoveryAiServiceException) { feedback = problem.message }
            }) { Text("Задать общий вопрос") } },
            dismissButton = { TextButton(onClick = { missingSources = null }) { Text("Вернуться к вопросу") } })
    }
    consent?.let { request ->
        AlertDialog(onDismissRequest = { consent = null }, title = { Text("Отправить в ${request.route.primary.provider.label}?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiModelRouteConsent(request.route)
                    request.action?.let { Text("Инструмент · ${it.label}", style = HubType.Metadata, color = HubPalette.Muted) }
                    ChatConsentHistory(request.history)
                    if (!request.includesHistory) Text("Общий вопрос без переписки и материалов медиатеки.", style = HubType.Metadata)
                    if (request.indexedSources) {
                        request.references.forEachIndexed { index, source ->
                            Text("[${index + 1}] ${source.label}", style = HubType.Metadata)
                        }
                    }
                    SelectionContainer {
                        Text(aiChatQuestion(request.question, (request.attachment as? RecoveryChatAttachment.Source)?.context),
                            style = HubType.Body)
                    }
                    when (val attachment = request.attachment) {
                        is RecoveryChatAttachment.Source -> {
                            val source = attachment.context
                            Text(source.displayTitle, style = HubType.CardTitle)
                            Text(buildString {
                                append(if (source.text.length > AiSourceLimit) "Первые $AiSourceLimit символов текста и название." else "Текст и название.")
                                if (source.safeUrl != null) append(" Также отправится ссылка на источник.")
                            }, style = HubType.Body)
                        }
                        is RecoveryChatAttachment.Photo -> {
                            Text("${attachment.title}\nИзображение в JPEG без исходных метаданных.", style = HubType.Body)
                            attachment.evidence?.let { Text(it.excerpt(), style = HubType.Body) }
                            val preview by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, attachment) {
                                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                    BitmapFactory.decodeByteArray(attachment.jpeg, 0, attachment.jpeg.size,
                                        BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
                                }
                            }
                            preview?.let { Image(it, "Предпросмотр вложенного изображения",
                                Modifier.fillMaxWidth().height(100.dp), contentScale = ContentScale.Fit) }
                        }
                        null -> Unit
                    }
                    if (!request.route.automatic) Text(request.route.primary.provider.tariffFor(request.route.primary.model),
                        style = HubType.Metadata, color = HubPalette.Muted)
                }
            }, confirmButton = { TextButton(onClick = {
                consent = null
                if (request.config == session.config) session.send(request, verifySource = {
                    verifyMaterialSource()
                    if (request.indexedSources) requireNotNull(resultStore).verifyChatResearchSources(request.references)
                })
                else feedback = "Настройки модели изменились. Подтвердите отправку заново."
            }, modifier = Modifier.testTag("ai-chat-send-confirm")) { Text("Отправить") } },
            dismissButton = { TextButton(onClick = { consent = null }) { Text("Отмена") } })
    }
}

@Composable
internal fun AiChatAnswer(turn: RecoveryAiTurn, store: LibraryStore?, onOpenNote: ((String) -> Unit)?,
    onOpenSource: ((AiCenterSource) -> Unit)?, onOpenVideoMark: ((String, String, Long) -> Unit)?,
    canRepeat: Boolean, onRate: (Boolean?) -> Unit, onRepeat: () -> Unit,
) {
    val app = LocalContext.current
    val scope = rememberCoroutineScope()
    var saved by rememberSaveable(store?.projectId, turn.id) { mutableStateOf<String?>(null) }
    var saving by remember(turn) { mutableStateOf(false) }
    var error by remember(turn) { mutableStateOf<String?>(null) }
    var destination by rememberSaveable(turn.id) { mutableStateOf(false) }
    var destinationTab by rememberSaveable(turn.id) { mutableStateOf(false) }
    val noteId = saved
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        AiResultDocument(turn.answer, onLink = { if (!openAiResultLink(app, it)) error = "Не удалось открыть ссылку" })
        if (turn.indexedSources && onOpenSource != null) {
            usedResearchCitations(turn.answer, turn.references.size).sorted().forEach { index ->
                val source = turn.references[index - 1]
                TextButton(onClick = { onOpenSource(source) }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                    Text("[$index] ${source.title}", style = HubType.Metadata)
                }
            }
        }
        if (onOpenVideoMark != null) turn.references.filter { it.attachmentId.isNotBlank() }.forEach { source ->
            val marks = source.videoMarks.filter { "[${playbackTime(it.timeMs)}]" in turn.answer }
            if (marks.isNotEmpty()) VideoReferenceMarks(marks) { mark -> onOpenVideoMark(source.id, source.attachmentId, mark.timeMs) }
        }
        Row(Modifier.fillMaxWidth().testTag("ai-result-actions"), verticalAlignment = Alignment.CenterVertically) {
            HubIcon("copy", "Копировать ответ", { copyAiResult(app, turn.answer) }, glyphSize = 17.dp)
            if (store != null && turn.references.isNotEmpty()) {
                HubIcon(if (saved == null) "bookmark" else "document",
                    if (saved == null || onOpenNote == null) "Сохранить ответ в заметку" else "Открыть сохранённый ответ",
                    enabled = !saving && (saved == null || onOpenNote != null), glyphSize = 17.dp, onClick = {
                        val note = saved
                        if (note != null) {
                            if (store.entries.value.any { it.id == note && it.json.text("recoveryAiChatTurn") == turn.id }) {
                                onOpenNote?.invoke(note)
                            } else saved = null
                        }
                        else {
                            saving = true
                            error = null
                            scope.launch {
                                try { saved = withContext(Dispatchers.IO) { store.saveContextualAiTurn(turn) } }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { error = "Не удалось сохранить ответ. Проверьте доступность источников." }
                                finally { saving = false }
                            }
                        }
                    })
            }
            HubIcon("share", "Поделиться ответом", { if (!shareAiResult(app, turn.answer)) error = "Не удалось открыть отправку" },
                glyphSize = 17.dp)
            if (noteId != null && store != null) HubIcon("folder", "Добавить результат в заметку или коллекцию",
                { destination = true }, glyphSize = 17.dp, enabled = !saving)
            if (canRepeat) HubIcon("edit", "Повторить или изменить вопрос", onRepeat, glyphSize = 17.dp)
        }
        if (saved != null) Text("Ответ сохранён в заметки", style = HubType.Metadata, color = HubPalette.Accent)
        error?.let { Text(it, style = HubType.Metadata, color = HubPalette.Danger) }
        if (turn.provider == RecoveryAiProvider.OpenRouter && turn.requestedModel != null) {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                FilterChip(turn.helpful == true, { onRate(if (turn.helpful == true) null else true) },
                    label = { Text("Полезно") })
                FilterChip(turn.helpful == false, { onRate(if (turn.helpful == false) null else false) },
                    label = { Text("Есть ошибка") })
            }
        }
        AiResultDetails(turn.requestedModel)
    }
    if (destination && noteId != null && store != null) {
        val currentEntries by store.entries.collectAsState()
        val collections by store.collections.collectAsState()
        val notes = remember(currentEntries, noteId) { currentEntries.filter { it.id != noteId && it.authoredNote } }
        fun link(isCollection: Boolean, id: String) {
            destination = false
            saving = true
            error = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        if (isCollection) store.linkAiAnswerToCollection(noteId, id) else store.linkAiAnswerToNote(noteId, id)
                    }
                    error = null
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { error = "Не удалось добавить результат. Проверьте выбранный раздел." }
                finally { saving = false }
            }
        }
        PostActionSheet("Добавить результат", { destination = false }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactChip("Заметки", !destinationTab) { destinationTab = false }
                CompactChip("Коллекции", destinationTab) { destinationTab = true }
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                if (destinationTab) {
                    val byId = collections.associateBy(LibraryCollection::id)
                    items(collections.filter { it.settings.rule == null }, key = LibraryCollection::id) { item ->
                        PostAction("folder", collectionPath(item, byId)) { link(true, item.id) }
                    }
                } else items(notes, key = LibraryEntry::id) { note -> PostAction("edit", note.readerTitle) { link(false, note.id) } }
            }
        }
    }
}

@Composable
private fun ChatConsentHistory(history: List<RecoveryAiTurn>) {
    if (history.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
        Text(if (expanded) "Свернуть историю" else "Посмотреть переписку · ${history.size * 2} сообщений")
    }
    if (expanded) history.forEach { turn ->
        SelectionContainer { Text("Вы · ${turn.question}\n\nAI · ${turn.answer}", style = HubType.Body) }
    }
}

@Composable
private fun ChatQuestion(question: String, attachment: String?, photo: Boolean, modifier: Modifier) {
    Surface(modifier.widthIn(max = 420.dp).fillMaxWidth(.88f), color = HubPalette.Selected,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 5.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (attachment != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(if (photo) "image" else "article", HubPalette.Accent, 15.dp)
                Text(attachment, style = HubType.Metadata, color = HubPalette.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            SelectionContainer { Text(question, style = HubType.Body, color = HubPalette.Ink) }
        }
    }
}

internal data class ChatMentionQuery(val start: Int, val end: Int, val query: String)

internal fun chatMentionAtCursor(value: TextFieldValue): ChatMentionQuery? {
    if (!value.selection.collapsed) return null
    val before = value.text.substring(0, value.selection.end)
    val trigger = before.lastIndexOf('@')
    if (trigger < 0 || trigger > 0 && !before[trigger - 1].isWhitespace()) return null
    val query = before.substring(trigger + 1)
    if (query.any { !it.isLetterOrDigit() && it !in "_- " }) return null
    val suffix = value.text.substring(value.selection.end).takeWhile { it.isLetterOrDigit() || it in "_-" }
    return ChatMentionQuery(trigger, value.selection.end + suffix.length, query.trim())
}

internal fun insertChatText(value: TextFieldValue, insert: String, from: Int, to: Int): TextFieldValue {
    val available = AiQuestionLimit - value.text.length + to - from
    val prefix = if (available > 0) recoveryAiPrefix(insert, available) else ""
    return TextFieldValue(value.text.replaceRange(from, to, prefix), TextRange(from + prefix.length))
}
