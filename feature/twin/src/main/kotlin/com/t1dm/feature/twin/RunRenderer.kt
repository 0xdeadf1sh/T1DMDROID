package com.t1dm.feature.twin

import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import com.t1dm.feature.twin.TwinGl.floatBuffer
import com.t1dm.feature.twin.TwinGl.genBuffer
import com.t1dm.feature.twin.TwinGl.genVao
import com.t1dm.feature.twin.TwinGl.program
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max

/** Steps and draws the runner on the GL thread; the UI queues [inputs], reads [hud], [events]. */
internal class RunRenderer(private val body: TwinBody, anim: TwinAnim, seed: Long) : GLSurfaceView.Renderer {
    @Volatile var colors = TwinColors(floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 1f, 1f), floatArrayOf(1f, 0f, 1f))
    @Volatile var accent = floatArrayOf(1f, 1f, 1f)
    val inputs = ConcurrentLinkedQueue<RunInput>()
    val events = ConcurrentLinkedQueue<RunEvent>()

    private val game = RunGame(seed)
    @Volatile var hud: RunHud = game.hud()
        private set
    private val weights = AtomicReference<FloatArray?>(FloatArray(body.morphNames.size))

    private val tris = body.indices.size / 3
    private val blended = FloatArray(body.neutral.size)
    private val posed = FloatArray(body.neutral.size)
    private val pivots = FloatArray(body.boneCount * 3)
    private val skin = TwinSkin(body)
    private val pose = RunPose(body, anim)
    private val camera = RunCamera()
    private val sparks = RunParticles()
    private val expanded = FloatArray(tris * 9)
    private val posBuf: FloatBuffer = floatBuffer(tris * 9)
    private val streaks = FloatArray(sparks.vertexFloats)
    private val streakBuf: FloatBuffer = floatBuffer(sparks.vertexFloats)
    private val palm = RunScenery.palmMesh()
    private val block = RunBlock()
    private val mixed = FloatArray(3)
    private val haze = FloatArray(3)

    private var ok = false
    private var backdropProg = 0
    private var skyProg = 0
    private var trackProg = 0
    private var bodyProg = 0
    private var boxProg = 0
    private var buildingProg = 0
    private var palmProg = 0
    private var streakProg = 0
    private var veilProg = 0
    private var emptyVao = 0
    private var bodyVao = 0
    private var posVbo = 0
    private var boxVao = 0
    private var palmVao = 0
    private var streakVao = 0
    private var streakVbo = 0
    private val uniformCache = HashMap<Long, Int>()

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)
    private val inv = FloatArray(16)
    private var aspect = 1f
    private var lastNs = System.nanoTime()
    private var t = 0f
    private var floorY = 0f
    private var hip = 1f
    private var bodyX = 0f
    private var flash = 0f
    private var veil = 0f
    private var streakDue = 0f
    private var dustDue = 0f
    private var was = RunPhase.Intro

    /** Morph weights in [TwinBody.morphNames] order. */
    fun show(w: FloatArray) {
        weights.set(w.copyOf())
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        uniformCache.clear()
        ok = runCatching {
            backdropProg = program(FULLSCREEN_VS, BACKDROP_FS)
            skyProg = program(FULLSCREEN_VS, SKY_FS)
            trackProg = program(TRACK_VS, TRACK_FS)
            bodyProg = program(BODY_VS, BODY_FS)
            boxProg = program(BOX_VS, BOX_FS)
            buildingProg = program(BOX_VS, BUILDING_FS)
            palmProg = program(PALM_VS, PALM_FS)
            streakProg = program(STREAK_VS, STREAK_FS)
            veilProg = program(FULLSCREEN_VS, VEIL_FS)
            emptyVao = genVao()
            bodyVao = genVao()
            glBindVertexArray(bodyVao)
            posVbo = genBuffer()
            glBindBuffer(GL_ARRAY_BUFFER, posVbo)
            glBufferData(GL_ARRAY_BUFFER, expanded.size * 4, null, GL_DYNAMIC_DRAW)
            glEnableVertexAttribArray(0)
            glVertexAttribPointer(0, 3, GL_FLOAT, false, 0, 0)
            glBindBuffer(GL_ARRAY_BUFFER, genBuffer())
            val bary = floatBuffer(tris * 9).apply {
                repeat(tris) { put(BARY) }
                flip()
            }
            glBufferData(GL_ARRAY_BUFFER, tris * 9 * 4, bary, GL_STATIC_DRAW)
            glEnableVertexAttribArray(1)
            glVertexAttribPointer(1, 3, GL_FLOAT, false, 0, 0)
            boxVao = staticVao(CUBE, 3)
            palmVao = staticVao(palm, RunScenery.PALM_STRIDE)
            streakVao = genVao()
            glBindVertexArray(streakVao)
            streakVbo = genBuffer()
            glBindBuffer(GL_ARRAY_BUFFER, streakVbo)
            glBufferData(GL_ARRAY_BUFFER, streaks.size * 4, null, GL_DYNAMIC_DRAW)
            val stride = RunParticles.STRIDE * 4
            for ((i, at) in intArrayOf(0, 3, 6, 8).withIndex()) {
                glEnableVertexAttribArray(i)
                glVertexAttribPointer(i, intArrayOf(3, 3, 2, 4)[i], GL_FLOAT, false, stride, at * 4)
            }
            glBindVertexArray(0)
        }.onFailure { Log.e(TAG, "run GL setup failed", it) }.isSuccess
    }

    /** One attribute at location 0, [size] floats wide. */
    private fun staticVao(data: FloatArray, size: Int): Int {
        val vao = genVao()
        glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, genBuffer())
        glBufferData(GL_ARRAY_BUFFER, data.size * 4, floatBuffer(data.size).apply { put(data).flip() }, GL_STATIC_DRAW)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, size, GL_FLOAT, false, 0, 0)
        return vao
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        val width = w.coerceAtLeast(1)
        val height = h.coerceAtLeast(1)
        glViewport(0, 0, width, height)
        aspect = width.toFloat() / height
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = ((now - lastNs) / 1e9f).coerceIn(0f, 0.1f)
        lastNs = now
        t += dt
        while (true) game.input(inputs.poll() ?: break)
        game.advance(dt)
        val c = colors
        bodyX = -game.x * DM
        for (e in game.events) react(e, c)
        events += game.events
        game.events.clear()
        if (was == RunPhase.Crashed && game.phase == RunPhase.Countdown) {
            veil = 1f
            sparks.clear()
        }
        was = game.phase
        val h = game.hud()
        if (h != hud) hud = h

        glClearColor(c.bg[0], c.bg[1], c.bg[2], 1f)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        if (!ok) return
        weights.getAndSet(null)?.let {
            body.blend(it, blended)
            body.pivots(it, pivots)
            floorY = Float.MAX_VALUE
            for (i in 1 until blended.size step 3) if (blended[i] < floorY) floorY = blended[i]
            hip = pivots[1] - floorY
        }
        pose.step(dt, game)
        poseBody()

        camera.step(dt, game)
        val eye = camera.eye
        val look = camera.look
        Matrix.perspectiveM(proj, 0, camera.fovDeg, aspect, NEAR, FAR)
        Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], look[0], look[1], look[2], 0f, 1f, 0f)
        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)
        Matrix.invertM(inv, 0, mvp, 0)
        val reveal = camera.reveal
        val scroll = if (game.phase == RunPhase.Running) game.speed * DM else 0f
        emit(dt, c)
        sparks.step(dt, scroll)
        flash *= exp(-dt * 7f)
        veil = max(0f, veil - dt / VEIL_S)
        for (k in 0 until 3) haze[k] = c.bg[k] + c.secondary[k] * 0.3f

        glDisable(GL_DEPTH_TEST)
        glDisable(GL_BLEND)
        glBindVertexArray(emptyVao)
        glUseProgram(backdropProg)
        glUniform3fv(loc(backdropProg, "uC1"), 1, c.primary, 0)
        glUniform3fv(loc(backdropProg, "uBg"), 1, c.bg, 0)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        glUseProgram(skyProg)
        glUniformMatrix4fv(loc(skyProg, "uInvVp"), 1, false, inv, 0)
        glUniform3fv(loc(skyProg, "uEye"), 1, eye, 0)
        palette(skyProg, c)
        glUniform1f(loc(skyProg, "uT"), t)
        glUniform1f(loc(skyProg, "uReveal"), reveal)
        glDrawArrays(GL_TRIANGLES, 0, 3)

        glEnable(GL_DEPTH_TEST)
        glDepthMask(true)
        glDisable(GL_BLEND)
        if (reveal > 0f) {
            drawBuildings(c, reveal)
            drawPalms(c, reveal)
        }

        glEnable(GL_BLEND)
        glDepthMask(false)
        glUseProgram(trackProg)
        glUniformMatrix4fv(loc(trackProg, "uMvp"), 1, false, mvp, 0)
        glUniform1f(loc(trackProg, "uLane"), RunGame.LANE_W * DM)
        glUniform1f(loc(trackProg, "uScroll"), (game.dist * DM) % 40f)
        glUniform1f(loc(trackProg, "uReveal"), reveal)
        palette(trackProg, c)
        glBindVertexArray(emptyVao)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)

        glDepthMask(true)
        drawBoxes(c, reveal)

        glDisable(GL_BLEND)
        glUseProgram(bodyProg)
        glUniformMatrix4fv(loc(bodyProg, "uMvp"), 1, false, mvp, 0)
        glUniform3fv(loc(bodyProg, "uEye"), 1, eye, 0)
        glUniform1f(loc(bodyProg, "uT"), t)
        glUniform3fv(loc(bodyProg, "uC1"), 1, c.primary, 0)
        glUniform3fv(loc(bodyProg, "uC2"), 1, c.secondary, 0)
        glUniform1f(loc(bodyProg, "uHeadY"), 0f)
        glUniform1f(loc(bodyProg, "uHeadFade"), 0f)
        glBindVertexArray(bodyVao)
        glDrawArrays(GL_TRIANGLES, 0, tris * 3)

        glEnable(GL_BLEND)
        glDepthMask(false)
        drawSparks(scroll)
        glDisable(GL_DEPTH_TEST)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        if (flash > 0.01f) wash(c.primary, flash)
        if (veil > 0f) wash(c.bg, veil)
        glDepthMask(true)
        glBindVertexArray(0)
    }

    /** The particles, shake and flash an event sets off. */
    private fun react(e: RunEvent, c: TwinColors) {
        val feet = game.y * DM
        when (e) {
            RunEvent.Jump -> sparks.burst(bodyX, 0.5f, 0f, 12, 40f, 10f, c.primary, 0.35f, 0.4f, 120f, true)
            RunEvent.Land -> {
                sparks.burst(bodyX, 0.5f, 0f, 18, 60f, 15f, c.secondary, 0.4f, 0.45f, 160f, true)
                camera.kick(1.2f)
            }
            RunEvent.Lane -> sparks.burst(bodyX, feet + 8f, 0f, 8, 30f, 0f, c.primary, 0.25f, 0.35f, 0f, true)
            RunEvent.Bump -> camera.kick(0.8f)
            RunEvent.Pickup -> sparks.burst(bodyX, feet + 9f, 3f, 14, 70f, 35f, accent, 0.45f, 0.5f, 150f, false)
            RunEvent.Go -> sparks.burst(bodyX, 0.5f, 0f, 30, 80f, 20f, accent, 0.5f, 0.5f, 120f, false)
            RunEvent.Milestone -> {
                flash = 0.3f
                sparks.burst(bodyX, feet + 10f, 0f, 40, 110f, 40f, accent, 0.7f, 0.5f, 120f, false)
            }
            RunEvent.Crash -> {
                flash = 0.8f
                camera.kick(7f)
                sparks.burst(bodyX, feet + 9f, 2f, 50, 130f, 50f, c.primary, 0.9f, 0.6f, 260f, false)
                sparks.burst(bodyX, feet + 9f, 2f, 40, 90f, 60f, c.secondary, 1.1f, 0.5f, 260f, false)
            }
            RunEvent.Count, RunEvent.Slide -> Unit
        }
    }

    /** The steady sources: speed streaks beside the track, foot dust, slide sparks. */
    private fun emit(dt: Float, c: TwinColors) {
        if (game.phase != RunPhase.Running) return
        val pace = (game.speed - RunGame.START_SPEED) / (RunGame.MAX_SPEED - RunGame.START_SPEED)
        streakDue += dt * (18f + 110f * pace)
        while (streakDue >= 1f) {
            streakDue -= 1f
            val side = if (sparks.random() < 0.5f) -1f else 1f
            val x = side * (26f + 95f * sparks.random())
            val color = if (sparks.random() < 0.5f) c.primary else c.secondary
            sparks.emit(
                x, 2f + 65f * sparks.random(), 900f + 500f * sparks.random(), 0f, 0f, 0f,
                color, 0.2f + 0.5f * pace, 4f, 0.45f, 0.05f + 0.04f * pace, 0f, true,
            )
        }
        if (game.airborne) return
        val sliding = game.slideS > 0f
        dustDue += dt * if (sliding) 90f else 26f
        while (dustDue >= 1f) {
            dustDue -= 1f
            val vx = (sparks.random() - 0.5f) * if (sliding) 70f else 30f
            val vy = 10f + sparks.random() * if (sliding) 55f else 25f
            sparks.emit(
                bodyX + (sparks.random() - 0.5f) * 3f, 0.3f, 0f, vx, vy, 0f,
                if (sliding) accent else c.secondary, 0.85f, if (sliding) 0.35f else 0.22f, 0.35f, 0.03f, 150f, true,
            )
        }
    }

    private fun palette(prog: Int, c: TwinColors) {
        glUniform3fv(loc(prog, "uC1"), 1, c.primary, 0)
        glUniform3fv(loc(prog, "uC2"), 1, c.secondary, 0)
        glUniform3fv(loc(prog, "uC3"), 1, accent, 0)
        glUniform3fv(loc(prog, "uBg"), 1, c.bg, 0)
    }

    private fun drawBuildings(c: TwinColors, reveal: Float) {
        glUseProgram(buildingProg)
        glUniformMatrix4fv(loc(buildingProg, "uMvp"), 1, false, mvp, 0)
        palette(buildingProg, c)
        glUniform3fv(loc(buildingProg, "uHaze"), 1, haze, 0)
        glUniform1f(loc(buildingProg, "uReveal"), reveal)
        glUniform1f(loc(buildingProg, "uYaw"), 0f)
        glBindVertexArray(boxVao)
        val pitch = RunScenery.BUILDING_PITCH_M
        val first = floor((game.dist - SCENERY_BEHIND_M) / pitch).toInt()
        val last = floor((game.dist + SCENERY_AHEAD_M) / pitch).toInt()
        for (row in 0 until 2) for (side in intArrayOf(-1, 1)) for (slot in first..last) {
            RunScenery.building(slot, side, row, block)
            val hy = block.h * DM / 2f
            glUniform3f(loc(buildingProg, "uCentre"), -block.x * DM, hy, (block.z - game.dist) * DM)
            glUniform3f(loc(buildingProg, "uHalf"), block.halfW * DM, hy, block.halfD * DM)
            glUniform1f(loc(buildingProg, "uSeed"), block.seed)
            glDrawArrays(GL_TRIANGLES, 0, 36)
        }
    }

    private fun drawPalms(c: TwinColors, reveal: Float) {
        glUseProgram(palmProg)
        glUniformMatrix4fv(loc(palmProg, "uMvp"), 1, false, mvp, 0)
        palette(palmProg, c)
        glUniform3fv(loc(palmProg, "uHaze"), 1, haze, 0)
        glUniform1f(loc(palmProg, "uReveal"), reveal)
        glUniform1f(loc(palmProg, "uT"), t)
        glBindVertexArray(palmVao)
        val pitch = RunScenery.PALM_PITCH_M
        val first = floor((game.dist - SCENERY_BEHIND_M) / pitch).toInt()
        val last = floor((game.dist + PALMS_AHEAD_M) / pitch).toInt()
        val n = palm.size / RunScenery.PALM_STRIDE
        for (side in intArrayOf(-1, 1)) for (slot in first..last) {
            if (!RunScenery.hasPalm(slot, side)) continue
            glUniform3f(loc(palmProg, "uAt"), side * RunScenery.PALM_X_M * DM, 0f, (slot * pitch - game.dist) * DM)
            glUniform1f(loc(palmProg, "uSize"), RunScenery.palmSize(slot, side))
            glUniform1f(loc(palmProg, "uTurn"), RunScenery.palmTurn(slot, side))
            glDrawArrays(GL_TRIANGLES, 0, n)
        }
    }

    /** Farthest first, so the fogged boxes blend under the near ones. */
    private fun drawBoxes(c: TwinColors, reveal: Float) {
        glUseProgram(boxProg)
        glUniformMatrix4fv(loc(boxProg, "uMvp"), 1, false, mvp, 0)
        glUniform1f(loc(boxProg, "uReveal"), reveal)
        glBindVertexArray(boxVao)
        for (k in 0 until 3) mixed[k] = (c.primary[k] + c.secondary[k]) * 0.5f
        val pitch = RunScenery.ARCH_PITCH_M
        val archW = RunScenery.ARCH_HALF_W_M * DM
        val archH = RunScenery.ARCH_H_M * DM
        for (slot in floor((game.dist + SCENERY_AHEAD_M) / pitch).toInt() downTo floor(game.dist / pitch).toInt()) {
            val z = ((slot + 0.5f) * pitch - game.dist) * DM
            box(0f, archH, z, archW + ARCH_BAR, ARCH_BAR, ARCH_BAR, 0f, accent, 0.5f)
            box(-archW, archH / 2f, z, ARCH_BAR, archH / 2f, ARCH_BAR, 0f, c.secondary, 0.3f)
            box(archW, archH / 2f, z, ARCH_BAR, archH / 2f, ARCH_BAR, 0f, c.secondary, 0.3f)
        }
        val w = RunGame.BARRIER_HALF_W * DM
        for (i in game.obstacles.indices.reversed()) {
            val o = game.obstacles[i]
            val x = -o.lane * RunGame.LANE_W * DM
            val z = (o.z - game.dist) * DM
            val d = RunGame.halfDepth(o.kind) * DM
            when (o.kind) {
                Barrier.Low -> box(x, RunGame.LOW_H * DM / 2f, z, w, RunGame.LOW_H * DM / 2f, d, 0f, c.primary, 0.2f)
                Barrier.Wall -> box(x, RunGame.WALL_H * DM / 2f, z, w, RunGame.WALL_H * DM / 2f, d, 0f, mixed, 0.2f)
                Barrier.High -> {
                    val base = RunGame.HIGH_BASE * DM
                    val bar = RunGame.HIGH_BAR_H * DM / 2f
                    box(x, base + bar, z, w, bar, d, 0f, c.secondary, 0.2f)
                    box(x - w + POST, base / 2f, z, POST, base / 2f, POST, 0f, c.secondary, 0.2f)
                    box(x + w - POST, base / 2f, z, POST, base / 2f, POST, 0f, c.secondary, 0.2f)
                }
            }
        }
        for (i in game.items.indices.reversed()) {
            val p = game.items[i]
            if (p.taken) continue
            val z = (p.z - game.dist) * DM
            box(-p.lane * RunGame.LANE_W * DM, p.y * DM, z, PICKUP, PICKUP, PICKUP, t * 3f + p.z, accent, 0.5f)
        }
        // A pad under the runner that shrinks as the feet leave it, so a jump's height reads.
        val pad = PAD / (1f + game.y)
        box(bodyX, 0.05f, 0f, pad, 0.05f, pad, 0f, c.primary, 0.35f)
    }

    private fun box(
        x: Float, y: Float, z: Float, hx: Float, hy: Float, hz: Float, yaw: Float, color: FloatArray, fill: Float,
    ) {
        glUniform3f(loc(boxProg, "uCentre"), x, y, z)
        glUniform3f(loc(boxProg, "uHalf"), hx, hy, hz)
        glUniform1f(loc(boxProg, "uYaw"), yaw)
        glUniform3fv(loc(boxProg, "uC"), 1, color, 0)
        glUniform1f(loc(boxProg, "uFill"), fill)
        glDrawArrays(GL_TRIANGLES, 0, 36)
    }

    private fun drawSparks(scroll: Float) {
        val n = sparks.fill(streaks, scroll)
        if (n == 0) return
        glBlendFunc(GL_SRC_ALPHA, GL_ONE)
        glUseProgram(streakProg)
        glUniformMatrix4fv(loc(streakProg, "uMvp"), 1, false, mvp, 0)
        glUniform1f(loc(streakProg, "uAspect"), aspect)
        glUniform1f(loc(streakProg, "uFocal"), proj[5])
        glBindVertexArray(streakVao)
        streakBuf.clear()
        streakBuf.put(streaks, 0, n * RunParticles.STRIDE).flip()
        glBindBuffer(GL_ARRAY_BUFFER, streakVbo)
        glBufferSubData(GL_ARRAY_BUFFER, 0, n * RunParticles.STRIDE * 4, streakBuf)
        glDrawArrays(GL_TRIANGLES, 0, n)
    }

    private fun wash(color: FloatArray, alpha: Float) {
        glUseProgram(veilProg)
        glUniform4f(loc(veilProg, "uColor"), color[0], color[1], color[2], alpha.coerceIn(0f, 1f))
        glBindVertexArray(emptyVao)
        glDrawArrays(GL_TRIANGLES, 0, 3)
    }

    /** Skins the pose and stands it on the track, lifted by the jump; nothing sinks below it. */
    private fun poseBody() {
        skin.pose(pivots, pose.out, hip)
        skin.apply(blended, posed)
        var lo = Float.MAX_VALUE
        for (i in 1 until posed.size step 3) if (posed[i] < lo) lo = posed[i]
        val dy = max(game.y * DM - floorY, -lo)
        val idx = body.indices
        for (n in idx.indices) {
            val v = (idx[n].toInt() and 0xFFFF) * 3
            expanded[n * 3] = posed[v] + bodyX
            expanded[n * 3 + 1] = posed[v + 1] + dy
            expanded[n * 3 + 2] = posed[v + 2]
        }
        posBuf.clear()
        posBuf.put(expanded).flip()
        glBindBuffer(GL_ARRAY_BUFFER, posVbo)
        glBufferSubData(GL_ARRAY_BUFFER, 0, expanded.size * 4, posBuf)
    }

    private fun loc(prog: Int, name: String): Int =
        uniformCache.getOrPut((prog.toLong() shl 32) or name.hashCode().toLong().and(0xFFFFFFFFL)) {
            glGetUniformLocation(prog, name)
        }

    private companion object {
        const val TAG = "RunRenderer"

        /** The scene is in decimetres, like the body; the game is in metres. */
        const val DM = 10f
        const val NEAR = 4f
        const val FAR = 5200f
        const val SCENERY_BEHIND_M = 30f
        const val SCENERY_AHEAD_M = 430f
        const val PALMS_AHEAD_M = 320f
        const val VEIL_S = 0.4f
        const val POST = 0.4f
        const val PICKUP = 1.5f
        const val PAD = 4.5f
        const val ARCH_BAR = 0.9f
        val BARY = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        /** A ±1 cube as 12 triangles. */
        val CUBE: FloatArray = run {
            val out = ArrayList<Float>()
            for (axis in 0 until 3) for (s in intArrayOf(-1, 1)) {
                val u = (axis + 1) % 3
                val v = (axis + 2) % 3
                for (q in arrayOf(-1 to -1, 1 to -1, 1 to 1, -1 to -1, 1 to 1, -1 to 1)) {
                    val p = FloatArray(3)
                    p[axis] = s.toFloat()
                    p[u] = q.first.toFloat()
                    p[v] = q.second.toFloat()
                    out += p.toList()
                }
            }
            out.toFloatArray()
        }
    }
}
