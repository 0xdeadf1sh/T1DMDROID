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

/** Steps and draws the runner on the GL thread; the UI thread queues [inputs] and reads [hud]. */
internal class RunRenderer(private val body: TwinBody, seed: Long) : GLSurfaceView.Renderer {
    @Volatile var colors = TwinColors(floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 1f, 1f), floatArrayOf(1f, 0f, 1f))
    @Volatile var pickupColor = floatArrayOf(1f, 1f, 1f)
    val inputs = ConcurrentLinkedQueue<RunInput>()

    private val game = RunGame(seed)
    @Volatile var hud: RunHud = game.hud()
        private set
    private val weights = AtomicReference<FloatArray?>(FloatArray(body.morphNames.size))

    private val tris = body.indices.size / 3
    private val blended = FloatArray(body.neutral.size)
    private val posed = FloatArray(body.neutral.size)
    private val pivots = FloatArray(body.boneCount * 3)
    private val skin = TwinSkin(body)
    private val pose = RunPose(body)
    private val noShift = FloatArray(3)
    private val expanded = FloatArray(tris * 9)
    private val posBuf: FloatBuffer = floatBuffer(tris * 9)
    private val wall = FloatArray(3)

    private var ok = false
    private var backdropProg = 0
    private var trackProg = 0
    private var bodyProg = 0
    private var boxProg = 0
    private var emptyVao = 0
    private var bodyVao = 0
    private var posVbo = 0
    private var boxVao = 0
    private val uniformCache = HashMap<Long, Int>()

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)
    private var lastNs = System.nanoTime()
    private var t = 0f
    private var camX = 0f

    /** Morph weights in [TwinBody.morphNames] order. */
    fun show(w: FloatArray) {
        weights.set(w.copyOf())
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        uniformCache.clear()
        ok = runCatching {
            backdropProg = program(FULLSCREEN_VS, BACKDROP_FS)
            trackProg = program(TRACK_VS, TRACK_FS)
            bodyProg = program(BODY_VS, BODY_FS)
            boxProg = program(BOX_VS, BOX_FS)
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
            boxVao = genVao()
            glBindVertexArray(boxVao)
            glBindBuffer(GL_ARRAY_BUFFER, genBuffer())
            val cube = floatBuffer(CUBE.size).apply { put(CUBE).flip() }
            glBufferData(GL_ARRAY_BUFFER, CUBE.size * 4, cube, GL_STATIC_DRAW)
            glEnableVertexAttribArray(0)
            glVertexAttribPointer(0, 3, GL_FLOAT, false, 0, 0)
            glBindVertexArray(0)
        }.onFailure { Log.e(TAG, "run GL setup failed", it) }.isSuccess
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        val width = w.coerceAtLeast(1)
        val height = h.coerceAtLeast(1)
        glViewport(0, 0, width, height)
        Matrix.perspectiveM(proj, 0, FOV_DEG, width.toFloat() / height, 5f, 1500f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = ((now - lastNs) / 1e9f).coerceIn(0f, 0.1f)
        lastNs = now
        t += dt
        while (true) game.input(inputs.poll() ?: break)
        game.advance(dt)
        val h = game.hud()
        if (h != hud) hud = h

        val c = colors
        glClearColor(c.bg[0], c.bg[1], c.bg[2], 1f)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        if (!ok) return
        weights.getAndSet(null)?.let {
            body.blend(it, blended)
            body.pivots(it, pivots)
        }
        pose.step(dt, game)
        poseBody()

        camX += (-game.x * DM * CAM_FOLLOW - camX) * (1f - exp(-dt * CAM_RATE))
        Matrix.setLookAtM(view, 0, camX, CAM_Y, CAM_Z, camX, LOOK_Y, LOOK_Z, 0f, 1f, 0f)
        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)

        glDisable(GL_DEPTH_TEST)
        glDisable(GL_BLEND)
        glUseProgram(backdropProg)
        glUniform3fv(loc(backdropProg, "uC1"), 1, c.primary, 0)
        glUniform3fv(loc(backdropProg, "uBg"), 1, c.bg, 0)
        glBindVertexArray(emptyVao)
        glDrawArrays(GL_TRIANGLES, 0, 3)

        glEnable(GL_DEPTH_TEST)
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        glDepthMask(false)
        glUseProgram(trackProg)
        glUniformMatrix4fv(loc(trackProg, "uMvp"), 1, false, mvp, 0)
        glUniform1f(loc(trackProg, "uLane"), RunGame.LANE_W * DM)
        glUniform1f(loc(trackProg, "uScroll"), (game.dist * DM) % 20f)
        glUniform3fv(loc(trackProg, "uC1"), 1, c.primary, 0)
        glUniform3fv(loc(trackProg, "uC2"), 1, c.secondary, 0)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)

        glDepthMask(true)
        drawBoxes(c)

        glDisable(GL_BLEND)
        glUseProgram(bodyProg)
        glUniformMatrix4fv(loc(bodyProg, "uMvp"), 1, false, mvp, 0)
        glUniform3f(loc(bodyProg, "uEye"), camX, CAM_Y, CAM_Z)
        glUniform1f(loc(bodyProg, "uT"), t)
        glUniform3fv(loc(bodyProg, "uC1"), 1, c.primary, 0)
        glUniform3fv(loc(bodyProg, "uC2"), 1, c.secondary, 0)
        glUniform1f(loc(bodyProg, "uHeadY"), 0f)
        glUniform1f(loc(bodyProg, "uHeadFade"), 0f)
        glBindVertexArray(bodyVao)
        glDrawArrays(GL_TRIANGLES, 0, tris * 3)
        glBindVertexArray(0)
    }

    /** Farthest first, so the fogged boxes blend under the near ones. */
    private fun drawBoxes(c: TwinColors) {
        glUseProgram(boxProg)
        glUniformMatrix4fv(loc(boxProg, "uMvp"), 1, false, mvp, 0)
        glBindVertexArray(boxVao)
        for (k in 0 until 3) wall[k] = (c.primary[k] + c.secondary[k]) * 0.5f
        val w = RunGame.BARRIER_HALF_W * DM
        for (i in game.obstacles.indices.reversed()) {
            val o = game.obstacles[i]
            val x = -o.lane * RunGame.LANE_W * DM
            val z = (o.z - game.dist) * DM
            val d = RunGame.halfDepth(o.kind) * DM
            when (o.kind) {
                Barrier.Low -> box(x, RunGame.LOW_H * DM / 2f, z, w, RunGame.LOW_H * DM / 2f, d, 0f, c.primary, 0.12f)
                Barrier.Wall -> box(x, RunGame.WALL_H * DM / 2f, z, w, RunGame.WALL_H * DM / 2f, d, 0f, wall, 0.12f)
                Barrier.High -> {
                    val base = RunGame.HIGH_BASE * DM
                    val bar = RunGame.HIGH_BAR_H * DM / 2f
                    box(x, base + bar, z, w, bar, d, 0f, c.secondary, 0.12f)
                    box(x - w + POST, base / 2f, z, POST, base / 2f, POST, 0f, c.secondary, 0.12f)
                    box(x + w - POST, base / 2f, z, POST, base / 2f, POST, 0f, c.secondary, 0.12f)
                }
            }
        }
        for (i in game.items.indices.reversed()) {
            val p = game.items[i]
            if (p.taken) continue
            val z = (p.z - game.dist) * DM
            box(-p.lane * RunGame.LANE_W * DM, p.y * DM, z, PICKUP, PICKUP, PICKUP, t * 3f + p.z, pickupColor, 0.45f)
        }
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

    /** Skins the pose, then stands its lowest point on the ground, lifted by the jump. */
    private fun poseBody() {
        skin.pose(pivots, pose.rot, noShift)
        skin.apply(blended, posed)
        var lo = Float.MAX_VALUE
        for (i in 1 until posed.size step 3) if (posed[i] < lo) lo = posed[i]
        val dx = -game.x * DM
        val dy = game.y * DM - lo
        val idx = body.indices
        for (n in idx.indices) {
            val v = (idx[n].toInt() and 0xFFFF) * 3
            expanded[n * 3] = posed[v] + dx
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
        const val FOV_DEG = 62f
        const val CAM_Y = 36f
        const val CAM_Z = -62f
        const val LOOK_Y = 12f
        const val LOOK_Z = 60f
        const val CAM_FOLLOW = 0.6f
        const val CAM_RATE = 10f
        const val POST = 0.4f
        const val PICKUP = 1.5f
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
