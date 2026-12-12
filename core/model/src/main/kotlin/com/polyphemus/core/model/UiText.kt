package com.polyphemus.core.model

/** Resolved at display time, so a locale switch re-renders it; a [UiText] arg resolves first. */
sealed interface UiText {
    data class Res(val id: Int, val args: List<Any> = emptyList()) : UiText

    data class Plural(val id: Int, val count: Int, val args: List<Any> = listOf(count)) : UiText

    /** Untranslated: a device name, a server's own message, an already formatted number. */
    data class Raw(val text: String) : UiText

    data class Join(val parts: List<UiText>, val separator: String = "") : UiText

    companion object {
        fun res(id: Int, vararg args: Any): UiText = Res(id, args.toList())
        fun plural(id: Int, count: Int, vararg args: Any): UiText =
            Plural(id, count, if (args.isEmpty()) listOf(count) else args.toList())
        fun raw(text: String): UiText = Raw(text)
    }
}

/** A refusal the user reads; [message] is for logs and tests, [uiText] for the screen. */
class UiTextException(val uiText: UiText, message: String? = null, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)
