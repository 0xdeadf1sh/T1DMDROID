package com.polyphemus.feature.health

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.hapticClickable
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationPlan
import kotlinx.coroutines.delay
import java.time.ZoneId

@StringRes
fun MeasurementType.labelRes(): Int = when (this) {
    MeasurementType.WEIGHT -> R.string.health_weight
    MeasurementType.BLOOD_PRESSURE -> R.string.health_blood_pressure
    MeasurementType.PULSE -> R.string.health_pulse
    MeasurementType.RESTING_HR -> R.string.health_resting_hr
    MeasurementType.RESPIRATION -> R.string.health_respiration
    MeasurementType.SLEEP -> R.string.health_sleep
    MeasurementType.TEMPERATURE -> R.string.health_temperature
    MeasurementType.SPO2 -> R.string.health_spo2
    MeasurementType.KETONE -> R.string.health_ketone
    MeasurementType.HBA1C -> R.string.health_hba1c
    MeasurementType.CHOL_TOTAL -> R.string.health_chol_total
    MeasurementType.LDL -> R.string.health_ldl
    MeasurementType.HDL -> R.string.health_hdl
    MeasurementType.TRIGLYCERIDES -> R.string.health_triglycerides
    MeasurementType.CAFFEINE -> R.string.health_caffeine
    MeasurementType.ALCOHOL -> R.string.health_alcohol
}

@Composable
internal fun ageText(tsMs: Long, nowMs: Long): String {
    val (bucket, n) = ageOf(tsMs, nowMs)
    return when (bucket) {
        0 -> stringResource(R.string.health_age_now)
        1 -> stringResource(R.string.health_age_min, n.toInt())
        2 -> stringResource(R.string.health_age_h, n.toInt())
        else -> stringResource(R.string.health_age_d, n.toInt())
    }
}

@Composable
internal fun rememberNowMs(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000L)
            value = System.currentTimeMillis()
        }
    }
    return now
}

@Composable
internal fun Modifier.healthCard(): Modifier {
    val cs = MaterialTheme.colorScheme
    return fillMaxWidth()
        .border(1.dp, cs.primary.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
        .background(cs.surface.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
        .padding(12.dp)
}

/** "BMI 22.9", or null: no BMI is shown without a height the user set. */
@Composable
internal fun bmiText(weightKg: Double, heightCm: Double?): String? =
    MeasurementType.bmi(weightKg, heightCm)?.let { stringResource(R.string.health_bmi_value, fmtBmi(it)) }

const val BMI_DECIMALS = 1

internal fun fmtBmi(v: Double): String = "%.${BMI_DECIMALS}f".format(java.util.Locale.ROOT, v)

/** One row per tracker, medications first; [units] maps a type key to its display unit key. */
@Composable
fun HealthScreen(
    latest: List<Measurement>,
    units: Map<String, String>,
    heightCm: Double?,
    meds: List<Medication>,
    onOpen: (MeasurementType) -> Unit,
    onOpenMeds: () -> Unit,
    modifier: Modifier = Modifier,
    types: List<MeasurementType> = MeasurementType.entries,
    showMeds: Boolean = true,
) {
    val byType = remember(latest) { latest.associateBy { it.type } }
    val now = rememberNowMs()
    val cs = MaterialTheme.colorScheme
    val zone = remember { ZoneId.systemDefault() }
    val next = meds.mapNotNull { MedicationPlan.nextDue(it, now, zone) }.minByOrNull { it.atMs }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showMeds) item(key = "meds") {
            Row(
                Modifier.hapticClickable(HapticEvent.NavSwitch, onClick = onOpenMeds).healthCard(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.health_meds),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                )
                Text(
                    next?.let { stringResource(R.string.meds_next, it.local.format(DAY_TIME)) }
                        ?: stringResource(R.string.health_none).takeIf { meds.none { it.active } }.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
        items(types, key = { it.key }) { type ->
            val row = byType[type.key]
            val unit = type.unit(units[type.key])
            Row(
                Modifier
                    .hapticClickable(HapticEvent.NavSwitch) { onOpen(type) }
                    .healthCard(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(type.labelRes()),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                )
                if (row != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            "${formatValue(row, unit)} ${unit.symbol}",
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface,
                        )
                        val bmi = if (type == MeasurementType.WEIGHT) bmiText(row.value, heightCm) else null
                        Text(
                            listOfNotNull(bmi, ageText(row.tsMs, now)).joinToString(" | "),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.health_none),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
