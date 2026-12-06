package com.t1dm.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import com.t1dm.core.design.LocalT1dmFonts
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.fadingEdges
import com.t1dm.core.design.hapticClickable

/** Public-safe copy only: no tokens, no keys, no host-internal paths. */
data class AboutInfo(
    val appName: String,
    val versionName: String,
    val versionCode: Int,
    val applicationId: String,
    val flavor: String,
    val buildType: String,
    val gitSha: String,
    val license: String,
    val modelId: String?,
    val modelArchVersion: String?,
    val modelParamCount: Long?,
    val executorchVersion: String?,
    val nativeCoreStatus: String,
)

@Composable
fun AboutScreen(info: AboutInfo) {
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize().fadingEdges(scroll).verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(info.appName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.settings_about_version, info.versionName, info.versionCode),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = LocalT1dmFonts.current.mono,
        )

        Section(stringResource(R.string.settings_about_build))
        Kv(stringResource(R.string.settings_about_package), info.applicationId)
        Kv(stringResource(R.string.settings_about_flavor), "${info.flavor} | ${info.buildType}")
        Kv("Git", info.gitSha)

        Section(stringResource(R.string.settings_about_source))
        val uriHandler = LocalUriHandler.current
        val repoUrl = "https://github.com/0xdeadf1sh/T1DMDROID"
        Text(
            repoUrl,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier
                .fillMaxWidth()
                // NavSwitch: hands off to the browser.
                .hapticClickable(HapticEvent.NavSwitch) { uriHandler.openUri(repoUrl) }
                .padding(vertical = 4.dp),
        )

        val na = stringResource(R.string.settings_about_na)
        Section(stringResource(R.string.settings_about_model))
        Kv(stringResource(R.string.settings_about_model_id), info.modelId ?: stringResource(R.string.settings_about_none_loaded))
        Kv(stringResource(R.string.settings_about_descriptor_arch), info.modelArchVersion ?: na)
        Kv(stringResource(R.string.settings_about_parameters), info.modelParamCount?.let { "%,d".format(it) } ?: na)
        Kv("ExecuTorch", info.executorchVersion ?: na)
        Kv(stringResource(R.string.settings_about_native_core), info.nativeCoreStatus)

        Section(stringResource(R.string.settings_about_license))
        Text(
            info.license,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
}

@Composable
private fun Kv(k: String, v: String) {
    com.t1dm.core.design.KeyValueRow(k, v, numeric = false)
}

private val aboutPage = SettingsKnob(
    id = "about.page",
    screen = SettingsScreenKey.ABOUT,
    section = R.string.settings_about_sec,
    label = R.string.settings_about_label,
    subtitle = R.string.settings_about_sub,
    synonyms = listOf(
        "about", "version", "build", "build number", "git", "sha", "commit", "licence", "license",
        "gpl", "open source", "source", "repo", "github", "credits", "model id", "executorch",
        "parameters", "native core", "provenance", "package", "flavor",
    ),
    anchored = false,
)

internal val settingsAboutKnobs = listOf(aboutPage)
