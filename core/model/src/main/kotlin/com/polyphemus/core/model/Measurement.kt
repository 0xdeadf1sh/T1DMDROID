package com.polyphemus.core.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** display = canonical * [factor] + [offset]; presentation only, never written back. */
class MeasureUnit(
    val key: String,
    val symbol: String,
    val factor: Double,
    val offset: Double,
    val decimals: Int,
) {
    fun fromCanonical(v: Double): Double = v * factor + offset

    fun toCanonical(v: Double): Double = (v - offset) / factor

    fun format(canonical: Double): String = "%.${decimals}f".format(Locale.ROOT, fromCanonical(canonical))
}

object MeasureUnits {
    /** Exact by definition (international yard and pound, 1959). */
    const val KG_PER_LB = 0.45359237

    /** IFCC mmol/mol = (NGSP % - 2.15) x 10.929. */
    const val IFCC_PER_NGSP = 10.929
    const val NGSP_ZERO = 2.15

    /** mg/dL per mmol/L; cholesterol and triglycerides differ by molar mass. */
    const val CHOL_MGDL_PER_MMOL = 38.67
    const val TG_MGDL_PER_MMOL = 88.57

    private val DEG = Char(0xB0)

    val KG = MeasureUnit("kg", "kg", 1.0, 0.0, 1)
    val LB = MeasureUnit("lb", "lb", 1.0 / KG_PER_LB, 0.0, 1)
    val MMHG = MeasureUnit("mmHg", "mmHg", 1.0, 0.0, 0)
    val BPM = MeasureUnit("bpm", "bpm", 1.0, 0.0, 0)
    val PER_MIN = MeasureUnit("per_min", "/min", 1.0, 0.0, 0)
    val MINUTES = MeasureUnit("min", "min", 1.0, 0.0, 0)
    val HOURS = MeasureUnit("h", "h", 1.0 / 60.0, 0.0, 1)
    val CELSIUS = MeasureUnit("C", "${DEG}C", 1.0, 0.0, 1)
    val FAHRENHEIT = MeasureUnit("F", "${DEG}F", 9.0 / 5.0, 32.0, 1)
    val PERCENT = MeasureUnit("pct", "%", 1.0, 0.0, 0)
    val KETONE_MMOL = MeasureUnit("mmol_l", "mmol/L", 1.0, 0.0, 1)
    val HBA1C_PCT = MeasureUnit("pct", "%", 1.0, 0.0, 1)
    val HBA1C_IFCC = MeasureUnit("mmol_mol", "mmol/mol", IFCC_PER_NGSP, -NGSP_ZERO * IFCC_PER_NGSP, 0)
    val LIPID_MMOL = MeasureUnit("mmol_l", "mmol/L", 1.0, 0.0, 2)
    val CHOL_MGDL = MeasureUnit("mg_dl", "mg/dL", CHOL_MGDL_PER_MMOL, 0.0, 0)
    val TG_MGDL = MeasureUnit("mg_dl", "mg/dL", TG_MGDL_PER_MMOL, 0.0, 0)
    val MG = MeasureUnit("mg", "mg", 1.0, 0.0, 0)
    val GRAMS = MeasureUnit("g", "g", 1.0, 0.0, 1)

    /** An input only: the alcohol form's strength, turned into grams by ethanolGrams. */
    val ABV = MeasureUnit("abv", "%", 1.0, 0.0, 1)
}

/** How a type's entry form is laid out. */
enum class MeasurementForm { SINGLE, BLOOD_PRESSURE, SLEEP, ALCOHOL }

/** Why an entry was refused; a typo guard, never a clinical judgement. */
enum class MeasurementRefusal { NOT_FINITE, OUT_OF_RANGE, SECOND_OUT_OF_RANGE, SECOND_MISSING, BP_ORDER }

/** The one definition of each type. [key] is stored; ranges are in [canonical] units. */
enum class MeasurementType(
    val key: String,
    val canonical: MeasureUnit,
    val display: List<MeasureUnit>,
    val range: ClosedFloatingPointRange<Double>,
    val range2: ClosedFloatingPointRange<Double>? = null,
    val form: MeasurementForm = MeasurementForm.SINGLE,
) {
    WEIGHT("weight", MeasureUnits.KG, listOf(MeasureUnits.KG, MeasureUnits.LB), 20.0..400.0),
    BLOOD_PRESSURE(
        "blood_pressure", MeasureUnits.MMHG, listOf(MeasureUnits.MMHG), 50.0..260.0, 20.0..180.0,
        MeasurementForm.BLOOD_PRESSURE,
    ),
    PULSE("pulse", MeasureUnits.BPM, listOf(MeasureUnits.BPM), 20.0..250.0),
    RESTING_HR("resting_hr", MeasureUnits.BPM, listOf(MeasureUnits.BPM), 20.0..200.0),
    RESPIRATION("respiration", MeasureUnits.PER_MIN, listOf(MeasureUnits.PER_MIN), 4.0..60.0),
    SLEEP("sleep", MeasureUnits.MINUTES, listOf(MeasureUnits.HOURS), 1.0..1200.0, form = MeasurementForm.SLEEP),
    TEMPERATURE(
        "temperature", MeasureUnits.CELSIUS, listOf(MeasureUnits.CELSIUS, MeasureUnits.FAHRENHEIT), 30.0..45.0,
    ),
    SPO2("spo2", MeasureUnits.PERCENT, listOf(MeasureUnits.PERCENT), 50.0..100.0),
    KETONE("ketone", MeasureUnits.KETONE_MMOL, listOf(MeasureUnits.KETONE_MMOL), 0.0..10.0),
    HBA1C("hba1c", MeasureUnits.HBA1C_PCT, listOf(MeasureUnits.HBA1C_PCT, MeasureUnits.HBA1C_IFCC), 3.0..20.0),
    CHOL_TOTAL(
        "chol_total", MeasureUnits.LIPID_MMOL, listOf(MeasureUnits.LIPID_MMOL, MeasureUnits.CHOL_MGDL), 1.0..20.0,
    ),
    LDL("ldl", MeasureUnits.LIPID_MMOL, listOf(MeasureUnits.LIPID_MMOL, MeasureUnits.CHOL_MGDL), 0.1..15.0),
    HDL("hdl", MeasureUnits.LIPID_MMOL, listOf(MeasureUnits.LIPID_MMOL, MeasureUnits.CHOL_MGDL), 0.1..5.0),
    TRIGLYCERIDES(
        "triglycerides", MeasureUnits.LIPID_MMOL, listOf(MeasureUnits.LIPID_MMOL, MeasureUnits.TG_MGDL), 0.1..60.0,
    ),
    CAFFEINE("caffeine", MeasureUnits.MG, listOf(MeasureUnits.MG), 1.0..2000.0),
    ALCOHOL("alcohol", MeasureUnits.GRAMS, listOf(MeasureUnits.GRAMS), 1.0..500.0, form = MeasurementForm.ALCOHOL),
    ;

    val usesValue2: Boolean get() = range2 != null

    /** A stored key that matches no display unit falls back to the default. */
    fun unit(key: String?): MeasureUnit = display.firstOrNull { it.key == key } ?: display.first()

    /** Null when the canonical pair may be stored. */
    fun refusal(value: Double, value2: Double?): MeasurementRefusal? {
        if (!value.isFinite() || (value2 != null && !value2.isFinite())) return MeasurementRefusal.NOT_FINITE
        if (value !in range) return MeasurementRefusal.OUT_OF_RANGE
        val r2 = range2 ?: return null
        if (value2 == null) return MeasurementRefusal.SECOND_MISSING
        if (value2 !in r2) return MeasurementRefusal.SECOND_OUT_OF_RANGE
        if (this == BLOOD_PRESSURE && value2 >= value) return MeasurementRefusal.BP_ORDER
        return null
    }

    companion object {
        private val BY_KEY = entries.associateBy { it.key }

        fun forKey(key: String): MeasurementType? = BY_KEY[key]

        /** Density of ethanol at 20 C, g/mL. */
        const val ETHANOL_G_PER_ML = 0.789

        val ABV_RANGE = 0.1..100.0

        fun ethanolGrams(volumeMl: Double, abvPct: Double): Double = volumeMl * abvPct / 100.0 * ETHANOL_G_PER_ML

        /** Null without a usable height or weight: withheld, never guessed. */
        fun bmi(weightKg: Double, heightCm: Double?): Double? {
            if (heightCm == null || !heightCm.isFinite() || heightCm <= 0.0 || !weightKg.isFinite()) return null
            val m = heightCm / 100.0
            return weightKg / (m * m)
        }

        /** Bed: last [bed] wall time before wake; zone rules settle midnight and DST. */
        fun sleepSpan(wakeDate: LocalDate, wake: LocalTime, bed: LocalTime, zone: ZoneId): Pair<Long, Long> {
            val wakeAt = ZonedDateTime.of(wakeDate, wake, zone)
            var bedAt = ZonedDateTime.of(wakeDate, bed, zone)
            if (!bedAt.isBefore(wakeAt)) bedAt = ZonedDateTime.of(wakeDate.minusDays(1), bed, zone)
            return bedAt.toInstant().toEpochMilli() to wakeAt.toInstant().toEpochMilli()
        }

        fun minutesBetween(fromMs: Long, toMs: Long): Double = (toMs - fromMs) / 60_000.0

        /** East-positive UTC offset at [ms] (SPEC invariants §2). */
        fun tzOffsetMin(ms: Long, zone: ZoneId): Int = zone.rules.getOffset(Instant.ofEpochMilli(ms)).totalSeconds / 60
    }
}

/** Raw TEXT in storage: a source a later build adds stays readable. */
object MeasurementSource {
    const val MANUAL = "manual"
    const val CAMERA = "camera"
}

/** [type] is raw, so a newer build's type survives a restore. Blank [clientId]: minted on insert */
data class Measurement(
    val id: Long,
    val type: String,
    val tsMs: Long,
    val tzOffsetMin: Int,
    val value: Double,
    val value2: Double?,
    val note: String?,
    val source: String,
    val updatedAtMs: Long,
    val clientId: String = "",
) {
    val kind: MeasurementType? get() = MeasurementType.forKey(type)
}
