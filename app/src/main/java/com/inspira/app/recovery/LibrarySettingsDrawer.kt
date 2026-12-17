@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

internal fun Modifier.openSettingsFromLeftEdge(enabled: Boolean, leftGestureInset: Int, onOpen: () -> Unit): Modifier =
    if (!enabled) this else pointerInput(leftGestureInset) {
        val edge = leftGestureInset + 32.dp.toPx()
        val minimumTravel = 56.dp.toPx()
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.x < leftGestureInset || down.position.x > edge) return@awaitEachGesture
            var dragging = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.size != 1) break
                val change = event.changes.single()
                val travel = change.position - down.position
                if (!dragging && (abs(travel.x) > slop || abs(travel.y) > slop)) {
                    if (travel.x <= slop || travel.x < abs(travel.y) * 1.4f) break
                    dragging = true
                }
                if (dragging && change.pressed) change.consume()
                if (!change.pressed) {
                    if (dragging && travel.x >= minimumTravel && travel.x >= abs(travel.y) * 1.4f) onOpen()
                    break
                }
            }
        }
    }

@Composable
internal fun LibrarySettingsDrawer(
    state: DrawerState,
    project: LibraryProject,
    profiles: List<LibraryProject>,
    onClose: () -> Unit,
    onActivate: (LibraryProject) -> Unit,
    onEditProfile: (LibraryProject) -> Unit,
    onAddProfile: () -> Unit,
    onLayout: () -> Unit,
    onSources: () -> Unit,
    onTopicDesign: () -> Unit,
    onAi: () -> Unit,
    onHistory: () -> Unit,
    onImportSettings: () -> Unit,
    onBackup: () -> Unit,
    onTrash: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    ModalDrawerSheet(
        drawerState = state,
        modifier = Modifier.widthIn(max = 440.dp).fillMaxHeight().testTag("library-settings-drawer"),
        drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
        drawerContainerColor = HubPalette.Background,
        drawerContentColor = HubPalette.Ink,
    ) {
        if (state.isOpen || state.targetValue == DrawerValue.Open) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Настройки", Modifier.weight(1f).semantics { heading() },
                    fontSize = 22.sp, fontWeight = FontWeight.Bold)
                HubIcon("close", "Закрыть настройки", onClose)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                SettingsGroup("Профили") {
                    Column(Modifier.selectableGroup()) {
                        profiles.forEach { profile ->
                            key(profile.id) {
                                val active = profile.id == project.id
                                Row(Modifier.fillMaxWidth().clip(shape)
                                    .background(if (active) HubPalette.Soft else HubPalette.Surface),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Row(Modifier.weight(1f).heightIn(min = 48.dp).selectable(
                                        selected = active, role = Role.RadioButton,
                                        onClick = { if (active) onClose() else onActivate(profile) },
                                    ).semantics { if (active) stateDescription = "Активный профиль" }
                                        .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        val icon = when {
                                            profile.id.isEmpty() -> TopicIcon.Home
                                            profile.name.equals("Работа", ignoreCase = true) -> TopicIcon.Planning
                                            else -> null
                                        }
                                        TopicIllustration(profile.name, 28.dp, icon)
                                        Text(profile.name, Modifier.weight(1f), fontSize = 14.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                                        if (active) Glyph("check", HubPalette.Accent, 16.dp)
                                    }
                                    HubIcon("edit", "Изменить профиль ${profile.name}", { onEditProfile(profile) }, glyphSize = 17.dp)
                                }
                            }
                        }
                    }
                    SettingsRow("add", "Новый профиль", onAddProfile)
                }
                SettingsGroup("Интерфейс") {
                    SettingsRow("grid2", "Вид каталога", onClick = onLayout)
                    SettingsRow("tune", "Настройки источников", onClick = onSources)
                    SettingsRow("image", "Оформление тем", onClick = onTopicDesign)
                }
                SettingsGroup("Подключения") {
                    SettingsRow("star", "Подключение ИИ", onClick = onAi)
                }
                SettingsGroup("Данные профиля") {
                    SettingsRow("download", "Импорт материалов", onClick = onImportSettings)
                    SettingsRow("history", "История загрузок", onClick = onHistory)
                    SettingsRow("download", "Резервная копия и перенос", onClick = onBackup)
                    SettingsRow("trash", "Корзина", onClick = onTrash)
                }
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text("Knowledge Hub · ${com.inspira.app.BuildConfig.VERSION_NAME}",
                        Modifier.padding(12.dp), color = HubPalette.Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun SettingsGroup(title: String, rows: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(start = 8.dp, top = 12.dp, bottom = 5.dp).semantics { heading() },
        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = HubPalette.Muted)
    Surface(shape = RoundedCornerShape(16.dp), color = HubPalette.Surface, modifier = Modifier.fillMaxWidth()) {
        Column(content = rows)
    }
}

@Composable
private fun SettingsRow(icon: String, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, HubPalette.Accent, 19.dp)
        Text(label, Modifier.weight(1f), fontSize = 14.sp, color = HubPalette.Ink)
        Glyph("next", HubPalette.Muted, 14.dp)
    }
}

@Composable
internal fun ProfileNameSheet(
    editing: LibraryProject?,
    profiles: List<LibraryProject>,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by rememberSaveable(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    var error by rememberSaveable(editing?.id) { mutableStateOf<String?>(null) }
    RecoverySheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RecoverySheetHeader(if (editing == null) "Новый профиль" else "Изменить профиль", "Закрыть редактор профиля", onDismiss)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (editing == null) {
                    Text("У каждого профиля своя библиотека.", color = HubPalette.Muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Дом", "Работа", "Проект").filter { suggestion ->
                            profiles.none { it.name.equals(suggestion, ignoreCase = true) }
                        }.forEach { suggestion ->
                            CompactChip(suggestion, name == suggestion) { name = suggestion; error = null }
                        }
                    }
                }
                OutlinedTextField(name, { name = it.take(60); error = null }, Modifier.fillMaxWidth(),
                    label = { Text("Название профиля") }, singleLine = true, isError = error != null,
                    supportingText = error?.let { detail -> { Text(detail) } })
            }
            Button(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = name.isNotBlank() && name.trim() != editing?.name, onClick = {
                    runCatching { onSave(name) }.onFailure { error = it.message ?: "Не удалось сохранить профиль" }
                }) { Text(if (editing == null) "Создать" else "Сохранить") }
            Spacer(Modifier.height(8.dp))
        }
    }
}
