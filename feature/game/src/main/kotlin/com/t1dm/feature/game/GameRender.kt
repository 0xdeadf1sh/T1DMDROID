package com.t1dm.feature.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import com.t1dm.core.design.T1dmPalette
import com.t1dm.core.model.CarTuning
import com.t1dm.ui.game.GameTrack
import com.t1dm.ui.game.PropSet
import com.t1dm.ui.game.WorldMap
import com.t1dm.ui.game.WorldPaint
import com.t1dm.ui.game.appendGroundLine
import com.t1dm.ui.game.drawWorldPaint
import com.t1dm.ui.graph.ChalkPens
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Resolved once from the palette; MaterialTheme reads composition locals in the draw phase. */
class GameSkin(p: T1dmPalette) {
    /** The terrain's top edge IS the BG trace, so it is stroked in the trace's own ink. */
    val trace: Color = p.primary
    val body: Color = p.inRange

    /** Mixed toward the surface, not alpha-blended: the car is drawn OVER terrain. */
    val bodyDeep: Color = lerp(p.inRange, p.surface, 0.52f)
    val bodyEdge: Color = p.ink

    /** Translucent on purpose: glass should take its colour from behind. */
    val glass: Color = p.secondary.copy(alpha = 0.42f)

    /** Louvres in the engine cover: a third step down. */
    val bodyShadow: Color = lerp(p.inRange, p.surface, 0.78f)

    /** Neutral rather than themed, drawn over the terrain at low alpha. */
    val smoke: Color = p.inkMuted

    val accent: Color = p.secondary
    val cage: Color = p.ink
    val tyre: Color = p.ink.copy(alpha = 0.92f)
    val rim: Color = p.surfaceVariant
    val hub: Color = p.inkMuted
    val lamp: Color = p.high
    val marker: Color = p.inkMuted
    val finish: Color = p.urgentHigh

    private val darkN: Color = if (p.dark) p.background else p.ink
    private val lightN: Color = if (p.dark) p.ink else p.background

    /** The scene's sky, top then horizon; a light theme's night dims rather than blacks out. */
    val skyNightTop: Color = if (p.dark) lerp(p.background, p.secondary, 0.05f) else lerp(p.background, p.ink, 0.60f)
    val skyNightLow: Color = if (p.dark) lerp(p.background, p.secondary, 0.20f) else lerp(p.background, p.ink, 0.40f)
    val skyDayTop: Color = lerp(p.background, p.secondary, if (p.dark) 0.36f else 0.30f)
    val skyDayLow: Color = lerp(p.background, p.secondary, if (p.dark) 0.16f else 0.08f)
    val skyGlow: Color = p.high

    /** Hills: the horizon's own colour, greened and dimmed with distance. */
    val hillFarDay: Color = lerp(skyDayLow, p.inRange, 0.16f)
    val hillNearDay: Color = lerp(lerp(skyDayLow, p.inRange, 0.30f), darkN, 0.18f)
    val hillFarNight: Color = lerp(skyNightLow, p.inRange, 0.08f)
    val hillNearNight: Color = lerp(lerp(skyNightLow, p.inRange, 0.12f), darkN, 0.30f)

    /** Ground: turf over three strata, each a step toward the dark neutral. */
    val turf: Color = lerp(p.inRange, darkN, 0.38f)
    val soil: Color = lerp(lerp(p.surfaceVariant, p.primary, 0.30f), darkN, if (p.dark) 0.35f else 0.20f)
    val soilMid: Color = lerp(soil, darkN, 0.30f)
    val soilDeep: Color = lerp(soil, darkN, 0.55f)
    val bedrock: Color = lerp(soil, darkN, 0.75f)
    val dust: Color = lerp(soil, lightN, 0.45f)

    /** The light neutral: stars and the moon must read on a night sky in a light theme too. */
    val moonLit: Color = lerp(lightN, p.high, 0.12f)
    val moonShade: Color = lerp(moonLit, skyNightTop, 0.82f)

    /** Mixed, never alpha: a gem sits over turf, sky and trace alike. */
    val gem: Color = p.high
    val gemLight: Color = lerp(p.high, if (p.dark) p.ink else p.surface, 0.6f)
    val gemDeep: Color = lerp(p.high, if (p.dark) p.surface else p.ink, 0.3f)
    val pedalIdle: Color = p.ink.copy(alpha = 0.10f)
    val pedalDown: Color = p.primary.copy(alpha = 0.26f)
    val pedalInk: Color = p.ink.copy(alpha = 0.55f)

    /** A golf ball is white in every theme: whichever neutral the palette made the light one. */
    val ball: Color = if (p.dark) p.ink else p.surface

    /** Mixed toward the dark neutral, never alpha: the turf behind must not tint the ball. */
    val ballEdge: Color = lerp(ball, if (p.dark) p.surface else p.ink, 0.45f)
    val ballShade: Color = lerp(ball, if (p.dark) p.surface else p.ink, 0.20f)

    /** The golfer: ink over both sky and turf, the club a step back from it. */
    val figure: Color = p.ink
    val club: Color = p.inkMuted

    /** Kit and skin, from the palette rather than literal: the figure must read in every theme. */
    val shirt: Color = p.secondary
    val trousers: Color = lerp(p.ink, p.surface, 0.30f)
    val cap: Color = p.primary
    val flesh: Color = lerp(p.ink, p.surface, if (p.dark) 0.55f else 0.40f)

    /** Scenery: buried things a step quieter than the trace, sky things a step off the sky. */
    val buried: Color = p.inkMuted.copy(alpha = 0.55f)
    val water: Color = p.secondary.copy(alpha = 0.35f)
    val ore: Color = p.high.copy(alpha = 0.7f)
    val wood: Color = lerp(p.ink, p.surface, 0.35f)
    val leaf: Color = lerp(p.inRange, p.surface, 0.25f)
    val stone: Color = lerp(p.surfaceVariant, p.ink, 0.35f)
    val roof: Color = lerp(p.urgentHigh, p.surface, 0.35f)
    val window: Color = p.high
    val cloth: Color = p.secondary
    val straw: Color = lerp(p.high, p.surface, 0.3f)
    val birch: Color = lerp(p.surface, p.ink, if (p.dark) 0.5f else 0.1f)
    val petal: Color = p.urgentLow
    val petalAlt: Color = p.secondary
    val cloud: Color = lerp(lightN, skyDayTop, if (p.dark) 0.62f else 0.10f)
    val bird: Color = p.inkMuted
    val balloon: Color = p.low
    val balloonBand: Color = p.ink
    val kite: Color = p.urgentHigh
    val string: Color = p.inkMuted.copy(alpha = 0.6f)
    val sun: Color = p.high
    val star: Color = lightN.copy(alpha = 0.8f)

    /** Road signs: a light face, the urgent red on both, dark text in every theme. */
    val signFace: Color = ball
    val signLow: Color = p.urgentLow
    val signHigh: Color = p.urgentHigh
    val signText: Color = if (p.dark) p.surface else p.ink

    /** Scenery's lit and shaded sides; the light is up and to the right, as it is on the ball. */
    val leafLit: Color = lerp(leaf, lightN, 0.24f)
    val leafDeep: Color = lerp(leaf, darkN, 0.32f)
    val woodDeep: Color = lerp(wood, darkN, 0.32f)
    val roofDeep: Color = lerp(roof, darkN, 0.30f)
    val stoneDeep: Color = lerp(stone, darkN, 0.30f)
    val clothDeep: Color = lerp(cloth, darkN, 0.30f)
    val kiteDeep: Color = lerp(kite, darkN, 0.30f)
    val cloudLit: Color = lerp(cloud, lightN, 0.45f)

    /** The finish flag's two squares: the neutrals themselves, so it reads in every theme. */
    val flagLight: Color = lightN
    val flagDark: Color = darkN

    /** What a body throws on the ground under it. */
    val shadow: Color = darkN.copy(alpha = if (p.dark) 0.45f else 0.22f)
}

/** Built once per tuning, car-local metres, y already flipped; no geometry recomputed per frame. */
class CarArt(tuning: CarTuning) {
    internal val halfLen = tuning.chassisHalfLen
    internal val halfHeight = tuning.chassisHalfHeight
    internal val wheelRadius = tuning.wheelRadius

    /** Vertical layout anchors to the axle line, not chassis_half_height (the collider's). */
    private val axleY = halfHeight + tuning.suspensionRest * 0.40f
    private val undY = axleY - wheelRadius * 0.46f
    private val deckY = axleY - wheelRadius * 1.92f
    private val noseY = axleY - wheelRadius * 0.86f
    private val cageY = axleY - wheelRadius * 2.85f
    private val wingY = axleY - wheelRadius * 2.52f

    /** Three fills, not one shell: wheels fixed at ±0.90 half-length, car ~28m long. */
    internal val tub = Path()
    internal val nose = Path()
    internal val bay = Path()

    /** A recess, not a hole: a true cut-out would show TERRAIN through the car. Left empty. */
    internal val cockpit = Path()

    /** One stroke, because they are all the same tube. */
    internal val frame = Path()

    internal val crease = Path()
    internal val louvres = Path()

    internal val wing = Path()
    internal val wingStruts = Path()

    internal val cage = Path()
    internal val windscreen = Path()
    internal val exhaust = Path()

    /** Wide soft wedge, narrow bright core; car-local so the beam sweeps with the chassis. */
    internal val beamWide = Path()
    internal val beamCore = Path()

    /** Car-local (y-down); mouth/direction share the pipe's own two draw points, never disagree. */
    private val pipeRootX = -halfLen * 0.90f
    private val pipeRootY = axleY - wheelRadius * 0.46f - wheelRadius * 0.40f
    internal val exhaustX = -halfLen * 1.16f
    internal val exhaustY = axleY - wheelRadius * 0.46f - wheelRadius * 0.16f
    internal val exhaustDirX: Float
    internal val exhaustDirY: Float

    /** Suspension mounts, car-local, y flipped. */
    internal val mountX = halfLen * 0.72f
    internal val mountY = -(undY - wheelRadius * 0.10f)

    internal val lampX = halfLen * 0.95f
    internal val lampY = noseY + wheelRadius * 0.06f
    internal val lampR = wheelRadius * 0.13f

    init {
        val l = halfLen
        val r = wheelRadius
        // Angled down as well as back, so a nose-up climb blows the smoke downward.
        val pdx = exhaustX - pipeRootX
        val pdy = exhaustY - pipeRootY
        val plen = kotlin.math.hypot(pdx, pdy).coerceAtLeast(1e-4f)
        exhaustDirX = pdx / plen
        exhaustDirY = pdy / plen
        // Layout above is already canvas (y-down) sense, which the per-frame transform expects.
        val tubR = -l * 0.46f
        val tubF = l * 0.34f

        tub.moveTo(tubR, undY)
        tub.lineTo(tubF, undY)
        tub.lineTo(tubF + l * 0.06f, deckY + r * 0.30f)
        tub.lineTo(l * 0.02f, deckY + r * 0.06f)
        tub.lineTo(-l * 0.34f, deckY)
        tub.lineTo(tubR - l * 0.04f, deckY + r * 0.26f)
        tub.close()

        nose.moveTo(tubF, undY - r * 0.06f)
        nose.lineTo(l * 0.86f, undY - r * 0.16f)
        nose.lineTo(l * 1.05f, undY - r * 0.38f)
        nose.lineTo(l * 1.02f, noseY - r * 0.02f)
        nose.lineTo(l * 0.62f, noseY - r * 0.10f)
        nose.lineTo(tubF + l * 0.04f, deckY + r * 0.44f)
        nose.close()

        bay.moveTo(tubR, deckY + r * 0.24f)
        bay.lineTo(-l * 0.52f, deckY - r * 0.04f)
        bay.lineTo(-l * 0.98f, deckY + r * 0.30f)
        bay.lineTo(-l * 1.02f, undY - r * 0.24f)
        bay.lineTo(tubR, undY - r * 0.10f)
        bay.close()

        cockpit.moveTo(-l * 0.40f, deckY + r * 0.10f)
        cockpit.lineTo(-l * 0.02f, deckY + r * 0.22f)
        cockpit.lineTo(-l * 0.04f, deckY + r * 0.78f)
        cockpit.lineTo(-l * 0.42f, deckY + r * 0.66f)
        cockpit.close()

        frame.moveTo(-l * 1.02f, undY - r * 0.04f)
        frame.lineTo(l * 1.02f, undY - r * 0.30f)
        frame.moveTo(-l * 0.96f, deckY + r * 0.34f)
        frame.lineTo(-l * 0.50f, deckY + r * 0.06f)
        frame.moveTo(-l * 0.86f, undY - r * 0.14f)
        frame.lineTo(-l * 0.62f, deckY + r * 0.18f)
        frame.moveTo(-l * 1.00f, undY - r * 0.16f)
        frame.lineTo(-l * 0.90f, deckY + r * 0.36f)
        frame.moveTo(l * 0.52f, undY - r * 0.22f)
        frame.lineTo(l * 0.72f, noseY - r * 0.06f)
        frame.moveTo(l * 0.98f, undY - r * 0.34f)
        frame.lineTo(l * 1.14f, undY - r * 0.46f)
        frame.lineTo(l * 1.16f, noseY + r * 0.16f)
        frame.lineTo(l * 1.02f, noseY)

        crease.moveTo(tubR, undY - r * 0.44f)
        crease.lineTo(l * 0.10f, undY - r * 0.50f)
        crease.lineTo(l * 0.80f, undY - r * 0.40f)

        for (k in 0 until 4) {
            louvres.moveTo(-l * 0.92f + k * l * 0.055f, deckY + r * 0.36f)
            louvres.lineTo(-l * 0.88f + k * l * 0.055f, undY - r * 0.28f)
        }

        wing.moveTo(-l * 1.20f, wingY + r * 0.10f)
        wing.lineTo(-l * 0.76f, wingY - r * 0.06f)
        wing.lineTo(-l * 0.76f, wingY + r * 0.14f)
        wing.lineTo(-l * 1.20f, wingY + r * 0.30f)
        wing.close()
        // Runs past the deck line, buried by the bay; stopping at the outline leaves a hairline.
        wingStruts.moveTo(-l * 1.12f, wingY + r * 0.20f)
        wingStruts.lineTo(-l * 1.01f, deckY + r * 0.44f)
        wingStruts.moveTo(-l * 0.82f, wingY + r * 0.06f)
        wingStruts.lineTo(-l * 0.76f, deckY + r * 0.22f)

        // One stroke with round caps; subpaths only where a real cage would be welded.
        cage.moveTo(-l * 0.80f, deckY + r * 0.42f)
        cage.lineTo(-l * 0.60f, cageY)
        cage.lineTo(l * 0.06f, cageY + r * 0.10f)
        cage.lineTo(l * 0.40f, deckY + r * 0.36f)
        cage.moveTo(-l * 0.54f, cageY + r * 0.62f)
        cage.lineTo(l * 0.00f, cageY + r * 0.68f)
        cage.moveTo(-l * 0.60f, cageY)
        cage.lineTo(-l * 0.94f, deckY + r * 0.34f)

        // A narrow band on the A-pillar, a screen edge-on; drawn wide it reads as a second wing.
        windscreen.moveTo(l * 0.05f, cageY + r * 0.14f)
        windscreen.lineTo(l * 0.38f, deckY + r * 0.34f)
        windscreen.lineTo(l * 0.27f, deckY + r * 0.32f)
        windscreen.lineTo(-l * 0.04f, cageY + r * 0.20f)
        windscreen.close()

        exhaust.moveTo(pipeRootX, pipeRootY)
        exhaust.lineTo(exhaustX, exhaustY)

        // Throw in car half-lengths; long, so at settled zoom the panel shows ~3 car lengths.
        beamWide.moveTo(lampX, lampY - r * 0.16f)
        beamWide.lineTo(lampX + l * 2.60f, lampY - r * 1.85f)
        beamWide.lineTo(lampX + l * 2.60f, lampY + r * 2.05f)
        beamWide.lineTo(lampX, lampY + r * 0.20f)
        beamWide.close()

        beamCore.moveTo(lampX, lampY - r * 0.09f)
        beamCore.lineTo(lampX + l * 1.95f, lampY - r * 0.78f)
        beamCore.lineTo(lampX + l * 1.95f, lampY + r * 0.92f)
        beamCore.lineTo(lampX, lampY + r * 0.13f)
        beamCore.close()
    }
}

private const val TAU = (2.0 * Math.PI).toFloat()
private const val DEG_PER_RAD = (180.0 / Math.PI).toFloat()
private const val SPOKES = 6
private const val TREADS = 16
private const val BOLTS = 8

/** Stroke widths in CAR-LOCAL METRES; the same `scale` that sizes the body sizes these. */
private const val EDGE_M = 0.06f
private const val CAGE_M = 0.10f
private const val SUSPENSION_M = 0.12f
private const val STRUT_M = 0.08f
private const val RAIL_M = 0.22f
private const val EXHAUST_M = 0.16f

/** Constant, both layers: deliberately not a function of throttle. */
private const val BEAM_WIDE_A = 0.10f
private const val BEAM_CORE_A = 0.20f

/** Puffs alive at once, and how long one lives. */
private const val PUFFS = 14
private const val PUFF_LIFE_S = 0.6f

/** Puff radius new/spent, eject/rise speed; PUFF_TRAIL under 1 or full trail hides other terms. */
private const val PUFF_R0_M = 0.7f
private const val PUFF_R1_M = 3.4f
private const val PUFF_EJECT_MS = 24f
private const val PUFF_RISE_MS = 1.0f
private const val PUFF_TRAIL = 0.35f
private const val PUFF_MAX_A = 0.30f

/** Coil count fixed: the zigzag spans mount to hub, packing tighter as the leg compresses. */
private const val SPRING_COILS = 7
private const val SPRING_AMP_M = 0.55f

/** Matches GlucoseGraph's, so the curve is identical in either mode. */
private const val TRACE_W = 2.2f

/** Drawn before the car. Stateless: puff i's age is i intervals ago, nothing stored. */
internal fun DrawScope.drawSmoke(
    art: CarArt,
    f: CarFrame,
    skin: GameSkin,
    camLeft: Float,
    floorPx: Float,
    world: Float,
    worldY: Float,
) {
    val load = f.throttleApplied.coerceIn(0f, 1f)
    if (f.run != 0 || load <= 0.02f) return
    // Car-local (y-down) into world (y-up): negate y, then rotate; applies to mouth and pipe dir.
    val ca = cos(f.angle)
    val sa = sin(f.angle)
    val ex = art.exhaustX
    val ey = -art.exhaustY
    val mouthX = f.x + ca * ex - sa * ey
    val mouthY = f.y + sa * ex + ca * ey
    val dx = art.exhaustDirX
    val dy = -art.exhaustDirY
    val ejectX = ca * dx - sa * dy
    val ejectY = sa * dx + ca * dy
    val eject = PUFF_EJECT_MS * (0.4f + 0.6f * load)
    for (i in 0 until PUFFS) {
        // Puffs march outward as the phase advances, and recycle at the end.
        val u = ((f.exhaustPhase - floor(f.exhaustPhase)) + i) / PUFFS
        val age = u * PUFF_LIFE_S
        // Three terms: car motion since the puff left, throw along the pipe, and buoyancy.
        val px = mouthX - f.speedMs * PUFF_TRAIL * age + ejectX * eject * age
        val py = mouthY + ejectY * eject * age + PUFF_RISE_MS * age
        val rM = PUFF_R0_M + (PUFF_R1_M - PUFF_R0_M) * u
        // Fades faster than it grows, so the plume tapers.
        val fade = (1f - u) * (1f - u)
        val alpha = PUFF_MAX_A * fade * (0.35f + 0.65f * load)
        if (alpha <= 0.004f) continue
        val cx = (px - camLeft) * world
        val cy = floorPx - py * worldY
        val rx = rM * world
        val ry = rM * worldY
        drawOval(
            skin.smoke.copy(alpha = alpha),
            topLeft = Offset(cx - rx, cy - ry),
            size = androidx.compose.ui.geometry.Size(2f * rx, 2f * ry),
        )
    }
}

/** True scale: ground's own scale, legible because GameZoom drives it to the car's own scale. */
fun DrawScope.drawCar(
    art: CarArt,
    f: CarFrame,
    skin: GameSkin,
    camLeft: Float,
    floorPx: Float,
    world: Float,
    /** Vertical pixels/world metre, distinct from world: value maps height independent of time. */
    worldY: Float = world,
) {
    // Every part from its own solved pose; paths authored y-down, transform scales after rotation.
    val bodySx = (f.x - camLeft) * world
    val bodySy = floorPx - f.y * worldY
    val rearSx = (f.rearX - camLeft) * world
    val rearSy = floorPx - f.rearY * worldY
    val frontSx = (f.frontX - camLeft) * world
    val frontSy = floorPx - f.frontY * worldY

    // Order: legs, tub, wheels on top; wheels over tub read as arches, ride height stays low.
    drawSuspension(art, bodySx, bodySy, f.angle, -art.mountX, rearSx, rearSy, skin, world, worldY)
    drawSuspension(art, bodySx, bodySy, f.angle, art.mountX, frontSx, frontSy, skin, world, worldY)

    val canvas = drawContext.canvas
    canvas.save()
    canvas.translate(bodySx, bodySy)
    canvas.scale(world, worldY)
    // World angles are counter-clockwise-positive; screen rotation is clockwise-positive.
    canvas.rotate(-f.angle * DEG_PER_RAD)
    // Back to front so each layer buries the last; beam first so nose draws over its root.
    drawPath(art.beamWide, skin.lamp.copy(alpha = BEAM_WIDE_A), style = Fill)
    drawPath(art.beamCore, skin.lamp.copy(alpha = BEAM_CORE_A), style = Fill)
    drawPath(art.frame, skin.hub, style = Stroke(width = RAIL_M, cap = StrokeCap.Round))
    drawPath(art.wingStruts, skin.hub, style = Stroke(width = STRUT_M, cap = StrokeCap.Round))
    drawPath(art.wing, skin.accent, style = Fill)
    drawPath(art.exhaust, skin.hub, style = Stroke(width = EXHAUST_M, cap = StrokeCap.Round))
    drawPath(art.bay, skin.bodyDeep, style = Fill)
    drawPath(art.louvres, skin.bodyShadow, style = Stroke(width = EDGE_M * 1.4f))
    drawPath(art.nose, skin.body, style = Fill)
    drawPath(art.nose, skin.bodyEdge, style = Stroke(width = EDGE_M))
    drawPath(art.tub, skin.body, style = Fill)
    drawPath(art.cockpit, skin.bodyDeep, style = Fill)
    drawPath(art.crease, skin.bodyDeep, style = Stroke(width = EDGE_M))
    drawPath(art.tub, skin.bodyEdge, style = Stroke(width = EDGE_M))
    drawPath(art.cage, skin.cage, style = Stroke(width = CAGE_M, cap = StrokeCap.Round))
    drawPath(art.windscreen, skin.glass, style = Fill)
    drawCircle(skin.lamp, art.lampR, Offset(art.lampX, art.lampY))
    canvas.restore()

    // After restore: wheels are already in screen space, must not inherit the tub's transform.
    drawWheel(art, rearSx, rearSy, f.rearAngle, f.rearContact, skin, world, worldY)
    drawWheel(art, frontSx, frontSy, f.frontAngle, f.frontContact, skin, world, worldY)
}

private fun DrawScope.drawSuspension(
    art: CarArt,
    bodySx: Float,
    bodySy: Float,
    angle: Float,
    localX: Float,
    hubSx: Float,
    hubSy: Float,
    skin: GameSkin,
    world: Float,
    worldY: Float,
) {
    // Written out, not via canvas transform: leg's far end is a wheel position, different frame.
    val ca = cos(angle)
    val sa = sin(angle)
    val wx = ca * localX - sa * art.mountY
    val wy = sa * localX + ca * art.mountY
    val mx = bodySx + wx * world
    val my = bodySy - wy * worldY
    drawLine(
        skin.hub,
        Offset(mx, my),
        Offset(hubSx, hubSy),
        strokeWidth = SUSPENSION_M * worldY,
        cap = StrokeCap.Round,
    )

    // drawLine in a loop rather than a Path: a Path would allocate per wheel per frame.
    val dx = hubSx - mx
    val dy = hubSy - my
    val len = kotlin.math.hypot(dx, dy)
    if (len < 1e-3f) return
    val ux = dx / len
    val uy = dy / len
    val amp = SPRING_AMP_M * worldY
    var px = mx
    var py = my
    for (k in 1..SPRING_COILS) {
        val t = k.toFloat() / SPRING_COILS
        val swing = if (k == SPRING_COILS) 0f else if (k % 2 == 0) amp else -amp
        val nx = mx + ux * len * t - uy * swing
        val ny = my + uy * len * t + ux * swing
        drawLine(skin.rim, Offset(px, py), Offset(nx, ny), strokeWidth = EDGE_M * worldY * 1.4f)
        px = nx
        py = ny
    }
}

private fun DrawScope.drawWheel(
    art: CarArt,
    cx: Float,
    cy: Float,
    angle: Float,
    contact: Boolean,
    skin: GameSkin,
    world: Float,
    worldY: Float,
) {
    // Ellipse, not circle: tyre's bottom is checked against the curve, needs the vertical scale.
    val rx = art.wheelRadius * world
    val ry = art.wheelRadius * worldY
    fun oval(color: androidx.compose.ui.graphics.Color, k: Float) = drawOval(
        color,
        topLeft = Offset(cx - rx * k, cy - ry * k),
        size = androidx.compose.ui.geometry.Size(2f * rx * k, 2f * ry * k),
    )
    oval(skin.tyre, 1f)
    oval(skin.rim, 0.55f)
    for (k in 0 until BOLTS) {
        val t = angle + k * (TAU / BOLTS)
        drawOval(
            skin.hub,
            topLeft = Offset(cx + cos(t) * rx * 0.68f - rx * 0.05f, cy + sin(t) * ry * 0.68f - ry * 0.05f),
            size = androidx.compose.ui.geometry.Size(rx * 0.10f, ry * 0.10f),
        )
    }
    oval(skin.hub, 0.17f)

    // Not negated unlike chassis: spin is forward-positive (slip = spin*r - v_t, game.rs).
    val a = angle
    for (k in 0 until SPOKES) {
        val t = a + k * (TAU / SPOKES)
        val c = cos(t)
        val d = sin(t)
        drawLine(
            skin.hub,
            Offset(cx + c * rx * 0.18f, cy + d * ry * 0.18f),
            Offset(cx + c * rx * 0.50f, cy + d * ry * 0.50f),
            strokeWidth = ry * 0.09f,
            cap = StrokeCap.Round,
        )
    }
    // Contact colour is information: the only visible sign of the solver's per-wheel contact flag.
    val tread = if (contact) skin.trace else skin.rim
    for (k in 0 until TREADS) {
        val t = a + k * (TAU / TREADS)
        val c = cos(t)
        val d = sin(t)
        val inner = if (k % 2 == 0) 0.74f else 0.83f
        drawLine(
            tread,
            Offset(cx + c * rx * inner, cy + d * ry * inner),
            Offset(cx + c * rx * 0.99f, cy + d * ry * 0.99f),
            strokeWidth = ry * 0.13f,
            cap = StrokeCap.Round,
        )
    }
}

/** Order is load-bearing, :ui:game's contract: paint under ground buried, above reads as sky. */
fun DrawScope.drawGameWorld(
    track: GameTrack,
    paint: WorldPaint,
    skin: GameSkin,
    camLeft: Float,
    camWidth: Float,
    pxPerWorld: Float,
    floorPx: Float,
    groundPath: Path,
    paintPath: Path,
    chalk: ChalkPens,
    /** Vertical pixels per world metre; time and value scale independently of one another. */
    pxPerWorldY: Float = pxPerWorld,
    /** Scenery, both games; null draws the bare trace. [simS]: simulated seconds, held on hold. */
    props: PropSet? = null,
    propArt: PropArt? = null,
    simS: Float = 0f,
    /** Local hour of day at the camera's centre, for sun, moon and stars; NaN skips them. */
    hour: Float = Float.NaN,
    plotTop: Float = 0f,
    plotBottom: Float = 0f,
    /** Sky, hills and filled ground; null draws the bare trace over whatever is behind. */
    scene: SceneArt? = null,
    /** False where the game plants its own flag at the end, as Golf does at the cup. */
    finishFlag: Boolean = true,
) {
    if (scene != null) drawBackdrop(scene, skin, camLeft, camWidth * pxPerWorld, plotTop, plotBottom, hour)
    if (props != null && propArt != null) {
        drawSkyProps(
            props, propArt, skin, track.length, camLeft, camWidth, pxPerWorld, pxPerWorldY, floorPx,
            simS, hour, plotTop, plotBottom,
        )
    }
    if (scene != null) {
        drawSoil(scene, skin, track, camLeft, camWidth, pxPerWorld, pxPerWorldY, floorPx, plotBottom)
    }
    // Over the soil: a stroke the user drew below the trace must not vanish into the ground.
    drawWorldPaint(paint, camLeft, camWidth, pxPerWorld, floorPx, paintPath, chalk, pxPerWorldY)
    if (props != null && propArt != null) {
        drawUndergroundProps(props, propArt, skin, camLeft, camWidth, pxPerWorld, pxPerWorldY, floorPx, simS)
        drawGroundProps(props, propArt, skin, camLeft, camWidth, pxPerWorld, pxPerWorldY, floorPx, simS)
    }

    // The BG trace is the ground's top edge, in its own ink and weight, with turf sunk under it.
    track.appendGroundLine(groundPath, camLeft, camWidth, pxPerWorld, floorPx, pxPerWorldY)
    if (scene != null) drawTurf(scene, skin, groundPath)
    drawPath(groundPath, skin.trace, style = Stroke(width = TRACE_W, cap = StrokeCap.Round))

    if (props != null && propArt != null) {
        drawSigns(props, propArt, skin, camLeft, camWidth, pxPerWorld, pxPerWorldY, floorPx)
    }
    val dp = scene?.dpPx ?: 1f
    drawEndPost(0f, false, skin, camLeft, camWidth, pxPerWorld, pxPerWorldY, floorPx, track, dp, simS)
    if (finishFlag) {
        drawEndPost(track.length, true, skin, camLeft, camWidth, pxPerWorld, pxPerWorldY, floorPx, track, dp, simS)
    }
}

/** Local hour of the day, [0, 24), at a world x; sun and moon ride the camera's centre. */
internal fun hourAt(map: WorldMap, tzOffsetMin: Int, worldX: Float): Float {
    if (!worldX.isFinite()) return Float.NaN
    val ms = map.tsMsAt(worldX) + tzOffsetMin * 60_000L
    return ((ms % DAY_MS + DAY_MS) % DAY_MS) / 3_600_000f
}

private const val DAY_MS = 86_400_000L

/** The start line is a bare post; the present moment flies a chequered flag. Sized in dp. */
private fun DrawScope.drawEndPost(
    worldX: Float,
    flag: Boolean,
    skin: GameSkin,
    camLeft: Float,
    camWidth: Float,
    pxX: Float,
    pxY: Float,
    floorPx: Float,
    track: GameTrack,
    dp: Float,
    tS: Float,
) {
    val reach = FLAG_W_DP * dp / pxX.coerceAtLeast(1e-3f)
    if (worldX < camLeft - reach || worldX > camLeft + camWidth + reach) return
    val ground = track.groundAt(worldX)
    if (!ground.isFinite()) return
    val sx = (worldX - camLeft) * pxX
    val baseY = floorPx - ground * pxY
    val top = baseY - POST_H_DP * dp
    drawLine(skin.marker, Offset(sx, baseY), Offset(sx, top), 2f * dp, StrokeCap.Round)
    drawCircle(if (flag) skin.finish else skin.marker, 2.2f * dp, Offset(sx, top))
    if (!flag) return
    val cw = FLAG_W_DP * dp / FLAG_COLS
    val ch = FLAG_H_DP * dp / FLAG_ROWS
    for (c in 0 until FLAG_COLS) {
        // Each column rides the same wave a beat behind the one nearer the pole.
        val wave = sin(tS * 5f - c * 0.9f) * 1.4f * dp * (c + 1) / FLAG_COLS
        for (r in 0 until FLAG_ROWS) {
            drawRect(
                if ((c + r) % 2 == 0) skin.flagLight else skin.flagDark,
                Offset(sx - (c + 1) * cw, top + 2f * dp + r * ch + wave),
                androidx.compose.ui.geometry.Size(cw + 0.5f, ch + 0.5f),
            )
        }
    }
}

private const val POST_H_DP = 34f
private const val FLAG_W_DP = 20f
private const val FLAG_H_DP = 12f
private const val FLAG_COLS = 5
private const val FLAG_ROWS = 3
