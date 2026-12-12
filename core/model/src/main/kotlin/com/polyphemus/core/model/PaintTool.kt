package com.polyphemus.core.model

/** An enum HERE, open TEXT column THERE: renderer resolves an unknown name to the fine pencil. */
enum class PaintTool(
    val key: String,
    val defaultWidthDp: Float,
    val defaultAlpha: Float,
) {
    FINE("fine", 2f, 1f),

    MARKER("marker", 7f, 0.72f),

    /** The only textured tool. */
    CHALK("chalk", 9f, 0.85f),

    HIGHLIGHTER("highlighter", 18f, 0.22f),

    /** Round-capped, not flat like highlighter: the eraser reach is modelled on a round cap. */
    BROAD("broad", 96f, 1f);

    companion object {
        val DEFAULT = FINE

        /** An unknown or absent name is [DEFAULT], never a throw. */
        fun forKey(key: String?): PaintTool = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}
