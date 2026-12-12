package com.polyphemus.core.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.polyphemus.core.i18n.resolve
import com.polyphemus.core.model.UiText

@Composable
@ReadOnlyComposable
fun UiText.text(): String {
    LocalConfiguration.current
    return resolve(LocalContext.current.resources)
}
