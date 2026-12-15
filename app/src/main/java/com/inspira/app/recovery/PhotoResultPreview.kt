package com.inspira.app.recovery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import org.json.JSONObject

internal fun materialPhotoSource(entry: LibraryEntry?, result: JSONObject): JSONObject? {
    val parentId = result.text("sourceAttachmentId")
    val parentHash = result.text("sourceSha256")
    if (parentId.isBlank() || parentHash.isBlank()) return null
    return entry?.visualAttachments?.firstOrNull { it.text("id") == parentId && it.text("sha256") == parentHash }
        ?: entry?.attachments?.firstOrNull { it.text("id") == parentId && it.text("sha256") == parentHash }
}

internal fun photosShareComparisonGeometry(before: JSONObject?, after: JSONObject): Boolean {
    if (after.has("imageEditModel")) return false
    val width = before?.optInt("width") ?: 0
    val height = before?.optInt("height") ?: 0
    val afterWidth = after.optInt("width")
    val afterHeight = after.optInt("height")
    if (width <= 0 || height <= 0 || afterWidth <= 0 || afterHeight <= 0) return false
    val ratio = width.toDouble() / height
    if (kotlin.math.abs(ratio - afterWidth.toDouble() / afterHeight) > ratio * .004) return false
    val edit = after.optJSONObject("imageEdit") ?: return true
    return listOf("left", "top", "right", "bottom").all { edit.optDouble(it, 0.0) == 0.0 } &&
        edit.optInt("turns") % 4 == 0 && !edit.optBoolean("mirror") && !edit.has("documentFrame")
}

@Composable
internal fun PhotoResultPreview(before: File?, result: File, asset: JSONObject, beforeAsset: JSONObject? = null, onClose: () -> Unit) {
    var original by rememberSaveable(result.path) { mutableStateOf(false) }
    var split by rememberSaveable(before?.path, result.path) { mutableFloatStateOf(.5f) }
    val showOriginal = original && before != null
    val aligned = before != null && photosShareComparisonGeometry(beforeAsset, asset)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false)) {
        BackHandler(onBack = onClose)
        Column(Modifier.fillMaxSize().background(HubPalette.Background).statusBarsPadding().navigationBarsPadding()
            .padding(horizontal = 12.dp).testTag("photo-result-review")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RecoverySheetTitle("До и после", Modifier.weight(1f))
                HubIcon("close", "Закрыть сравнение", onClose)
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(HubPalette.Soft), contentAlignment = Alignment.Center) {
                if (aligned) {
                    val ratio = asset.optInt("width").toFloat() / asset.optInt("height")
                    Box(Modifier.aspectRatio(ratio).testTag("photo-comparison-split").pointerInput(result.path) {
                        detectHorizontalDragGestures(onDragStart = { split = (it.x / size.width).coerceIn(0f, 1f) }) { change, _ ->
                            change.consume()
                            split = (change.position.x / size.width).coerceIn(0f, 1f)
                        }
                    }) {
                        LocalPicture(result, "Результат правки", Modifier.fillMaxSize(), fit = true, target = 2048)
                        LocalPicture(before, "Исходное фото", Modifier.fillMaxSize().drawWithContent {
                            clipRect(right = size.width * split) { this@drawWithContent.drawContent() }
                        }, fit = true, target = 2048)
                        Canvas(Modifier.fillMaxSize()) {
                            val x = size.width * split
                            drawLine(Color.Black.copy(alpha = .4f), Offset(x, 0f), Offset(x, size.height), 4.dp.toPx())
                            drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                            drawCircle(Color.White, 6.dp.toPx(), Offset(x, center.y))
                        }
                    }
                } else {
                    LocalPicture(if (showOriginal) before else result, if (showOriginal) "Исходное фото" else "Результат правки",
                        Modifier.fillMaxSize(), fit = true, target = 2048)
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (aligned) {
                    Text("До", fontSize = 13.sp)
                    Slider(split, { split = it }, Modifier.weight(1f).semantics { contentDescription = "Граница сравнения" })
                    Text("После", fontSize = 13.sp)
                } else {
                    if (before != null) CompactChip("До", showOriginal) { original = true }
                    CompactChip("После", !showOriginal) { original = false }
                    val width = asset.optInt("width")
                    val height = asset.optInt("height")
                    if (!showOriginal && width > 0 && height > 0) Text("$width × $height", fontSize = 12.sp, color = HubPalette.Muted)
                }
            }
        }
    }
}
