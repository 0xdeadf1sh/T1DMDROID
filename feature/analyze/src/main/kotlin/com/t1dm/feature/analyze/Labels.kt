package com.t1dm.feature.analyze

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** An open-ended id from model metadata as text: underscores to spaces, first letter capital. */
internal fun idLabel(id: String): String = id.replace('_', ' ').trim().replaceFirstChar { it.uppercaseChar() }

/** The string for a fixed-vocabulary id, else [idLabel]. */
@Composable
internal fun label(@StringRes res: Int?, id: String): String = res?.let { stringResource(it) } ?: idLabel(id)

/** contract.md §7 race7 labels as `heads_packed.json` spells them. */
@StringRes
internal fun raceText(label: String): Int? = when (label) {
    "White" -> R.string.analyze_race_white
    "Black" -> R.string.analyze_race_black
    "Latino_Hispanic" -> R.string.analyze_race_latino
    "East Asian" -> R.string.analyze_race_east_asian
    "Southeast Asian" -> R.string.analyze_race_se_asian
    "Indian" -> R.string.analyze_race_indian
    "Middle Eastern" -> R.string.analyze_race_middle_eastern
    else -> null
}

/** contract_specialists.md §5 body-site groups. */
@StringRes
internal fun siteText(site: String): Int? = when (site) {
    "acral" -> R.string.analyze_site_acral
    "genital_oral" -> R.string.analyze_site_genital_oral
    "head_neck" -> R.string.analyze_site_head_neck
    "upper" -> R.string.analyze_site_upper
    "lower" -> R.string.analyze_site_lower
    "trunk" -> R.string.analyze_site_trunk
    else -> null
}

/** contract_specialists.md §8 task names. */
@StringRes
internal fun taskText(task: String): Int? = when (task) {
    "dr_grade" -> R.string.analyze_task_dr_grade
    "normal" -> R.string.analyze_task_normal
    "dr" -> R.string.analyze_task_dr
    "dr_referable" -> R.string.analyze_task_dr_referable
    "glaucoma" -> R.string.analyze_task_glaucoma
    "glaucoma_referable" -> R.string.analyze_task_glaucoma_referable
    "amd" -> R.string.analyze_task_amd
    "cataract" -> R.string.analyze_task_cataract
    "myopia_path" -> R.string.analyze_task_myopia_path
    "hypertensive" -> R.string.analyze_task_hypertensive
    "rvo" -> R.string.analyze_task_rvo
    "erm" -> R.string.analyze_task_erm
    "drusen" -> R.string.analyze_task_drusen
    "optic_disc" -> R.string.analyze_task_optic_disc
    "tessellation" -> R.string.analyze_task_tessellation
    "csr" -> R.string.analyze_task_csr
    "laser" -> R.string.analyze_task_laser
    "pseudophakia" -> R.string.analyze_task_pseudophakia
    "red_eye" -> R.string.analyze_task_red_eye
    "pterygium" -> R.string.analyze_task_pterygium
    "keratitis" -> R.string.analyze_task_keratitis
    "corneal_opacity" -> R.string.analyze_task_corneal_opacity
    "strabismus" -> R.string.analyze_task_strabismus
    "anemia" -> R.string.analyze_task_anemia
    "hb" -> R.string.analyze_task_hb
    "keratitis_type" -> R.string.analyze_task_keratitis_type
    "strabismus_type" -> R.string.analyze_task_strabismus_type
    "malignant" -> R.string.analyze_task_malignant
    "dx" -> R.string.analyze_task_dx
    "melanocytic" -> R.string.analyze_task_melanocytic
    "white_coating" -> R.string.analyze_task_white_coating
    "yellow_coating" -> R.string.analyze_task_yellow_coating
    "peeled_coating" -> R.string.analyze_task_peeled_coating
    "red" -> R.string.analyze_task_red
    "red_dots" -> R.string.analyze_task_red_dots
    "cracked" -> R.string.analyze_task_cracked
    "tooth_marked" -> R.string.analyze_task_tooth_marked
    else -> null
}
