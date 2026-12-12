package com.polyphemus.app.notify

import android.content.Context
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.toArgb
import com.polyphemus.app.R
import com.polyphemus.core.design.resolvePalette

object NotificationIcons {

    @DrawableRes
    fun res(): Int = R.drawable.ic_notif_eye

    /** For `:alerts`, which cannot reach `:app`'s `R`. */
    fun icon(context: Context): Icon = Icon.createWithResource(context, res())

    fun accentArgb(themeId: String?): Int = resolvePalette(themeId).primary.toArgb()
}
