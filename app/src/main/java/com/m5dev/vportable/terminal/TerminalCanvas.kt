package com.m5dev.vportable.terminal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val CanvasForeground = 0xFFF8F8F2.toInt()
private val CanvasBackground = Color(0xFF000000)

// Single source of truth for the terminal grid: TerminalScreen derives the PTY
// columns/rows from these, and this composable draws with them.
internal val TERMINAL_FONT_SIZE = 13.sp
internal val TERMINAL_PADDING_H = 8.dp
internal val TERMINAL_PADDING_V = 4.dp

/**
 * The paint used to draw terminal text.
 *
 * Shared with the column/row measurement in `TerminalScreen` so the PTY width and
 * the clipping width are derived from exactly the same metrics; if they diverge,
 * lines get cut at the canvas edge again.
 */
internal fun terminalTextPaint(textSizePx: Float): android.graphics.Paint =
    android.graphics.Paint().apply {
        isAntiAlias = true
        color = CanvasForeground
        textSize = textSizePx
        typeface = android.graphics.Typeface.MONOSPACE
    }

/**
 * Draws terminal [lines] line-by-line with the platform text renderer.
 *
 * Only the lines that actually fit on screen are drawn, so cost is bounded by
 * the viewport rather than by how much output the session has produced. This is
 * the same approach Termux's renderer takes, and it replaces rendering the whole
 * scrollback as one `Text` node.
 *
 * The viewport is bottom-anchored: when the content is taller than the canvas the
 * last lines are shown, which is where the prompt is.
 */
@Composable
fun TerminalCanvas(
    lines: List<String>,
    isCursorVisible: Boolean,
    cursorAlpha: Float,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val fontSizePx = with(density) { TERMINAL_FONT_SIZE.toPx() }
    val paddingH = with(density) { TERMINAL_PADDING_H.toPx() }
    val paddingV = with(density) { TERMINAL_PADDING_V.toPx() }

    // Keyed on the size so a font-scale or density change rebuilds the paint
    // instead of drawing at the old text size.
    val textPaint = remember(fontSizePx) { terminalTextPaint(fontSizePx) }

    val cursorPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = false
            color = CanvasForeground
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(CanvasBackground)
    ) {
        drawIntoCanvas { canvas ->
            val nCanvas = canvas.nativeCanvas
            val metrics = textPaint.fontMetrics
            val lineHeight = textPaint.fontSpacing
            // Distance from a line's top edge down to its baseline.
            val baselineFromTop = -metrics.ascent

            val usableHeight = size.height - paddingV * 2
            val maxLinesThatFit = if (lineHeight <= 0f) 0
            else (usableHeight / lineHeight).toInt().coerceAtLeast(0)

            if (maxLinesThatFit == 0) return@drawIntoCanvas

            // Short output stays at the top; long output shows its tail.
            val firstVisible = (lines.size - maxLinesThatFit).coerceAtLeast(0)
            val visible = if (firstVisible == 0) lines else lines.subList(firstVisible, lines.size)

            // Save canvas state and clip to the drawable area so the
            // platform renderer handles truncation at the pixel boundary —
            // no character-count approximation needed.
            nCanvas.save()
            nCanvas.clipRect(
                paddingH,
                paddingV,
                size.width - paddingH,
                size.height - paddingV
            )

            var y = paddingV + baselineFromTop
            for (line in visible) {
                nCanvas.drawText(line, paddingH, y, textPaint)
                y += lineHeight
            }

            nCanvas.restore()

            if (isCursorVisible && cursorAlpha > 0f) {
                val lastLine = visible.lastOrNull().orEmpty()
                // Measure only what's visible within the clipped width
                val availableWidth = size.width - paddingH * 2
                val lastBaseline = paddingV + baselineFromTop + (visible.size - 1).coerceAtLeast(0) * lineHeight
                val cursorX = (paddingH + textPaint.measureText(lastLine))
                    .coerceAtMost(paddingH + availableWidth)
                val cursorTop = lastBaseline + metrics.ascent
                val cursorWidth = textPaint.measureText("M")
                val cursorHeight = lineHeight

                cursorPaint.alpha = (cursorAlpha.coerceIn(0f, 1f) * 255).toInt()
                nCanvas.drawRect(
                    cursorX,
                    cursorTop,
                    cursorX + cursorWidth,
                    cursorTop + cursorHeight,
                    cursorPaint
                )
            }
        }
    }
}
