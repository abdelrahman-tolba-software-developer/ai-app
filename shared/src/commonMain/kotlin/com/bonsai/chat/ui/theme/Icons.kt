package com.bonsai.chat.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Hand-drawn icon set.
 *
 * `androidx.compose.material.icons` is deliberately not used: material3 pulls
 * `material-icons-core` in as an Android-only artifact here (no iOS klib in the
 * resolved graph), so `Icons.Filled.*` compiles for Android and breaks
 * `compileKotlinIosArm64`. These are drawn directly in the Canvas scope, which
 * keeps the shared UI free of a second dependency.
 *
 * Everything is authored on a 24x24 grid, matching Material symbol metrics.
 */

/**
 * Compose's [DrawScope] has `drawPoints`/`drawRawPoints` but no polyline, so
 * stroked segments are built as a [Path] and drawn with a round [Stroke].
 */
private fun DrawScope.strokePolyline(points: List<Offset>, color: Color, strokeWidth: Float) {
    if (points.size < 2) return
    val path = Path().apply {
        moveTo(points.first().x, points.first().y)
        for (index in 1 until points.size) lineTo(points[index].x, points[index].y)
    }
    drawPath(
        path,
        color,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

@Composable
fun SendIcon(modifier: Modifier = Modifier, size: Dp = 20.dp, tint: Color = LocalContentColor.current) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val path = Path().apply {
            moveTo(s.width * 0.06f, s.height * 0.47f)
            lineTo(s.width * 0.94f, s.height * 0.10f)
            lineTo(s.width * 0.57f, s.height * 0.92f)
            lineTo(s.width * 0.44f, s.height * 0.59f)
            lineTo(s.width * 0.26f, s.height * 0.55f)
            close()
        }
        drawPath(path, tint)
        // fold line, drawn as a stroke so the plane reads as folded paper
        drawLine(
            color = tint,
            start = Offset(s.width * 0.44f, s.height * 0.59f),
            end = Offset(s.width * 0.94f, s.height * 0.10f),
            strokeWidth = s.minDimension * 0.055f,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun StopIcon(modifier: Modifier = Modifier, size: Dp = 18.dp, tint: Color = LocalContentColor.current) {
    Canvas(modifier.size(size)) {
        drawRoundRect(
            color = tint,
            topLeft = Offset(this.size.width * 0.24f, this.size.height * 0.24f),
            size = Size(this.size.width * 0.52f, this.size.height * 0.52f),
            cornerRadius = CornerRadius(this.size.width * 0.11f, this.size.height * 0.11f),
        )
    }
}

@Composable
fun PauseIcon(modifier: Modifier = Modifier, size: Dp = 18.dp, tint: Color = LocalContentColor.current) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val bar = w * 0.16f
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.28f, h * 0.22f),
            size = Size(bar, h * 0.56f),
            cornerRadius = CornerRadius(bar * 0.4f, bar * 0.4f),
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.56f, h * 0.22f),
            size = Size(bar, h * 0.56f),
            cornerRadius = CornerRadius(bar * 0.4f, bar * 0.4f),
        )
    }
}

@Composable
fun PlayIcon(modifier: Modifier = Modifier, size: Dp = 18.dp, tint: Color = LocalContentColor.current) {
    Canvas(modifier.size(size)) {
        val s = this.size
        drawPath(
            Path().apply {
                moveTo(s.width * 0.28f, s.height * 0.20f)
                lineTo(s.width * 0.80f, s.height * 0.50f)
                lineTo(s.width * 0.28f, s.height * 0.80f)
                close()
            },
            tint,
        )
    }
}

/**
 * Chevron pointing left; [angle] rotates it clockwise (Compose's rotate
 * direction on a y-down canvas), so 90 = up and 270 = down.
 */
@Composable
fun ChevronIcon(
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    tint: Color = LocalContentColor.current,
    angle: Float = 0f,
    strokeWidth: Dp = 2.dp,
) {
    Canvas(modifier.size(size)) {
        rotate(angle, pivot = Offset(this.size.width / 2f, this.size.height / 2f)) {
            strokePolyline(
                points = listOf(
                    Offset(this.size.width * 0.60f, this.size.height * 0.22f),
                    Offset(this.size.width * 0.36f, this.size.height * 0.50f),
                    Offset(this.size.width * 0.60f, this.size.height * 0.78f),
                ),
                color = tint,
                strokeWidth = strokeWidth.toPx(),
            )
        }
    }
}

@Composable
fun CheckIcon(modifier: Modifier = Modifier, size: Dp = 18.dp, tint: Color = LocalContentColor.current, strokeWidth: Dp = 2.4.dp) {
    Canvas(modifier.size(size)) {
        val s = this.size
        strokePolyline(
            points = listOf(
                Offset(s.width * 0.20f, s.height * 0.52f),
                Offset(s.width * 0.42f, s.height * 0.74f),
                Offset(s.width * 0.82f, s.height * 0.28f),
            ),
            color = tint,
            strokeWidth = strokeWidth.toPx(),
        )
    }
}

@Composable
fun CloseIcon(modifier: Modifier = Modifier, size: Dp = 18.dp, tint: Color = LocalContentColor.current, strokeWidth: Dp = 2.2.dp) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val i = 0.30f
        val o = 0.70f
        drawLine(tint, Offset(s.width * i, s.height * i), Offset(s.width * o, s.height * o), strokeWidth.toPx(), cap = StrokeCap.Round)
        drawLine(tint, Offset(s.width * o, s.height * i), Offset(s.width * i, s.height * o), strokeWidth.toPx(), cap = StrokeCap.Round)
    }
}

/** Warning triangle with an exclamation mark — used for oversized-model risk. */
@Composable
fun WarningIcon(modifier: Modifier = Modifier, size: Dp = 18.dp, tint: Color = LocalContentColor.current) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val stroke = s.minDimension * 0.085f
        drawPath(
            Path().apply {
                moveTo(s.width * 0.50f, s.height * 0.14f)
                lineTo(s.width * 0.90f, s.height * 0.82f)
                lineTo(s.width * 0.10f, s.height * 0.82f)
                close()
            },
            color = tint,
            style = Stroke(width = stroke, join = StrokeJoin.Round, cap = StrokeCap.Round),
        )
        drawLine(
            color = tint,
            start = Offset(s.width * 0.5f, s.height * 0.40f),
            end = Offset(s.width * 0.5f, s.height * 0.60f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawCircle(color = tint, radius = stroke * 0.62f, center = Offset(s.width * 0.5f, s.height * 0.72f))
    }
}

/** Down arrow into a tray — the plain download affordance. */
@Composable
fun DownloadIcon(modifier: Modifier = Modifier, size: Dp = 18.dp, tint: Color = LocalContentColor.current, strokeWidth: Dp = 2.2.dp) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val w = strokeWidth.toPx()
        drawLine(tint, Offset(s.width * 0.5f, s.height * 0.16f), Offset(s.width * 0.5f, s.height * 0.60f), w, cap = StrokeCap.Round)
        strokePolyline(
            points = listOf(
                Offset(s.width * 0.32f, s.height * 0.44f),
                Offset(s.width * 0.50f, s.height * 0.62f),
                Offset(s.width * 0.68f, s.height * 0.44f),
            ),
            color = tint,
            strokeWidth = w,
        )
        strokePolyline(
            points = listOf(
                Offset(s.width * 0.20f, s.height * 0.80f),
                Offset(s.width * 0.80f, s.height * 0.80f),
            ),
            color = tint,
            strokeWidth = w,
        )
    }
}

/** Retry: open arc with an arrowhead. */
@Composable
fun RetryIcon(modifier: Modifier = Modifier, size: Dp = 18.dp, tint: Color = LocalContentColor.current, strokeWidth: Dp = 2.2.dp) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val inset = s.minDimension * 0.20f
        drawArc(
            color = tint,
            topLeft = Offset(inset, inset),
            size = Size(s.width - inset * 2f, s.height - inset * 2f),
            startAngle = 40f,
            sweepAngle = 280f,
            useCenter = false,
            style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round),
        )
        strokePolyline(
            points = listOf(
                Offset(s.width * 0.50f, s.height * 0.14f),
                Offset(s.width * 0.70f, s.height * 0.24f),
                Offset(s.width * 0.58f, s.height * 0.42f),
            ),
            color = tint,
            strokeWidth = strokeWidth.toPx(),
        )
    }
}

/** Sliders glyph for Settings (three tracks, each with a knob). */
@Composable
fun TuneIcon(modifier: Modifier = Modifier, size: Dp = 20.dp, tint: Color = LocalContentColor.current, strokeWidth: Dp = 2.dp) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val rows = listOf(0.28f to 0.66f, 0.5f to 0.30f, 0.72f to 0.78f)
        rows.forEach { (y, knob) ->
            drawLine(
                color = tint,
                start = Offset(s.width * 0.18f, s.height * y),
                end = Offset(s.width * 0.82f, s.height * y),
                strokeWidth = strokeWidth.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = tint, radius = s.minDimension * 0.115f, center = Offset(s.width * knob, s.height * y))
        }
    }
}

/** Small filled leaf — the "recommended" marker next to the badge label. */
@Composable
fun LeafIcon(modifier: Modifier = Modifier, size: Dp = 13.dp, tint: Color = LocalContentColor.current) {
    Canvas(modifier.size(size)) {
        val s = this.size
        drawPath(
            Path().apply {
                moveTo(s.width * 0.5f, s.height * 0.10f)
                quadraticTo(s.width * 0.95f, s.height * 0.42f, s.width * 0.5f, s.height * 0.92f)
                quadraticTo(s.width * 0.05f, s.height * 0.42f, s.width * 0.5f, s.height * 0.10f)
                close()
            },
            tint,
        )
    }
}

/**
 * Microphone: capsule body, cradle arc, stem. [level] (0..1) lifts a small
 * fill inside the capsule so a live dictation reads as recording rather than
 * waiting for a tap; at 0 the capsule stays an outline.
 */
@Composable
fun MicIcon(
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    tint: Color = LocalContentColor.current,
    strokeWidth: Dp = 1.9.dp,
    level: Float = 0f,
) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val w = strokeWidth.toPx()
        val bodyW = s.width * 0.30f
        val bodyH = s.height * 0.44f
        val bodyTop = s.height * 0.12f
        drawRoundRect(
            color = tint,
            topLeft = Offset(s.width * 0.5f - bodyW / 2f, bodyTop),
            size = Size(bodyW, bodyH),
            cornerRadius = CornerRadius(bodyW / 2f, bodyW / 2f),
            style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        if (level > 0f) {
            val fill = (bodyH - w * 2f) * level.coerceIn(0f, 1f)
            drawRoundRect(
                color = tint,
                topLeft = Offset(s.width * 0.5f - bodyW / 2f + w, bodyTop + (bodyH - fill) / 2f),
                size = Size(bodyW - w * 2f, fill),
                cornerRadius = CornerRadius(bodyW / 2f, bodyW / 2f),
            )
        }
        // cradle
        drawArc(
            color = tint,
            topLeft = Offset(s.width * 0.26f, s.height * 0.30f),
            size = Size(s.width * 0.48f, s.height * 0.46f),
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            style = Stroke(width = w, cap = StrokeCap.Round),
        )
        // stem + base
        drawLine(tint, Offset(s.width * 0.5f, s.height * 0.72f), Offset(s.width * 0.5f, s.height * 0.86f), w, cap = StrokeCap.Round)
        strokePolyline(
            points = listOf(
                Offset(s.width * 0.34f, s.height * 0.86f),
                Offset(s.width * 0.66f, s.height * 0.86f),
            ),
            color = tint,
            strokeWidth = w,
        )
    }
}

/** Speaker with waves; [muted] swaps the waves for a cross. */
@Composable
fun SpeakerIcon(
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    tint: Color = LocalContentColor.current,
    strokeWidth: Dp = 1.9.dp,
    muted: Boolean = false,
) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val w = strokeWidth.toPx()
        drawPath(
            Path().apply {
                moveTo(s.width * 0.14f, s.height * 0.40f)
                lineTo(s.width * 0.30f, s.height * 0.40f)
                lineTo(s.width * 0.48f, s.height * 0.22f)
                lineTo(s.width * 0.48f, s.height * 0.78f)
                lineTo(s.width * 0.30f, s.height * 0.60f)
                lineTo(s.width * 0.14f, s.height * 0.60f)
                close()
            },
            tint,
        )
        if (muted) {
            drawLine(tint, Offset(s.width * 0.62f, s.height * 0.38f), Offset(s.width * 0.82f, s.height * 0.62f), w, cap = StrokeCap.Round)
            drawLine(tint, Offset(s.width * 0.82f, s.height * 0.38f), Offset(s.width * 0.62f, s.height * 0.62f), w, cap = StrokeCap.Round)
        } else {
            // two waves widening to the right
            listOf(0.30f to 40f, 0.46f to 100f).forEach { (r, sweep) ->
                drawArc(
                    color = tint,
                    topLeft = Offset(s.width * 0.52f, s.height * (0.5f - r / 2f)),
                    size = Size(s.width * r * 1.4f, s.height * r),
                    startAngle = -sweep / 2f,
                    sweepAngle = sweep,
                    useCenter = false,
                    style = Stroke(width = w, cap = StrokeCap.Round),
                )
            }
        }
    }
}

/** Wi-Fi / cellular marker for the metered-network notice. */
@Composable
fun SignalIcon(modifier: Modifier = Modifier, size: Dp = 16.dp, tint: Color = LocalContentColor.current, strokeWidth: Dp = 1.8.dp) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val cx = s.width * 0.5f
        val cy = s.height * 0.78f
        listOf(0.42f, 0.68f, 0.94f).forEach { r ->
            drawArc(
                color = tint,
                topLeft = Offset(cx - s.width * r * 0.5f, cy - s.height * r * 0.62f),
                size = Size(s.width * r, s.height * r * 1.24f),
                startAngle = 215f,
                sweepAngle = 110f,
                useCenter = false,
                style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round),
            )
        }
        drawCircle(color = tint, radius = strokeWidth.toPx() * 0.85f, center = Offset(cx, cy))
    }
}

// ---------------------------------------------------------------------------
// Shell + voice glyphs (stitch bottom nav, shared header, voice_first_ambient).
// `attach_file` and `folder_open` from the mockups are deliberately absent:
// there is no file picker or local-folder tool in this app, so those chips would
// be buttons that lie about what the assistant can do.
// ---------------------------------------------------------------------------

/** `today`: calendar frame with two pegs and a marked day. Briefing tab. */
@Composable
fun TodayIcon(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = LocalContentColor.current,
    filled: Boolean = false,
    strokeWidth: Dp = 1.9.dp,
) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val w = strokeWidth.toPx()
        drawRoundRect(
            color = tint,
            topLeft = Offset(s.width * 0.10f, s.height * 0.18f),
            size = Size(s.width * 0.80f, s.height * 0.68f),
            cornerRadius = CornerRadius(s.width * 0.12f),
            style = Stroke(width = w, join = StrokeJoin.Round),
        )
        // header rule + the two binding pegs
        drawLine(tint, Offset(s.width * 0.10f, s.height * 0.38f), Offset(s.width * 0.90f, s.height * 0.38f), w)
        listOf(0.31f, 0.69f).forEach { x ->
            drawLine(tint, Offset(s.width * x, s.height * 0.10f), Offset(s.width * x, s.height * 0.24f), w, cap = StrokeCap.Round)
        }
        // the marked day: solid when the tab is active, outline otherwise
        val cell = s.width * 0.20f
        val cellTop = Offset(s.width * 0.40f, s.height * 0.52f)
        if (filled) {
            drawRoundRect(tint, cellTop, Size(cell, cell), CornerRadius(cell * 0.28f))
        } else {
            drawRoundRect(
                color = tint,
                topLeft = cellTop,
                size = Size(cell, cell),
                cornerRadius = CornerRadius(cell * 0.28f),
                style = Stroke(width = w * 0.85f),
            )
        }
    }
}

/** `chat_bubble`: rounded bubble with a tail. Chat tab. */
@Composable
fun ChatBubbleIcon(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = LocalContentColor.current,
    filled: Boolean = false,
    strokeWidth: Dp = 1.9.dp,
) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val r = CornerRadius(s.width * 0.22f)
        val body = Size(s.width * 0.80f, s.height * 0.56f)
        val top = Offset(s.width * 0.10f, s.height * 0.16f)
        if (filled) {
            drawRoundRect(tint, top, body, r)
            drawPath(
                Path().apply {
                    moveTo(s.width * 0.28f, s.height * 0.68f)
                    lineTo(s.width * 0.28f, s.height * 0.86f)
                    lineTo(s.width * 0.48f, s.height * 0.70f)
                    close()
                },
                tint,
            )
        } else {
            val w = strokeWidth.toPx()
            drawRoundRect(tint, top, body, r, style = Stroke(width = w, join = StrokeJoin.Round))
            strokePolyline(
                points = listOf(
                    Offset(s.width * 0.28f, s.height * 0.62f),
                    Offset(s.width * 0.28f, s.height * 0.86f),
                    Offset(s.width * 0.50f, s.height * 0.70f),
                ),
                color = tint,
                strokeWidth = w,
            )
        }
    }
}

/**
 * `graphic_eq`: four equaliser bars on a common baseline. Voice tab. The
 * material glyph varies bar height only, so [filled] switches between hairline
 * and solid bars rather than inventing a second silhouette.
 */
@Composable
fun GraphicEqIcon(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = LocalContentColor.current,
    filled: Boolean = false,
) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val bars = listOf(0.34f to 0.30f, 0.50f to 0.66f, 0.66f to 0.20f, 0.82f to 0.50f)
        val bottom = s.height * 0.82f
        bars.forEach { (x, height) ->
            val top = bottom - s.height * height
            if (filled) {
                val barW = s.width * 0.10f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(s.width * x - barW / 2f, top),
                    size = Size(barW, bottom - top),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            } else {
                drawLine(
                    color = tint,
                    start = Offset(s.width * x, top),
                    end = Offset(s.width * x, bottom),
                    strokeWidth = s.width * 0.075f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** `shield_lock`: privacy marker on the header's "Local" pill. */
@Composable
fun ShieldLockIcon(
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
    tint: Color = LocalContentColor.current,
    strokeWidth: Dp = 1.7.dp,
) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val path = Path().apply {
            moveTo(s.width * 0.50f, s.height * 0.10f)
            lineTo(s.width * 0.86f, s.height * 0.24f)
            lineTo(s.width * 0.86f, s.height * 0.50f)
            quadraticTo(s.width * 0.84f, s.height * 0.78f, s.width * 0.50f, s.height * 0.92f)
            quadraticTo(s.width * 0.16f, s.height * 0.78f, s.width * 0.14f, s.height * 0.50f)
            lineTo(s.width * 0.14f, s.height * 0.24f)
            close()
        }
        drawPath(path, tint, style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // keyhole
        drawCircle(tint, radius = s.width * 0.10f, center = Offset(s.width * 0.50f, s.height * 0.45f))
        drawLine(
            tint,
            Offset(s.width * 0.50f, s.height * 0.52f),
            Offset(s.width * 0.50f, s.height * 0.64f),
            s.width * 0.10f,
            cap = StrokeCap.Round,
        )
    }
}

/** `hearing`: ear, for the "listening on-device" pill. */
@Composable
fun HearingIcon(
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
    tint: Color = LocalContentColor.current,
    strokeWidth: Dp = 1.8.dp,
) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val w = strokeWidth.toPx()
        // helix
        drawArc(
            color = tint,
            topLeft = Offset(s.width * 0.20f, s.height * 0.14f),
            size = Size(s.width * 0.60f, s.height * 0.62f),
            startAngle = 300f,
            sweepAngle = 210f,
            useCenter = false,
            style = Stroke(width = w, cap = StrokeCap.Round),
        )
        // concha curl
        drawArc(
            color = tint,
            topLeft = Offset(s.width * 0.36f, s.height * 0.32f),
            size = Size(s.width * 0.28f, s.height * 0.30f),
            startAngle = 320f,
            sweepAngle = 180f,
            useCenter = false,
            style = Stroke(width = w * 0.85f, cap = StrokeCap.Round),
        )
        // lobe
        drawLine(
            tint,
            Offset(s.width * 0.80f, s.height * 0.66f),
            Offset(s.width * 0.62f, s.height * 0.86f),
            w,
            cap = StrokeCap.Round,
        )
    }
}

/** `mic_off`: capsule with a slash. Shown instead of [MicIcon] while paused. */
@Composable
fun MicOffIcon(
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
    tint: Color = LocalContentColor.current,
    strokeWidth: Dp = 1.8.dp,
) {
    Box(modifier.size(size)) {
        MicIcon(size = size, tint = tint, strokeWidth = strokeWidth, level = 0f)
        Canvas(Modifier.matchParentSize()) {
            val s = this.size
            drawLine(
                color = tint,
                start = Offset(s.width * 0.18f, s.height * 0.16f),
                end = Offset(s.width * 0.84f, s.height * 0.88f),
                strokeWidth = strokeWidth.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

/** `keyboard`: the voice dock's "type instead" affordance. */
@Composable
fun KeyboardIcon(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = LocalContentColor.current,
    strokeWidth: Dp = 1.7.dp,
) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val w = strokeWidth.toPx()
        drawRoundRect(
            color = tint,
            topLeft = Offset(s.width * 0.08f, s.height * 0.24f),
            size = Size(s.width * 0.84f, s.height * 0.52f),
            cornerRadius = CornerRadius(s.width * 0.10f),
            style = Stroke(width = w),
        )
        for (row in 0..1) {
            for (i in 0..3) {
                drawCircle(
                    tint,
                    radius = s.width * 0.04f,
                    center = Offset(s.width * (0.27f + i * 0.155f), s.height * (0.40f + row * 0.13f)),
                )
            }
        }
        drawLine(
            tint,
            Offset(s.width * 0.34f, s.height * 0.66f),
            Offset(s.width * 0.66f, s.height * 0.66f),
            w,
            cap = StrokeCap.Round,
        )
    }
}

/** `attach_file`: paperclip for the composer. */
@Composable
fun AttachFileIcon(
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    tint: Color = LocalContentColor.current,
    strokeWidth: Dp = 1.9.dp,
) {
    Canvas(modifier.size(size)) {
        val s = this.size
        rotate(35f) {
            val clip = Path().apply {
                moveTo(s.width * 0.70f, s.height * 0.36f)
                lineTo(s.width * 0.70f, s.height * 0.69f)
                cubicTo(s.width * 0.70f, s.height * 0.96f, s.width * 0.30f, s.height * 0.96f, s.width * 0.30f, s.height * 0.69f)
                lineTo(s.width * 0.30f, s.height * 0.28f)
                cubicTo(s.width * 0.30f, s.height * 0.06f, s.width * 0.60f, s.height * 0.06f, s.width * 0.60f, s.height * 0.28f)
                lineTo(s.width * 0.60f, s.height * 0.68f)
                cubicTo(s.width * 0.60f, s.height * 0.81f, s.width * 0.42f, s.height * 0.81f, s.width * 0.42f, s.height * 0.68f)
                lineTo(s.width * 0.42f, s.height * 0.34f)
            }
            drawPath(clip, tint, style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** `folder_open`: outlined folder with an open front flap. */
@Composable
fun FolderOpenIcon(
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    tint: Color = LocalContentColor.current,
    strokeWidth: Dp = 1.9.dp,
) {
    Canvas(modifier.size(size)) {
        val s = this.size
        val folder = Path().apply {
            moveTo(s.width * 0.12f, s.height * 0.78f)
            lineTo(s.width * 0.12f, s.height * 0.24f)
            lineTo(s.width * 0.38f, s.height * 0.24f)
            lineTo(s.width * 0.48f, s.height * 0.36f)
            lineTo(s.width * 0.84f, s.height * 0.36f)
            lineTo(s.width * 0.84f, s.height * 0.46f)
        }
        val flap = Path().apply {
            moveTo(s.width * 0.12f, s.height * 0.78f)
            lineTo(s.width * 0.28f, s.height * 0.46f)
            lineTo(s.width * 0.92f, s.height * 0.46f)
            lineTo(s.width * 0.76f, s.height * 0.78f)
            close()
        }
        val stroke = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(folder, tint, style = stroke)
        drawPath(flap, tint, style = stroke)
    }
}
