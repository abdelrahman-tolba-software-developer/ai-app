package com.bonsai.chat.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bonsai.chat.chat.ChatRoleDto
import com.bonsai.chat.chat.StoredMessage
import com.bonsai.chat.search.SearchHit

/**
 * Persisted message bubble. Finished messages are immutable data classes,
 * so each bubble recomposes only when the list itself changes.
 */
@Composable
fun MessageBubble(
    message: StoredMessage,
    onToggleThinking: () -> Unit,
    thinkingCollapsed: Boolean,
) {
    val isUser = message.role == ChatRoleDto.USER
    val shape = RoundedCornerShape(
        topStart = 16.dp,
        topEnd = 16.dp,
        bottomStart = if (isUser) 16.dp else 4.dp,
        bottomEnd = if (isUser) 4.dp else 16.dp,
    )
    val bg = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant

    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalAlignment = if (isUser) androidx.compose.ui.Alignment.End else androidx.compose.ui.Alignment.Start,
    ) {
        // thinking rides above the answer inside the assistant bubble
        if (!isUser && message.thinking.isNotEmpty()) {
            ThinkingSection(
                text = message.thinking,
                collapsed = thinkingCollapsed,
                streaming = false,
                onToggle = onToggleThinking,
            )
        }
        Row {
            if (!isUser) {
                Text(
                    text = message.content.ifEmpty { "…" },
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .background(bg, shape)
                        .padding(12.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            } else {
                Text(
                    text = message.content,
                    modifier = Modifier
                        .background(bg, shape)
                        .padding(12.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        message.error?.let {
            Text(
                "⚠ $it",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (message.sources.isNotEmpty()) {
            SourceChips(message.sources)
        }
        if (!isUser && message.reasoningLevel.isNotEmpty() && message.error == null &&
            message.content.isNotEmpty()
        ) {
            Text(
                message.reasoningLevel.lowercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Citation chips for RAG sources (requirement #3). */
@Composable
private fun SourceChips(sources: List<SearchHit>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = 4.dp)) {
        Text(
            "Sources",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        sources.take(4).forEach { hit ->
            Text(
                "🔗 ${hit.title.ifBlank { hit.url }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
    }
}
