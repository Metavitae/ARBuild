package com.metavitae.arbuild

import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import com.google.ar.core.Anchor
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.metavitae.arbuild.engine.Axis
import com.metavitae.arbuild.engine.Bolt
import com.metavitae.arbuild.engine.Bridge
import com.metavitae.arbuild.engine.Build
import com.metavitae.arbuild.engine.DIRS
import com.metavitae.arbuild.engine.Cart
import com.metavitae.arbuild.engine.Group
import com.metavitae.arbuild.engine.Hit
import com.metavitae.arbuild.engine.Kit
import com.metavitae.arbuild.engine.KitStep
import com.metavitae.arbuild.engine.Likeness
import com.metavitae.arbuild.engine.Kind
import com.metavitae.arbuild.engine.Load
import com.metavitae.arbuild.engine.Mission
import com.metavitae.arbuild.engine.Piece
import com.metavitae.arbuild.engine.Sim
import com.metavitae.arbuild.engine.TestKind
import com.metavitae.arbuild.engine.Crane
import com.metavitae.arbuild.engine.Verdict
import com.metavitae.arbuild.engine.braceFrame
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The workshop picture and the building hands.
 * - Phone with Google AR: point at a table, tap: the metal base lands there. Walk around your build.
 * - Phone without it: the base stands on its own workbench; drag empty space to walk around.
 * Touch the build to place the chosen piece (a see-through preview follows your finger; lift to fix it).
 * With the Bolt tool, tap where two pieces meet. "Shake test" runs real physics (Bullet).
 * The AR camera code is copied from ARtifire's Stage (itself from PONGAR), never shared.
 */
class Stage(private val a: GameActivity, val arOn: Boolean, private val build: Build) : GLSurfaceView.Renderer {
    enum class Phase { PLACING, BUILD, TEST }

    @Volatile var phase = if (arOn) Phase.PLACING else Phase.BUILD; private set

    // ---------------------------------------------------------------- commands from the UI thread
    private val touches = ConcurrentLinkedQueue<FloatArray>()
    private val cmds = ConcurrentLinkedQueue<() -> Unit>()
    fun touch(kind: Int, x: Float, y: Float) { touches.add(floatArrayOf(kind.toFloat(), x, y)) }
    fun post(c: () -> Unit) { cmds.add(c) }

    // ---------------------------------------------------------------- pinch to zoom (founder 11-30: look closer without moving the phone near the table)
    /** how much the view is magnified (1 = as the camera sees it) */
    @Volatile var zoom = 1f; private set
    private var uvDirty = true
    fun zoomBy(f: Float) = post { if (arOn) size = (size * f).coerceIn(SIZE_MIN, SIZE_MAX) else { zoom = (zoom * f).coerceIn(1f, ZOOM_MAX); uvDirty = true } }
    /**
     * 0.8.5 (founder 12-01: "it just zooms the camera view, not the model"): in AR a pinch makes the model itself bigger or
     * smaller on the real table (the camera picture stays as it is). 1 = a hole every [Build.HOLE_M].
     */
    @Volatile var size = 1f; private set
    /** the base's width on the table, in cm */
    val baseCm get() = Build.N * Build.HOLE_M * size * 100f
    /** the screen point the camera would see there without the zoom (Google AR's own hit tests know nothing of it) */
    private fun unzoomX(x: Float) = w / 2f + (x - w / 2f) / zoom
    private fun unzoomY(y: Float) = h / 2f + (y - h / 2f) / zoom

    @Volatile var tool: Kind? = Kind.BEAM           // null = the Bolt tool
    /** 0.8.4: MODE_MOVE / MODE_ERASE tools; MODE_PIECE = the piece or Bolt tool above */
    @Volatile var mode = MODE_PIECE
    /**
     * 0.8.7 (founder 12-02, stuck at the bench's first step): seen from above, sliding "up" the screen runs along the table,
     * so a standing beam could hardly be made. With this on, a beam slides straight up from the hole; the slide sets its length.
     */
    @Volatile var standing = false
    /** 0.8.0: the side tray shows only once a kit has taught groups (founder 12-01: "much cleaner and simpler") */
    @Volatile var trayOn = true
    @Volatile var axis: Axis = Axis.Y
    /** the bracket's shape: ⌞ ⌟ ⌜ ⌝ (see [Piece.flip]) */
    @Volatile var flip: Int = 0
    @Volatile var mission: Mission = Mission.LOOKOUT
    /** a kit being built step by step (null = the mission's own free build) */
    @Volatile var kit: Kit? = null; private set
    @Volatile var kitStep = 0; private set
    /** 0.6.2: true = the manual's green ghosts lead step by step; false = free build from the picture, scored (founder Nov 30) */
    @Volatile var kitGuided = false; private set
    private var kitModel: Build? = null
    private var kitGhost: FloatBuffer? = null; private var kitBolts: FloatBuffer? = null
    /** the test this build runs: the kit's, or the mission's */
    private val testKind get() = kit?.test ?: mission.test

    // ---------------------------------------------------------------- undo
    private sealed class Act {
        class Placed(val id: Int, val tray: Boolean) : Act(); class Bolted(val b: Bolt, val tray: Boolean) : Act()
        /** a group set down on the model: its new pieces, and the tray as it was */
        class Attached(val ids: List<Int>, val traySave: String) : Act()
        /** 0.8.0: the ↺ reset; Undo brings the whole build back */
        class Cleared(val buildSave: String, val traySave: String, val kitStep: Int, val dx: Int = 0, val dz: Int = 0) : Act()
    }
    private val undo = ArrayList<Act>()

    // ---------------------------------------------------------------- picture
    var w = 1; private set
    var h = 1; private set
    private val viewM = FloatArray(16); private val proj = FloatArray(16); private val vp = FloatArray(16)
    private val tableM = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val buildM = FloatArray(16); private val trayM = FloatArray(16); private val modelM = FloatArray(16); private val pm = FloatArray(16)
    private val tmp = FloatArray(16); private val inv = FloatArray(16); private val eye = FloatArray(3)
    private val v4 = FloatArray(4); private val r4 = FloatArray(4)
    private var meshProg = 0; private var camProg = 0; private var camTex = 0
    private var lastMs = 0L

    private val meshes = HashMap<Int, FloatBuffer>()      // piece id -> its triangles (build cells)
    private var boltMesh: FloatBuffer? = null; private var boltVerts = 0
    private val boltParts = ArrayList<Pair<Int, FloatBuffer>>() // during the test: each half moves with its piece
    private var tableMesh: FloatBuffer? = null
    private var goalMesh: FloatBuffer? = null
    private var riverMesh: FloatBuffer? = null
    private var loadMesh: FloatBuffer? = null
    private var ghost: Piece? = null; private var ghostMesh: FloatBuffer? = null
    /** a brace being stretched: where the finger went down */
    private var braceA: Hit? = null
    private var hover: Int = -1
    private var goalMet = false

    // ---------------------------------------------------------------- the shake test
    private var sim: Sim? = null
    private var shakeX = 0f; private var shakeZ = 0f

    // ---------------------------------------------------------------- touches
    private var downX = 0f; private var downY = 0f; private var lastX = 0f; private var lastY = 0f
    private var downOnBuild = false; private var moved = false
    private var orbitYaw = 0.7f; private var orbitPitch = 0.55f

    // ---------------------------------------------------------------- Google AR
    private var session: Session? = null
    @Volatile private var geoSet = false
    private val ndc = buf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val uvB = buf(FloatArray(8))
    private var anchor: Anchor? = null
    private var faceX = 0f; private var faceZ = 1f
    @Volatile private var tapAt: FloatArray? = null
    private var lostSince = 0L

    fun resumeAr(): Boolean {
        if (!arOn) return true
        if (session == null) {
            try {
                session = Session(a).also { s ->
                    val c = Config(s)
                    c.focusMode = Config.FocusMode.AUTO
                    c.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
                    c.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    c.lightEstimationMode = Config.LightEstimationMode.DISABLED
                    s.configure(c)
                }
            } catch (e: Exception) { a.diary("Google AR failed to start: ${e.javaClass.simpleName}"); return false }
            geoSet = false
        }
        return try { session?.resume(); true } catch (e: Exception) { a.diary("Google AR failed to resume: ${e.javaClass.simpleName}"); false }
    }
    fun pauseAr() { runCatching { session?.pause() } }
    fun closeAr() { runCatching { session?.close() }; session = null }

    // ---------------------------------------------------------------- 0.7.0: the manual as a page standing beside the model (founder 12-01)
    /** the page picture (kept so it can be uploaded again if the GL surface is rebuilt) */
    private var pageBmp: android.graphics.Bitmap? = null
    private var pageNew = false
    private var pageTex = 0; private var pageProg = 0; private var pageAspect = 1.3f
    @Volatile var pageOn = false; private set
    /** the page faces the camera; its facing is smoothed so it turns, not jitters */
    private var pageDX = 0f; private var pageDZ = 1f; private var pageSide = 1f
    private val pageVerts = buf(FloatArray(20)); private val pageScr = FloatArray(8); private var pageScrOk = false
    private var pageDrag = false; private var pageDownX = 0f; private var pageDownY = 0f
    fun showPage(b: android.graphics.Bitmap) = post { pageBmp = b; pageNew = true; if (!pageOn) pageScrOk = false; pageOn = true }
    fun hidePage() = post { pageOn = false; pageScrOk = false; pageDrag = false }
    private fun inPage(x: Float, y: Float): Boolean {
        if (!pageOn || !pageScrOk) return false
        var pos = 0; var neg = 0
        for (i in 0 until 4) {
            val ax = pageScr[i * 2]; val ay = pageScr[i * 2 + 1]; val bx = pageScr[(i * 2 + 2) % 8]; val by = pageScr[(i * 2 + 3) % 8]
            val c = (bx - ax) * (y - ay) - (by - ay) * (x - ax)
            if (c > 0) pos++ else neg++
        }
        return pos == 4 || neg == 4
    }
    private fun drawPage() {
        if (!pageOn) return
        val b = pageBmp ?: return
        if (pageTex == 0) { val t = IntArray(1); GLES20.glGenTextures(1, t, 0); pageTex = t[0]; pageNew = true }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, pageTex)
        if (pageNew) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            android.opengl.GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
            pageAspect = b.height / b.width.toFloat(); pageNew = false
        }
        // the camera, seen from the table
        Matrix.invertM(inv, 0, tableM, 0)
        v4[0] = eye[0]; v4[1] = eye[1]; v4[2] = eye[2]; v4[3] = 1f
        Matrix.multiplyMV(r4, 0, inv, 0, v4, 0)
        var dx = r4[0]; var dz = r4[2]; val l = hypot(dx, dz); if (l < 1e-3f) return
        dx /= l; dz /= l
        if (!pageScrOk && pageDX == 0f && pageDZ == 1f) { pageDX = dx; pageDZ = dz }
        pageDX += (dx - pageDX) * 0.12f; pageDZ += (dz - pageDZ) * 0.12f
        val pl = hypot(pageDX, pageDZ); if (pl < 1e-3f) return
        val fx = pageDX / pl; val fz = pageDZ / pl
        val rx = fz; val rz = -fx                       // the camera's right, along the table
        val u = Build.HOLE_M * size
        val pw = 0.15f; val ph = pw * pageAspect
        val off = Build.N * u / 2f + 0.035f + pw / 2f
        // stand on the side away from the tray (switching sides only when clearly better, so it doesn't hop)
        val tcx = (-Build.N / 2f + TRAY_X + 5f) * u; val tcz = (-Build.N / 2f + TRAY_Z + 5f) * u
        fun d2(sd: Float) = (sd * rx * off - tcx).let { it * it } + (sd * rz * off - tcz).let { it * it }
        if (d2(-pageSide) > d2(pageSide) + 0.004f) pageSide = -pageSide
        val cx = pageSide * rx * off; val cz = pageSide * rz * off; val cy = 0.03f + ph / 2f
        val hw = pw / 2f; val hh = ph / 2f
        // top-left, top-right, bottom-right, bottom-left (seen from the camera)
        val corners = floatArrayOf(
            cx - rx * hw, cy + hh, cz - rz * hw,  cx + rx * hw, cy + hh, cz + rz * hw,
            cx + rx * hw, cy - hh, cz + rz * hw,  cx - rx * hw, cy - hh, cz - rz * hw)
        val uv = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        pageVerts.position(0)
        for (i in 0 until 4) { pageVerts.put(corners[i * 3]); pageVerts.put(corners[i * 3 + 1]); pageVerts.put(corners[i * 3 + 2]); pageVerts.put(uv[i * 2]); pageVerts.put(uv[i * 2 + 1]) }
        Matrix.multiplyMM(tmp, 0, vp, 0, tableM, 0)
        var ok = true
        for (i in 0 until 4) {
            v4[0] = corners[i * 3]; v4[1] = corners[i * 3 + 1]; v4[2] = corners[i * 3 + 2]; v4[3] = 1f
            Matrix.multiplyMV(r4, 0, tmp, 0, v4, 0)
            if (r4[3] <= 1e-4f) { ok = false; break }
            pageScr[i * 2] = (r4[0] / r4[3] + 1f) / 2f * w; pageScr[i * 2 + 1] = (1f - r4[1] / r4[3]) / 2f * h
        }
        pageScrOk = ok
        GLES20.glUseProgram(pageProg)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(pageProg, "uMVP"), 1, false, tmp, 0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(pageProg, "s"), 0)
        val ap = GLES20.glGetAttribLocation(pageProg, "p"); val at = GLES20.glGetAttribLocation(pageProg, "t")
        pageVerts.position(0); GLES20.glVertexAttribPointer(ap, 3, GLES20.GL_FLOAT, false, 20, pageVerts); GLES20.glEnableVertexAttribArray(ap)
        pageVerts.position(3); GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 20, pageVerts); GLES20.glEnableVertexAttribArray(at)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false)
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN, 0, 4)
        GLES20.glDisableVertexAttribArray(at)
        pageVerts.position(0)
        GLES20.glDepthMask(true); GLES20.glDisable(GLES20.GL_BLEND)
    }

    // ---------------------------------------------------------------- GL setup
    override fun onSurfaceCreated(g: GL10?, c: EGLConfig?) {
        GLES20.glClearColor(0.075f, 0.085f, 0.11f, 1f)
        meshProg = program(MESH_VS, MESH_FS)
        locs.clear()
        pageProg = program("attribute vec3 p; attribute vec2 t; uniform mat4 uMVP; varying vec2 v; void main(){ v=t; gl_Position=uMVP*vec4(p,1.0); }",
            "precision mediump float; varying vec2 v; uniform sampler2D s; void main(){ gl_FragColor=texture2D(s,v); }")
        pageTex = 0; pageNew = true
        if (arOn) {
            val t = IntArray(1); GLES20.glGenTextures(1, t, 0); camTex = t[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            camProg = program("attribute vec2 p; attribute vec2 t; varying vec2 v; void main(){ v=t; gl_Position=vec4(p,0.0,1.0); }",
                "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 v; uniform samplerExternalOES s; void main(){ gl_FragColor=vec4(texture2D(s,v).rgb,1.0); }")
        }
        rebuildAll()
    }
    override fun onSurfaceChanged(g: GL10?, width: Int, height: Int) { w = width; h = height; GLES20.glViewport(0, 0, w, h); geoSet = false }

    // ---------------------------------------------------------------- one frame
    override fun onDrawFrame(g: GL10?) {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastMs == 0L) 0f else ((now - lastMs) / 1000f).coerceIn(0f, 0.05f)
        lastMs = now
        while (true) { val c = cmds.poll() ?: break; c() }
        GLES20.glDepthMask(true)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        val show = try { if (arOn) arFrame(now) else orbitFrame() } catch (e: Exception) { a.diary("frame error: ${e.javaClass.simpleName} ${e.message}"); false }
        if (!show) { drainTouches(); return }

        if (phase == Phase.TEST) stepTest(dt)
        computeBuildM()
        handleTouches()
        if (phase == Phase.PLACING) { drawScene(placing = true); drainTouches(); return }
        drawScene(placing = false)
        drawPage()
    }
    private fun drainTouches() { while (true) { val t = touches.poll() ?: break; if (t[0] == 2f) tapAt = floatArrayOf(t[1], t[2]) } }
    private val ndcZ = buf(FloatArray(8))

    private fun computeBuildM() {
        System.arraycopy(tableM, 0, buildM, 0, 16)
        val u = Build.HOLE_M * size
        Matrix.scaleM(buildM, 0, u, u, u)
        Matrix.translateM(buildM, 0, -Build.N / 2f + shakeX, 0f, -Build.N / 2f + shakeZ)
        // the ramp test: the base tilts about its right edge (its left side lifts), as the physics' gravity leans
        // the tray sits left of the base, on the same table, and never shakes or tilts
        System.arraycopy(tableM, 0, trayM, 0, 16)
        Matrix.scaleM(trayM, 0, u, u, u)
        Matrix.translateM(trayM, 0, -Build.N / 2f + TRAY_X, 0f, -Build.N / 2f + TRAY_Z)
        val tilt = sim?.tiltDeg ?: 0f
        if (tilt > 0f) { Matrix.translateM(buildM, 0, Build.N.toFloat(), 0f, 0f); Matrix.rotateM(buildM, 0, -tilt, 0f, 0f, 1f); Matrix.translateM(buildM, 0, -Build.N.toFloat(), 0f, 0f) }
    }

    // ---------------------------------------------------------------- building
    /** 0.6.1: the side tray, left of the base, where a group is built before it joins the model (muse: Lego sub-assemblies) */
    val tray = Build(Kind.TRAY)
    private val trayMeshes = HashMap<Int, FloatBuffer>()
    private var trayBoltMesh: FloatBuffer? = null
    /** the last pick landed on the tray, not the model */
    private var pickedTray = false
    /** the ghost, the brace's start and the hover belong to the tray */
    private var ghostTray = false; private var hoverTray = false
    /** a group lifted off the tray, carried over the model */
    private var carry: Group? = null
    private var carryOff: IntArray? = null
    private var carryMeshes: List<FloatBuffer> = emptyList()
    private var carryCell: IntArray? = null
    private fun on(tr: Boolean) = if (tr) tray else build

    private fun handleTouches() {
        while (true) {
            val t = touches.poll() ?: break
            val kind = t[0].toInt(); val x = t[1]; val y = t[2]
            // 0.7.0: the manual page takes its own touches: swipe to turn pages, a tap turns to the next one
            if (pageDrag || (kind == 0 && phase == Phase.BUILD && inPage(x, y))) {
                when (kind) {
                    0 -> { pageDrag = true; pageDownX = x; pageDownY = y }
                    2 -> {
                        pageDrag = false
                        val dx = x - pageDownX
                        if (abs(dx) > 40f * a.density) a.onPageSwipe(if (dx < 0) 1 else -1)
                        else if (hypot(dx, y - pageDownY) < 30f * a.density) a.onPageSwipe(1)
                    }
                    3 -> pageDrag = false
                }
                continue
            }
            if (kind == 3) { clearPreview(); braceA = null; dragA = null; downOnBuild = false; continue }   // a pinch began: drop what the finger was doing
            if (phase != Phase.BUILD || sim != null) { if (kind == 2) tapAt = floatArrayOf(x, y); if (!arOn) orbit(kind, x, y); continue }
            if (carry != null) {
                // carrying a group (or a piece being moved): it follows the finger over the model; lifting the finger sets it down
                when (kind) {
                    0 -> { downX = x; downY = y; lastX = x; lastY = y; moved = false; downOnBuild = carryAim(x, y) }
                    1 -> { if (hypot(x - downX, y - downY) > 12f * a.density) moved = true; if (downOnBuild) carryAim(x, y) else if (!arOn) orbit(1, x, y); lastX = x; lastY = y }
                    2 -> { if (downOnBuild || carryMode != CARRY_TRAY) setGroupDown(); downOnBuild = false }
                }
                continue
            }
            if (mode != MODE_PIECE) {
                // 0.8.4: the Move and Erase tools (founder 12-01): touch a piece; Move carries it with the finger, Erase takes it off
                when (kind) {
                    0 -> { downX = x; downY = y; lastX = x; lastY = y; moved = false; clearPreview(); if (mode == MODE_MOVE) startMove(x, y) }
                    1 -> { if (hypot(x - downX, y - downY) > 12f * a.density) moved = true; if (!arOn && moved) orbit(1, x, y); lastX = x; lastY = y }
                    2 -> { if (mode == MODE_ERASE && (!moved || hypot(x - downX, y - downY) < 30f * a.density)) erase(x, y) }
                }
                continue
            }
            if (kit != null && kitGuided) {
                // 0.9.0 (founder 12-07: "a box of legos and a manual"): no tools, no ghost. Take the step's part from the card at
                // the top; it follows the finger over the model and clicks into its place when you let go near it. Bolts: tap
                // where the pieces meet.
                when (kind) {
                    0 -> { downX = x; downY = y; lastX = x; lastY = y; moved = false; if (handOn) handAim(x, y) }
                    1 -> { if (hypot(x - downX, y - downY) > 12f * a.density) moved = true
                           if (handOn) handAim(x, y) else if (!arOn && moved) orbit(1, x, y); lastX = x; lastY = y }
                    2 -> { val tap = !moved || hypot(x - downX, y - downY) < 30f * a.density
                           if (handOn) handDrop(x, y)
                           else if (tap) { val st = geo()?.steps?.getOrNull(kitStep)
                               if (st == null) a.onKitHint(GameActivity.KH_DONE)
                               else if (st.piece == null && st.attach == null) kitBoltTap(x, y)
                               else { a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(GameActivity.KH_TAKE) } } }
                }
                continue
            }
            when (kind) {
                0 -> {
                    downX = x; downY = y; lastX = x; lastY = y; moved = false
                    braceA = null; dragA = null; dragDir = null; dragFar = 0; dragBack = 0
                    val hit = pick(x, y)
                    downOnBuild = hit != null
                    if (hit != null && tool?.dragged == true) { dragA = hit; dragTray = pickedTray; ghost = null; ghostMesh = null; hover = -1; if (tool == Kind.PLATE) dragTo(x, y) }
                    else if (hit != null) preview(hit) else clearPreview()
                }
                1 -> {
                    if (hypot(x - downX, y - downY) > 12f * a.density) moved = true
                    if (dragA != null) { if (moved) dragTo(x, y) }
                    else if (downOnBuild) { val hit = pick(x, y); if (hit != null) preview(hit) else if (tool == Kind.BRACE || tool?.cord == true) { ghost = null; ghostMesh = null } else clearPreview() }
                    else if (!arOn) orbit(1, x, y)
                    lastX = x; lastY = y
                }
                2 -> {
                    if (downOnBuild) {
                        val hit = pick(x, y)
                        if (tool == null) { if (hit != null && (!moved || hypot(x - downX, y - downY) < 30f * a.density)) { if (kit != null && kitGuided) guidedBolt(hit) else bolt(hit) } }
                        else if (tool == Kind.BRACE && ghost == null) a.hint(GameActivity.H_BRACE)
                        else if (tool?.cord == true && ghost == null) a.hint(GameActivity.H_CORD)
                        else if (dragA != null && ghost == null) a.hint(if (moved) GameActivity.H_NO_ROOM else GameActivity.H_SLIDE)
                        else if (kit != null && kitGuided) guidedCommit()
                        else commitGhost()
                    }
                    clearPreview(); braceA = null; dragA = null; downOnBuild = false
                }
            }
        }
    }
    private fun orbit(kind: Int, x: Float, y: Float) {
        if (kind == 0) { lastX = x; lastY = y }
        if (kind == 1) {
            orbitYaw -= (x - lastX) / w * 4f
            orbitPitch = (orbitPitch + (y - lastY) / h * 2.5f).coerceIn(0.08f, 1.35f)
            lastX = x; lastY = y
        }
    }

    private fun preview(hit: Hit) {
        val k = tool
        if (k == null) { hover = hit.piece; hoverTray = pickedTray; ghost = null; ghostMesh = null; return }
        hover = -1
        val b = on(pickedTray)
        if (k.cord) {
            // 0.9.2: touch the hole it is tied into and slide to the other; slide across a pulley and it runs over it
            val start = braceA?.takeIf { ghostTray == pickedTray } ?: run { braceA = hit; ghostTray = pickedTray; cordVia = null; ghost = null; ghostMesh = null; return }
            if (b.piece(hit.piece)?.kind == Kind.PULLEY && k == Kind.STRING) { cordVia = b.piece(hit.piece)!!.hub() }
            val p = b.cordProposal(k, intArrayOf(start.x, start.y, start.z), intArrayOf(hit.x, hit.y, hit.z), cordVia?.takeIf { b.at(it[0], it[1], it[2]) != hit.piece })
            if (p == null) { ghost = null; ghostMesh = null; return }
            val same = ghost?.let { g -> g.kind == k && g.end!!.contentEquals(p.end!!) && (g.via?.contentEquals(p.via ?: intArrayOf()) ?: (p.via == null)) } ?: false
            if (!same) { ghost = p; ghostMesh = pieceMesh(p); a.sound(Sfx.TICK, 1.6f, 0.08f) }
            return
        }
        if (k == Kind.BRACE) {
            // a brace stretches from the corner the finger went down on to where it is now (on the same mat)
            val start = braceA?.takeIf { ghostTray == pickedTray } ?: run { braceA = hit; ghostTray = pickedTray; ghost = null; ghostMesh = null; return }
            val p = b.braceProposal(start, hit)
            if (p == null) { ghost = null; ghostMesh = null; return }
            val same = ghost?.let { g -> g.kind == Kind.BRACE && g.end!!.contentEquals(p.end!!) } ?: false
            if (!same) { ghost = p; ghostMesh = pieceMesh(p); a.sound(Sfx.TICK, 1.6f, 0.08f) }
            return
        }
        val ax = if ((k.flatOnly || k.round || k == Kind.BRACKET || k == Kind.AXLE) && axis == Axis.Y) (if (k.round || k == Kind.AXLE) Axis.Z else Axis.X) else axis
        if (k == Kind.WHEEL || k == Kind.PULLEY) {
            // 0.8.1: the hub goes on the chosen hole; touched on a side, the wheel lies flat against it (its hub bolt goes straight in)
            val c = intArrayOf(hit.x + hit.nx, hit.y + hit.ny, hit.z + hit.nz)
            val wax = if (hit.nx != 0) Axis.X else if (hit.nz != 0) Axis.Z else ax
            val w = b.wheelAt(c, wax, onTop = hit.ny > 0, kind = k)
            if (w == null) { if (ghost != null) a.hint(GameActivity.H_NO_ROOM); ghost = null; ghostMesh = null; pinMesh = null; return }
            val same = ghostTray == pickedTray && (ghost?.let { it.kind == k && it.lo.contentEquals(w.lo) && it.axis == w.axis } ?: false)
            if (!same) { ghost = w; ghostTray = pickedTray; ghostMesh = pieceMesh(w); setPin(c); a.sound(Sfx.TICK, 1.6f, 0.08f); pinInfo(w, c) }
            return
        }
        val p = b.proposal(k, ax, hit.x + hit.nx, hit.y + hit.ny, hit.z + hit.nz, if (k == Kind.BRACKET) flip else 0)
        if (p == null) { if (ghost != null) a.hint(GameActivity.H_NO_ROOM); ghost = null; ghostMesh = null; return }
        val same = ghostTray == pickedTray && (ghost?.let { it.x == p.x && it.y == p.y && it.z == p.z && it.axis == p.axis && it.kind == p.kind && it.flip == p.flip } ?: false)
        if (!same) { ghost = p; ghostTray = pickedTray; ghostMesh = pieceMesh(p); a.sound(Sfx.TICK, 1.6f, 0.08f) }
    }
    /** 0.9.2: the pulley the string's slide crossed */
    private var cordVia: IntArray? = null
    private fun clearPreview() { ghost = null; ghostMesh = null; hover = -1; pinMesh = null }

    // ---------------------------------------------------------------- 0.8.0: hole to hole (founder 12-01)
    /** where a sliding piece starts: the hole the finger went down on */
    private var dragA: Hit? = null
    private var dragTray = false
    /**
     * Slide back through (founder 12-01, route 1: "what if I want to use a hole in the middle?"): once a beam has picked its
     * line ([dragDir]), the farthest it reached on that side holds ([dragFar], holes past the start); sliding back past the
     * start hole and out the other side grows it that way too ([dragBack]), so the touched hole ends up in the middle.
     */
    private var dragDir: IntArray? = null
    private var dragFar = 0
    private var dragBack = 0
    /**
     * The piece starts in front of the touched hole and runs the way the finger slides: of the six directions out of that
     * cell (never back into the face), the one whose step on screen lines up best with the slide; a beam is as many holes
     * long as the slide covers, the others keep their size. Blocked further on? The beam stops short where it still fits.
     */
    private fun dragTo(x: Float, y: Float) {
        val h = dragA ?: return; val k = tool ?: return
        val b = on(dragTray); val m = if (dragTray) trayM else buildM
        val s = intArrayOf(h.x + h.nx, h.y + h.ny, h.z + h.nz)
        val p0 = screenOf(floatArrayOf(s[0] + 0.5f, s[1] + 0.5f, s[2] + 0.5f), m) ?: return
        val fx = x - p0[0]; val fy = y - p0[1]; val fl = hypot(fx, fy)
        if (k == Kind.PLATE) { plateAround(b, m, s, p0, fx, fy, fl); return }
        if (k == Kind.BEAM && standing) {
            if (fl < 14f * a.density) { if (ghost != null) { ghost = null; ghostMesh = null }; return }
            val up = intArrayOf(0, 1, 0)
            val p1 = screenOf(floatArrayOf(s[0] + 0.5f, s[1] + 1.5f, s[2] + 0.5f), m) ?: return
            val hole = hypot(p1[0] - p0[0], p1[1] - p0[1]).coerceAtLeast(8f)
            var len = (Math.round(fl / hole) + 1).coerceIn(Build.BEAM_MIN, Build.BEAM_MAX)
            var p = b.dragProposal(k, s, up, len)
            while (p == null && len > Build.BEAM_MIN) { len--; p = b.dragProposal(k, s, up, len) }
            if (p == null) { if (ghost != null) a.hint(GameActivity.H_NO_ROOM); ghost = null; ghostMesh = null; return }
            showDragGhost(k, p, s); return
        }
        val locked = dragDir
        if (k == Kind.BEAM && locked != null) { beamThrough(b, m, s, p0, locked, fx, fy); return }
        if (fl < 14f * a.density) { if (ghost != null) { ghost = null; ghostMesh = null }; return }
        var best: IntArray? = null; var bestScore = Float.MAX_VALUE; var bestT = 0f
        for (d in DIRS) {
            if (d[0] == -h.nx && d[1] == -h.ny && d[2] == -h.nz) continue
            val p1 = screenOf(floatArrayOf(s[0] + d[0] + 0.5f, s[1] + d[1] + 0.5f, s[2] + d[2] + 0.5f), m) ?: continue
            val vx = p1[0] - p0[0]; val vy = p1[1] - p0[1]; val vl2 = vx * vx + vy * vy
            if (vl2 < 4f) continue
            val t = (fx * vx + fy * vy) / vl2
            if (t <= 0.4f) continue
            val perp = abs(fx * vy - fy * vx) / sqrt(vl2)
            val score = perp / fl
            if (score < bestScore) { bestScore = score; best = d; bestT = t }
        }
        val d = best ?: run { ghost = null; ghostMesh = null; pinMesh = null; return }
        // a beam keeps its line once the slide is a hole and a half long: from then on it can also grow back through the start
        if (k == Kind.BEAM && bestT >= 1.5f) { dragDir = d; dragFar = 0; dragBack = 0; beamThrough(b, m, s, p0, d, fx, fy); return }
        var len = (Math.round(bestT) + 1).coerceIn(Build.BEAM_MIN, Build.BEAM_MAX)
        var p = b.dragProposal(k, s, d, len)
        if (k == Kind.BEAM) while (p == null && len > Build.BEAM_MIN) { len--; p = b.dragProposal(k, s, d, len) }
        if (p == null) { if (ghost != null) a.hint(GameActivity.H_NO_ROOM); ghost = null; ghostMesh = null; return }
        showDragGhost(k, p, s)
    }
    /** a beam on its chosen line: far side held at its farthest, the other side follows the finger past the start */
    private fun beamThrough(b: Build, m: FloatArray, s: IntArray, p0: FloatArray, d: IntArray, fx: Float, fy: Float) {
        val p1 = screenOf(floatArrayOf(s[0] + d[0] + 0.5f, s[1] + d[1] + 0.5f, s[2] + d[2] + 0.5f), m) ?: return
        val vx = p1[0] - p0[0]; val vy = p1[1] - p0[1]; val vl2 = vx * vx + vy * vy
        if (vl2 < 4f) return
        val t = (fx * vx + fy * vy) / vl2
        if (t >= 0f) { dragFar = maxOf(dragFar, Math.round(t)); dragBack = 0 }
        else dragBack = Math.round(-t)
        var far = dragFar.coerceIn(1, Build.BEAM_MAX - 1)
        var back = dragBack.coerceIn(0, Build.BEAM_MAX - 1 - far)
        fun propose() = b.dragProposal(Kind.BEAM, intArrayOf(s[0] - d[0] * back, s[1] - d[1] * back, s[2] - d[2] * back), d, far + back + 1)
        var p = propose()
        while (p == null && back > 0) { back--; p = propose() }      // blocked behind: stop short there
        while (p == null && far > 1) { far--; p = propose() }        // blocked ahead: the same
        if (p == null) { if (ghost != null) a.hint(GameActivity.H_NO_ROOM); ghost = null; ghostMesh = null; return }
        showDragGhost(Kind.BEAM, p, s)
    }
    /** 0.8.1 pin and slide: the plate always covers the touched hole and follows the finger around it; slide mostly the other way and it turns */
    private fun plateAround(b: Build, m: FloatArray, s: IntArray, p0: FloatArray, fx: Float, fy: Float, fl: Float) {
        val px = screenOf(floatArrayOf(s[0] + 1.5f, s[1] + 0.5f, s[2] + 0.5f), m) ?: return
        val pz = screenOf(floatArrayOf(s[0] + 0.5f, s[1] + 0.5f, s[2] + 1.5f), m) ?: return
        val ax = px[0] - p0[0]; val ay = px[1] - p0[1]; val bx = pz[0] - p0[0]; val by = pz[1] - p0[1]
        val det = ax * by - ay * bx
        var ox = 0f; var oz = 0f
        if (fl >= 14f * a.density && abs(det) > 1f) { ox = (fx * by - fy * bx) / det; oz = (ax * fy - ay * fx) / det }
        val axis = when { fl < 14f * a.density -> if (this.axis == Axis.Z) Axis.Z else Axis.X; abs(ox) >= abs(oz) -> Axis.X; else -> Axis.Z }
        val probe = Piece(-1, Kind.PLATE, 0, 0, 0, axis)
        val p = b.plateAround(s, axis, s[0] + ox - (probe.size[0] - 1) / 2f, s[2] + oz - (probe.size[2] - 1) / 2f)
        if (p == null) { if (ghost != null) a.hint(GameActivity.H_NO_ROOM); ghost = null; ghostMesh = null; return }
        showDragGhost(Kind.PLATE, p, s)
    }
    private fun showDragGhost(k: Kind, pp: Piece, pin: IntArray) {
        val same = ghostTray == dragTray && (ghost?.let { g -> g.kind == pp.kind && g.lo.contentEquals(pp.lo) && g.size.contentEquals(pp.size) } ?: false)
        if (!same) {
            ghost = pp; ghostTray = dragTray; ghostMesh = pieceMesh(pp); setPin(pin)
            a.sound(Sfx.TICK, 1.2f + 0.08f * pp.cellCount.coerceAtMost(12), 0.08f)
            pinInfo(pp, pin)
        }
    }

    // ---------------------------------------------------------------- 0.8.1: the chosen hole, marked (founder 12-01: "see which hole is on top of the one we choose")
    /** a brass post through the chosen hole, drawn over the see-through piece so it always shows */
    private var pinMesh: FloatBuffer? = null
    private fun setPin(c: IntArray?) {
        pinMesh = c?.let { val o = ArrayList<Float>(); box(o, it[0] + 0.3f, it[1] - 0.25f, it[2] + 0.3f, it[0] + 0.7f, it[1] + 1.25f, it[2] + 0.7f, BooleanArray(6)); buf(o.toFloatArray()) }
    }
    /** which of the piece's holes sits on the chosen one, in words */
    private fun pinInfo(p: Piece, c: IntArray) {
        when (p.kind) {
            Kind.BEAM -> {
                val n = p.cellCount; val i = (0..2).sumOf { c[it] - p.lo[it] } + 1
                val end = i == 1 || i == n
                a.pinHint("Beam · $n holes · your hole: " + (if (end) "the end" else "#$i"), "Viga · $n agujeros · tu agujero: " + (if (end) "la punta" else "#$i"))
            }
            Kind.PLATE -> {
                val along = if (p.axis == Axis.X) 0 else 2; val across = 2 - along
                val i = c[along] - p.lo[along]; val j = c[across] - p.lo[across]
                val (en, es) = when {
                    (i == 0 || i == 4) && (j == 0 || j == 2) -> "corner" to "esquina"
                    i == 2 && j == 1 -> "centre" to "centro"
                    j == 1 -> "middle of the short side" to "centro del lado corto"
                    else -> "hole ${i + 1} of 5 on the long side" to "agujero ${i + 1} de 5 del lado largo"
                }
                a.pinHint("Plate · your hole: $en", "Placa · tu agujero: $es")
            }
            Kind.WHEEL -> {
                val hub = p.hub()
                if (hub.contentEquals(c)) a.pinHint("Wheel · your hole: the hub (it bolts there)", "Rueda · tu agujero: el centro (se atornilla ahí)")
                else a.pinHint("Wheel · it stands on your hole · the hub is above", "Rueda · se para en tu agujero · el centro queda arriba")
            }
            else -> {}
        }
    }

    private fun commitGhost() {
        val gp = ghost ?: return
        val b = on(ghostTray); val ms = if (ghostTray) trayMeshes else meshes
        val where = if (ghostTray) "tray: " else ""
        if (gp.kind == Kind.BRACE) {
            val st = braceA ?: return
            val p = b.placeBrace(gp, st.nx, st.ny, st.nz) ?: return
            ms[p.id] = pieceMesh(p); rebuildBolts()
            undo.add(Act.Placed(p.id, ghostTray))
            a.sound(Sfx.CLANK, 1.1f, 0.8f); a.sound(Sfx.RATCHET, 1.1f, 0.8f); a.buzz(25)
            a.diary("${where}brace #${p.id} from ${p.x},${p.y},${p.z} to ${p.end!!.joinToString(",")} · bolted at both ends")
            changed(); a.onBraced()
            return
        }
        val p = (if (gp.end != null) b.placePiece(gp) else b.placeExact(gp.kind, gp.axis, gp.x, gp.y, gp.z, gp.flip)) ?: return
        ms[p.id] = pieceMesh(p)
        undo.add(Act.Placed(p.id, ghostTray))
        a.sound(Sfx.CLANK, 0.9f + 0.25f * (9 - p.cellCount.coerceAtMost(9)) / 9f, 0.9f); a.buzz(14)
        a.diary("${where}placed ${p.kind.label} #${p.id} at ${p.x},${p.y},${p.z} ${p.axis}" + (if (ghostTray) " · ${tray.pieces.size - 1} on the tray" else " · height ${build.height()} · deck ${build.deckHeight()}"))
        changed()
        if (!ghostTray) a.guide(GameActivity.G_PLACED) else if (tray.pieces.size == 2) a.onFirstTrayPiece()
    }
    private fun bolt(hit: Hit) {
        val on = on(pickedTray)
        val b = on.boltAt(hit)
        if (b == null) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.hint(GameActivity.H_NO_BOLT); return }
        undo.add(Act.Bolted(b, pickedTray)); rebuildBolts()
        a.sound(Sfx.RATCHET, 1f, 0.9f); a.buzz(25)
        val locked = on.locked(b.a, b.b)
        val how = when { on.collar(b) -> "collar (wheel fixed on the axle)"; on.bearing(b) -> "bearing (the axle turns in the hole)"; locked -> "locked solid"; else -> "pivot (one bolt)" }
        a.diary("${if (pickedTray) "tray: " else ""}bolted #${b.a} to #${b.b} · ${on.bolts.size} bolts · $how")
        changed()
        when { on.collar(b) -> a.onAxleBolt(true); on.bearing(b) -> a.onAxleBolt(false); else -> a.onBolted(locked) }
        a.guide(GameActivity.G_BOLTED)
    }

    // ---------------------------------------------------------------- groups: lift off the tray, set onto the model
    /** [copy] = 0.7.0: carry a copy and leave the group on the tray, to set down as many as needed (founder 12-01) */
    fun lift(copy: Boolean = false) = post {
        if (kit != null || phase != Phase.BUILD || sim != null || tray.pieces.size < 2) return@post
        carry = tray.group(); carryCopy = copy; carryOff = null; carryMeshes = emptyList(); carryCell = null; clearPreview()
        a.sound(Sfx.RATCHET, if (copy) 1.5f else 1.3f, 0.5f)
        a.diary("${if (copy) "copied" else "lifted"} a group off the tray: ${carry!!.pieces.size} pieces, ${carry!!.bolts.size} bolts")
        a.onCarry(true)
    }
    fun putBack() = post { if (carry == null) return@post; carrySnap?.let { if (carryMode != CARRY_TRAY) { restoreSnap(it); return@post } }; carry = null; carryOff = null; carryMeshes = emptyList(); a.sound(Sfx.TICK, 0.9f, 0.4f); a.onCarry(false) }
    /** 0.8.6 (founder 12-01: "I can move a piece but I can't set it up or down"): a carried beam or axle stands up or lies down */
    val carryTippable get() = carry?.pieces?.singleOrNull()?.end != null && carryMode != CARRY_TRAY
    fun tipCarry() = post {
        val g = carry ?: return@post
        val p = g.pieces.singleOrNull() ?: return@post
        if (p.end == null) return@post
        val n = p.cellCount; val up = p.size[1] > 1
        val ne = if (up) intArrayOf(p.lo[0] + n - 1, p.lo[1], p.lo[2]) else intArrayOf(p.lo[0], p.lo[1] + n - 1, p.lo[2])
        carry = Group(listOf(Piece(p.id, p.kind, p.lo[0], p.lo[1], p.lo[2], if (up) Axis.X else Axis.Y, p.flip, ne)), emptyList())
        carryOff = null; carryMeshes = emptyList()
        carryCell?.let { aimAt(it) }
        a.sound(Sfx.TICK, 1.2f, 0.4f)
        a.diary("moving piece: " + if (up) "laid down" else "stood up")
    }
    fun turnCarry() = post {
        val g = carry ?: return@post
        carry = g.turned(); carryOff = null; carryMeshes = emptyList()
        carryCell?.let { aimAt(it) }
        a.sound(Sfx.TICK, 1.0f, 0.4f)
    }
    val carrying get() = carry != null
    private var carryCopy = false
    /** 0.8.3: what is being carried: a tray group, a model piece being moved, or a kit's first piece being moved */
    private var carryMode = CARRY_TRAY
    private var carrySnap: Act.Cleared? = null

    /**
     * 0.8.3 (founder 12-01: "move the beam from the spot it's set"): a long press on a placed piece picks it up; it follows the
     * finger like a group and lands where the finger lifts. Its bolts come out (they no longer line up). In a guided kit this
     * works for the first piece only, and the whole model moves with it. Undo puts it back.
     */
    private fun startMove(x: Float, y: Float) {
        if (phase != Phase.BUILD || sim != null || carry != null) return
        val hit = pick(x, y) ?: return
        if (pickedTray || hit.piece == Build.BASE_ID) return
        val p = build.piece(hit.piece) ?: return
        if (p.kind == Kind.WEIGHT && kit == null) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.kitSays("The iron block stays where the mission put it.", "El bloque de hierro se queda donde lo puso la misión."); return }
        val k = kit
        val guided = k != null && kitGuided
        val first = guided && kitStep == 1 && geo()!!.steps[0].piece?.let { samePiece(p, it) } == true && !k!!.steps[0].onTray
        val extra = guided && !first && !isKitPiece(p, false)
        if (guided && !first && !extra) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(GameActivity.KH_MOVE_FIRST); return }
        clearPreview(); dragA = null; braceA = null
        carrySnap = Act.Cleared(build.save(), tray.save(), kitStep, kitDx, kitDz)
        build.remove(p.id)
        if (first) { kitStep = 0; setOff(0, 0) }
        carry = Group(listOf(p), emptyList()); carryMode = if (first) CARRY_KIT_FIRST else CARRY_PIECE; carryCopy = false
        carryOff = null; carryMeshes = emptyList(); carryCell = null
        downX = x; downY = y; lastX = x; lastY = y; moved = false; downOnBuild = true
        rebuildAll()
        a.sound(Sfx.RATCHET, 1.4f, 0.5f); a.buzz(30)
        a.diary("picked up ${p.kind.label} #${p.id} to move it" + if (first) " (kit's first piece)" else if (extra) " (not a kit piece yet)" else "")
        a.onCarry(true); a.onMoveStarted()
        carryAim(x, y)
    }
    private fun restoreSnap(sn: Act.Cleared) {
        build.load(sn.buildSave); tray.load(sn.traySave); kitStep = sn.kitStep; setOff(sn.dx, sn.dz)
        carry = null; carryOff = null; carryMeshes = emptyList(); carryMode = CARRY_TRAY; carrySnap = null
        rebuildAll(); changed(); a.onCarry(false)
    }

    // ---- 0.8.3: a guided kit stands wherever its first piece went
    private var kitDx = 0; private var kitDz = 0
    private var kitRun: Kit? = null
    private fun setOff(dx: Int, dz: Int) { if (dx != kitDx || dz != kitDz) { kitDx = dx; kitDz = dz; kitRun = null } }
    /** the kit as it is being built here: moved to where its first piece went */
    private fun geo(): Kit? { val k = kit ?: return null; if (kitDx == 0 && kitDz == 0) return k; return kitRun ?: k.shifted(kitDx, kitDz).also { kitRun = it } }
    private fun snap() = Act.Cleared(build.save(), tray.save(), kitStep, kitDx, kitDz)
    /** the same piece in the same place, whatever its id (beams of any kind count as beams) */
    private fun samePiece(p: Piece, q: Piece): Boolean {
        val kp = if (p.kind.isBeam) Kind.BEAM else p.kind; val kq = if (q.kind.isBeam) Kind.BEAM else q.kind
        if (kp != kq || !p.lo.contentEquals(q.lo) || !p.size.contentEquals(q.size)) return false
        if (p.kind == Kind.WHEEL || p.kind == Kind.BRACKET) return p.axis == q.axis && p.flip == q.flip
        return true
    }
    /** a piece the manual already put in (it stays until Undo); anything else is the player's own extra */
    private fun isKitPiece(p: Piece, onTray: Boolean): Boolean {
        val k = geo() ?: return false
        val b = Build(); val t = Build(Kind.TRAY); if (!k.apply(b, t, kitStep)) return false
        return (if (onTray) t else b).pieces.any { it.id != Build.BASE_ID && samePiece(it, p) }
    }
    private fun sameShape(g: Piece, p0: Piece): Boolean =
        (if (g.kind.isBeam) Kind.BEAM else g.kind) == (if (p0.kind.isBeam) Kind.BEAM else p0.kind) && g.size.contentEquals(p0.size) && g.lo[1] == p0.lo[1] &&
            (g.kind != Kind.WHEEL && g.kind != Kind.BRACKET || (g.axis == p0.axis && g.flip == p0.flip))

    /**
     * 0.8.4 (founder 12-01: "it goes straight into the determined place and bolts itself after one click"): in a kit the
     * player places every piece and every bolt alone, like free building. The manual only checks: a match ticks the step
     * off; anything else stays where it was put, and the tip says what is different (Move, Erase or Undo fix it).
     */
    private fun guidedCommit() {
        val g = ghost ?: return
        val k = geo() ?: return
        val st = k.steps.getOrNull(kitStep)
        val p0 = kit!!.steps[0].piece
        if (kitStep == 0 && st != null && p0 != null && !st.onTray && !ghostTray && sameShape(g, p0)) { if (kitStartAt(g)) return }
        val sn = snap(); val n = undo.size; val wasTray = ghostTray
        commitGhost()
        if (undo.size == n) return
        undo.removeAt(undo.size - 1); undo.add(sn)
        if (kitCheck()) return
        val want = st?.piece
        val en: String; val es: String
        when {
            st == null -> { en = "The model is done: this one is extra. Erase takes it off."; es = "El modelo ya está: esta sobra. Borrar la quita." }
            want == null -> { en = "This step is bolts: pick Bolt and tap each glowing bolt."; es = "Este paso son pernos: elige Perno y toca cada perno que brilla." }
            st!!.onTray != wasTray -> { en = if (st.onTray) "The green one is on the side tray, not on the model." else "The green one is on the model, not on the tray."
                                       es = if (st.onTray) "La verde va en la bandeja, no en el modelo." else "La verde va en el modelo, no en la bandeja." }
            (if (g.kind.isBeam) Kind.BEAM else g.kind) != (if (want!!.kind.isBeam) Kind.BEAM else want.kind) -> { en = "The manual wants a different piece here: the one shown in green."; es = "La guía pide otra pieza aquí: la que se ve en verde." }
            !g.size.contentEquals(want!!.size) -> {
                if (want.kind.isBeam) { val nn = want.cellCount; val up = want.size[1] > 1
                    en = "The green beam is $nn holes long, " + (if (up) "standing up." else "lying down that way."); es = "La viga verde mide $nn agujeros, " + (if (up) "de pie." else "acostada en esa dirección.") }
                else { en = "Turn it to lie like the green one (↻)."; es = "Gírala para que quede como la verde (↻)." } }
            else -> {
                val dy = g.lo[1] - want!!.lo[1]; val side = abs(g.lo[0] - want.lo[0]) + abs(g.lo[2] - want.lo[2])
                en = (if (dy > 0) "$dy hole${if (dy > 1) "s" else ""} too high. " else if (dy < 0) "${-dy} hole${if (dy < -1) "s" else ""} too low. " else "") +
                     (if (side > 0) "$side hole${if (side > 1) "s" else ""} off to the side. " else "") + "Pick Move and slide it onto the green one."
                es = (if (dy > 0) "$dy agujero(s) muy arriba. " else if (dy < 0) "${-dy} agujero(s) muy abajo. " else "") +
                     (if (side > 0) "$side agujero(s) a un lado. " else "") + "Elige Mover y deslízala sobre la verde."
            }
        }
        a.diary("kit ${k.id} step ${kitStep + 1}: placed ${g.kind.label} at ${g.lo.joinToString(",")} size ${g.size.joinToString("x")}, not the manual's" + (want?.let { " (${it.kind.label} at ${it.lo.joinToString(",")} size ${it.size.joinToString("x")})" } ?: "") + " · it stays")
        a.kitSays(en, es)
    }
    /** in a kit, one bolt per tap, and only the manual's bolts (a stray bolt could lock a hinge the model needs) */
    private fun guidedBolt(hit: Hit) {
        val k = geo() ?: return
        val st = k.steps.getOrNull(kitStep)
        if (st == null || st.bolts.isEmpty() || st.attach != null) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.kitSays("No bolts yet: step ${kitStep + 1} is a piece (see 📖 Manual). Bolts come once it's in.", "Aún no hay pernos: el paso ${kitStep + 1} es una pieza (mira el 📖 Manual). Los pernos vienen después."); return }
        if (st.onTray != pickedTray) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(GameActivity.KH_BOLT); return }
        val sn = snap()
        val on = on(pickedTray)
        // a manual bolt through the tapped hole goes in as the manual has it (so every kit bolt can be reached with a tap)
        val missing = st.bolts.filter { w -> on.bolts.none { it.same(w) } }
        fun near(w: Bolt, cx: Int, cy: Int, cz: Int) = (w.ax == cx && w.ay == cy && w.az == cz) || (w.bx == cx && w.by == cy && w.bz == cz)
        val direct = missing.firstOrNull { near(it, hit.x, hit.y, hit.z) } ?: missing.firstOrNull { near(it, hit.x + hit.nx, hit.y + hit.ny, hit.z + hit.nz) || near(it, hit.x - hit.nx, hit.y - hit.ny, hit.z - hit.nz) }
        val b = if (direct != null) direct.also { on.bolts.add(it) } else on.boltAt(hit) ?: run { a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(GameActivity.KH_BOLT); return }
        if (st.bolts.none { it.same(b) }) { on.bolts.remove(b); a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(GameActivity.KH_BOLT); a.diary("kit ${k.id}: a bolt not in the manual, refused"); return }
        undo.add(sn)
        a.sound(Sfx.RATCHET, 1f, 0.9f); a.buzz(25)
        val left = st.bolts.count { w -> on.bolts.none { it.same(w) } }
        a.diary("kit ${k.id} step ${kitStep + 1}: bolt in · $left to go")
        if (!kitCheck()) { rebuildBolts(); changed(); a.kitSays(if (left == 1) "One more glowing bolt." else "$left more glowing bolts.", if (left == 1) "Falta un perno que brilla." else "Faltan $left pernos que brillan.") }
    }
    /** ticks off every step the model now matches; true if at least one */
    private fun kitCheck(): Boolean {
        val k = geo() ?: return false
        val from = kitStep
        while (kitStep < k.steps.size) {
            val st = k.steps[kitStep]
            if (st.attach != null) break
            val on = if (st.onTray) tray else build
            val pieceOk = st.piece?.let { w -> on.pieces.any { it.id != Build.BASE_ID && samePiece(it, w) } } ?: true
            if (!pieceOk || !st.bolts.all { w -> on.bolts.any { it.same(w) } }) break
            kitStep++
        }
        if (kitStep == from) return false
        a.diary("kit ${k.id} step $kitStep of ${k.steps.size}: matches the manual")
        a.sound(Sfx.CLANK, 1.2f, 0.5f)
        rebuildAll(); changed()
        return true
    }
    /** 0.8.4 Erase tool: one piece comes off with its bolts; in a kit, only the player's extras (kit steps go back with Undo) */
    private fun erase(x: Float, y: Float) {
        val hit = pick(x, y) ?: return
        val tr = pickedTray
        if (hit.piece == Build.BASE_ID) return
        val on = on(tr); val p = on.piece(hit.piece) ?: return
        if (kit != null && kitGuided && isKitPiece(p, tr)) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.kitSays("That's a kit piece: Undo takes kit steps back.", "Es una pieza del kit: Deshacer regresa los pasos del kit."); return }
        val sn = snap()
        on.remove(p.id); undo.add(sn)
        rebuildAll()
        a.sound(Sfx.RATCHET, 0.7f, 0.7f); a.buzz(20)
        a.diary("erased ${if (tr) "tray " else ""}${p.kind.label} #${p.id} and its bolts · Undo brings it back")
        changed(); a.kitSays("Erased. Undo brings it back.", "Borrada. Deshacer la regresa.")
    }

    /** the player put the kit's first piece at [g]: if it is the same piece, turned the same way, and the whole model fits there, the model follows */
    private fun kitStartAt(g: Piece, sn: Act.Cleared = snap()): Boolean {
        val k = kit ?: return false
        val p0 = k.steps[0].piece ?: return false
        if (g.kind != p0.kind || !g.size.contentEquals(p0.size) || g.flip != p0.flip || (g.kind == Kind.WHEEL && g.axis != p0.axis)) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(GameActivity.KH_SHAPE); return false }
        if (g.lo[1] != p0.lo[1]) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(GameActivity.KH_ON_BASE); return false }
        val dx = g.lo[0] - p0.lo[0]; val dz = g.lo[2] - p0.lo[2]
        if (!k.fitsShifted(dx, dz)) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(GameActivity.KH_NO_ROOM_KIT); return false }
        setOff(dx, dz)
        if (!geo()!!.apply(build, tray, 1)) { setOff(0, 0); k.apply(build, tray, 0); return false }
        kitStep = 1; undo.add(sn)
        a.sound(Sfx.CLANK, 0.9f, 0.9f); a.buzz(14)
        a.diary("kit ${k.id} step 1 of ${k.steps.size}: first piece on a hole of the player's choice, the model moved $dx,$dz")
        a.onKitOffset(k, dx, dz)
        rebuildAll(); changed()
        return true
    }
    /** the finger over the model: the group goes where one of its bottom cells covers the cell in front of the touched face */
    private fun carryAim(x: Float, y: Float): Boolean {
        val hit = pickModel(x, y) ?: return false
        val c = intArrayOf(hit.x + hit.nx, hit.y + hit.ny, hit.z + hit.nz)
        carryCell = c; aimAt(c); return true
    }
    private fun aimAt(c: IntArray) {
        val g = carry ?: return
        val off = build.groupProposal(g, c[0], c[1], c[2])
        if (off == null) { if (carryOff != null) a.hint(GameActivity.H_NO_ROOM); carryOff = null; carryMeshes = emptyList(); return }
        if (carryOff?.contentEquals(off) == true) return
        carryOff = off; carryMeshes = groupMeshes(g.moved(off[0], off[1], off[2])); a.sound(Sfx.TICK, 1.6f, 0.08f)
    }
    private fun setGroupDown() {
        val g = carry ?: return
        val sn = carrySnap
        if (carryMode != CARRY_TRAY && sn != null) {
            val off = carryOff
            if (off == null) { a.hint(GameActivity.H_NO_ROOM); restoreSnap(sn); a.diary("move: no room there, the piece went back"); return }
            val moved = g.moved(off[0], off[1], off[2]).pieces[0]
            if (carryMode == CARRY_KIT_FIRST) {
                carry = null; carryOff = null; carryMeshes = emptyList(); carryMode = CARRY_TRAY; carrySnap = null; a.onCarry(false)
                if (!kitStartAt(moved, sn)) restoreSnap(sn)
                return
            }
            val ids = build.placeGroup(g, off[0], off[1], off[2]) ?: run { restoreSnap(sn); return }
            carry = null; carryOff = null; carryMeshes = emptyList(); carryMode = CARRY_TRAY; carrySnap = null
            undo.add(sn)
            rebuildAll()
            a.sound(Sfx.CLANK, 0.9f, 0.9f); a.buzz(20)
            a.diary("moved ${moved.kind.label} to ${moved.lo.joinToString(",")} (now #${ids.values.first()}) · its bolts came out")
            changed(); a.onCarry(false)
            if (!(kit != null && kitGuided && kitCheck())) a.onPieceMoved()
            return
        }
        val off = carryOff ?: run { a.hint(GameActivity.H_NO_ROOM); return }
        val snap = tray.save()
        val ids = build.placeGroup(g, off[0], off[1], off[2]) ?: return
        if (!carryCopy) tray.reset()
        carry = null; carryOff = null; carryMeshes = emptyList()
        undo.add(Act.Attached(ids.values.toList(), snap))
        rebuildAll()
        a.sound(Sfx.CLANK, 0.75f, 1f); a.buzz(30)
        a.diary("set the group down on the model: ${ids.size} pieces at offset ${off.joinToString(",")} · bolt it on")
        changed(); a.onCarry(false); a.onGroupSet()
    }
    private fun groupMeshes(g: Group): List<FloatBuffer> {
        val l = g.pieces.map { pieceMesh(it) }.toMutableList()
        if (g.bolts.isNotEmpty()) { val o = ArrayList<Float>(); for (b in g.bolts) { hexOf(o, b, true); hexOf(o, b, false) }; l.add(buf(o.toFloatArray())) }
        return l
    }

    fun doUndo() = post {
        if (phase != Phase.BUILD || sim != null || carry != null) return@post
        dropHand()
        val k = kit
        if (k != null && kitGuided) {
            val last = undo.lastOrNull()
            if (last is Act.Cleared) { undo.removeAt(undo.size - 1); kitStep = last.kitStep; setOff(last.dx, last.dz); build.load(last.buildSave); tray.load(last.traySave) }
            else if (kitStep > 0) { kitStep--; if (kitStep == 0) setOff(0, 0); geo()!!.apply(build, tray, kitStep) } else return@post
            a.onKitOffset(k, kitDx, kitDz)
            a.diary("undo in kit ${k.id}: back to step $kitStep of ${k.steps.size}")
            rebuildAll(); a.sound(Sfx.TICK, 0.9f, 0.5f); changed(); return@post
        }
        when (val u = undo.removeLastOrNull() ?: return@post) {
            is Act.Placed -> { on(u.tray).remove(u.id); (if (u.tray) trayMeshes else meshes).remove(u.id); rebuildBolts() }   // a brace's two bolts go with it
            is Act.Bolted -> { on(u.tray).bolts.removeAll { it.same(u.b) }; rebuildBolts() }
            is Act.Attached -> { for (id in u.ids) build.remove(id); tray.load(u.traySave); rebuildAll() }   // the group goes back on the tray
            is Act.Cleared -> { build.load(u.buildSave); tray.load(u.traySave); rebuildAll(); a.diary("undo: the build is back as it was (${build.pieces.size - 1} pieces)") }
        }
        a.sound(Sfx.TICK, 0.9f, 0.5f); changed(); a.diary("undo · ${build.pieces.size - 1} pieces")
    }
    /** 0.8.0, the ↺ button (founder 12-01: "a reset button for each build"): this build only, stars stay; Undo brings it back */
    fun resetBuild() = post {
        if (phase == Phase.TEST || sim != null) endTest()
        if (build.pieces.size <= 1 && tray.pieces.size <= 1 && (kit == null || !kitGuided || kitStep == 0)) { a.sound(Sfx.TICK, 0.7f, 0.3f); return@post }
        undo.add(Act.Cleared(build.save(), tray.save(), kitStep, kitDx, kitDz))
        carry = null; carryOff = null; carryMeshes = emptyList(); clearPreview(); dropHand()
        val k = kit
        if (k != null && kitGuided) { kitStep = 0; setOff(0, 0); k.apply(build, tray, 0); a.onKitOffset(k, 0, 0) } else { build.reset(); tray.reset() }
        rebuildAll(); changed(); a.onCarry(false)
        a.sound(Sfx.RATTLE, 1.2f, 0.5f); a.buzz(20)
        a.diary("reset" + (kit?.let { " (kit ${it.id})" } ?: " (${mission.id})") + " · Undo brings it back")
        a.onReset()
    }
    fun startOver() = post {
        if (phase == Phase.TEST || sim != null) endTest()
        carry = null; carryOff = null; carryMeshes = emptyList()
        val k = kit
        if (k != null && kitGuided) { kitStep = 0; setOff(0, 0); k.apply(build, tray, 0); a.onKitOffset(k, 0, 0) } else { build.reset(); tray.reset() }
        undo.clear(); rebuildAll(); changed(); a.onCarry(false); a.diary("start over" + (kit?.let { " (kit ${it.id})" } ?: ""))
    }
    fun loadDemo(bolts: Int = 2) = post {
        if (phase == Phase.TEST) endTest()
        if (mission == Mission.BRIDGE) com.metavitae.arbuild.engine.Demo.bridge(build, bolts)
        else if (mission == Mission.CART) com.metavitae.arbuild.engine.Demo.cart(build, bolts > 0)
        else if (mission == Mission.DRAWBRIDGE) com.metavitae.arbuild.engine.Demo.drawbridge(build, when (bolts) { 0 -> 0; 3 -> 2; else -> 1 })
        else if (mission == Mission.RAMP) com.metavitae.arbuild.engine.Demo.axleCart(build, bolts > 0)
        else com.metavitae.arbuild.engine.Demo.tower(build, bolts > 0)
        undo.clear(); rebuildAll(); changed()
        if (phase == Phase.PLACING && !arOn) phase = Phase.BUILD
        a.diary("demo tower loaded: ${build.pieces.size - 1} pieces, ${build.bolts.size} bolts")
    }

    /** switch to another mission, its own saved build and its own tray */
    fun switchMission(m: Mission, saved: String?, traySaved: String?) = post {
        if (phase == Phase.TEST || sim != null) endTest()
        dropHand(); mission = m; kit = null; carry = null; carryOff = null; carryMeshes = emptyList(); carryMode = CARRY_TRAY; carrySnap = null; kitDx = 0; kitDz = 0; kitRun = null
        if (saved == null) build.reset() else build.load(saved)
        if (traySaved == null) tray.reset() else tray.load(traySaved)
        undo.clear(); rebuildAll(); changed()
        a.diary("mission: ${m.title} · ${build.pieces.size - 1} saved pieces · ${tray.pieces.size - 1} on the tray")
    }
    /** the tray saved with the mission, at start */
    fun loadTray(s: String?) = post { if (s != null && kit == null) { tray.load(s); rebuildAll(); changed() } }

    // ---------------------------------------------------------------- kits (0.6.0): a known model, step by step
    private var kitGhostTray = false
    private var kitGroup: Group? = null
    private var kitGroupMeshes: List<FloatBuffer> = emptyList()
    /** open a kit: [guided] = the manual's ghosts on the base from [step]; else the player's own free build ([freeSave], [freeTray]) */
    fun enterKit(k: Kit, guided: Boolean, step: Int, freeSave: String?, freeTray: String?, dx: Int = 0, dz: Int = 0) = post {
        if (phase == Phase.TEST || sim != null) endTest()
        dropHand(); kit = k; kitGuided = guided; carry = null; carryOff = null; carryMeshes = emptyList(); carryMode = CARRY_TRAY; carrySnap = null; clearPreview()
        kitDx = 0; kitDz = 0; kitRun = null
        kitModel = Build().also { k.apply(it, Build(Kind.TRAY), k.steps.size) }
        if (guided) {
            kitStep = step.coerceIn(0, k.steps.size)
            if (kitStep > 0 && k.fitsShifted(dx, dz)) setOff(dx, dz)
            if (!geo()!!.apply(build, tray, kitStep)) { kitStep = 0; setOff(0, 0); k.apply(build, tray, 0) }
        } else {
            if (freeSave == null) build.reset() else build.load(freeSave)
            if (freeTray == null) tray.reset() else tray.load(freeTray)
        }
        undo.clear(); rebuildAll(); changed()
        a.diary("kit: ${k.title} · " + if (guided) "manual on the base, step $kitStep of ${k.steps.size}" else "own build from the picture, ${build.pieces.size - 1} pieces")
    }
    // ---------------------------------------------------------------- 0.9.0: the part in your hand
    /** the step's part has been taken from the manual card */
    @Volatile var handOn = false; private set
    private var handMeshes: List<FloatBuffer> = emptyList()
    private var handTray = false
    /** take (or put back) the part the manual's step shows */
    fun takePart() = post {
        if (phase != Phase.BUILD || sim != null || kit == null || !kitGuided) return@post
        val st = geo()?.steps?.getOrNull(kitStep) ?: return@post
        if (st.piece == null && st.attach == null) { a.onKitHint(GameActivity.KH_BOLT); return@post }
        handOn = !handOn; handMeshes = emptyList()
        a.sound(if (handOn) Sfx.RATCHET else Sfx.TICK, if (handOn) 1.5f else 0.9f, 0.45f); a.buzz(12)
        a.onHand(handOn)
    }
    private fun dropHand() { if (handOn) { handOn = false; handMeshes = emptyList(); a.onHand(false) } }
    /** the step's piece (or group) where it belongs, in its mat's cells */
    private fun handTarget(st: KitStep): Group? = when {
        st.attach != null -> kitGroup?.moved(st.attach!![0], st.attach!![1], st.attach!![2])
        st.piece != null -> Group(listOf(st.piece!!), emptyList())
        else -> null
    }
    /** a part's handle: its lowest cell nearest its middle (the finger holds it there) */
    private fun handleOf(g: Group): IntArray {
        val cs = g.pieces.flatMap { p -> spotsOf(p) }
        val y0 = cs.minOf { it[1] }; val mx = cs.sumOf { it[0] } / cs.size.toFloat(); val mz = cs.sumOf { it[2] } / cs.size.toFloat()
        return cs.filter { it[1] == y0 }.minBy { abs(it[0] - mx) + abs(it[2] - mz) }
    }
    /** where a part is, for finger checks: its cells, or a cord's tie points */
    private fun spotsOf(p: Piece): List<IntArray> = if (p.kind.cord) p.points() else p.cells().ifEmpty { listOf(intArrayOf(p.x, p.y, p.z)) }
    /** the part follows the finger: it sits in front of the touched hole */
    private fun handAim(x: Float, y: Float) {
        val st = geo()?.steps?.getOrNull(kitStep) ?: return
        val g = handTarget(st) ?: return
        val hit = pick(x, y) ?: run { handMeshes = emptyList(); return }
        val c = intArrayOf(hit.x + hit.nx, hit.y + hit.ny, hit.z + hit.nz); val h = handleOf(g)
        handTray = pickedTray
        handMeshes = groupMeshes(g.moved(c[0] - h[0], c[1] - h[1], c[2] - h[2]))
    }
    /** let go: near its place (on screen, fingers aren't precise) it clicks in; elsewhere it stays in the hand */
    private fun handDrop(x: Float, y: Float) {
        val k = geo() ?: return
        val st = k.steps.getOrNull(kitStep) ?: return
        val g = handTarget(st) ?: return
        handMeshes = emptyList()
        // the first piece of a model on the base: the model stands wherever you put it, if it all fits there
        if (kitStep == 0 && !st.onTray && st.piece != null) {
            val hit = pickModel(x, y)
            if (hit != null && !pickedTray) {
                // geo() is already moved by (kitDx, kitDz): add how far the handle is from where the finger let go
                val h = handleOf(g)
                val shift = intArrayOf(kitDx + hit.x + hit.nx - h[0], kitDz + hit.z + hit.nz - h[2])
                if (kit!!.fitsShifted(shift[0], shift[1])) {
                    val sn = snap(); setOff(shift[0], shift[1])
                    if (geo()!!.apply(build, tray, 1)) {
                        kitStep = 1; undo.add(sn); dropHand(); a.onKitOffset(kit!!, kitDx, kitDz)
                        a.sound(Sfx.CLANK, 0.9f, 0.9f); a.buzz(14)
                        a.diary("kit ${k.id} step 1 of ${k.steps.size}: first piece set down, the model moved ${kitDx},${kitDz}")
                        rebuildAll(); changed(); return
                    }
                    setOff(sn.dx, sn.dz); geo()!!.apply(build, tray, 0)
                }
            }
        }
        val m = if (st.onTray) trayM else buildM
        val spots = g.pieces.flatMap { p -> spotsOf(p) }.map { floatArrayOf(it[0] + 0.5f, it[1] + 0.5f, it[2] + 0.5f) }
        val reach = 90f * a.density
        val near = spots.any { c -> screenOf(c, m)?.let { hypot(it[0] - x, it[1] - y) < reach } == true }
        if (!near) {
            a.sound(Sfx.TICK, 0.7f, 0.4f)
            a.diary("kit ${k.id} step ${kitStep + 1}: set down away from its place · still in the hand")
            a.kitSays(if (st.onTray) "It goes on the side tray: look at step ${kitStep + 1} in the manual. It's still in your hand." else "Not there: look at step ${kitStep + 1} in the manual. It's still in your hand.",
                if (st.onTray) "Va en la bandeja: mira el paso ${kitStep + 1} del manual. Sigue en tu mano." else "Ahí no: mira el paso ${kitStep + 1} del manual. Sigue en tu mano.")
            return
        }
        dropHand(); kitTap(x, y, force = true)
    }
    /** a bolt step: the bolt nearest the tap (on screen) goes in, one per tap */
    private fun kitBoltTap(x: Float, y: Float) {
        val k = geo() ?: return
        val st = k.steps.getOrNull(kitStep) ?: return
        val on = if (st.onTray) tray else build; val m = if (st.onTray) trayM else buildM
        val missing = st.bolts.filter { w -> on.bolts.none { it.same(w) } }
        val best = missing.mapNotNull { w -> screenOf(floatArrayOf(w.px, w.py, w.pz), m)?.let { w to hypot(it[0] - x, it[1] - y) } }.minByOrNull { it.second }
        if (best == null || best.second > 90f * a.density) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(GameActivity.KH_BOLT); return }
        val sn = snap()
        on.bolts.add(best.first); undo.add(sn)
        a.sound(Sfx.RATCHET, 1f, 0.9f); a.buzz(25)
        val left = missing.size - 1
        a.diary("kit ${k.id} step ${kitStep + 1}: bolt in · $left to go")
        if (!kitCheck()) { rebuildBolts(); changed(); a.kitSays(if (left == 1) "One more bolt." else "$left more bolts.", if (left == 1) "Falta un perno." else "Faltan $left pernos.") }
    }

    /** the tap with the right tool, near the next step's ghost (on screen: AR fingers are not precise), puts it in */
    private fun kitTap(x: Float, y: Float, x2: Float = x, y2: Float = y, force: Boolean = false) {
        val k = geo() ?: return
        val st = k.steps.getOrNull(kitStep) ?: run { a.onKitHint(GameActivity.KH_DONE); return }
        val att = st.attach
        if (!force && att == null && tool != st.piece?.kind) { a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(GameActivity.KH_TOOL); return }
        val m = if (st.onTray) trayM else buildM
        val spots: List<FloatArray> = when {
            att != null -> (kitGroup ?: return).moved(att[0], att[1], att[2]).pieces.flatMap { it.cells() }.map { floatArrayOf(it[0] + 0.5f, it[1] + 0.5f, it[2] + 0.5f) }
            st.piece != null -> spotsOf(st.piece!!).map { floatArrayOf(it[0] + 0.5f, it[1] + 0.5f, it[2] + 0.5f) }
            else -> st.bolts.map { floatArrayOf(it.px, it.py, it.pz) }
        }
        val reach = 70f * a.density
        if (!force && spots.none { c -> screenOf(c, m)?.let { hypot(it[0] - x, it[1] - y) < reach || hypot(it[0] - x2, it[1] - y2) < reach } == true }) {
            a.sound(Sfx.TICK, 0.7f, 0.4f); a.onKitHint(if (att == null && st.piece == null) GameActivity.KH_BOLT else GameActivity.KH_GHOST); return
        }
        val sn = snap()
        if (!k.apply(build, tray, kitStep + 1)) { a.diary("kit step ${kitStep + 1}: did not fit"); k.apply(build, tray, kitStep); return }
        kitStep++; undo.add(sn)
        when {
            att != null -> { a.sound(Sfx.CLANK, 0.75f, 1f); a.buzz(30) }
            st.piece != null -> { a.sound(Sfx.CLANK, 0.9f + 0.25f * (9 - st.piece!!.cellCount.coerceAtMost(9)) / 9f, 0.9f); a.buzz(14) }
            else -> { a.sound(Sfx.RATCHET, 1f, 0.9f); a.buzz(25) }
        }
        a.diary("kit ${k.id} step $kitStep of ${k.steps.size}: " + when {
            att != null -> "group set on the model"
            st.piece != null -> (if (st.onTray) "tray: " else "") + "${st.piece!!.kind.label} at ${st.piece!!.x},${st.piece!!.y},${st.piece!!.z} ${st.piece!!.axis}"
            else -> (if (st.onTray) "tray: " else "") + "${st.bolts.size} bolts"
        })
        rebuildAll(); changed()
    }
    /** where a point in cells (of the model, or of the tray with [m] = trayM) shows on screen (null = behind the camera) */
    private fun screenOf(c: FloatArray, m: FloatArray = buildM): FloatArray? {
        Matrix.multiplyMM(tmp, 0, vp, 0, m, 0)
        v4[0] = c[0]; v4[1] = c[1]; v4[2] = c[2]; v4[3] = 1f
        Matrix.multiplyMV(r4, 0, tmp, 0, v4, 0)
        if (r4[3] <= 1e-4f) return null
        return floatArrayOf((r4[0] / r4[3] + 1f) / 2f * w, (1f - r4[1] / r4[3]) / 2f * h)
    }
    private fun rebuildKitGhost() {
        val k = geo()?.takeIf { kitGuided }; val st = k?.steps?.getOrNull(kitStep)
        kitGhostTray = st?.onTray == true
        kitGhost = st?.piece?.let { pieceMesh(it) }
        kitBolts = st?.bolts?.takeIf { it.isNotEmpty() }?.let { bs -> val o = ArrayList<Float>(); for (b in bs) { hexOf(o, b, true); hexOf(o, b, false) }; buf(o.toFloatArray()) }
        val att = st?.attach
        kitGroup = if (att != null) k.groupAt(kitStep) else null
        kitGroupMeshes = kitGroup?.let { g -> groupMeshes(g.moved(att!![0], att[1], att[2])) } ?: emptyList()
    }

    private fun changed() {
        a.onTrayState(if (kit == null) mission else null, tray.save(), tray.pieces.size > 1, carry != null)
        kit?.let { k ->
            if (kitGuided) { goalMet = kitStep >= k.steps.size; a.onKitChanged(k, kitStep) }
            else a.onKitFree(k, build.save(), tray.save(), build.pieces.size - 1)
            return
        }
        val loose = build.pieces.count { it.id != Build.BASE_ID && build.boltCount(it.id) == 0 }
        val j = build.joints()
        goalMet = mission.ready(build)
        a.onBuildChanged(mission, build.save(), build.pieces.size - 1, build.bolts.size, loose, j.hinges.size, build.deckHeight(),
            mission.missing(build, false), mission.missing(build, true))
    }

    // ---------------------------------------------------------------- the shake test
    fun startTest() = post {
        if (phase != Phase.BUILD || sim != null) return@post
        clearPreview(); dropHand()
        val load = if (kit == null && mission.ready(build)) mission.load(build) else null
        sim = Sim(build, load, testKind); phase = Phase.TEST
        loadMesh = load?.let { l -> val o = ArrayList<Float>(); box(o, l.x + 0.03f, l.y + 0.03f, l.z + 0.03f, l.x + l.sx - 0.03f, l.y + l.sy - 0.03f, l.z + l.sz - 0.03f, BooleanArray(6)); buf(o.toFloatArray()) }
        // bolt halves ride on their own piece during the test
        boltParts.clear()
        for (b in build.bolts) { boltParts.add(b.a to boltHalf(b, true)); boltParts.add(b.b to boltHalf(b, false)) }
        when (testKind) {
            TestKind.PUSH -> { a.sound(Sfx.CLANK, 0.7f, 1f); a.buzz(40) }
            TestKind.RAMP -> a.sound(Sfx.RATCHET, 0.6f, 0.8f)
            TestKind.LIFT -> { a.sound(Sfx.RATCHET, 0.7f, 1f); winchT = 0f }
            else -> a.sound(Sfx.RATTLE, 1f, 0.7f)
        }
        a.diary("${testKind.name.lowercase()} test started" + (kit?.let { " (kit ${it.id}, step $kitStep of ${it.steps.size})" } ?: "") + ": ${build.pieces.size - 1} pieces, ${build.bolts.size} bolts, ${build.groups().size} solid groups, ${sim?.hingeCount} pivots" + (if (load != null) ", iron block on" else "") +
            (if (testKind == TestKind.LIFT) (if (sim?.hasWinch == true) ", winch on the deck's hinge" else ", no hinge for the winch") else ""))
        a.onTestStarted()
    }
    private var rattleT = 0f
    private var winchT = 0f
    private fun stepTest(dt: Float) {
        val s = sim ?: return
        s.step(dt)
        // the winch ratchets while it pulls
        if (s.kind == TestKind.HOIST && s.hasHook && s.t > Sim.HOIST_WAIT && s.t < Sim.HOIST_WAIT + Sim.HOIST_PULL_S) { winchT -= dt; if (winchT <= 0f) { a.sound(Sfx.RATCHET, 1.5f, 0.3f); winchT = 0.12f } }
        if (s.kind == TestKind.LIFT && s.t < Sim.LIFT_PULL_S && s.hasWinch) { winchT -= dt; if (winchT <= 0f && s.opened < Sim.LIFT_LET_GO_DEG) { a.sound(Sfx.RATCHET, 1.3f, 0.35f); winchT = 0.16f } }
        // the table really moves: shift the picture with the same push the physics feels (x = -a / w²)
        val k = if (s.shaking) Sim.SHAKE_G * Sim.G * sin(PI.toFloat() * s.t / Sim.SHAKE_S) else 0f
        val wv = 2f * PI.toFloat() * 1.6f
        shakeX = -k * sin(wv * s.t) / (wv * wv); shakeZ = -0.6f * k * cos(wv * 0.73f * s.t) / (wv * 0.73f * wv * 0.73f) * 0.3f
        rattleT -= dt
        if (s.lastImpact > 25f && rattleT <= 0f) { a.sound(Sfx.CLANK, 0.6f + Math.random().toFloat() * 0.5f, (s.lastImpact / 150f).coerceIn(0.2f, 1f)); rattleT = 0.08f }
        if (s.shaking && rattleT <= -0.35f) { a.sound(Sfx.RATTLE, 0.9f + Math.random().toFloat() * 0.2f, 0.35f); rattleT = 0f }
        if (s.done) {
            val v = s.verdict()
            val k = kit
            val like = if (k != null && !kitGuided) kitModel?.let { Likeness.of(it, build) } ?: 0f else -1f
            val ok = v.stood && (k?.let { if (kitGuided) kitStep >= it.steps.size else like >= 0f } ?: mission.ready(build))
            a.diary("test over (${kit?.title ?: mission.title}): " + (if (v.fell.isEmpty()) "nothing fell or tipped" else "${v.fell.size} pieces fell or tipped") +
                (if (v.behind.isNotEmpty()) " · ${v.behind.size} pieces short of the line" else "") +
                (v.loadHeld?.let { if (it) " · block held" else " · block dropped" } ?: "") +
                (v.opened?.let { " · opened %.0f°".format(it) } ?: "") + " · mission " + (if (ok) "PASSED" else "not yet"))
            a.sound(if (ok) Sfx.WIN else if (v.stood) Sfx.TICK else Sfx.FAIL, 1f, 0.9f)
            if (like >= 0f) a.diary("kit ${k!!.id} own build: likeness %.0f%% · ".format(like * 100) + (if (v.stood) "held" else "did not hold"))
            if (like >= 0f) a.onKitScored(k!!, v, like) else a.onTestOver(v, ok)
            shakeX = 0f; shakeZ = 0f
            phase = Phase.BUILD   // stays frozen where it ended until "Back to building"
            frozen = true
        }
    }
    /** after the test the pieces stay where physics left them, until the player goes back to building */
    @Volatile private var frozen = false
    fun backToBuilding() = post { endTest() }
    private fun endTest() { sim?.close(); sim = null; loadMesh = null; frozen = false; boltParts.clear(); shakeX = 0f; shakeZ = 0f; phase = Phase.BUILD }

    // ---------------------------------------------------------------- the POCO: its own workbench
    private fun orbitFrame(): Boolean {
        Matrix.perspectiveM(proj, 0, 50f, w / h.toFloat(), 0.02f, 20f)
        val r = 0.70f / zoom; val ty = 0.11f
        val ex = r * cos(orbitPitch) * sin(orbitYaw); val ey = ty + r * sin(orbitPitch); val ez = r * cos(orbitPitch) * cos(orbitYaw)
        Matrix.setLookAtM(viewM, 0, ex, ey, ez, 0f, ty, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, viewM, 0)
        Matrix.setIdentityM(tableM, 0)
        eye[0] = ex; eye[1] = ey; eye[2] = ez
        if (phase == Phase.PLACING) phase = Phase.BUILD
        return true
    }

    // ---------------------------------------------------------------- the 8T: Google AR
    private fun arFrame(now: Long): Boolean {
        val s = session ?: return false
        if (!geoSet) { @Suppress("DEPRECATION") s.setDisplayGeometry(a.windowManager.defaultDisplay.rotation, w, h); geoSet = true }
        s.setCameraTextureName(camTex)
        val f = s.update()
        if (f.hasDisplayGeometryChanged() || uvDirty) {
            // zoomed: show only the middle of the camera picture, stretched to fill the screen
            ndcZ.position(0); for (i in 0 until 8) ndcZ.put(i, ndc.get(i) / zoom)
            ndcZ.position(0); uvB.position(0); f.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndcZ, Coordinates2d.TEXTURE_NORMALIZED, uvB)
            uvDirty = false
        }
        if (f.timestamp != 0L) drawCamera()
        val cam = f.camera
        val tracking = cam.trackingState == TrackingState.TRACKING
        if (tracking) {
            cam.getViewMatrix(viewM, 0); cam.getProjectionMatrix(proj, 0, 0.02f, 30f)
            // the same zoom on the 3D picture, so the build stays glued to the magnified table
            if (zoom != 1f) for (i in intArrayOf(0, 4, 8, 12, 1, 5, 9, 13)) proj[i] *= zoom
            Matrix.multiplyMM(vp, 0, proj, 0, viewM, 0)
            val cp = cam.pose; eye[0] = cp.tx(); eye[1] = cp.ty(); eye[2] = cp.tz()
        }
        if (phase == Phase.PLACING) {
            if (!tracking) { a.hint(GameActivity.H_SEARCH); return false }
            val t = tapAt; tapAt = null
            if (t != null) {
                val tx = unzoomX(t[0]); val ty = unzoomY(t[1])
                val hit = planeHit(f, tx, ty) ?: planeHit(f, tx, ty, false)
                if (hit != null && pin(hit, cam)) {
                    a.diary("base put on the table (Google AR)")
                    phase = Phase.BUILD; a.sound(Sfx.CLANK, 0.6f, 1f); a.hint(GameActivity.H_NONE); a.onBasePlaced(); return true
                }
                a.sound(Sfx.TICK, 0.6f, 0.3f)
            }
            val hit = planeHit(f, w / 2f, h * 0.5f) ?: planeHit(f, w / 2f, h * 0.5f, false)
            if (hit == null) { a.hint(GameActivity.H_SEARCH); return false }
            val p = hit.hitPose; val c = cam.pose
            if (!faceKept) face(c.tx() - p.tx(), c.tz() - p.tz()); setTable(p.tx(), p.ty(), p.tz())
            a.hint(GameActivity.H_TAP_BASE); return true
        }
        tapAt = null
        val an = anchor
        if (!tracking || an == null || an.trackingState != TrackingState.TRACKING) {
            // hide the build at once: drawing it where it last was while the camera picture moves made it look like it slid (founder 11-30)
            if (lostSince == 0L) { lostSince = now; a.diary("Google AR: table lost (camera ${cam.trackingState}" + (if (!tracking) ", ${cam.trackingFailureReason}" else ", base anchor ${an?.trackingState}") + ") · zoom ×%.1f".format(zoom)) }
            if (now - lostSince > 400) a.hint(if (!tracking && cam.trackingFailureReason == TrackingFailureReason.INSUFFICIENT_FEATURES) GameActivity.H_TOO_CLOSE else GameActivity.H_LOST)
            return false
        }
        if (lostSince != 0L) {
            val p = an.pose
            val jump = sqrt((p.tx() - smX) * (p.tx() - smX) + (p.ty() - smY) * (p.ty() - smY) + (p.tz() - smZ) * (p.tz() - smZ)) * 100f
            a.diary("Google AR: table back after %.1f s · the base's spot moved %.1f cm meanwhile".format((now - lostSince) / 1000f, jump))
            lostSince = 0L; a.hint(GameActivity.H_NONE)
        }
        val p = an.pose; steady(p.tx(), p.ty(), p.tz())
        return true
    }
    fun moveBase() = post { if (arOn && phase == Phase.BUILD && sim == null) { anchor?.detach(); anchor = null; phase = Phase.PLACING; a.diary("moving the base") } }
    private fun planeHit(frame: Frame, x: Float, y: Float, inside: Boolean = true): HitResult? = frame.hitTest(x, y).firstOrNull { r ->
        val tr = r.trackable
        tr is Plane && tr.type == Plane.Type.HORIZONTAL_UPWARD_FACING && tr.trackingState == TrackingState.TRACKING && (!inside || tr.isPoseInPolygon(r.hitPose))
    }
    private fun pin(hit: HitResult, cam: com.google.ar.core.Camera): Boolean {
        // pinned to the table surface itself, so it follows Google AR as it corrects its idea of the table
        val made = runCatching { hit.createAnchor() }.getOrNull() ?: runCatching { session?.createAnchor(hit.hitPose) }.getOrNull() ?: return false
        anchor?.detach(); anchor = made
        val p = made.pose; val c = cam.pose
        if (!faceKept) face(c.tx() - p.tx(), c.tz() - p.tz()); faceKept = true; setTable(p.tx(), p.ty(), p.tz()); smoothOk = false
        return true
    }
    /** Google AR nudges its anchor a few millimetres every frame: glide toward it instead of shaking (from PONGAR 0.3.0) */
    private var smX = 0f; private var smY = 0f; private var smZ = 0f; private var smoothOk = false; private var jumpFrames = 0
    /** 0.8.4: the base faces the player the first time it is put down; moving it later keeps the tray on the same side */
    private var faceKept = false
    private fun steady(x: Float, y: Float, z: Float) {
        val dx = x - smX; val dy = y - smY; val dz = z - smZ
        val d = sqrt(dx * dx + dy * dy + dz * dz)
        // 0.8.4 (founder 12-01: "the base moves and flies away, it grows on its own"): hold still through Google AR's small
        // corrections; accept a big one only when it keeps it for about a second
        if (!smoothOk) { smX = x; smY = y; smZ = z; smoothOk = true; jumpFrames = 0 }
        else if (d > 0.04f) { if (++jumpFrames >= 30) { a.diary("Google AR moved the base %.1f cm and kept it there (it corrected the table)".format(d * 100f)); smX = x; smY = y; smZ = z; jumpFrames = 0 } }
        else { jumpFrames = 0; if (d > 0.006f) { val k = 0.05f; smX += dx * k; smY += dy * k; smZ += dz * k } }
        setTable(smX, smY, smZ)
    }
    private fun face(dx: Float, dz: Float) { val l = sqrt(dx * dx + dz * dz); if (l < 1e-4f) return; faceX = dx / l; faceZ = dz / l }
    private fun setTable(x: Float, y: Float, z: Float) {
        java.util.Arrays.fill(tableM, 0f)
        tableM[0] = faceZ; tableM[2] = -faceX; tableM[5] = 1f; tableM[8] = faceX; tableM[10] = faceZ
        tableM[12] = x; tableM[13] = y; tableM[14] = z; tableM[15] = 1f
    }
    private fun drawCamera() {
        GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false)
        GLES20.glUseProgram(camProg)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(camProg, "s"), 0)
        val ap = GLES20.glGetAttribLocation(camProg, "p"); val at = GLES20.glGetAttribLocation(camProg, "t")
        ndc.position(0); uvB.position(0)
        GLES20.glVertexAttribPointer(ap, 2, GLES20.GL_FLOAT, false, 0, ndc); GLES20.glEnableVertexAttribArray(ap)
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, uvB); GLES20.glEnableVertexAttribArray(at)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(ap); GLES20.glDisableVertexAttribArray(at)
        GLES20.glDepthMask(true)
    }

    // ---------------------------------------------------------------- picking: the finger's ray in build cells
    /** the finger's ray in model cells: origin and unit direction */
    private fun ray(sx: Float, sy: Float): FloatArray? {
        Matrix.multiplyMM(tmp, 0, vp, 0, buildM, 0)
        if (!Matrix.invertM(inv, 0, tmp, 0)) return null
        val nx = 2f * sx / w - 1f; val ny = 1f - 2f * sy / h
        val o = un(nx, ny, -1f) ?: return null; val f = un(nx, ny, 1f) ?: return null
        val dx = f[0] - o[0]; val dy = f[1] - o[1]; val dz = f[2] - o[2]
        val l = sqrt(dx * dx + dy * dy + dz * dz)
        return floatArrayOf(o[0], o[1], o[2], dx / l, dy / l, dz / l)
    }
    /** the model or the tray, whichever the finger meets first ([pickedTray] says which) */
    private fun pick(sx: Float, sy: Float): Hit? {
        val r = ray(sx, sy) ?: return null
        val hm = build.pick(r[0], r[1], r[2], r[3], r[4], r[5])
        val ht = if (trayOn) tray.pick(r[0] - TRAY_X, r[1], r[2] - TRAY_Z, r[3], r[4], r[5]) else null
        pickedTray = ht != null && (hm == null || ht.t < hm.t)
        return if (pickedTray) ht else hm
    }
    private fun pickModel(sx: Float, sy: Float): Hit? { val r = ray(sx, sy) ?: return null; return build.pick(r[0], r[1], r[2], r[3], r[4], r[5]) }
    private fun un(x: Float, y: Float, z: Float): FloatArray? {
        v4[0] = x; v4[1] = y; v4[2] = z; v4[3] = 1f
        Matrix.multiplyMV(r4, 0, inv, 0, v4, 0)
        if (abs(r4[3]) < 1e-9f) return null
        return floatArrayOf(r4[0] / r4[3], r4[1] / r4[3], r4[2] / r4[3])
    }

    // ---------------------------------------------------------------- drawing
    private fun drawScene(placing: Boolean) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(true); GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(meshProg)
        GLES20.glUniform3f(loc("uEye"), eye[0], eye[1], eye[2])
        if (!arOn) tableMesh?.let { drawMesh(it, buildM, TABLE, 1f, 0f) }
        if (!placing) riverMesh?.let { drawMesh(it, buildM, WATER, 1f, 0f) }
        val s = sim
        val testing = s != null
        for (p in build.pieces) {
            if (testing && p.kind.cord) { val q = s!!.cordNow(p.id); if (q.size >= 6) { val o = ArrayList<Float>()
                cordMesh(o, p.kind, cordPoints((0 until q.size / 3).map { floatArrayOf(q[it * 3], q[it * 3 + 1], q[it * 3 + 2]) }, p.via != null))
                drawMesh(buf(o.toFloatArray()), buildM, colourOf(p.kind), 1f, 0f) }; continue }
            val m = meshes[p.id] ?: continue
            if (placing && p.id != Build.BASE_ID) continue
            val model = if (testing) { s!!.pieceMatrix(p.id, pm); Matrix.multiplyMM(modelM, 0, buildM, 0, pm, 0); modelM } else buildM
            val col = colourOf(p.kind)
            val loose = tool == null && !testing && p.id != Build.BASE_ID && !p.kind.cord && p.kind != Kind.WEIGHT && build.boltCount(p.id) == 0
            val hi = when { p.id == hover && !hoverTray -> 0.9f; loose -> 0.45f; else -> 0f }
            drawMesh(m, model, col, if (placing) 0.85f else 1f, hi)
        }
        // the side tray and what is on it (hidden while its group is carried)
        if (!placing && trayOn) for (p in tray.pieces) {
            if (carry != null && !carryCopy && p.id != Build.BASE_ID) continue
            val m = trayMeshes[p.id] ?: continue
            val loose = tool == null && kit == null && p.id != Build.BASE_ID && tray.boltCount(p.id) == 0
            drawMesh(m, trayM, colourOf(p.kind), 1f, when { p.id == hover && hoverTray -> 0.9f; loose -> 0.45f; else -> 0f })
        }
        if (!placing && trayOn && (carry == null || carryCopy)) trayBoltMesh?.let { drawMesh(it, trayM, BOLT, 1f, 0f) }
        if (testing) {
            for ((id, mesh) in boltParts) { s!!.pieceMatrix(id, pm); Matrix.multiplyMM(modelM, 0, buildM, 0, pm, 0); drawMesh(mesh, modelM, BOLT, 1f, 0f) }
            loadMesh?.let { s!!.loadMatrix(pm); Matrix.multiplyMM(modelM, 0, buildM, 0, pm, 0); drawMesh(it, modelM, IRON, 1f, 0f) }
        } else boltMesh?.let { drawMesh(it, buildM, BOLT, 1f, 0f) }

        // see-through things last
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA); GLES20.glDepthMask(false)
        if (!placing) goalMesh?.let { drawMesh(it, buildM, if (goalMet) GOAL_OK else GOAL, 0.45f, 0.3f) }
        ghostMesh?.let { gm -> ghost?.let { drawMesh(gm, if (ghostTray) trayM else buildM, GHOST, 0.5f, 0.4f) } }
        pinMesh?.let { pmh -> if (ghost != null) { GLES20.glDisable(GLES20.GL_DEPTH_TEST); drawMesh(pmh, if (ghostTray) trayM else buildM, PIN, 0.95f, 0.7f); GLES20.glEnable(GLES20.GL_DEPTH_TEST) } }
        // a group being carried over the model
        for (cm in carryMeshes) drawMesh(cm, buildM, GHOST, 0.55f, 0.45f)
        // a kit's next step: its piece (and bolts) breathing see-through where they go
        if (!testing && !placing) {
            val br = 0.5f + 0.5f * sin(SystemClock.uptimeMillis() / 1000f * 4f)
            val km = if (kitGhostTray) trayM else buildM
            // 0.9.0 (founder 12-07: "get rid of the green shadow, the manual is enough"): only the part in your hand shows
            if (!kitGuided) { kitGhost?.let { drawMesh(it, km, GHOST, 0.3f + 0.25f * br, 0.3f + 0.3f * br) }
                kitBolts?.let { drawMesh(it, km, BOLT, 0.45f + 0.45f * br, 0.6f * br) }
                for (gm in kitGroupMeshes) drawMesh(gm, buildM, GHOST, 0.3f + 0.25f * br, 0.3f + 0.3f * br) }
            if (handOn) for (hm in handMeshes) drawMesh(hm, if (handTray) trayM else buildM, HAND, 0.8f, 0.35f)
        }
        GLES20.glDepthMask(true); GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawMesh(fb: FloatBuffer, model: FloatArray, col: FloatArray, alpha: Float, hi: Float) {
        Matrix.multiplyMM(tmp, 0, vp, 0, model, 0)
        GLES20.glUniformMatrix4fv(loc("uMVP"), 1, false, tmp, 0)
        GLES20.glUniformMatrix4fv(loc("uM"), 1, false, model, 0)
        GLES20.glUniform3f(loc("uCol"), col[0], col[1], col[2])
        GLES20.glUniform1f(loc("uA"), alpha); GLES20.glUniform1f(loc("uHi"), hi)
        val ap = GLES20.glGetAttribLocation(meshProg, "p"); val an = GLES20.glGetAttribLocation(meshProg, "n"); val au = GLES20.glGetAttribLocation(meshProg, "u")
        if (fb.capacity() < 9) return   // nothing to draw (never hand GL an empty mesh)
        fb.position(0); GLES20.glVertexAttribPointer(ap, 3, GLES20.GL_FLOAT, false, 36, fb); GLES20.glEnableVertexAttribArray(ap)
        fb.position(3); GLES20.glVertexAttribPointer(an, 3, GLES20.GL_FLOAT, false, 36, fb); GLES20.glEnableVertexAttribArray(an)
        fb.position(6); GLES20.glVertexAttribPointer(au, 3, GLES20.GL_FLOAT, false, 36, fb); GLES20.glEnableVertexAttribArray(au)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, fb.capacity() / 9)
        fb.position(0)
    }
    private val locs = HashMap<String, Int>()
    private fun loc(n: String) = locs.getOrPut(n) { GLES20.glGetUniformLocation(meshProg, n) }

    // ---------------------------------------------------------------- meshes (built in cell units)
    private fun rebuildAll() {
        if (kit == null) mission.setup(build)   // 0.9.2: the crane's iron block is always on its base
        locs.clear()
        meshes.clear(); for (p in build.pieces) meshes[p.id] = pieceMesh(p)
        trayMeshes.clear(); for (p in tray.pieces) trayMeshes[p.id] = pieceMesh(p)
        rebuildBolts()
        // the workbench (only without AR): a wide dark board under the base
        val tb = ArrayList<Float>()
        box(tb, -30f, -0.6f, -30f, 30f + Build.N, -0.02f, 30f + Build.N, holes = BooleanArray(6))
        tableMesh = buf(tb.toFloatArray())
        val gb = ArrayList<Float>(); val n = Build.N.toFloat(); val th = 0.12f
        rebuildKitGhost()
        if (kit != null) {
            riverMesh = null
            // kits: no mission marks, only the finish line for a rolling model
            if (kit?.test == TestKind.PUSH || kit?.test == TestKind.RAMP) box(gb, Cart.FINISH_X - 0.15f, 0f, -3f, Cart.FINISH_X + 0.15f, 0.06f, n + 3f, BooleanArray(6))
        } else if (mission == Mission.CART || mission == Mission.RAMP) {
            riverMesh = null
            // the finish line, painted on the table a little past the base's right edge
            box(gb, Cart.FINISH_X - 0.15f, 0f, -3f, Cart.FINISH_X + 0.15f, 0.06f, n + 3f, BooleanArray(6))
        } else if (mission == Mission.BRIDGE || mission == Mission.DRAWBRIDGE) {
            // the river: a blue strip painted across the base; the road's lowest height: two glowing rails over its banks
            val rv = ArrayList<Float>()
            box(rv, Bridge.RIVER_X0.toFloat(), 1f, 0f, Bridge.RIVER_X1 + 1f, 1.05f, n, BooleanArray(6))
            riverMesh = buf(rv.toFloatArray())
            val gy = Bridge.ROAD_MIN.toFloat()
            box(gb, Bridge.RIVER_X0 - 1f, gy, 0f, Bridge.RIVER_X0 - 1f + th, gy + th, n, BooleanArray(6))
            box(gb, Bridge.RIVER_X1 + 2f - th, gy, 0f, Bridge.RIVER_X1 + 2f, gy + th, n, BooleanArray(6))
        } else if (mission == Mission.CRANE) {
            riverMesh = null
            // 0.9.2: the pulley's lowest height, a glowing frame over the base (the pulley's hub must reach it)
            val gy = Crane.PULLEY_MIN.toFloat()
            box(gb, 0f, gy, 0f, n, gy + th, th, BooleanArray(6)); box(gb, 0f, gy, n - th, n, gy + th, n, BooleanArray(6))
            box(gb, 0f, gy, 0f, th, gy + th, n, BooleanArray(6)); box(gb, n - th, gy, 0f, n, gy + th, n, BooleanArray(6))
        } else {
            riverMesh = null
            // the goal: a thin glowing frame at the deck height the mission asks for
            val gy = 1f + Mission.LOOKOUT_DECK
            box(gb, 0f, gy, 0f, n, gy + th, th, BooleanArray(6)); box(gb, 0f, gy, n - th, n, gy + th, n, BooleanArray(6))
            box(gb, 0f, gy, 0f, th, gy + th, n, BooleanArray(6)); box(gb, n - th, gy, 0f, n, gy + th, n, BooleanArray(6))
        }
        goalMesh = if (gb.isEmpty()) null else buf(gb.toFloatArray())   // 0.8.2: a kit with no finish line has no goal to draw (an empty mesh crashed)
    }

    private fun pieceMesh(p: Piece): FloatBuffer {
        val g = if (p.kind == Kind.BASE || p.kind == Kind.TRAY) 0.0f else 0.045f
        val out = ArrayList<Float>(36 * 9)
        if (p.kind == Kind.WHEEL || p.kind == Kind.PULLEY) { wheel(out, p); return buf(out.toFloatArray()) }
        if (p.kind.cord) { cordMesh(out, p.kind, cordPoints(p.points().map { floatArrayOf(it[0] + 0.5f, it[1] + 0.5f, it[2] + 0.5f) }, p.via != null)); return buf(out.toFloatArray()) }
        if (p.kind == Kind.WEIGHT) { box(out, p.lo[0] + g, p.lo[1] + g, p.lo[2] + g, p.lo[0] + p.size[0] - g, p.lo[1] + p.size[1] - g, p.lo[2] + p.size[2] - g, BooleanArray(6)); return buf(out.toFloatArray()) }
        if (p.kind == Kind.BRACE) { brace(out, p); return buf(out.toFloatArray()) }
        if (p.kind == Kind.AXLE) { axle(out, p); return buf(out.toFloatArray()) }
        if (p.kind == Kind.BRACKET) {
            // an angle bracket: two short arms with holes, joined at the corner
            for ((i, bx) in p.boxes().withIndex()) {
                val along = if (i == 1) 1 else p.axis.ordinal
                box(out, bx[0] + g, bx[1] + g, bx[2] + g, bx[3] - g, bx[4] - g, bx[5] - g, BooleanArray(6) { f -> f / 2 != along })
            }
            return buf(out.toFloatArray())
        }
        // faces: +x, -x, +y, -y, +z, -z. Beams: holes on the four long sides. Plates and base: holes on top and bottom.
        val holes = when (p.kind) {
            Kind.PLATE, Kind.BASE, Kind.TRAY -> booleanArrayOf(false, false, true, true, false, false)
            else -> BooleanArray(6) { f -> f / 2 != p.axis.ordinal }
        }
        val x0 = p.lo[0] + g; val y0 = p.lo[1] + g; val z0 = p.lo[2] + g
        val x1 = p.lo[0] + p.size[0] - g; val y1 = p.lo[1] + p.size[1] - g; val z1 = p.lo[2] + p.size[2] - g
        if (p.kind == Kind.PLATE) {
            // a deck plate: a thin top sheet with folded flanges down its sides
            val t = 0.22f
            box(out, x0, y1 - t, z0, x1, y1, z1, holes)
            box(out, x0, y0 + 0.25f, z0, x1, y1 - t, z0 + 0.1f, BooleanArray(6)); box(out, x0, y0 + 0.25f, z1 - 0.1f, x1, y1 - t, z1, BooleanArray(6))
            box(out, x0, y0 + 0.25f, z0, x0 + 0.1f, y1 - t, z1, BooleanArray(6)); box(out, x1 - 0.1f, y0 + 0.25f, z0, x1, y1 - t, z1, BooleanArray(6))
        } else box(out, x0, y0, z0, x1, y1, z1, holes)
        return buf(out.toFloatArray())
    }

    // ---------------------------------------------------------------- 0.9.2: strings and springs
    /** a string over a pulley rides on top of its rim, not through its hub */
    private fun cordPoints(pts: List<FloatArray>, overPulley: Boolean): List<FloatArray> =
        if (!overPulley || pts.size < 3) pts else pts.mapIndexed { i, q -> if (i == 1) floatArrayOf(q[0], q[1] + 1.3f, q[2]) else q }
    /** a string: a thin rod along its points; a spring: a coil of wire along them */
    private fun cordMesh(o: ArrayList<Float>, k: Kind, pts: List<FloatArray>) {
        for (i in 1 until pts.size) {
            val a0 = pts[i - 1]; val b0 = pts[i]
            if (k == Kind.STRING) { rod(o, a0, b0, 0.09f); continue }
            val d = FloatArray(3) { b0[it] - a0[it] }; val len = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]).coerceAtLeast(1e-3f)
            val u = FloatArray(3) { d[it] / len }
            val t = if (abs(u[1]) < 0.9f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
            val e1 = floatArrayOf(u[1] * t[2] - u[2] * t[1], u[2] * t[0] - u[0] * t[2], u[0] * t[1] - u[1] * t[0]).let { v -> val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); FloatArray(3) { v[it] / l } }
            val e2 = floatArrayOf(u[1] * e1[2] - u[2] * e1[1], u[2] * e1[0] - u[0] * e1[2], u[0] * e1[1] - u[1] * e1[0])
            val turns = (len * 1.6f).coerceAtLeast(3f); val steps = (turns * 10).toInt()
            var prev: FloatArray? = null
            for (j in 0..steps) {
                val f = j / steps.toFloat(); val ang = f * turns * 2f * PI.toFloat(); val r = if (f < 0.04f || f > 0.96f) 0.05f else 0.32f
                val q = FloatArray(3) { a0[it] + d[it] * f + (e1[it] * cos(ang) + e2[it] * sin(ang)) * r }
                prev?.let { rod(o, it, q, 0.06f) }; prev = q
            }
        }
    }
    /** a thin six-sided rod from [a] to [b] */
    private fun rod(o: ArrayList<Float>, a: FloatArray, b: FloatArray, r: Float) {
        val d = FloatArray(3) { b[it] - a[it] }; val len = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]); if (len < 1e-4f) return
        val u = FloatArray(3) { d[it] / len }
        val t = if (abs(u[1]) < 0.9f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
        val e1 = floatArrayOf(u[1] * t[2] - u[2] * t[1], u[2] * t[0] - u[0] * t[2], u[0] * t[1] - u[1] * t[0]).let { v -> val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); FloatArray(3) { v[it] / l } }
        val e2 = floatArrayOf(u[1] * e1[2] - u[2] * e1[1], u[2] * e1[0] - u[0] * e1[2], u[0] * e1[1] - u[1] * e1[0])
        fun put(q: FloatArray, n: FloatArray) { o.add(q[0]); o.add(q[1]); o.add(q[2]); o.add(n[0]); o.add(n[1]); o.add(n[2]); o.add(0f); o.add(0f); o.add(0f) }
        val seg = 6
        for (i in 0 until seg) {
            val a0 = i * 2f * PI.toFloat() / seg; val a1 = (i + 1) * 2f * PI.toFloat() / seg
            val n0 = FloatArray(3) { e1[it] * cos(a0) + e2[it] * sin(a0) }; val n1 = FloatArray(3) { e1[it] * cos(a1) + e2[it] * sin(a1) }
            val p00 = FloatArray(3) { a[it] + n0[it] * r }; val p10 = FloatArray(3) { a[it] + n1[it] * r }
            val p01 = FloatArray(3) { b[it] + n0[it] * r }; val p11 = FloatArray(3) { b[it] + n1[it] * r }
            put(p00, n0); put(p10, n1); put(p11, n1); put(p00, n0); put(p11, n1); put(p01, n0)
        }
    }

    /** a brace: a flat strip on the slant, a bolt hole at each end (the bolts sit there) */
    private fun brace(o: ArrayList<Float>, p: Piece) {
        val f = braceFrame(p)
        val hw = Sim.BRACE_HALF_W; val ht = Sim.BRACE_HALF_T
        val ax = arrayOf(f.u, f.w, f.k); val half = floatArrayOf(f.halfLen, hw, ht)
        // six faces of the strip, each two triangles, counter-clockwise seen from outside
        for (d in 0..2) for (sg in intArrayOf(1, -1)) {
            val n = FloatArray(3) { ax[d][it] * sg }
            val e1 = ax[(d + 1) % 3]; val e2 = ax[(d + 2) % 3]; val h1 = half[(d + 1) % 3]; val h2 = half[(d + 2) % 3]
            fun corner(a1: Float, a2: Float) = FloatArray(3) { f.c[it] + n[it] * half[d] + e1[it] * a1 * h1 + e2[it] * a2 * h2 }
            val q = if (sg > 0) arrayOf(corner(-1f, -1f), corner(1f, -1f), corner(1f, 1f), corner(-1f, 1f))
                    else arrayOf(corner(-1f, -1f), corner(-1f, 1f), corner(1f, 1f), corner(1f, -1f))
            for (i in intArrayOf(0, 1, 2, 0, 2, 3)) { val v = q[i]; o.add(v[0]); o.add(v[1]); o.add(v[2]); o.add(n[0]); o.add(n[1]); o.add(n[2]); o.add(0f); o.add(0f); o.add(0f) }
        }
    }

    /** an axle: a thin round rod along its line, with a collar ring at each end (where the wheels are fixed) */
    private fun axle(o: ArrayList<Float>, p: Piece) {
        val k = p.axis.ordinal
        val c = floatArrayOf(p.x + 0.5f, p.y + 0.5f, p.z + 0.5f)
        val len = p.size[k].toFloat()
        c[k] = p.lo[k].toFloat()
        cylinder(o, c, k, 0.05f, len - 0.05f, Sim.AXLE_R)
        cylinder(o, c, k, 0.08f, 0.45f, 0.40f); cylinder(o, c, k, len - 0.45f, len - 0.08f, 0.40f)
    }
    /** a closed round tube along axis [k], from [a] to [b] past [c0], radius [r] */
    private fun cylinder(o: ArrayList<Float>, c0: FloatArray, k: Int, a: Float, b: Float, r: Float) {
        val u = if (k == 0) 1 else 0; val v = if (k == 2) 1 else 2
        val seg = 14
        fun pt(ang: Float, t: Float) = FloatArray(3).also { it[0] = c0[0]; it[1] = c0[1]; it[2] = c0[2]; it[k] += t; it[u] += r * cos(ang); it[v] += r * sin(ang) }
        fun put(q: FloatArray, n: FloatArray) { o.add(q[0]); o.add(q[1]); o.add(q[2]); o.add(n[0]); o.add(n[1]); o.add(n[2]); o.add(0f); o.add(0f); o.add(0f) }
        for (i in 0 until seg) {
            val a0 = i * 2f * PI.toFloat() / seg; val a1 = (i + 1) * 2f * PI.toFloat() / seg
            val n0 = FloatArray(3).also { it[u] = cos(a0); it[v] = sin(a0) }; val n1 = FloatArray(3).also { it[u] = cos(a1); it[v] = sin(a1) }
            val p00 = pt(a0, a); val p01 = pt(a0, b); val p10 = pt(a1, a); val p11 = pt(a1, b)
            put(p00, n0); put(p10, n1); put(p11, n1); put(p00, n0); put(p11, n1); put(p01, n0)
            val na = FloatArray(3).also { it[k] = -1f }; val nb = FloatArray(3).also { it[k] = 1f }
            val ca = FloatArray(3).also { it[0] = c0[0]; it[1] = c0[1]; it[2] = c0[2]; it[k] += a }; val cb = FloatArray(3).also { it[0] = c0[0]; it[1] = c0[1]; it[2] = c0[2]; it[k] += b }
            put(ca, na); put(p10, na); put(p00, na); put(cb, nb); put(p01, nb); put(p11, nb)
        }
    }

    /** a round wheel: a perforated disc with a thick rubber rim, turning about its axle line */
    private fun wheel(o: ArrayList<Float>, p: Piece) {
        val h = p.hub(); val k = p.axis.ordinal
        val c = floatArrayOf(h[0] + 0.5f, h[1] + 0.5f, h[2] + 0.5f)
        val u = if (k == 0) 1 else 0; val v = if (k == 2) 1 else 2
        val r = 1.45f; val t = 0.42f; val seg = 28
        fun pt(ang: Float, side: Float, rad: Float) = FloatArray(3).also { it[0] = c[0]; it[1] = c[1]; it[2] = c[2]; it[k] += side; it[u] += rad * cos(ang); it[v] += rad * sin(ang) }
        fun put(p: FloatArray, n: FloatArray, holes: Boolean) { o.add(p[0]); o.add(p[1]); o.add(p[2]); o.add(n[0]); o.add(n[1]); o.add(n[2]); o.add(p[u]); o.add(p[v]); o.add(if (holes) 1f else 0f) }
        for (i in 0 until seg) {
            val a0 = i * 2f * PI.toFloat() / seg; val a1 = (i + 1) * 2f * PI.toFloat() / seg
            // the tread
            val n0 = FloatArray(3).also { it[u] = cos(a0); it[v] = sin(a0) }; val n1 = FloatArray(3).also { it[u] = cos(a1); it[v] = sin(a1) }
            val p00 = pt(a0, -t, r); val p01 = pt(a0, t, r); val p10 = pt(a1, -t, r); val p11 = pt(a1, t, r)
            put(p00, n0, false); put(p10, n1, false); put(p11, n1, false); put(p00, n0, false); put(p11, n1, false); put(p01, n0, false)
            // both faces: holes punched in the disc (the hub bolt sits in the middle one)
            for (sd in floatArrayOf(-t, t)) {
                val n = FloatArray(3).also { it[k] = if (sd > 0) 1f else -1f }
                val cc = pt(0f, sd, 0f); val q0 = pt(a0, sd, r); val q1 = pt(a1, sd, r)
                if (sd > 0) { put(cc, n, true); put(q0, n, true); put(q1, n, true) } else { put(cc, n, true); put(q1, n, true); put(q0, n, true) }
            }
        }
    }

    private fun box(o: ArrayList<Float>, x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, holes: BooleanArray) {
        val c = arrayOf(floatArrayOf(x0, y0, z0), floatArrayOf(x1, y0, z0), floatArrayOf(x1, y1, z0), floatArrayOf(x0, y1, z0),
            floatArrayOf(x0, y0, z1), floatArrayOf(x1, y0, z1), floatArrayOf(x1, y1, z1), floatArrayOf(x0, y1, z1))
        // each face counter-clockwise seen from outside
        val faces = arrayOf(intArrayOf(1, 2, 6, 5), intArrayOf(4, 7, 3, 0), intArrayOf(3, 7, 6, 2), intArrayOf(0, 1, 5, 4), intArrayOf(4, 5, 6, 7), intArrayOf(0, 3, 2, 1))
        val norms = arrayOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, -1f, 0f), floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f))
        for (f in 0..5) {
            val q = faces[f]; val n = norms[f]; val axisN = f / 2
            val ua = if (axisN == 0) 2 else 0; val ub = if (axisN == 1) 2 else 1
            for (i in intArrayOf(0, 1, 2, 0, 2, 3)) {
                val v = c[q[i]]
                o.add(v[0]); o.add(v[1]); o.add(v[2]); o.add(n[0]); o.add(n[1]); o.add(n[2])
                o.add(v[ua]); o.add(v[ub]); o.add(if (holes[f]) 1f else 0f)
            }
        }
    }

    private fun rebuildBolts() {
        val out = ArrayList<Float>()
        for (b in build.bolts) { hexOf(out, b, true); hexOf(out, b, false) }
        boltMesh = if (out.isEmpty()) null else buf(out.toFloatArray())
        val to = ArrayList<Float>()
        for (b in tray.bolts) { hexOf(to, b, true); hexOf(to, b, false) }
        trayBoltMesh = if (to.isEmpty()) null else buf(to.toFloatArray())
    }
    private fun boltHalf(b: Bolt, head: Boolean): FloatBuffer { val o = ArrayList<Float>(); hexOf(o, b, head); return buf(o.toFloatArray()) }

    /** a hex bolt head on the outside of piece a's cell, and its nut on the outside of piece b's cell */
    private fun hexOf(o: ArrayList<Float>, b: Bolt, head: Boolean) {
        val d = intArrayOf(b.bx - b.ax, b.by - b.ay, b.bz - b.az)
        val cx = (if (head) b.ax else b.bx) + 0.5f; val cy = (if (head) b.ay else b.by) + 0.5f; val cz = (if (head) b.az else b.bz) + 0.5f
        val s = if (head) -1f else 1f
        // centre of the outer face, pushed just outside it
        val fx = cx + s * d[0] * 0.5f; val fy = cy + s * d[1] * 0.5f; val fz = cz + s * d[2] * 0.5f
        val hgt = if (head) 0.16f else 0.2f; val r = if (head) 0.26f else 0.22f
        val ax = d.indexOfFirst { it != 0 }.coerceAtLeast(0)
        val u = if (ax == 0) 1 else 0; val v = if (ax == 2) 1 else 2
        fun pt(ang: Float, out: Float): FloatArray {
            val p = floatArrayOf(fx, fy, fz)
            p[ax] += s * (if (d[ax] != 0) d[ax].toFloat() else 1f) * out
            p[u] += r * cos(ang); p[v] += r * sin(ang); return p
        }
        fun tri(p0: FloatArray, p1: FloatArray, p2: FloatArray, n: FloatArray) {
            for (p in arrayOf(p0, p1, p2)) { o.add(p[0]); o.add(p[1]); o.add(p[2]); o.add(n[0]); o.add(n[1]); o.add(n[2]); o.add(0f); o.add(0f); o.add(0f) }
        }
        val axisN = FloatArray(3).also { it[ax] = s * (if (d[ax] != 0) d[ax].toFloat() else 1f) }
        val top = FloatArray(3).also { it[0] = fx; it[1] = fy; it[2] = fz; it[ax] += axisN[ax] * hgt }
        for (i in 0 until 6) {
            val a0 = i * PI.toFloat() / 3f; val a1 = (i + 1) * PI.toFloat() / 3f
            val b0 = pt(a0, 0f); val b1 = pt(a1, 0f); val t0 = pt(a0, hgt); val t1 = pt(a1, hgt)
            val mid = (a0 + a1) / 2f
            val side = FloatArray(3); side[u] = cos(mid); side[v] = sin(mid)
            tri(b0, b1, t1, side); tri(b0, t1, t0, side); tri(top, t1, t0, axisN); tri(top, t0, t1, axisN)
        }
    }

    // ---------------------------------------------------------------- small things
    private fun colourOf(k: Kind) = when (k) { Kind.BASE -> BASE; Kind.PLATE -> PLATE; Kind.BEAM9, Kind.BRACE -> STEEL_DARK; Kind.WHEEL -> TYRE; Kind.BRACKET -> BRACKET; Kind.AXLE -> AXLE_STEEL; Kind.TRAY -> TRAY_COL; Kind.PULLEY -> BOLT; Kind.WEIGHT -> IRON; Kind.STRING -> ROPE; Kind.SPRING -> AXLE_STEEL; else -> STEEL }
    private fun buf(f: FloatArray): FloatBuffer = ByteBuffer.allocateDirect(max(4, f.size * 4)).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(f); position(0) }
    private fun program(vs: String, fs: String): Int {
        fun sh(type: Int, src: String) = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src); GLES20.glCompileShader(it)
            val ok = IntArray(1); GLES20.glGetShaderiv(it, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) a.diary("shader error: " + GLES20.glGetShaderInfoLog(it))
        }
        return GLES20.glCreateProgram().also { p -> GLES20.glAttachShader(p, sh(GLES20.GL_VERTEX_SHADER, vs)); GLES20.glAttachShader(p, sh(GLES20.GL_FRAGMENT_SHADER, fs)); GLES20.glLinkProgram(p) }
    }

    companion object {
        // Kithe workshop palette: zinc steel, cobalt deck plates, brass bolts, gunmetal base (deliberately not any classic kit's colours)
        val STEEL = floatArrayOf(0.70f, 0.72f, 0.76f)
        val STEEL_DARK = floatArrayOf(0.56f, 0.59f, 0.64f)
        val PLATE = floatArrayOf(0.20f, 0.40f, 0.70f)
        val BASE = floatArrayOf(0.26f, 0.29f, 0.34f)
        val BOLT = floatArrayOf(0.78f, 0.62f, 0.30f)
        val TABLE = floatArrayOf(0.30f, 0.24f, 0.19f)
        val GHOST = floatArrayOf(0.45f, 0.95f, 0.65f)
        val HAND = floatArrayOf(0.98f, 0.86f, 0.58f)   // 0.9.0: the part in your hand, warm brass light
        val PIN = floatArrayOf(1.0f, 0.78f, 0.30f)   // 0.8.1: the chosen hole's marker, bright brass
        val GOAL = floatArrayOf(1.0f, 0.80f, 0.30f)
        val GOAL_OK = floatArrayOf(0.40f, 1.0f, 0.55f)
        val WATER = floatArrayOf(0.16f, 0.42f, 0.78f)
        val IRON = floatArrayOf(0.20f, 0.20f, 0.22f)
        val ROPE = floatArrayOf(0.86f, 0.80f, 0.66f)   // 0.9.2: waxed cord
        const val ZOOM_MAX = 3f
        const val SIZE_MIN = 0.5f; const val SIZE_MAX = 6f
        val TYRE = floatArrayOf(0.24f, 0.25f, 0.27f)
        val BRACKET = floatArrayOf(0.62f, 0.66f, 0.62f)
        val AXLE_STEEL = floatArrayOf(0.82f, 0.84f, 0.88f)
        val TRAY_COL = floatArrayOf(0.34f, 0.30f, 0.24f)   // a darker, warmer mat than the base: the workbench tray
        /** where the tray sits, in model cells: left of the base with a 2-hole gap, a hole in from the front */
        const val TRAY_X = -12f; const val TRAY_Z = 1f
        const val CARRY_TRAY = 0; const val CARRY_PIECE = 1; const val CARRY_KIT_FIRST = 2
        const val MODE_PIECE = 0; const val MODE_MOVE = 1; const val MODE_ERASE = 2

        const val MESH_VS = """
            attribute vec3 p; attribute vec3 n; attribute vec3 u;
            uniform mat4 uMVP; uniform mat4 uM;
            varying vec3 vN; varying vec3 vU; varying vec3 vW;
            void main(){ vN = mat3(uM) * n; vU = u; vW = (uM * vec4(p, 1.0)).xyz; gl_Position = uMVP * vec4(p, 1.0); }
        """
        const val MESH_FS = """
            precision mediump float;
            varying vec3 vN; varying vec3 vU; varying vec3 vW;
            uniform vec3 uCol; uniform float uA; uniform vec3 uEye; uniform float uHi;
            void main(){
                vec3 n = normalize(vN);
                vec3 L = normalize(vec3(0.35, 0.85, 0.45));
                float dif = max(dot(n, L), 0.0);
                vec3 V = normalize(uEye - vW);
                vec3 Hh = normalize(L + V);
                float spec = pow(max(dot(n, Hh), 0.0), 36.0);
                vec3 c = uCol * (0.36 + 0.64 * dif) + vec3(0.5) * spec;
                c *= 0.95 + 0.05 * sin(vU.x * 90.0 + vU.y * 2.0);
                if (vU.z > 0.5) {
                    vec2 f = fract(vU.xy) - 0.5; float d = length(f);
                    float hole = 1.0 - smoothstep(0.16, 0.2, d);
                    float rim = smoothstep(0.17, 0.21, d) * (1.0 - smoothstep(0.21, 0.27, d));
                    c = mix(c, vec3(0.04, 0.04, 0.05), hole); c += rim * 0.10;
                }
                c += uHi * vec3(0.30, 0.20, 0.02);
                gl_FragColor = vec4(c, uA);
            }
        """
    }
}
