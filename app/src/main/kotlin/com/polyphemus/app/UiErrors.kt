package com.polyphemus.app

import android.content.Context
import com.polyphemus.core.i18n.resolve
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.UiTextException

/** An exception that cannot extend [UiTextException] but still carries words for the screen. */
interface CarriesUiText {
    val uiText: UiText
}

private val Throwable.carried: UiText?
    get() = (this as? UiTextException)?.uiText ?: (this as? CarriesUiText)?.uiText

/** A failure's own words: its [UiText] if it carries one, else its message, else [fallback]. */
internal fun Throwable.toUiText(fallback: Int): UiText =
    carried ?: message?.let(UiText::raw) ?: UiText.res(fallback)

/** The "- why" tail of a failure line: its [UiText], its message, or its class name. */
internal fun Throwable.detailText(): UiText =
    carried ?: UiText.raw(message ?: this::class.simpleName.orEmpty())

internal fun Throwable.detail(context: Context): String = detailText().resolve(context)

internal fun refuse(id: Int, vararg args: Any): Nothing =
    throw UiTextException(UiText.res(id, *args))
