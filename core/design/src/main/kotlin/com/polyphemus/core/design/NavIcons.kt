package com.polyphemus.core.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.polyphemus.core.model.CurveKind
import com.polyphemus.core.model.TwinVital

/** Geometry, not just colour, re-derived per theme; glyphs drawn white, tinted via ContentColor. */
enum class IconStyle { TRON, UMBRELLA, KITTY }

fun iconStyleForTheme(themeId: String?): IconStyle = when (themeId) {
    ThemeIds.UMBRELLA -> IconStyle.UMBRELLA
    ThemeIds.HELLO_KITTY -> IconStyle.KITTY
    else -> IconStyle.TRON
}

private data class Geo(
    val stroke: Boolean,
    val strokeWidth: Float,
    val cap: StrokeCap,
    val join: StrokeJoin,
)

private fun geo(style: IconStyle): Geo = when (style) {
    IconStyle.TRON -> Geo(stroke = true, strokeWidth = 1.5f, cap = StrokeCap.Butt, join = StrokeJoin.Miter)
    IconStyle.UMBRELLA -> Geo(stroke = false, strokeWidth = 0f, cap = StrokeCap.Square, join = StrokeJoin.Miter)
    IconStyle.KITTY -> Geo(stroke = true, strokeWidth = 2.3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
}

/** Every glyph must be a CLOSED shape, so it reads filled and stroked alike. */
private fun glyph(name: String, style: IconStyle, body: PathBuilder.() -> Unit): ImageVector {
    val g = geo(style)
    val white = SolidColor(Color.White)
    return ImageVector.Builder(
        name = "polyphemus_${name}_${style.name.lowercase()}",
        defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f,
    ).apply {
        if (g.stroke) {
            path(
                stroke = white,
                strokeLineWidth = g.strokeWidth,
                strokeLineCap = g.cap,
                strokeLineJoin = g.join,
                pathBuilder = body,
            )
        } else {
            path(fill = white, pathBuilder = body)
        }
    }.build()
}

private fun twin(s: IconStyle) = glyph("twin", s) { // an eye
    // Pupil wound opposite the almond, so NonZero fill knocks it out as a hole.
    moveTo(2f, 12f); curveTo(6f, 5f, 18f, 5f, 22f, 12f)
    curveTo(18f, 19f, 6f, 19f, 2f, 12f); close()
    moveTo(12f, 8.5f); arcTo(3.5f, 3.5f, 0f, true, false, 12.01f, 8.5f); close()
}

private fun analyze(s: IconStyle) = glyph("analyze", s) { // a padlock: shackle, body, keyhole
    moveTo(7.5f, 11f); lineTo(7.5f, 7.5f); arcTo(4.5f, 4.5f, 0f, false, true, 16.5f, 7.5f)
    lineTo(16.5f, 11f); lineTo(15f, 11f); lineTo(15f, 7.5f); arcTo(3f, 3f, 0f, false, false, 9f, 7.5f)
    lineTo(9f, 11f); close()
    moveTo(5f, 11f); lineTo(19f, 11f); lineTo(19f, 21f); lineTo(5f, 21f); close()
    moveTo(12f, 14.5f); arcTo(1.5f, 1.5f, 0f, true, false, 12.01f, 14.5f); close()
}

/** The encrypted-analysis entry's icon. */
fun analyzeIcon(style: IconStyle): ImageVector = analyze(style)

private fun captures(s: IconStyle) = glyph("captures", s) { // a 2x2 grid of tiles
    moveTo(4f, 4f); lineTo(11f, 4f); lineTo(11f, 11f); lineTo(4f, 11f); close()
    moveTo(13f, 4f); lineTo(20f, 4f); lineTo(20f, 11f); lineTo(13f, 11f); close()
    moveTo(4f, 13f); lineTo(11f, 13f); lineTo(11f, 20f); lineTo(4f, 20f); close()
    moveTo(13f, 13f); lineTo(20f, 13f); lineTo(20f, 20f); lineTo(13f, 20f); close()
}

/** The captured-photos gallery's icon. */
fun capturesIcon(style: IconStyle): ImageVector = captures(style)

/** The stored reports' icon. */
fun reportsIcon(style: IconStyle): ImageVector = reports(style)

private fun reports(s: IconStyle) = glyph("reports", s) { // a sheet with a rising line
    moveTo(5f, 3f); lineTo(19f, 3f); lineTo(19f, 21f); lineTo(5f, 21f); close()
    moveTo(8f, 16f); lineTo(11f, 12f); lineTo(13f, 14f); lineTo(16f, 8f)
    lineTo(16f, 10.5f); lineTo(13.3f, 16.2f); lineTo(11.2f, 14.2f); lineTo(8f, 18.2f); close()
}

private fun dashboard(s: IconStyle) = glyph("bg", s) { // a droplet
    moveTo(12f, 3f); curveTo(16f, 9f, 18f, 12f, 18f, 15f)
    arcTo(6f, 6f, 0f, true, true, 6f, 15f)
    curveTo(6f, 12f, 8f, 9f, 12f, 3f); close()
}

private fun clock(s: IconStyle) = glyph("clock", s) { // a ring
    moveTo(12f, 3f); arcTo(9f, 9f, 0f, true, true, 11.99f, 3f); close()
    moveTo(12f, 7f); arcTo(5f, 5f, 0f, true, false, 12.01f, 7f); close()
}

private fun stats(s: IconStyle) = glyph("stats", s) { // three bars
    moveTo(4f, 13f); lineTo(8f, 13f); lineTo(8f, 20f); lineTo(4f, 20f); close()
    moveTo(10f, 8f); lineTo(14f, 8f); lineTo(14f, 20f); lineTo(10f, 20f); close()
    moveTo(16f, 4f); lineTo(20f, 4f); lineTo(20f, 20f); lineTo(16f, 20f); close()
}

private fun models(s: IconStyle) = glyph("models", s) { // hexagon node
    moveTo(12f, 3f); lineTo(20f, 7.5f); lineTo(20f, 16.5f); lineTo(12f, 21f)
    lineTo(4f, 16.5f); lineTo(4f, 7.5f); close()
}

private fun meals(s: IconStyle) = glyph("meals", s) { // plate ring
    moveTo(12f, 4f); arcTo(8f, 8f, 0f, true, true, 11.99f, 4f); close()
    moveTo(12f, 8f); arcTo(4f, 4f, 0f, true, false, 12.01f, 8f); close()
}

private fun insulin(s: IconStyle) = glyph("insulin", s) { // a syringe, diagonal
    moveTo(4f, 18f); lineTo(6f, 20f); lineTo(16f, 10f); lineTo(14f, 8f); close()
    moveTo(15f, 5f); lineTo(19f, 9f); lineTo(17f, 11f); lineTo(13f, 7f); close()
}

private fun cgm(s: IconStyle) = glyph("cgm", s) { // a sensor disc and a broadcast tick
    moveTo(12f, 5f); arcTo(6f, 6f, 0f, true, true, 11.99f, 5f); close()
    moveTo(12f, 9f); arcTo(2f, 2f, 0f, true, false, 12.01f, 9f); close()
    moveTo(17.5f, 3.5f); lineTo(20.5f, 3.5f); lineTo(20.5f, 4.5f); lineTo(17.5f, 4.5f); close()
    moveTo(19.5f, 3.5f); lineTo(20.5f, 3.5f); lineTo(20.5f, 6.5f); lineTo(19.5f, 6.5f); close()
}

private fun security(s: IconStyle) = glyph("link", s) { // two chain links: route is the link panel
    chainLink(0f, 0f)
    chainLink(6.364f, -6.364f)
}

// A 45-degree stadium ring; its hole is wound opposite, so NonZero fill knocks it out.
private fun PathBuilder.chainLink(dx: Float, dy: Float) {
    moveTo(9.808f + dx, 19.0004f + dy); lineTo(12.6364f + dx, 16.1719f + dy)
    arcTo(3.4f, 3.4f, 0f, false, false, 7.8281f + dx, 11.3636f + dy)
    lineTo(4.9996f + dx, 14.192f + dy)
    arcTo(3.4f, 3.4f, 0f, false, false, 9.808f + dx, 19.0004f + dy); close()
    moveTo(8.818f + dx, 18.0104f + dy)
    arcTo(2f, 2f, 0f, false, true, 5.9896f + dx, 15.182f + dy)
    lineTo(8.818f + dx, 12.3536f + dy)
    arcTo(2f, 2f, 0f, false, true, 11.6464f + dx, 15.182f + dy); close()
}

private fun exercise(s: IconStyle) = glyph("exercise", s) { // a runner
    moveTo(14.5f, 2.5f); arcTo(2.5f, 2.5f, 0f, true, true, 14.49f, 2.5f); close()
    // Torso, arm, legs as ONE non-self-intersecting polygon; stride tells it from heart at 28 dp.
    moveTo(13f, 8f); lineTo(17.5f, 10.5f); lineTo(16.5f, 12.5f); lineTo(13.5f, 11f)
    lineTo(12.5f, 14f); lineTo(15f, 16.5f); lineTo(15f, 21.5f); lineTo(12.8f, 21.5f)
    lineTo(12.8f, 17.5f); lineTo(9f, 14.5f); lineTo(6.5f, 20.5f); lineTo(4.5f, 19.5f)
    lineTo(8f, 11.5f); close()
}

private fun settings(s: IconStyle) = glyph("settings", s) { // a gear
    moveTo(12f, 3f); lineTo(15f, 5f); lineTo(19f, 5f); lineTo(19f, 9f); lineTo(21f, 12f)
    lineTo(19f, 15f); lineTo(19f, 19f); lineTo(15f, 19f); lineTo(12f, 21f); lineTo(9f, 19f)
    lineTo(5f, 19f); lineTo(5f, 15f); lineTo(3f, 12f); lineTo(5f, 9f); lineTo(5f, 5f)
    lineTo(9f, 5f); close()
    moveTo(12f, 9f); arcTo(3f, 3f, 0f, true, false, 12.01f, 9f); close()
}

private fun logs(s: IconStyle) = glyph("logs", s) { // a bulleted list
    moveTo(4f, 5.5f); lineTo(7f, 5.5f); lineTo(7f, 8.5f); lineTo(4f, 8.5f); close()
    moveTo(9.5f, 6f); lineTo(20f, 6f); lineTo(20f, 8f); lineTo(9.5f, 8f); close()
    moveTo(4f, 10.5f); lineTo(7f, 10.5f); lineTo(7f, 13.5f); lineTo(4f, 13.5f); close()
    moveTo(9.5f, 11f); lineTo(20f, 11f); lineTo(20f, 13f); lineTo(9.5f, 13f); close()
    moveTo(4f, 15.5f); lineTo(7f, 15.5f); lineTo(7f, 18.5f); lineTo(4f, 18.5f); close()
    moveTo(9.5f, 16f); lineTo(16f, 16f); lineTo(16f, 18f); lineTo(9.5f, 18f); close()
}

private fun backup(s: IconStyle) = glyph("backup", s) { // an archive box: lid, body, grip slot
    // The grip is wound opposite the lid, so NonZero fill knocks it out as a hole.
    moveTo(3f, 4f); lineTo(21f, 4f); lineTo(21f, 9f); lineTo(3f, 9f); close()
    moveTo(10f, 6f); lineTo(10f, 7f); lineTo(14f, 7f); lineTo(14f, 6f); close()
    moveTo(5f, 10.5f); lineTo(19f, 10f); lineTo(19f, 20f); lineTo(5f, 20f); close()
    // A downward arrow: the direction the data goes.
    moveTo(11f, 12f); lineTo(13f, 12f); lineTo(13f, 15.5f); lineTo(11f, 15.5f); close()
    moveTo(8.5f, 15f); lineTo(15.5f, 15f); lineTo(12f, 18.5f); close()
}

// BG lane marks: always FILLED, never re-shaped across themes, never round (vs point markers).

private fun filledGlyph(name: String, body: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = "polyphemus_$name",
        defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f,
    ).apply { path(fill = SolidColor(Color.White), pathBuilder = body) }.build()

/** Carbohydrate: a burger — bun, patty, bun as three separate pieces. */
private val CarbMark: ImageVector = filledGlyph("carbmark") {
    moveTo(2.5f, 12f); arcTo(9.5f, 8.5f, 0f, false, true, 21.5f, 12f); close()
    moveTo(1.5f, 13.5f); lineTo(22.5f, 13.5f); lineTo(22.5f, 16.5f); lineTo(1.5f, 16.5f); close()
    moveTo(2.5f, 18f); lineTo(21.5f, 18f); lineTo(20.5f, 21f); lineTo(3.5f, 21f); close()
}

/** Insulin mark: syringe upright, DOWN - not diagonal (would read as a stroke on the trace). */
private val InsulinMark: ImageVector = filledGlyph("insulinmark") {
    moveTo(8f, 1f); lineTo(16f, 1f); lineTo(16f, 3.2f); lineTo(13.5f, 3.2f); lineTo(13.5f, 6f)
    lineTo(17.5f, 6f); lineTo(17.5f, 8.2f); lineTo(15.5f, 8.2f); lineTo(15.5f, 16f)
    lineTo(13f, 16f); lineTo(13f, 23.5f); lineTo(11f, 23.5f); lineTo(11f, 16f)
    lineTo(8.5f, 16f); lineTo(8.5f, 8.2f); lineTo(6.5f, 8.2f); lineTo(6.5f, 6f)
    lineTo(10.5f, 6f); lineTo(10.5f, 3.2f); lineTo(8f, 3.2f); close()
}

/** Exercise mark: a dumbbell, two weights/collars and the bar - all rectangles, like others. */
private val ExerciseMark: ImageVector = filledGlyph("exercisemark") {
    moveTo(1.5f, 8f); lineTo(5f, 8f); lineTo(5f, 16f); lineTo(1.5f, 16f); close()
    moveTo(6f, 10f); lineTo(8.5f, 10f); lineTo(8.5f, 14f); lineTo(6f, 14f); close()
    moveTo(8.5f, 11f); lineTo(15.5f, 11f); lineTo(15.5f, 13f); lineTo(8.5f, 13f); close()
    moveTo(15.5f, 10f); lineTo(18f, 10f); lineTo(18f, 14f); lineTo(15.5f, 14f); close()
    moveTo(19f, 8f); lineTo(22.5f, 8f); lineTo(22.5f, 16f); lineTo(19f, 16f); close()
}

fun logMarkerIcon(kind: CurveKind): ImageVector = when (kind) {
    CurveKind.CARB -> CarbMark
    CurveKind.INSULIN -> InsulinMark
    CurveKind.EXERCISE -> ExerciseMark
}

private fun heart(s: IconStyle) = glyph("heart", s) {
    moveTo(12f, 21.35f)
    lineTo(10.55f, 20.03f)
    curveTo(5.4f, 15.36f, 2f, 12.28f, 2f, 8.5f)
    curveTo(2f, 5.42f, 4.42f, 3f, 7.5f, 3f)
    curveTo(9.24f, 3f, 10.91f, 3.81f, 12f, 5.09f)
    curveTo(13.09f, 3.81f, 14.76f, 3f, 16.5f, 3f)
    curveTo(19.58f, 3f, 22f, 5.42f, 22f, 8.5f)
    curveTo(22f, 12.28f, 18.6f, 15.36f, 13.45f, 20.04f)
    close()
}

private fun intervals(s: IconStyle) = glyph("intervals", s) { // four beats, unevenly spaced
    for (x in floatArrayOf(3f, 8f, 15f, 19f)) {
        moveTo(x, 6f); lineTo(x + 2f, 6f); lineTo(x + 2f, 18f); lineTo(x, 18f); close()
    }
}

private fun lungs(s: IconStyle) = glyph("lungs", s) { // two lobes under a trachea
    moveTo(10.5f, 8f); curveTo(10.5f, 6f, 9f, 5.5f, 7.5f, 6.5f)
    curveTo(4.5f, 8.5f, 3f, 13f, 3f, 17f); curveTo(3f, 19.5f, 5f, 20.5f, 7.5f, 19.5f)
    lineTo(10.5f, 18.5f); close()
    moveTo(13.5f, 8f); curveTo(13.5f, 6f, 15f, 5.5f, 16.5f, 6.5f)
    curveTo(19.5f, 8.5f, 21f, 13f, 21f, 17f); curveTo(21f, 19.5f, 19f, 20.5f, 16.5f, 19.5f)
    lineTo(13.5f, 18.5f); close()
    moveTo(11.25f, 2f); lineTo(12.75f, 2f); lineTo(12.75f, 11f); lineTo(11.25f, 11f); close()
}

private fun shake(s: IconStyle) = glyph("shake", s) { // a phone between vibration ticks
    moveTo(8.5f, 3f); lineTo(15.5f, 3f); lineTo(15.5f, 21f); lineTo(8.5f, 21f); close()
    for ((x, h) in listOf(4.5f to 4f, 18f to 4f, 1.5f to 2f, 21f to 2f)) {
        moveTo(x, 12f - h); lineTo(x + 1.5f, 12f - h); lineTo(x + 1.5f, 12f + h); lineTo(x, 12f + h); close()
    }
}

private fun PathBuilder.lid(x0: Float, x1: Float, y: Float, depth: Float) {
    val a = x0 + (x1 - x0) / 6
    val b = x1 - (x1 - x0) / 6
    moveTo(x0, y); curveTo(a, y + depth, b, y + depth, x1, y)
    curveTo(b, y + depth * 0.6f, a, y + depth * 0.6f, x0, y); close()
}

private fun blink(s: IconStyle) = glyph("blink", s) { // a shut lid and three lashes
    lid(2f, 22f, 10f, 6f)
    moveTo(11.25f, 15.2f); lineTo(12.75f, 15.2f); lineTo(12.75f, 19f); lineTo(11.25f, 19f); close()
    moveTo(6.6f, 14.2f); lineTo(8f, 14.8f); lineTo(6.4f, 18.2f); lineTo(5f, 17.6f); close()
    moveTo(17.4f, 14.2f); lineTo(16f, 14.8f); lineTo(17.6f, 18.2f); lineTo(19f, 17.6f); close()
}

private fun perclos(s: IconStyle) = glyph("perclos", s) { // a shut lid inside a dial
    moveTo(12f, 2f); arcTo(10f, 10f, 0f, true, true, 11.99f, 2f); close()
    moveTo(12f, 3.5f); arcTo(8.5f, 8.5f, 0f, true, false, 12.01f, 3.5f); close()
    lid(6f, 18f, 11f, 4f)
}

// Inside a ring the winding is 0, so any loop drawn there fills whichever way it turns.
private fun face(s: IconStyle) = glyph("scan_face", s) { // a ring, two eyes, a smile
    moveTo(12f, 2.5f); arcTo(9.5f, 9.5f, 0f, true, true, 11.99f, 2.5f); close()
    moveTo(12f, 4f); arcTo(8f, 8f, 0f, true, false, 12.01f, 4f); close()
    moveTo(9f, 8.5f); arcTo(1.5f, 1.5f, 0f, true, true, 8.99f, 8.5f); close()
    moveTo(15f, 8.5f); arcTo(1.5f, 1.5f, 0f, true, true, 14.99f, 8.5f); close()
    moveTo(8f, 14f); curveTo(9.5f, 17.5f, 14.5f, 17.5f, 16f, 14f)
    curveTo(14.5f, 15.8f, 9.5f, 15.8f, 8f, 14f); close()
}

private fun eye(s: IconStyle) = glyph("scan_eye", s) { // an almond, an iris ring, a pupil
    moveTo(2f, 12f); curveTo(6f, 5f, 18f, 5f, 22f, 12f)
    curveTo(18f, 19f, 6f, 19f, 2f, 12f); close()
    moveTo(12f, 8f); arcTo(4f, 4f, 0f, true, false, 12.01f, 8f); close()
    moveTo(12f, 10.5f); arcTo(1.5f, 1.5f, 0f, true, true, 12.01f, 10.5f); close()
}

private fun skin(s: IconStyle) = glyph("scan_skin", s) { // a square patch, a wave, two pores
    moveTo(3f, 3f); lineTo(21f, 3f); lineTo(21f, 21f); lineTo(3f, 21f); close()
    moveTo(4.5f, 4.5f); lineTo(4.5f, 19.5f); lineTo(19.5f, 19.5f); lineTo(19.5f, 4.5f); close()
    moveTo(4.5f, 13f); curveTo(8f, 11f, 10f, 15f, 12f, 13f); curveTo(14f, 11f, 16f, 15f, 19.5f, 13f)
    lineTo(19.5f, 14.5f); curveTo(16f, 16.5f, 14f, 12.5f, 12f, 14.5f); curveTo(10f, 16.5f, 8f, 12.5f, 4.5f, 14.5f); close()
    moveTo(9f, 7.3f); arcTo(1.2f, 1.2f, 0f, true, true, 8.99f, 7.3f); close()
    moveTo(15f, 8.3f); arcTo(1.2f, 1.2f, 0f, true, true, 14.99f, 8.3f); close()
}

enum class ScanKind { FACE, EYE, SKIN }

fun scanIcon(kind: ScanKind, style: IconStyle): ImageVector = when (kind) {
    ScanKind.FACE -> face(style)
    ScanKind.EYE -> eye(style)
    ScanKind.SKIN -> skin(style)
}

fun vitalIcon(v: TwinVital, style: IconStyle): ImageVector = when (v) {
    TwinVital.HEART_RATE -> heart(style)
    TwinVital.RMSSD -> intervals(style)
    TwinVital.RESP_RATE -> lungs(style)
    TwinVital.TREMOR -> shake(style)
    TwinVital.BLINK_RATE -> blink(style)
    TwinVital.PERCLOS -> perclos(style)
}

fun navIcon(route: String, style: IconStyle): ImageVector = when (route) {
    "twin" -> twin(style)
    "dashboard" -> dashboard(style)
    "circadian" -> clock(style)
    "stats" -> stats(style)
    "models" -> models(style)
    "meals" -> meals(style)
    "insulin" -> insulin(style)
    "exercise" -> exercise(style)
    "cgm" -> cgm(style)
    "security" -> security(style)
    "backup" -> backup(style)
    "logs" -> logs(style)
    "settings" -> settings(style)
    else -> settings(style)
}
