package com.polyphemus.app.stats

import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import com.polyphemus.app.R
import com.polyphemus.core.i18n.localized
import android.graphics.Paint
import android.graphics.Path
import com.polyphemus.core.design.PdfPager
import com.polyphemus.core.design.PdfPager.Companion.M
import com.polyphemus.core.design.PdfPager.Companion.W
import com.polyphemus.core.design.TableColumn
import com.polyphemus.core.model.AdvancedStats
import com.polyphemus.core.model.AgpBin
import com.polyphemus.core.model.ClinicalCuts
import com.polyphemus.core.model.HeatCell
import com.polyphemus.core.model.HeatStat
import com.polyphemus.core.model.EpisodeSummary
import com.polyphemus.core.model.StatsComposite
import com.polyphemus.core.model.SubBands
import com.polyphemus.core.model.TargetRange
import com.polyphemus.core.model.UnitSpace
import androidx.compose.ui.graphics.toArgb
import com.polyphemus.feature.stats.dayLabels
import com.polyphemus.feature.stats.HEATMAP_HOURS
import com.polyphemus.feature.stats.HEAT_CEIL_MGDL
import com.polyphemus.feature.stats.HEAT_FLOOR_MGDL
import com.polyphemus.feature.stats.HEAT_HIGH
import com.polyphemus.feature.stats.HEAT_IN
import com.polyphemus.feature.stats.HEAT_LOW
import com.polyphemus.feature.stats.HEAT_MID_MGDL
import com.polyphemus.feature.stats.heatColor
import androidx.annotation.StringRes
import com.polyphemus.core.model.TwinScan
import com.polyphemus.feature.twin.TWIN_TRAITS
import com.polyphemus.feature.twin.TWIN_VITALS
import com.polyphemus.feature.health.MeasurementTrend
import com.polyphemus.feature.twin.TwinRange
import com.polyphemus.feature.twin.TwinTrend
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import com.polyphemus.feature.health.R as HealthR
import com.polyphemus.feature.stats.R as StatsR
import com.polyphemus.feature.twin.R as TwinR

/** Every BG level is drawn in mg/dL, whatever the active unit space. */
object StatsPdf {
    /** Keys of [TWIN_TRAITS] the measurement store supplies instead; the scan's are mock output. */
    val SCAN_BODY_REPLACED = setOf("weight", "bmi")

    /** [ClinicalCuts.UNAVAILABLE] marks a missing native core; the heatmap is withheld with it. */
    fun write(
        context: Context,
        out: OutputStream,
        c: StatsComposite?,
        cuts: ClinicalCuts,
        scans: List<TwinScan>,
        range: TwinRange,
        series: Map<String, List<Pair<Long, Double>>> = emptyMap(),
        body: List<MeasurementTrend> = emptyList(),
    ) {
        val r = context.localized().resources
        val p = PdfPager(r)

        p.title(r.getString(R.string.app_pdf_title))
        if (c != null) p.glucose(r, c.local, c.targetRange, c.unitSpace, c.window.wire, cuts)
        val now = System.currentTimeMillis()
        val shown = range.of(scans, now)
        val shownSeries = range.ms?.let { span -> series.mapValues { (_, v) -> v.filter { it.first >= now - span } } } ?: series
        val traits = TWIN_TRAITS.filter { it.key !in SCAN_BODY_REPLACED }
        p.scans(r, R.string.app_pdf_sec_body, traits, shown, range, measured = body)
        p.scans(r, R.string.app_pdf_sec_vitals, TWIN_VITALS, shown, range, shownSeries)
        p.disclaimer(r)
        p.finish(out)
    }

    /** Numbers and plots of what [report] holds; [name] is printed as typed, never stored. */
    fun writeReport(
        context: Context,
        out: OutputStream,
        report: HealthReport,
        target: TargetRange,
        unitSpace: UnitSpace,
        cuts: ClinicalCuts,
        name: String?,
        today: LocalDate,
    ) {
        val r = context.localized().resources
        val p = PdfPager(r)
        val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(r.configuration.locales[0])
        val span = r.getString(
            R.string.app_report_range,
            LocalDate.ofEpochDay(report.fromDay).format(dates),
            LocalDate.ofEpochDay(report.toDay).format(dates),
        )
        p.title(r.getString(R.string.app_report_title))
        if (!name.isNullOrBlank()) p.body(name.trim())
        p.body(span)
        p.caption(r.getString(R.string.app_report_generated, today.format(dates)))
        report.glucose?.let {
            p.section(r.getString(R.string.app_report_sec_glucose))
            p.glucose(r, it, target, unitSpace, span, cuts)
        }
        report.measures.forEach { p.measure(r, it) }
        if (report.meds.isNotEmpty()) p.meds(r, report.meds)
        report.meals?.let { p.meals(r, it) }
        report.steps?.let {
            p.section(r.getString(HealthR.string.health_steps))
            p.kv(r.getString(R.string.app_report_per_day), dayMean(r, d(it.mean, 0), it.days))
        }
        p.disclaimer(r)
        p.finish(out)
    }

    private fun PdfPager.disclaimer(r: Resources) {
        gap(12f)
        caption(r.getString(R.string.app_pdf_disclaimer))
    }

    private fun dayMean(r: Resources, value: String, days: Int): String =
        r.getQuantityString(R.plurals.app_report_mean_days, days, value, days)

    private fun withUnit(v: String, unit: String) = if (unit.isEmpty()) v else "$v $unit"

    private fun PdfPager.measure(r: Resources, m: ReportMeasure) {
        val rows = m.series.mapNotNull { s ->
            val sum = s.summary ?: return@mapNotNull null
            val label = withUnit(r.getString(s.labelRes), s.unit.takeIf { it.isNotEmpty() }?.let { "($it)" }.orEmpty())
            listOf(label, "${sum.count}") + listOf(sum.min, sum.max, sum.mean, sum.first, sum.last).map { d(it, s.decimals) }
        }
        if (rows.isEmpty()) return
        val num = { id: Int -> TableColumn(r.getString(id), 1f, numeric = true) }
        val cols = listOf(
            TableColumn("", 2.6f),
            num(R.string.app_report_col_n),
            num(R.string.app_report_col_min),
            num(R.string.app_report_col_max),
            num(R.string.app_report_col_mean),
            num(R.string.app_report_col_first),
            num(R.string.app_report_col_last),
        )
        section(r.getString(m.titleRes), keepWith = 11f * (rows.size + 1) + 8f)
        table(cols, rows)
        m.series.forEach { s ->
            val sum = s.summary ?: return@forEach
            if (s.points.size >= 2) trendRow(r, r.getString(s.labelRes), withUnit(d(sum.last, s.decimals), s.unit), s.points, null)
        }
    }

    private fun PdfPager.meds(r: Resources, meds: List<ReportMed>) {
        val cols = listOf(
            TableColumn(r.getString(HealthR.string.meds_name), 3f),
            TableColumn(r.getString(HealthR.string.meds_dose), 2f),
            TableColumn(r.getString(R.string.app_report_col_taken), 2f, numeric = true),
        )
        val rows = meds.map { m ->
            val scheduled = m.scheduled?.toString() ?: r.getString(HealthR.string.meds_as_needed)
            listOf(m.name, m.dose.orEmpty(), "${m.taken} / $scheduled")
        }
        section(r.getString(HealthR.string.health_meds), keepWith = 11f * (rows.size + 1) + 8f)
        table(cols, rows)
    }

    private fun PdfPager.meals(r: Resources, m: ReportMeals) {
        section(r.getString(R.string.app_nav_meals))
        kv(r.getString(R.string.app_pdf_kv_carbs), dayMean(r, "${d(m.carbsG, 0)} g", m.days))
        m.proteinG?.let { kv(r.getString(R.string.app_report_protein), dayMean(r, "${d(it.mean, 0)} g", it.days)) }
        m.fatG?.let { kv(r.getString(R.string.app_report_fat), dayMean(r, "${d(it.mean, 0)} g", it.days)) }
        m.kcal?.let { kv(r.getString(R.string.app_report_kcal), dayMean(r, "${d(it.mean, 0)} kcal", it.days)) }
    }

    /** [window] names the span in the header: a stats window, or a report's date range. */
    private fun PdfPager.glucose(
        r: Resources,
        s: AdvancedStats,
        target: TargetRange,
        unitSpace: UnitSpace,
        window: String,
        cuts: ClinicalCuts,
    ) {
        val p = this
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        p.body(
            r.getString(
                R.string.app_pdf_header,
                window,
                "${target.lowMgdl}",
                "${target.highMgdl}",
                unitName(r, unitSpace),
                stamp,
            ),
        )
        if (s.isEmpty) {
            p.body(r.getString(StatsR.string.stats_not_enough_history, window))
            return
        }
        p.body(r.getQuantityString(R.plurals.app_pdf_summary, s.nSamples, "${s.nSamples}", d(s.spanMs / 86_400_000.0, 1)))
        p.gap(4f)

        p.section(r.getString(R.string.app_pdf_sec_tir))
        p.tirStrip(s.subBands)
        p.kv(r.getString(R.string.app_pdf_kv_bands), "${pct(s.tbr)}  /  ${pct(s.tir)}  /  ${pct(s.tar)}")
        p.kv(
            r.getString(R.string.app_pdf_kv_very_low, cut("<", s.subBands.veryLowBelow)),
            "${pct(s.subBands.veryLow)}  /  ${pct(s.subBands.low)}",
        )
        p.kv(
            r.getString(R.string.app_pdf_kv_high, cut(">", s.subBands.veryHighAbove)),
            "${pct(s.subBands.high)}  /  ${pct(s.subBands.veryHigh)}",
        )

        p.section(r.getString(R.string.app_pdf_sec_metrics))
        p.kv(r.getString(R.string.app_pdf_kv_mean_bg), "${d(s.meanBg, 0)} mg/dL")
        p.kv(r.getString(R.string.app_pdf_kv_gmi), "${d(s.gmi, 1)} %")
        p.kv("CV / SD", "${d(s.cv, 1)} %  /  ${d(s.sd, 0)} mg/dL")
        p.kv("LBGI / HBGI", "${d(s.lbgi, 1)}  /  ${d(s.hbgi, 1)}")
        p.kv("MAGE", "${d(s.mage, 0)} mg/dL")
        p.kv(r.getString(R.string.app_pdf_kv_gri), d(s.gri, 0))

        if (s.agp.isNotEmpty()) {
            p.section(r.getString(R.string.app_pdf_sec_agp))
            p.caption(r.getString(R.string.app_pdf_cap_agp))
            p.agpChart(r, s.agp, target)
        }

        if (s.tod.any { it.n > 0 }) {
            p.section(r.getString(R.string.app_pdf_sec_tod))
            s.tod.forEach { b ->
                if (b.n > 0) {
                    p.kv(todLabel(r, b.startMin), r.getString(R.string.app_pdf_tod, pct(b.tir), pct(b.tbr), pct(b.tar), "${b.n}"))
                }
            }
        }

        if (s.heatmap.isNotEmpty() && cuts.isUsable) {
            p.section(r.getString(R.string.app_pdf_sec_heat))
            p.caption(r.getString(R.string.app_pdf_cap_heat, d(HEAT_FLOOR_MGDL, 0), d(HEAT_MID_MGDL, 0), d(HEAT_CEIL_MGDL, 0)))
            p.heatLegend()
            HeatStat.entries.forEach { stat ->
                p.heatGrid(r, s.heatmap, stat)
            }
        }

        p.section(r.getString(R.string.app_pdf_sec_variability))
        p.kv("MODD", "${d(s.modd, 0)} mg/dL")
        p.kv("CONGA 1h / 2h / 4h", "${d(s.conga1, 0)} / ${d(s.conga2, 0)} / ${d(s.conga4, 0)} mg/dL")
        p.kv(r.getString(R.string.app_pdf_kv_dtd_sd), "${d(s.dtdSd, 0)} mg/dL")
        p.kv("J-index / M-value", "${d(s.jIndex, 1)}  /  ${d(s.mValue, 1)}")
        p.kv("ADRR", d(s.adrr, 1))
        p.kv(
            "GRADE",
            r.getString(R.string.app_pdf_grade, d(s.grade.grade, 1), pct(s.grade.hypo), pct(s.grade.eu), pct(s.grade.hyper)),
        )

        if (s.histogram.any { it.count > 0 }) {
            p.section(r.getString(R.string.app_pdf_sec_hist))
            p.caption(r.getString(R.string.app_pdf_cap_hist))
            p.histogram(s, target)
        }

        p.section(r.getString(R.string.app_pdf_sec_episodes))
        p.episode(r, r.getString(R.string.app_pdf_ep_hypo, "${target.lowMgdl}"), s.hypoEpisodes, isHypo = true)
        p.episode(r, r.getString(R.string.app_pdf_ep_hyper, "${target.highMgdl}"), s.hyperEpisodes, isHypo = false)
        if (s.hypoEpisodes.count == 0 && s.hyperEpisodes.count == 0) {
            p.caption(r.getString(R.string.app_pdf_cap_no_episodes))
        }

        val hasTx = s.totalCarbs > 0 || s.totalBolus > 0 || s.totalBasal > 0 || s.meanSteps != null
        if (hasTx) {
            p.section(r.getString(R.string.app_pdf_sec_tx))
            if (s.totalCarbs > 0) p.kv(r.getString(R.string.app_pdf_kv_carbs), "${d(s.meanDailyCarbs, 0)} g")
            if (s.totalBolus > 0 || s.totalBasal > 0) p.kv("TDD", r.getString(R.string.app_pdf_u_per_day, d(s.tdd, 1)))
            if (s.totalBasal > 0) p.kv(r.getString(R.string.app_pdf_kv_bolus_basal), d(s.bolusBasalRatio, 2))
            s.meanSteps?.let { p.kv(r.getString(R.string.app_pdf_kv_steps), r.getString(R.string.app_pdf_steps, d(it, 0))) }
            s.mood?.let { p.kv(r.getString(R.string.app_pdf_kv_mood), r.getString(R.string.app_pdf_mood, d(it.mean, 1), "${it.n}")) }
        }
    }

    private fun PdfPager.scans(
        r: Resources,
        @StringRes title: Int,
        trends: List<TwinTrend>,
        scans: List<TwinScan>,
        range: TwinRange,
        series: Map<String, List<Pair<Long, Double>>> = emptyMap(),
        measured: List<MeasurementTrend> = emptyList(),
    ) {
        section(r.getString(title))
        measured.forEach { t ->
            // A pair's change would name only its first value, so none is printed.
            trendRow(r, r.getString(t.labelRes), t.latest, t.points, t.format.takeIf { t.second.isEmpty() })
        }
        val rangeLabel = range.days?.let { r.getString(TwinR.string.twin_range_days, it) } ?: r.getString(TwinR.string.twin_range_all)
        caption(r.getString(R.string.app_pdf_scans, rangeLabel, scans.size))
        if (scans.isEmpty()) {
            body(r.getString(TwinR.string.twin_needs_scans))
            return
        }
        trends.forEach { t ->
            val pts = series[t.key] ?: t.points(scans)
            if (pts.isNotEmpty()) {
                val unit = t.unitText(r)
                trendRow(r, r.getString(t.labelRes), t.format(pts.last().second, unit), pts) { t.format(it, unit) }
            }
        }
    }

    /** Latest value and change since first at left; the series as a line at right. */
    private fun PdfPager.trendRow(
        r: Resources,
        label: String,
        latest: String,
        pts: List<Pair<Long, Double>>,
        delta: ((Double) -> String)?,
    ) {
        val rowH = 30f
        need(rowH)
        val top = y + 4f
        canvas.drawText(label, M, top + 11f, keyP)
        canvas.drawText(latest, W / 2f - 120f, top + 11f, valP)
        if (pts.size >= 2) {
            if (delta != null) {
                val d = pts.last().second - pts.first().second
                val sign = if (d >= 0) "+" else "-"
                canvas.drawText(
                    r.getString(TwinR.string.twin_since_first, sign + delta(abs(d))),
                    W / 2f - 120f, top + 23f, capP,
                )
            }
            spark(pts, W / 2f + 40f, top, W - M, top + rowH - 6f)
        }
        y += rowH
    }

    private fun PdfPager.spark(pts: List<Pair<Long, Double>>, x0: Float, y0: Float, x1: Float, y1: Float) {
        val t0 = pts.first().first.toDouble()
        val t1 = pts.last().first.toDouble().let { if (it == t0) t0 + 1 else it }
        var lo = pts.minOf { it.second }
        var hi = pts.maxOf { it.second }
        if (hi - lo < 1e-9) { lo -= 1; hi += 1 }
        fun x(t: Long) = (x0 + (t - t0) / (t1 - t0) * (x1 - x0)).toFloat()
        fun yy(v: Double) = (y1 - (v - lo) / (hi - lo) * (y1 - y0)).toFloat()
        canvas.drawLine(x0, y1, x1, y1, Paint().apply { color = Color.LTGRAY })
        val path = Path()
        pts.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), yy(v)) else path.lineTo(x(t), yy(v)) }
        val ink = Color.rgb(0x15, 0x65, 0xC0)
        canvas.drawPath(path, Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1.5f; color = ink; isAntiAlias = true })
        val last = pts.last()
        canvas.drawCircle(x(last.first), yy(last.second), 2.5f, Paint().apply { color = ink; isAntiAlias = true })
    }

    private fun PdfPager.tirStrip(b: SubBands) {
        need(26f)
        y += 8f
        val x0 = M; val w = W - 2 * M; val bh = 16f
        val segs = listOf(
            b.veryLow to Color.rgb(0xB7, 0x1C, 0x1C),
            b.low to Color.rgb(0xF5, 0x7C, 0x00),
            b.inRange to Color.rgb(0x2E, 0x7D, 0x32),
            b.high to Color.rgb(0xF9, 0xA8, 0x25),
            b.veryHigh to Color.rgb(0xC6, 0x28, 0x28),
        )
        val total = segs.sumOf { it.first }.takeIf { it > 0 } ?: 1.0
        var x = x0
        val fill = Paint().apply { isAntiAlias = true }
        segs.forEach { (frac, col) ->
            val sw = (frac / total * w).toFloat()
            if (sw > 0) { fill.color = col; canvas.drawRect(x, y, x + sw, y + bh, fill); x += sw }
        }
        y += bh + 2f
    }

    /** An unmeasured cell is outlined, never filled, so a gap cannot read as a value. */
    private fun PdfPager.heatGrid(r: Resources, cells: List<HeatCell>, stat: HeatStat) {
        val labelW = 26f
        val gridW = W - 2 * M - labelW
        val cw = gridW / HEATMAP_HOURS
        val rh = 13f
        val days = dayLabels(r)
        val gh = rh * days.size
        // One need() for caption and grid, so a break cannot land between them.
        need(gh + 40f)
        canvas.drawText(
            r.getString(if (stat == HeatStat.Median) R.string.app_pdf_heat_median else R.string.app_pdf_heat_mean),
            M, y + 10f, capP,
        )
        y += 17f
        val top = y
        val grid = FloatArray(days.size * HEATMAP_HOURS) { Float.NaN }
        for (cell in cells) {
            if (cell.dow in days.indices &&cell.hour in 0 until HEATMAP_HOURS) {
                grid[cell.dow * HEATMAP_HOURS + cell.hour] = cell.value(stat).toFloat()
            }
        }
        val fill = Paint().apply { isAntiAlias = true }
        val outline = Paint().apply { style = Paint.Style.STROKE; color = Color.LTGRAY; isAntiAlias = true }
        for (dRow in days.indices) {
            val ry = top + dRow * rh
            canvas.drawText(days[dRow], M, ry + rh - 3f, axisP)
            for (h in 0 until HEATMAP_HOURS) {
                val cx = M + labelW + h * cw
                val v = grid[dRow * HEATMAP_HOURS + h]
                if (v.isNaN()) {
                    canvas.drawRect(cx + 0.5f, ry + 0.5f, cx + cw - 0.5f, ry + rh - 0.5f, outline)
                } else {
                    fill.color = heatColor(v.toDouble()).toArgb()
                    canvas.drawRect(cx + 0.5f, ry + 0.5f, cx + cw - 0.5f, ry + rh - 0.5f, fill)
                }
            }
        }
        for (h in 0..HEATMAP_HOURS step 3) {
            canvas.drawText(h.toString(), M + labelW + h * cw - 4f, top + gh + 9f, axisP)
        }
        y = top + gh + 14f
    }

    private fun PdfPager.heatLegend() {
        need(26f)
        y += 4f
        val span = HEAT_CEIL_MGDL - HEAT_FLOOR_MGDL
        val x0 = M + 26f
        val w = W - 2 * M - 26f
        val bh = 7f
        val fill = Paint().apply { isAntiAlias = false }
        var px = 0
        while (px < w.toInt()) {
            fill.color = heatColor(HEAT_FLOOR_MGDL + (px / w) * span).toArgb()
            canvas.drawRect(x0 + px, y, x0 + px + 1f, y + bh, fill)
            px++
        }
        listOf(HEAT_FLOOR_MGDL, HEAT_MID_MGDL, HEAT_CEIL_MGDL).forEach { v ->
            val x = x0 + ((v - HEAT_FLOOR_MGDL) / span * w).toFloat()
            canvas.drawText(d(v, 0), (x - 6f).coerceIn(M, W - M - 18f), y + bh + 9f, axisP)
        }
        y += bh + 14f
    }

    private fun PdfPager.agpChart(r: Resources, agp: List<AgpBin>, target: TargetRange) {
        val ch = 170f
        need(ch + 16f)
        y += 6f
        val x0 = M; val w = W - 2 * M; val top = y; val bot = y + ch
        val loBg = 40.0
        val hiBg = maxOf(300.0, ceil(agp.maxOf { it.p95 } / 50.0) * 50.0)
        fun xAt(minute: Int) = x0 + (minute / 1440f) * w
        fun yAt(bg: Double) = (bot - ((bg - loBg) / (hiBg - loBg) * ch)).toFloat().coerceIn(top, bot)

        val bandPaint = Paint().apply { color = Color.rgb(0xE8, 0xF5, 0xE9); isAntiAlias = true }
        canvas.drawRect(x0, yAt(target.highMgdl.toDouble()), x0 + w, yAt(target.lowMgdl.toDouble()), bandPaint)
        canvas.drawRect(x0, top, x0 + w, bot, Paint().apply { style = Paint.Style.STROKE; color = Color.LTGRAY })

        ribbon(agp, ::xAt, ::yAt, { it.p5 }, { it.p95 }, Color.argb(60, 0x42, 0x85, 0xF4))
        ribbon(agp, ::xAt, ::yAt, { it.p25 }, { it.p75 }, Color.argb(110, 0x42, 0x85, 0xF4))
        val med = Path()
        agp.forEachIndexed { i, b ->
            val px = xAt(b.minuteOfDay); val py = yAt(b.p50)
            if (i == 0) med.moveTo(px, py) else med.lineTo(px, py)
        }
        canvas.drawPath(med, Paint().apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.rgb(0x15, 0x65, 0xC0); isAntiAlias = true })

        listOf(loBg, target.lowMgdl.toDouble(), target.highMgdl.toDouble(), hiBg).forEach {
            canvas.drawText(d(it, 0), x0 - 20f, yAt(it) + 3f, axisP)
        }
        listOf(0, 360, 720, 1080, 1440).forEach {
            canvas.drawText(r.getString(R.string.app_pdf_hour_tick, it / 60), xAt(it) - 6f, bot + 11f, axisP)
        }
        y = bot + 16f
    }

    private fun PdfPager.ribbon(
        agp: List<AgpBin>, xAt: (Int) -> Float, yAt: (Double) -> Float,
        lo: (AgpBin) -> Double, hi: (AgpBin) -> Double, color: Int,
    ) {
        if (agp.size < 2) return
        val path = Path()
        path.moveTo(xAt(agp.first().minuteOfDay), yAt(hi(agp.first())))
        agp.forEach { path.lineTo(xAt(it.minuteOfDay), yAt(hi(it))) }
        for (i in agp.indices.reversed()) path.lineTo(xAt(agp[i].minuteOfDay), yAt(lo(agp[i])))
        path.close()
        canvas.drawPath(path, Paint().apply { this.color = color; isAntiAlias = true })
    }

    private fun PdfPager.histogram(s: AdvancedStats, target: TargetRange) {
        val ch = 110f
        need(ch + 18f)
        y += 4f
        val x0 = M; val w = W - 2 * M; val bot = y + ch
        val maxFrac = s.histogram.maxOfOrNull { it.frac }?.takeIf { it > 0 } ?: 1.0
        val bw = w / s.histogram.size
        val fill = Paint().apply { isAntiAlias = true }
        s.histogram.forEachIndexed { i, bin ->
            val mid = (bin.lo + bin.hi) / 2.0
            fill.color = when {
                mid < target.lowMgdl -> Color.rgb(0xF5, 0x7C, 0x00)
                mid > target.highMgdl -> Color.rgb(0xF9, 0xA8, 0x25)
                else -> Color.rgb(0x2E, 0x7D, 0x32)
            }
            val bh = (bin.frac / maxFrac * ch).toFloat()
            val bx = x0 + i * bw
            canvas.drawRect(bx, bot - bh, bx + bw - 1f, bot, fill)
        }
        canvas.drawText("40", x0, bot + 11f, axisP)
        canvas.drawText("400 mg/dL", x0 + w - 46f, bot + 11f, axisP)
        y = bot + 16f
    }

    private fun PdfPager.episode(r: Resources, label: String, e: EpisodeSummary, isHypo: Boolean) {
        need(16f)
        y += 15f
        canvas.drawText(label, M, y, keyP)
        val v = if (e.count == 0) {
            r.getString(R.string.app_pdf_ep_none)
        } else {
            r.getString(
                R.string.app_pdf_ep_value,
                "${e.count}",
                durMin(r, e.meanDurationMs),
                r.getString(if (isHypo) R.string.app_pdf_nadir else R.string.app_pdf_peak),
                d(e.meanExtreme, 0),
                d(e.worstExtreme, 0),
            )
        }
        canvas.drawText(v, W / 2f - 60f, y, valP)
    }

    private fun todLabel(r: Resources, startMin: Int): String = r.getString(
        when (startMin) {
            0 -> R.string.app_pdf_tod_night
            360 -> R.string.app_pdf_tod_morning
            720 -> R.string.app_pdf_tod_afternoon
            else -> R.string.app_pdf_tod_evening
        },
    )

    private fun durMin(r: Resources, ms: Double): String {
        val min = (ms / 60_000.0).toInt()
        return if (min >= 60) {
            r.getString(R.string.app_pdf_dur_hm, min / 60, (min % 60).toString().padStart(2, '0'))
        } else {
            r.getString(R.string.app_pdf_dur_m, min)
        }
    }

    private fun unitName(r: Resources, u: UnitSpace): String = when (u) {
        UnitSpace.MgDl -> "mg/dL"
        UnitSpace.MmolL -> "mmol/L"
        UnitSpace.Kovatchev -> r.getString(R.string.app_pdf_unit_kovatchev)
    }

    private fun cut(sign: String, mgdl: Double): String = if (mgdl > 0) " $sign${d(mgdl, 0)}" else ""

    private fun pct(frac: Double): String = "${d(frac * 100, 1)}%"
    private fun d(v: Double, dp: Int): String = String.format(Locale.US, "%.${dp}f", v)
}
