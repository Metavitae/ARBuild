package com.metavitae.arbuild.engine

import com.jme3.bullet.PhysicsSpace
import com.jme3.bullet.collision.shapes.BoxCollisionShape
import com.jme3.bullet.collision.shapes.CompoundCollisionShape
import com.jme3.bullet.joints.HingeJoint
import com.jme3.bullet.objects.PhysicsRigidBody
import com.jme3.math.Matrix3f
import com.jme3.math.Vector3f
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The shake test, with real rigid-body physics (Bullet).
 * Every bolted group is one solid body whose weight sits where its metal really is
 * (centre of mass), so a top-heavy or loose build behaves like the real thing.
 *
 * Units are holes (1 hole = 1.6 cm), so gravity is 9.81 m/s² ÷ 0.016 m = 613 holes/s²:
 * a build falls exactly as fast as a real one that size.
 *
 * The test: 3 s of side-to-side shaking (the table tilts its pull up to [SHAKE_G] of gravity),
 * then 1.5 s to settle. A piece "fell" if any corner of it ended up more than [FELL] holes from where it was built.
 *
 * Joints work like real bolts (see [Build.joints]): two bolts lock pieces into one solid body,
 * a single bolt is a hinge they can swing about.
 * A [load] (the bridge's iron block) is dropped onto the build when the test starts.
 */
class Sim(private val build: Build, private val load: Load? = null) {
    companion object {
        const val G = 9.81f / Build.HOLE_M
        const val SHAKE_S = 3f
        const val SETTLE_S = 1.5f
        const val SHAKE_G = 0.3f
        const val STEP = 1f / 600f
        const val GAP = 0.02f
        const val FELL = 1.0f
    }

    private class Body(val rb: PhysicsRigidBody, val members: List<Piece>, val offsets: List<FloatArray>, val c: FloatArray)

    private val space = PhysicsSpace(Vector3f(-60f, -20f, -60f), Vector3f(80f, 80f, 80f), PhysicsSpace.BroadphaseType.DBVT)
    private val bodies = ArrayList<Body>()
    private val bodyOf = HashMap<Int, Pair<Body, Int>>()
    private val startCentre = HashMap<Int, FloatArray>()
    var t = 0f; private set
    val done get() = t >= SHAKE_S + SETTLE_S
    val shaking get() = t < SHAKE_S
    /** a loud contact this step (for clank sounds): speed in holes per second, or 0 */
    var lastImpact = 0f; private set
    private var loadBody: PhysicsRigidBody? = null
    /** how many single-bolt hinges the build has (for the diary) */
    var hingeCount = 0; private set

    init {
        space.setGravity(Vector3f(0f, -G, 0f))
        space.setMaxTimeStep(STEP)
        space.setMaxSubSteps(40)
        // the real table under the base: wide and solid
        val table = PhysicsRigidBody(BoxCollisionShape(Vector3f(60f, 5f, 60f)), PhysicsRigidBody.massForStatic)
        table.setPhysicsLocation(Vector3f(Build.N / 2f, -5f, Build.N / 2f))
        table.friction = 0.8f
        space.addCollisionObject(table)

        space.solverInfo.setNumIterations(30)   // stiffer joints
        val joints = build.joints()
        for (g in joints.groups) {
            var m = 0f; val c = FloatArray(3)
            for (p in g) { val pc = p.centre(); m += p.mass; for (k in 0..2) c[k] += pc[k] * p.mass }
            for (k in 0..2) c[k] /= m
            val shape = CompoundCollisionShape(g.size)
            val offs = ArrayList<FloatArray>()
            for (p in g) {
                val pc = p.centre()
                val half = Vector3f(p.size[0] / 2f - GAP, p.size[1] / 2f - GAP, p.size[2] / 2f - GAP)
                val box = BoxCollisionShape(half)
                box.margin = 0.01f
                val off = floatArrayOf(pc[0] - c[0], pc[1] - c[1], pc[2] - c[2])
                shape.addChildShape(box, off[0], off[1], off[2])
                offs.add(off)
                startCentre[p.id] = pc
            }
            val rb = PhysicsRigidBody(shape, m)
            rb.setPhysicsLocation(Vector3f(c[0], c[1], c[2]))
            rb.friction = 0.6f
            rb.restitution = 0.05f
            rb.setDamping(0.05f, 0.1f)
            rb.setSleepingThresholds(0f, 0f)   // never doze off mid-shake
            rb.ccdMotionThreshold = 0.5f; rb.ccdSweptSphereRadius = 0.3f
            space.addCollisionObject(rb)
            val b = Body(rb, g, offs, c)
            bodies.add(b)
            for ((i, p) in g.withIndex()) bodyOf[p.id] = b to i
        }
        // single bolts: hinges about the bolt's line, through the middle of the shared face
        for (h in joints.hinges) {
            val a = bodies[h.a]; val b = bodies[h.b]
            val axis = Vector3f(if (h.axis == 0) 1f else 0f, if (h.axis == 1) 1f else 0f, if (h.axis == 2) 1f else 0f)
            val hj = HingeJoint(a.rb, b.rb,
                Vector3f(h.px - a.c[0], h.py - a.c[1], h.pz - a.c[2]), Vector3f(h.px - b.c[0], h.py - b.c[1], h.pz - b.c[2]),
                axis, axis.clone())
            hj.setCollisionBetweenLinkedBodies(false)
            space.addJoint(hj)
            hingeCount++
        }
        // the bridge's iron block
        if (load != null) {
            val half = Vector3f(load.sx / 2f - GAP, load.sy / 2f - GAP, load.sz / 2f - GAP)
            val rb = PhysicsRigidBody(BoxCollisionShape(half), load.mass)
            val c = load.centre(); rb.setPhysicsLocation(Vector3f(c[0], c[1], c[2]))
            rb.friction = 0.6f; rb.restitution = 0.05f; rb.setDamping(0.05f, 0.1f); rb.setSleepingThresholds(0f, 0f)
            space.addCollisionObject(rb); loadBody = rb
        }
    }

    /** where the iron block is now: column-major 4x4 matrix moving its starting place to now (identity when none) */
    fun loadMatrix(out: FloatArray) {
        val rb = loadBody; val l = load
        if (rb == null || l == null) { identity(out); return }
        rb.getPhysicsLocation(tmpV); rb.getPhysicsRotationMatrix(tmpM)
        val s = l.centre()
        for (r in 0..2) for (c in 0..2) out[c * 4 + r] = tmpM.get(r, c)
        out[3] = 0f; out[7] = 0f; out[11] = 0f; out[15] = 1f
        out[12] = tmpV.x - (tmpM.get(0, 0) * s[0] + tmpM.get(0, 1) * s[1] + tmpM.get(0, 2) * s[2])
        out[13] = tmpV.y - (tmpM.get(1, 0) * s[0] + tmpM.get(1, 1) * s[1] + tmpM.get(1, 2) * s[2])
        out[14] = tmpV.z - (tmpM.get(2, 0) * s[0] + tmpM.get(2, 1) * s[1] + tmpM.get(2, 2) * s[2])
    }

    /** did the road keep the block up? (it may slide a little, but not drop more than a hole below where it landed) */
    fun loadHeld(): Boolean? {
        val rb = loadBody ?: return null; val l = load ?: return null
        rb.getPhysicsLocation(tmpV)
        val restY = l.restY + l.sy / 2f   // its centre when resting on the road
        return tmpV.y > restY - 1f && tmpV.y < restY + 1f
    }

    fun step(dt: Float) {
        if (done) return
        var left = dt.coerceAtMost(0.05f)
        lastImpact = 0f
        val before = bodies.map { it.rb.getLinearVelocity(null).length() }
        while (left > 1e-6f && !done) {
            val h = minOf(STEP, left)
            val k = if (t < SHAKE_S) SHAKE_G * G * sin(PI.toFloat() * t / SHAKE_S) else 0f   // swells and fades
            val w = 2f * PI.toFloat() * 1.6f
            space.setGravity(Vector3f(k * sin(w * t), -G, 0.6f * k * cos(w * 0.73f * t)))
            space.update(h, 0)
            t += h; left -= h
        }
        for ((i, b) in bodies.withIndex()) {
            val dv = before[i] - b.rb.getLinearVelocity(null).length()
            if (dv > lastImpact) lastImpact = dv
        }
    }

    /** run the whole test at once (tests, and the phone's quick check) */
    fun runAll(): Verdict { while (!done) step(1f / 30f); return verdict() }

    private val tmpV = Vector3f(); private val tmpM = Matrix3f()

    /** where a piece is now: column-major 4x4 matrix (cell units) moving its built position to now */
    fun pieceMatrix(id: Int, out: FloatArray) {
        val (b, i) = bodyOf[id] ?: run { identity(out); return }
        b.rb.getPhysicsLocation(tmpV); b.rb.getPhysicsRotationMatrix(tmpM)
        val off = b.offsets[i]; val s = startCentre[id]!!
        // now = R * (p - s) + (loc + R * off)
        val tx = tmpV.x + tmpM.get(0, 0) * off[0] + tmpM.get(0, 1) * off[1] + tmpM.get(0, 2) * off[2]
        val ty = tmpV.y + tmpM.get(1, 0) * off[0] + tmpM.get(1, 1) * off[1] + tmpM.get(1, 2) * off[2]
        val tz = tmpV.z + tmpM.get(2, 0) * off[0] + tmpM.get(2, 1) * off[1] + tmpM.get(2, 2) * off[2]
        for (r in 0..2) for (c in 0..2) out[c * 4 + r] = tmpM.get(r, c)
        out[3] = 0f; out[7] = 0f; out[11] = 0f; out[15] = 1f
        out[12] = tx - (tmpM.get(0, 0) * s[0] + tmpM.get(0, 1) * s[1] + tmpM.get(0, 2) * s[2])
        out[13] = ty - (tmpM.get(1, 0) * s[0] + tmpM.get(1, 1) * s[1] + tmpM.get(1, 2) * s[2])
        out[14] = tz - (tmpM.get(2, 0) * s[0] + tmpM.get(2, 1) * s[1] + tmpM.get(2, 2) * s[2])
    }
    private fun identity(o: FloatArray) { for (i in 0..15) o[i] = if (i % 5 == 0) 1f else 0f }

    /** how far each piece moved: the largest distance any of its corners travelled (holes), and its tilt (degrees) */
    fun movement(id: Int): FloatArray {
        val m = FloatArray(16); pieceMatrix(id, m)
        val p = build.piece(id) ?: return floatArrayOf(0f, 0f)
        var d = 0f
        for (i in 0..1) for (j in 0..1) for (k in 0..1) {
            val x = p.x + i * p.size[0].toFloat(); val y = p.y + j * p.size[1].toFloat(); val z = p.z + k * p.size[2].toFloat()
            val nx = m[0] * x + m[4] * y + m[8] * z + m[12]
            val ny = m[1] * x + m[5] * y + m[9] * z + m[13]
            val nz = m[2] * x + m[6] * y + m[10] * z + m[14]
            d = maxOf(d, sqrt((nx - x) * (nx - x) + (ny - y) * (ny - y) + (nz - z) * (nz - z)))
        }
        val tilt = Math.toDegrees(acos(((m[0] + m[5] + m[10] - 1f) / 2f).coerceIn(-1f, 1f).toDouble())).toFloat()
        return floatArrayOf(d, tilt)
    }

    fun verdict(): Verdict {
        val fell = build.pieces.filter { it.id != Build.BASE_ID }.filter { movement(it.id)[0] > FELL }.map { it.id }
        return Verdict(fell, loadHeld())
    }

    fun close() { runCatching { space.destroy() } }
}

/** [loadHeld]: null when there was no weight to carry */
class Verdict(val fell: List<Int>, val loadHeld: Boolean? = null) { val stood get() = fell.isEmpty() && loadHeld != false }
