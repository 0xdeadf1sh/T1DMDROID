package com.polyphemus.core.i18n

import android.content.Context
import android.content.res.Resources
import com.polyphemus.core.model.UiText

fun UiText.resolve(context: Context): String = resolve(context.localized().resources)

fun UiText.resolve(resources: Resources): String = when (this) {
    is UiText.Res ->
        if (args.isEmpty()) resources.getString(id) else resources.getString(id, *resolveArgs(args, resources))
    is UiText.Plural -> resources.getQuantityString(id, count, *resolveArgs(args, resources))
    is UiText.Raw -> text
    is UiText.Join -> parts.joinToString(separator) { it.resolve(resources) }
}

private fun resolveArgs(args: List<Any>, resources: Resources): Array<Any> =
    Array(args.size) { i -> args[i].let { if (it is UiText) it.resolve(resources) else it } }
