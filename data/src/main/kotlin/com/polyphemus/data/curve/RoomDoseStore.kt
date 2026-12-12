package com.polyphemus.data.curve

import com.polyphemus.core.model.BasalDoseSpec
import com.polyphemus.core.model.BasalSchedule
import com.polyphemus.core.model.CurveEvent
import com.polyphemus.core.model.CurveKind
import com.polyphemus.core.model.DoseRecord
import com.polyphemus.core.model.InsulinFamily
import com.polyphemus.core.model.PointKind
import com.polyphemus.data.db.BasalScheduleDao
import com.polyphemus.data.db.DoseKind
import com.polyphemus.data.db.BasalScheduleEntity
import com.polyphemus.data.db.LoggedDoseDao
import com.polyphemus.data.db.LoggedDoseEntity
import com.polyphemus.data.db.LoggedMealDao
import com.polyphemus.data.db.LoggedMealEntity
import com.polyphemus.data.db.toDoubleList

/** Curve params per row (stable across presets). Window keys tsMs; caller pads for acting tail. */
class RoomDoseStore(
    private val engine: CurveEngine,
    private val loggedDoses: LoggedDoseDao,
    private val loggedMeals: LoggedMealDao,
    private val basalSchedules: BasalScheduleDao,
) : DoseStore {

    override suspend fun carbEvents(fromMs: Long, toMs: Long): List<CurveEvent> =
        loggedMeals.inRange(fromMs, toMs).map { it.toCurveEvent() }

    override suspend fun insulinEvents(fromMs: Long, toMs: Long): List<CurveEvent> =
        loggedDoses.inRange(fromMs, toMs).filter { it.kind == DoseKind.BOLUS }.map { it.toCurveEvent() }

    override suspend fun basalInjectionEvents(fromMs: Long, toMs: Long): List<CurveEvent> =
        loggedDoses.inRange(fromMs, toMs).filter { it.kind == DoseKind.BASAL }.map { it.toCurveEvent() }

    /** One window read for both halves; filter keeps order, matching each half to its call. */
    override suspend fun insulinAndBasalInjectionEvents(
        fromMs: Long,
        toMs: Long,
    ): Pair<List<CurveEvent>, List<CurveEvent>> {
        val rows = loggedDoses.inRange(fromMs, toMs)
        return rows.filter { it.kind == DoseKind.BOLUS }.map { it.toCurveEvent() } to
            rows.filter { it.kind == DoseKind.BASAL }.map { it.toCurveEvent() }
    }

    /** Rows in `[fromMs, toMs]`, curves resolved once. */
    suspend fun snapshot(fromMs: Long, toMs: Long): DoseSnapshot {
        val doses = loggedDoses.inRange(fromMs, toMs)
        return DoseSnapshot(
            meals = loggedMeals.inRange(fromMs, toMs).map { DoseSnapshot.Logged(it.tsMs, it.loggedAtMs, it.toCurveEvent()) },
            boluses = doses.filter { it.kind == DoseKind.BOLUS }
                .map { DoseSnapshot.Logged(it.tsMs, it.loggedAtMs, it.toCurveEvent()) },
            basalInjections = doses.filter { it.kind == DoseKind.BASAL }
                .map { DoseSnapshot.Logged(it.tsMs, it.loggedAtMs, it.toCurveEvent()) },
            schedule = activeBasalSchedule(),
        )
    }

    override suspend fun activeBasalSchedule(): BasalSchedule? {
        val rows = basalSchedules.activeDoses()
        if (rows.isEmpty()) return null
        return rows.toSchedule()
    }

    private suspend fun LoggedMealEntity.toCurveEvent(): CurveEvent {
        val values = customCurve?.toDoubleList()
            ?: engine.gamma(
                grams,
                k ?: CurveEngine.Presets.carbGammaForGi(gi ?: DEFAULT_GI).first,
                theta ?: CurveEngine.Presets.carbGammaForGi(gi ?: DEFAULT_GI).second,
                durationMin,
            ).asList()
        val record = DoseRecord(tsMs, PointKind.CARB, grams, gi, k, theta, null, null, durationMin, null)
        return CurveEvent(tsMs, CurveEngine.STEP_MS, CurveKind.CARB, grams, values, engine.pointDose(record))
    }

    private suspend fun LoggedDoseEntity.toCurveEvent(): CurveEvent {
        val stored = customCurve?.toDoubleList()
        val values = stored
            ?: when (kind) {
                DoseKind.BOLUS -> if (k != null && theta != null) {
                    engine.gamma(units, k, theta, durationMin).asList()
                } else {
                    engine.presetCurve(units, engine.defaultPreset(InsulinFamily.RapidGamma)).asList()
                }
                DoseKind.BASAL -> if (kaPerHour != null && kePerHour != null) {
                    engine.bateman(units, durationMin, kaPerHour, kePerHour).asList()
                } else {
                    engine.presetCurve(units, engine.defaultPreset(InsulinFamily.BasalBateman)).asList()
                }
            }
        val pointKind = if (kind == DoseKind.BASAL) PointKind.BASAL else PointKind.BOLUS
        val record = DoseRecord(tsMs, pointKind, units, null, k, theta, kaPerHour, kePerHour, durationMin, stored)
        return CurveEvent(tsMs, CurveEngine.STEP_MS, CurveKind.INSULIN, units, values, engine.pointDose(record))
    }

    private fun List<BasalScheduleEntity>.toSchedule(): BasalSchedule = BasalSchedule(
        tzOffsetMin = first().tzOffsetMin,
        doses = map {
            BasalDoseSpec(
                timeOfDayMin = it.timeOfDayMin,
                doseU = it.doseU,
                durationMin = it.durationMin,
                kaPerHour = it.kaPerHour,
                kePerHour = it.kePerHour,
            )
        },
    )

    private companion object {
        /** Medium GI. */
        const val DEFAULT_GI: Double = 50.0
    }
}
