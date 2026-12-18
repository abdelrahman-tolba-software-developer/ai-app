package com.bonsai.chat.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.res.Res
import com.bonsai.chat.res.lumi_avatar
import com.bonsai.chat.speech.VoiceState
import com.bonsai.chat.ui.theme.LumiType
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.ShieldLockIcon
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.TuneIcon
import com.bonsai.chat.ui.theme.statusColors
import org.jetbrains.compose.resources.painterResource

/**
 * The shared header every Lumi mockup draws above all three tabs
 * (chat_voice_workspace/code.html:160-179): companion avatar, app identity, the
 * on-device status line, the privacy pill and settings.
 *
 * It is chrome rather than content, so it reads live state straight out of
 * [AppGraph] instead of making every tab forward it, and it owns no navigation
 * beyond the two entry points the mockup shows.
 */
@Composable
fun LumiTopBar(
    onOpenModelPicker: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val chatUi by AppGraph.chat.state.collectAsState()
    val voiceState by AppGraph.voice.state.collectAsState()
    Surface(
        color = scheme.surface,
        contentColor = scheme.onSurface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.screen, vertical = Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                // Identity block doubles as the model switcher, as in the app today.
                Row(
                    Modifier
                        .weight(1f)
                        .clip(Shapes.chip)
                        .clickable(onClick = onOpenModelPicker),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    CompanionAvatar(40.dp)
                    Column(Modifier.weight(1f)) {
                        Text("Lumi", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text(
                            headerStatus(chatUi.isGenerating, voiceState),
                            style = LumiType.monoSm,
                            color = statusColors.onSuccessContainer,
                            maxLines = 1,
                        )
                    }
                }
                Surface(
                    color = scheme.secondaryContainer,
                    contentColor = scheme.onSecondaryContainer,
                    shape = Shapes.pill,
                ) {
                    Row(
                        Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        ShieldLockIcon(size = 14.dp, tint = scheme.onSecondaryContainer)
                        Text("Local", style = MaterialTheme.typography.labelMedium)
                    }
                }
                Surface(
                    onClick = onOpenSettings,
                    shape = CircleShape,
                    color = scheme.surfaceContainerLow,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        TuneIcon(size = 19.dp, tint = scheme.onSurface)
                    }
                }
            }
            // `border-b border-light-outline-variant`
            HorizontalDivider(color = scheme.outlineVariant)
        }
    }
}

/**
 * The companion portrait at header (40dp) or bubble (32dp) size: cropped into a
 * circle with a hairline border, matching `w-8 h-8 rounded-full object-cover
 * border border-light-outline-variant`.
 */
@Composable
fun CompanionAvatar(size: Dp, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surfaceContainerLow,
        shape = CircleShape,
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = modifier.size(size),
    ) {
        Image(
            painter = painterResource(Res.drawable.lumi_avatar),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().clip(CircleShape),
        )
    }
}

/**
 * Header subline. The quant is dropped on purpose: it belongs on the model chip
 * by the composer, not on the identity line, where it would turn "who am I
 * talking to" into "which weights happen to be loaded".
 */
private fun headerStatus(generating: Boolean, voice: VoiceState): String {
    val activity = when {
        voice == VoiceState.LISTENING -> "Listening"
        voice == VoiceState.SPEAKING -> "Speaking"
        generating || voice == VoiceState.THINKING -> "Thinking"
        else -> "Ready"
    }
    return "On-device · $activity"
}
