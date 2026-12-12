package com.polyphemus.core.model

/** Carbs feed as Ra rate summing to total; insulin PK ACTION, not IOB; exercise carb-EQUIVALENT. */

enum class CurveKind { CARB, INSULIN, EXERCISE }

/** values sum to total over the event: Ra grams for carbs, PK action-units for insulin. */
data class CurveEvent(
    val startMs: Long,
    val stepMs: Long,
    val kind: CurveKind,
    val total: Double,
    val values: List<Double>,
    /** This dose for an events-layout model, onset [startMs]; null ⇒ that model never sees it. */
    val point: PointDose? = null,
)

enum class PointKind { CARB, BOLUS, BASAL }

/** One dose at its onset: a carb's [gi], or an insulin's [peakMin] and [durH]; the rest 0. */
data class PointDose(
    val kind: PointKind,
    val amount: Double,
    val gi: Double,
    val peakMin: Double,
    val durH: Double,
)

/** A logged row as stored, null where it stores nothing; [customCurve] is absolute per step. */
data class DoseRecord(
    val startMs: Long,
    val kind: PointKind,
    val amount: Double,
    val gi: Double?,
    val k: Double?,
    /** Minutes. */
    val theta: Double?,
    val kaPerHour: Double?,
    val kePerHour: Double?,
    val durationMin: Double,
    val customCurve: List<Double>?,
)

/** durationMin is the Bateman action window; each occurrence expands to Bateman. */
data class BasalDoseSpec(
    val timeOfDayMin: Int,
    val doseU: Double,
    val durationMin: Double,
    val kaPerHour: Double,
    val kePerHour: Double,
)

/** [tzOffsetMin] maps epoch-ms to the local midnight [BasalDoseSpec.timeOfDayMin] measures from. */
data class BasalSchedule(
    val tzOffsetMin: Int,
    val doses: List<BasalDoseSpec>,
)

/** SPEC/invariants.md §5: [RapidGamma] is a dose-scaled gamma, [BasalBateman] a Bateman. */
enum class InsulinFamily { RapidGamma, BasalBateman }

/** label keys a preset's identity. Rapid fields are 0 on a basal, basal fields 0 on a rapid. */
data class InsulinPresetSpec(
    val family: InsulinFamily,
    val label: String,
    val gammaK: Double,
    /** Minutes, at 5 U. */
    val gammaTheta: Double,
    /** Hours, at 5 U. */
    val diaBaseHours: Double,
    val kaPerHour: Double,
    val kePerHour: Double,
    /** Minutes. */
    val actionMin: Double,
    val citation: String,
)

/** A rapid bolus's gamma for one dose; [theta] and [durationMin] in minutes. */
data class BolusPk(val k: Double, val theta: Double, val durationMin: Double)
