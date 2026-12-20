@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The background pipeline, explained and controllable.
 *
 * The import used to be invisible: it ran on any network, it could be killed
 * without a trace and the user had no way to learn why a link never became a
 * material. The sheet states what the pipeline is doing right now and offers
 * the two decisions that belong to the user.
 */
@Composable
internal fun BackgroundProcessingSheet(
    notifyOnImport: Boolean,
    unmeteredOnly: Boolean,
    notificationsAllowed: Boolean,
    pendingImports: Int,
    onNotifyChange: (Boolean) -> Unit,
    onUnmeteredChange: (Boolean) -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenSystemNotifications: () -> Unit,
    onClose: () -> Unit,
) {
    RecoverySheet(onDismiss = onClose, containerColor = catalogFrost) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RecoverySheetHeader("Фоновая обработка", "Закрыть настройки фоновой обработки", onClose)
            Text(
                "Материалы скачиваются в фоне: приложение само повторяет неудачные попытки " +
                    "и не требует открытого экрана.",
                color = HubPalette.Muted, fontSize = 13.sp,
            )
            ProcessingStatusCard(pendingImports, notificationsAllowed)
            ProcessingToggle(
                title = "Уведомлять о завершении",
                detail = "Показывать уведомление, когда фоновая обработка закончилась.",
                checked = notifyOnImport, onCheckedChange = onNotifyChange,
                testTag = "processing-notify-toggle",
            )
            ProcessingToggle(
                title = "Только по безлимитной сети",
                detail = "Не скачивать материалы через мобильный интернет.",
                checked = unmeteredOnly, onCheckedChange = onUnmeteredChange,
                testTag = "processing-unmetered-toggle",
            )
            if (!notificationsAllowed) {
                Text(
                    "Система не показывает уведомления этому приложению. Фоновая обработка " +
                        "продолжится, но её статус останется невидимым.",
                    color = HubPalette.Muted, fontSize = 13.sp,
                )
                OutlinedButton(
                    onClick = onRequestNotifications,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Разрешить уведомления") }
                TextButton(
                    onClick = onOpenSystemNotifications,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Открыть настройки системы") }
            }
        }
    }
}

/** The default recognition mode of the profile. */
@Composable
internal fun RecognitionSettingsSheet(
    mode: OcrMode,
    onModeChange: (OcrMode) -> Unit,
    onClose: () -> Unit,
) {
    RecoverySheet(onDismiss = onClose, containerColor = catalogFrost) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RecoverySheetHeader("Распознавание текста", "Закрыть настройки распознавания", onClose)
            Text(
                "Режим, который открывается при сканировании изображения. Его можно переключить " +
                    "вручную перед каждым распознаванием.",
                color = HubPalette.Muted, fontSize = 13.sp,
            )
            OcrMode.entries.forEach { candidate ->
                Surface(
                    onClick = { onModeChange(candidate) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (candidate == mode) HubPalette.Soft else HubPalette.Surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(candidate.label, fontWeight = FontWeight.SemiBold)
                            Text(
                                when (candidate) {
                                    OcrMode.Automatic -> "Быстрое распознавание обычного текста."
                                    OcrMode.Document -> "Разбор страницы: колонки, таблицы и команды."
                                },
                                color = HubPalette.Muted, fontSize = 12.sp,
                            )
                        }
                        if (candidate == mode) Glyph("check", HubPalette.Accent, 18.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessingStatusCard(pendingImports: Int, notificationsAllowed: Boolean) {
    Surface(shape = RoundedCornerShape(14.dp), color = HubPalette.Surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Сейчас в работе", fontWeight = FontWeight.SemiBold)
            Text(
                when (pendingImports) {
                    0 -> "Очередь пуста: всё сохранённое обработано."
                    1 -> "1 материал ожидает обработки."
                    else -> "$pendingImports материалов ожидают обработки."
                },
                color = HubPalette.Muted, fontSize = 13.sp,
            )
            Text(
                if (notificationsAllowed) "Уведомления разрешены системой."
                else "Уведомления запрещены в настройках системы.",
                color = if (notificationsAllowed) HubPalette.Muted else HubPalette.Danger, fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun ProcessingToggle(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Surface(shape = RoundedCornerShape(14.dp), color = HubPalette.Surface, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(detail, color = HubPalette.Muted, fontSize = 12.sp)
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(testTag))
        }
    }
}
