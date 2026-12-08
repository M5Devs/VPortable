package com.m5dev.vportable.terminal

// Used when a caller does not know the PTY width yet. Wide enough that ordinary
// test and log text is not wrapped, narrow enough to stay finite.
private const val DEFAULT_COLS = 220

/**
 * Circular scrollback buffer holding terminal output as rows.
 *
 * Only [maxLines] rows are retained; appending past the cap drops the oldest.
 * Text is appended into the last row so a partially received line is not broken
 * apart between reads.
 *
 * Rows wrap at [appendRaw]'s `cols` the way a terminal does on output: a run of
 * text that reaches the last column continues on a new row, and that row is
 * flagged as soft-wrapped. The PTY does the same wrapping for the programs it
 * drives, but a shell prompt longer than the screen is emitted as one unbroken
 * line, so without this it would be cut at the canvas edge instead of wrapping.
 *
 * Pure Kotlin with no Android dependencies so it can be unit tested on the JVM.
 * All mutations are synchronised: the PTY reader writes from a coroutine while
 * the UI thread reads.
 */
class TerminalBuffer(val maxLines: Int = 800) {

    private val lines = ArrayDeque<String>(maxLines + 1)

    // Parallel to [lines]: true when a row was produced by wrapping a longer
    // line at the column boundary rather than by a newline from the PTY. This is
    // Termux's TerminalRow.mLineWrap — it is what lets a backspace step back into
    // the row a wrapped line continues.
    private val softWrapped = ArrayDeque<Boolean>(maxLines + 1)

    /**
     * Appends [text], wrapping runs that reach `cols` characters onto the next
     * row. A bare CR is treated as an in-place overwrite of the current row: apk
     * and other progress bars redraw the same row with "\r" instead of emitting
     * a new line.
     */
    @Synchronized
    fun appendRaw(text: String, cols: Int = DEFAULT_COLS) {
        if (text.isEmpty()) return
        if (lines.isEmpty()) addRow(softWrapped = false)

        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '\r' -> {
                    // CRLF: the \n that follows handles the line break.
                    if (i + 1 < n && text[i + 1] == '\n') {
                        addRow(softWrapped = false)
                        i += 2
                        continue
                    }
                    // Bare CR: restart the current row.
                    lines[lines.size - 1] = ""
                    softWrapped[softWrapped.size - 1] = false
                }
                c == '\n' -> addRow(softWrapped = false)
                else -> {
                    // Copy the run up to the next control character in one go so
                    // ordinary text costs one string concat per chunk, not per char.
                    var end = i
                    while (end < n && text[end] != '\r' && text[end] != '\n') end++
                    appendWithWrap(text.substring(i, end), cols)
                    i = end
                    continue
                }
            }
            i++
        }
    }

    /** Appends [text] to the current row, wrapping onto new rows at `cols`. */
    private fun appendWithWrap(text: String, cols: Int) {
        if (text.isEmpty()) return
        val width = if (cols > 0) cols else DEFAULT_COLS

        var remaining = text
        while (remaining.isNotEmpty()) {
            val current = lines[lines.size - 1]
            val spaceOnRow = width - current.length
            if (spaceOnRow <= 0) {
                // Row is full: the next character wraps, as autowrap would.
                addRow(softWrapped = true)
                continue
            }
            val take = minOf(spaceOnRow, remaining.length)
            lines[lines.size - 1] = current + remaining.substring(0, take)
            remaining = remaining.substring(take)
            // Only start the continuation row once there is text for it, so a
            // row filled exactly to `width` does not leave a blank row behind.
            if (remaining.isNotEmpty()) addRow(softWrapped = true)
        }
    }

    private fun addRow(softWrapped: Boolean) {
        if (lines.size >= maxLines) {
            lines.removeFirst()
            this.softWrapped.removeFirst()
        }
        lines.addLast("")
        this.softWrapped.addLast(softWrapped)
    }

    /** Removes the last character of the current row, if any. */
    @Synchronized
    fun applyBackspace() {
        if (lines.isEmpty()) return
        if (lines[lines.size - 1].isNotEmpty()) {
            lines[lines.size - 1] = lines[lines.size - 1].dropLast(1)
            return
        }
        // The cursor sits at column 0 of a soft-wrapped row, so the character it
        // erases is the last one of the row this one continues.
        if (lines.size > 1 && softWrapped[softWrapped.size - 1]) {
            lines.removeLast()
            softWrapped.removeLast()
            val previous = lines[lines.size - 1]
            if (previous.isNotEmpty()) {
                lines[lines.size - 1] = previous.dropLast(1)
            }
        }
    }

    @Synchronized
    fun getVisibleLines(maxVisible: Int = maxLines): List<String> {
        if (maxVisible <= 0) return emptyList()
        return if (lines.size <= maxVisible) {
            lines.toList()
        } else {
            lines.takeLast(maxVisible).toList()
        }
    }

    @Synchronized
    fun clear() {
        lines.clear()
        softWrapped.clear()
    }

    @Synchronized
    fun joinToString(): String = lines.joinToString("\n")

    val lineCount: Int
        @Synchronized get() = lines.size
}
