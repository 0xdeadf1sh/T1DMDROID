package com.polyphemus.feature.analyze

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** An open-ended id from model metadata as text: underscores to spaces, first letter capital. */
internal fun idLabel(id: String): String = id.replace('_', ' ').trim().replaceFirstChar { it.uppercaseChar() }

/** The string for a fixed-vocabulary id, else [idLabel]. */
@Composable
internal fun label(@StringRes res: Int?, id: String): String = res?.let { stringResource(it) } ?: idLabel(id)

/** contract.md §4/§7 `groups` and `spec_groups` of face-v2.1 (`spec_groups` is a subset). */
@StringRes
internal fun groupText(id: String): Int? = when (id) {
    "cancer_lung" -> R.string.analyze_group_cancer_lung
    "cancer_gi" -> R.string.analyze_group_cancer_gi
    "cancer_breast" -> R.string.analyze_group_cancer_breast
    "cancer_prostate" -> R.string.analyze_group_cancer_prostate
    "cancer_hematologic" -> R.string.analyze_group_cancer_hematologic
    "cancer_brain" -> R.string.analyze_group_cancer_brain
    "cancer_skin" -> R.string.analyze_group_cancer_skin
    "cancer_head_neck" -> R.string.analyze_group_cancer_head_neck
    "cancer_other" -> R.string.analyze_group_cancer_other
    "ischemic_heart" -> R.string.analyze_group_ischemic_heart
    "heart_failure" -> R.string.analyze_group_heart_failure
    "arrhythmia_arrest" -> R.string.analyze_group_arrhythmia_arrest
    "cerebrovascular" -> R.string.analyze_group_cerebrovascular
    "hypertension" -> R.string.analyze_group_hypertension
    "cardiovascular_other" -> R.string.analyze_group_cardiovascular_other
    "copd_chronic_resp" -> R.string.analyze_group_copd_chronic_resp
    "pneumonia_influenza" -> R.string.analyze_group_pneumonia_influenza
    "diabetes" -> R.string.analyze_group_diabetes
    "obesity" -> R.string.analyze_group_obesity
    "thyroid" -> R.string.analyze_group_thyroid
    "pituitary_adrenal" -> R.string.analyze_group_pituitary_adrenal
    "renal" -> R.string.analyze_group_renal
    "liver_disease" -> R.string.analyze_group_liver_disease
    "dementia" -> R.string.analyze_group_dementia
    "parkinson" -> R.string.analyze_group_parkinson
    "motor_neuron_als" -> R.string.analyze_group_motor_neuron_als
    "multiple_sclerosis" -> R.string.analyze_group_multiple_sclerosis
    "facial_palsy" -> R.string.analyze_group_facial_palsy
    "hiv_aids" -> R.string.analyze_group_hiv_aids
    "infection_sepsis" -> R.string.analyze_group_infection_sepsis
    "alcohol_substance" -> R.string.analyze_group_alcohol_substance
    "acne_rosacea" -> R.string.analyze_group_acne_rosacea
    "pigmentary" -> R.string.analyze_group_pigmentary
    "dermatologic_other" -> R.string.analyze_group_dermatologic_other
    "eye_strabismus" -> R.string.analyze_group_eye_strabismus
    "eye_other" -> R.string.analyze_group_eye_other
    "jaundice" -> R.string.analyze_group_jaundice
    "cleft" -> R.string.analyze_group_cleft
    "chromosomal" -> R.string.analyze_group_chromosomal
    "craniofacial_syndrome" -> R.string.analyze_group_craniofacial_syndrome
    else -> null
}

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
