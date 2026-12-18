package com.bonsai.chat.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.bonsai.chat.ui.theme.ChatBubbleIcon
import com.bonsai.chat.ui.theme.GraphicEqIcon
import com.bonsai.chat.ui.theme.Motion
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.TodayIcon

/** The three destinations the shared bottom nav switches between. */
enum class AppTab { BRIEFING, CHAT, VOICE }

/**
 * The persistent 3-tab nav from all three mockups
 * (chat_voice_workspace/code.html:293-309): `grid-cols-3`, a hairline above,
 * `surface-container-low` fill, and one column per destination.
 *
 * The active column takes `secondary-container` and the filled glyph variant, so
 * state reads from the icon as well as the background — the mockups toggle
 * Material's `FILL` axis per tab rather than recolouring.
 */
@Composable
fun LumiBottomBar(selected: AppTab, onSelect: (AppTab) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surfaceContainerLow,
        contentColor = scheme.onSurface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            HorizontalDivider(color = scheme.outlineVariant)
            Row(
                Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.sm),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                TabItem(
                    label = "Briefing",
                    active = selected == AppTab.BRIEFING,
                    glyph = { filled, tint -> TodayIcon(filled = filled, tint = tint) },
                    onClick = { onSelect(AppTab.BRIEFING) },
                    modifier = Modifier.weight(1f),
                )
                TabItem(
                    label = "Chat",
                    active = selected == AppTab.CHAT,
                    glyph = { filled, tint -> ChatBubbleIcon(filled = filled, tint = tint) },
                    onClick = { onSelect(AppTab.CHAT) },
                    modifier = Modifier.weight(1f),
                )
                TabItem(
                    label = "Voice",
                    active = selected == AppTab.VOICE,
                    glyph = { filled, tint -> GraphicEqIcon(filled = filled, tint = tint) },
                    onClick = { onSelect(AppTab.VOICE) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TabItem(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    glyph: @Composable (filled: Boolean, tint: Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (active) scheme.secondaryContainer else Color.Transparent,
        animationSpec = tween(Motion.STATE_CHANGE_MS, easing = Motion.enterEasing),
        label = "tabContainer",
    )
    // The mockup's inactive ink is on-surface-variant and brightens to on-surface
    // once selected; the hover half of that rule has no touch equivalent, so only
    // the active step is animated.
    val ink by animateColorAsState(
        targetValue = if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
        animationSpec = tween(Motion.STATE_CHANGE_MS, easing = Motion.enterEasing),
        label = "tabInk",
    )
    Surface(
        onClick = onClick,
        color = container,
        contentColor = ink,
        shape = Shapes.chip,
        modifier = modifier,
    ) {
        Column(
            Modifier.padding(vertical = Spacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            // `font-size: 22px` in the mockup's nav glyphs.
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(22.dp)) {
                glyph(active, ink)
            }
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}
