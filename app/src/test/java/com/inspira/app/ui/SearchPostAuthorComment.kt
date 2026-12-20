package com.inspira.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Canonical Search author-comment block backed only by a real SavedMaterial.authorComment value. */
@Composable
internal fun SearchPostAuthorComment(
    title: String,
    comment: String,
) {
    Row(
        modifier = Modifier.semantics {
            contentDescription = "Комментарий результата: $title"
        },
        verticalAlignment = Alignment.Top,
    ) {
        AuthorCommentCanvasGlyph(
            modifier = Modifier
                .size(9.dp)
                .semantics {
                    contentDescription = "Иконка комментария результата: $title"
                },
        )
        Spacer(Modifier.size(3.dp))
        Text(
            text = "Комментарий автора:\n$comment",
            color = InspiraColors.TextSecondary,
            fontSize = 9.sp,
            lineHeight = 10.5.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
