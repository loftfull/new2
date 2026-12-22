package com.inspira.app.recovery

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.inspira.app.R

// Microsoft Fluent System Icons. See res/raw/fluent_system_icons_license.txt for source and license.
// The parent action owns semantics, touch geometry and tint. Logos and topic artwork are independent.
@Composable
internal fun Glyph(kind: String, color: Color = HubPalette.Ink, size: Dp = 20.dp, active: Boolean = false) {
    Icon(
        painter = painterResource(glyphResource(kind, active)),
        contentDescription = null,
        modifier = Modifier.size(size),
        tint = color,
    )
}

@Composable
internal fun MediaOverlayGlyph(kind: String, size: Dp) {
    val edge = 0.8.dp
    val outline = Color.Black.copy(alpha = 0.86f)
    Box {
        Box(Modifier.offset(x = -edge)) { Glyph(kind, outline, size) }
        Box(Modifier.offset(x = edge)) { Glyph(kind, outline, size) }
        Box(Modifier.offset(y = -edge)) { Glyph(kind, outline, size) }
        Box(Modifier.offset(y = edge)) { Glyph(kind, outline, size) }
        Glyph(kind, Color.White, size)
    }
}

@DrawableRes
internal fun glyphResource(kind: String, active: Boolean = false): Int = when (kind) {
    "add" -> R.drawable.ic_fluent_add_24_regular
    "attach" -> R.drawable.ic_chat_attach
    "article" -> if (active) R.drawable.ic_fluent_document_one_page_24_filled else R.drawable.ic_fluent_document_one_page_24_regular
    "back" -> R.drawable.ic_fluent_chevron_left_24_regular
    "bookmark" -> if (active) R.drawable.ic_fluent_bookmark_24_filled else R.drawable.ic_fluent_bookmark_24_regular
    "calendar" -> R.drawable.ic_fluent_calendar_ltr_24_regular
    "calendar-down" -> R.drawable.ic_filter_calendar_down
    "calendar-up" -> R.drawable.ic_filter_calendar_up
    "alphabet-down" -> R.drawable.ic_filter_alphabet_down
    "alphabet-up" -> R.drawable.ic_filter_alphabet_up
    "check" -> R.drawable.ic_fluent_checkmark_24_regular
    "cinema" -> R.drawable.ic_fluent_movies_and_tv_24_regular
    "clipboard" -> R.drawable.ic_fluent_clipboard_paste_24_regular
    "clock" -> R.drawable.ic_fluent_clock_24_regular
    "close" -> R.drawable.ic_fluent_dismiss_24_regular
    "compare" -> R.drawable.ic_fluent_image_split_24_regular
    "copy" -> R.drawable.ic_fluent_copy_24_regular
    "crop" -> R.drawable.ic_fluent_crop_24_regular
    "document" -> if (active) R.drawable.ic_fluent_document_text_24_filled else R.drawable.ic_fluent_document_text_24_regular
    "down" -> R.drawable.ic_fluent_chevron_down_24_regular
    "download" -> R.drawable.ic_fluent_arrow_download_24_regular
    "edit" -> R.drawable.ic_fluent_edit_24_regular
    "emoji" -> R.drawable.ic_chat_emoji
    "music" -> R.drawable.ic_collection_music
    "palette" -> R.drawable.ic_collection_palette
    "travel" -> R.drawable.ic_collection_palm
    "erase" -> R.drawable.ic_fluent_eraser_24_regular
    "favorite" -> if (active) R.drawable.ic_fluent_star_24_filled else R.drawable.ic_fluent_star_24_regular
    "feed" -> if (active) R.drawable.ic_fluent_news_24_filled else R.drawable.ic_fluent_news_24_regular
    "filter" -> if (active) R.drawable.ic_fluent_filter_24_filled else R.drawable.ic_fluent_filter_24_regular
    "folder" -> if (active) R.drawable.ic_fluent_folder_24_filled else R.drawable.ic_fluent_folder_24_regular
    "frame" -> R.drawable.ic_fluent_camera_24_regular
    "fullscreen" -> R.drawable.ic_fluent_full_screen_maximize_24_regular
    "fullscreen-exit" -> R.drawable.ic_fluent_full_screen_minimize_24_regular
    "grid2" -> if (active) R.drawable.ic_fluent_grid_24_filled else R.drawable.ic_fluent_grid_24_regular
    "grid3" -> if (active) R.drawable.ic_fluent_table_24_filled else R.drawable.ic_fluent_table_24_regular
    "history" -> R.drawable.ic_fluent_history_24_regular
    "home" -> if (active) R.drawable.ic_fluent_home_24_filled else R.drawable.ic_fluent_home_24_regular
    "image" -> if (active) R.drawable.ic_fluent_image_24_filled else R.drawable.ic_fluent_image_24_regular
    "info" -> R.drawable.ic_hub_info
    "library" -> R.drawable.ic_fluent_library_24_regular
    "link" -> if (active) R.drawable.ic_fluent_link_24_filled else R.drawable.ic_fluent_link_24_regular
    "list" -> if (active) R.drawable.ic_fluent_apps_list_detail_24_filled else R.drawable.ic_fluent_apps_list_detail_24_regular
    "loop" -> R.drawable.ic_fluent_arrow_repeat_all_24_regular
    "menu" -> R.drawable.ic_fluent_navigation_24_regular
    "mention" -> R.drawable.ic_chat_mention
    "mic" -> R.drawable.ic_ai_mic
    "mirror" -> R.drawable.ic_fluent_flip_horizontal_24_regular
    "more" -> R.drawable.ic_fluent_more_vertical_24_regular
    "mute" -> R.drawable.ic_fluent_speaker_mute_24_regular
    "next" -> R.drawable.ic_fluent_chevron_right_24_regular
    "pause" -> R.drawable.ic_fluent_pause_24_regular
    "pin" -> R.drawable.ic_fluent_pin_24_regular
    "play" -> if (active) R.drawable.ic_fluent_play_24_filled else R.drawable.ic_fluent_play_24_regular
    "redo" -> R.drawable.ic_fluent_arrow_redo_24_regular
    "reels" -> R.drawable.ic_fluent_filmstrip_24_regular
    "reset" -> R.drawable.ic_fluent_arrow_reset_24_regular
    "rotate" -> R.drawable.ic_fluent_arrow_rotate_clockwise_24_regular
    "save" -> R.drawable.ic_fluent_save_24_regular
    "scan" -> if (active) R.drawable.ic_fluent_scan_text_24_filled else R.drawable.ic_fluent_scan_text_24_regular
    "search" -> if (active) R.drawable.ic_fluent_search_24_filled else R.drawable.ic_fluent_search_24_regular
    "seek" -> R.drawable.ic_fluent_clock_24_regular
    "seek-back" -> R.drawable.ic_video_seek_back
    "seek-forward" -> R.drawable.ic_video_seek_forward
    "send-up" -> R.drawable.ic_chat_send
    "settings" -> R.drawable.ic_fluent_settings_24_regular
    "share" -> R.drawable.ic_fluent_share_android_24_regular
    "sort" -> R.drawable.ic_fluent_arrow_sort_24_regular
    "speed" -> R.drawable.ic_fluent_top_speed_24_regular
    "stack" -> if (active) R.drawable.ic_fluent_stack_24_filled else R.drawable.ic_fluent_stack_24_regular
    "star" -> if (active) R.drawable.ic_fluent_sparkle_24_filled else R.drawable.ic_fluent_sparkle_24_regular
    "stop" -> R.drawable.ic_chat_stop
    "tag" -> R.drawable.ic_fluent_tag_24_regular
    "text" -> if (active) R.drawable.ic_fluent_text_t_24_filled else R.drawable.ic_fluent_text_t_24_regular
    "trash" -> R.drawable.ic_fluent_delete_24_regular
    "tune" -> R.drawable.ic_fluent_options_24_regular
    "undo" -> R.drawable.ic_fluent_arrow_undo_24_regular
    "up" -> R.drawable.ic_fluent_chevron_up_24_regular
    "video" -> if (active) R.drawable.ic_fluent_movies_and_tv_24_filled else R.drawable.ic_fluent_movies_and_tv_24_regular
    "volume" -> R.drawable.ic_fluent_speaker_2_24_regular
    "wallpaper" -> R.drawable.ic_fluent_wallpaper_24_regular
    else -> R.drawable.ic_fluent_more_vertical_24_regular
}
