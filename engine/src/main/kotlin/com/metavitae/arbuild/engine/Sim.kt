package com.metavitae.arbuild.engine

import com.jme3.bullet.PhysicsSpace
import com.jme3.bullet.collision.shapes.BoxCollisionShape
import com.jme3.bullet.collision.shapes.CompoundCollisionShape
import com.jme3.bullet.collision.shapes.CylinderCollisionShape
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
 *
 * The push test (moving builds): no shaking; everything but the base gets one firm push
 * towards +x at [PUSH_V] and the build coasts for [PUSH_S]. Wheels roll on; sliding metal stops.
 *
 * The lift test (drawbridge): a winch turns the deck's one hinge bolt (a front-back pivot) to raise it,
 * lets go at [LIFT_LET_GO_DEG], and the deck must swing back down and rest level on the far bank.
 * No hinge, or a joint locked with two bolts, and it cannot open: physics decides, not a rule.
 *
 * The ramp test (0.6.0): the table tilts [RAMP_DEG] (its left side lifts) and the build must roll down by itself,
 * past the finish line, without tipping. Metal sliding on metal holds at that slope; wheels roll.
 *
 * Strings and springs (0.9.2, the Tension rung): a cord is a force between the holes it is tied into, never a solid body.
 * A string pulls when stretched past its built length and goes slack when squeezed; over a pulley the two parts share
 * one length (the pulley's hub takes both pulls). A spring pulls back when stretched and pushes back when squeezed.
 *
 * The hoist test (crane): after [HOIST_WAIT] s the winch reels in the string tied to the iron block at [HOIST_V]
 * holes a second for [HOIST_PULL_S] s. The block must end up at least [HOIST_RISE] holes above where it sat,
 * hanging, and the crane must not tip or break.
 */
/** HANG (0.9.3, rope bridge): no shaking, only the iron block dropped onto the road; it must hold and settle */
enum class TestKind { SHAKE, PUSH, LIFT, RAMP, HOIST, HANG }

class Sim(private val build: Build, private val load: Load? = null, val kind: TestKind = TestKind.SHAKE) {
    companion object {
        const val G = 9.81f / Build.HOLE_M
        const val SHAKE_S = 3f
        const val SETTLE_S = 1.5f
        const val SHAKE_G = 0.3f
        const val STEP = 1f / 600f
        const val GAP = 0.02f
        const val FELL = 1.0f
        const val PUSH_S = 2.5f
        const val PUSH_V = 10f          // holes per second: about 16 cm/s, a gentle shove
        const val ROLL_DRAG = 0.7f      // bearing and air drag on moving builds, so a cart coasts to a stop like a toy
        const val TIP_DEG = 35f         // a moving build "tipped" when a piece leans more than this
        const val LIFT_S = 5.5f
        const val LIFT_PULL_S = 2.4f    // the winch gives up after this long
        const val LIFT_W = 1.2f         // winch speed, radians per second (70 degrees in about a second)
        const val LIFT_LET_GO_DEG = 72f
        const val OPEN_DEG = 60f        // the drawbridge must open at least this far
        const val LEVEL_DEG = 6f        // ...and close back to within this of level
        const val BRACE_HALF_W = 0.3f; const val BRACE_HALF_T = 0.12f
        const val AXLE_R = 0.25f
        const val RAMP_DEG = 8f         // the ramp: how far the table tilts
        const val RAMP_RISE_S = 0.6f    // ...reached over this long
        const val RAMP_S = 4f           // the longest the ramp test runs
        const val STRING_K = 30000f     // a string's stiffness (force per hole stretched): steel-cord stiff, still steady at 600 steps/s
        const val SPRING_K = 600f       // a spring's: a 20-hole iron block stretches it about 20 holes... soft enough to see
        const val CORD_DAMP = 0.6f      // part of critical damping, so cords do not twang forever
        const val HOIST_WAIT = 0.6f     // the hoist: let the build settle first
        const val HOIST_V = 6f          // reel-in speed, holes per second (about 10 cm/s)
        const val HOIST_PULL_S = 1.6f   // how long the winch turns
        const val HOIST_S = 3.4f        // the whole hoist test
        const val HOIST_RISE = 5f       // the block must rise this many holes (8 cm)
        const val HOIST_STALL = 2.5f    // the winch stalls when the string pulls this many times the block's weight (block jammed at the pulley)
    }

    /** a cord's tie point: a body and where in it (offset from the body's centre, in its built frame) */
    private class Tie(val body: Body, val off: FloatArray)
    /** a string or spring in the test; [rest] is its unstretched length (the winch shortens it) */
    private class CordSim(val piece: Piece, val ties: List<Tie>, var rest: Float, val k: Float, val c: Float) { var len = rest }

    private class Body(val rb: PhysicsRigidBody, val members: List<Piece>, val offsets: List<FloatArray>, val c: FloatArray)

    private val space = PhysicsSpace(Vector3f(-60f, -20f, -60f), Vector3f(80f, 80f, 80f), PhysicsSpace.BroadphaseType.DBVT)
    private val bodies = ArrayList<Body>()
    private val bodyOf = HashMap<Int, Pair<Body, Int>>()
    private val startCentre = HashMap<Int, FloatArray>()
    var t = 0f; private set
    val done get() = t >= when (kind) { TestKind.PUSH -> PUSH_S; TestKind.LIFT -> LIFT_S; TestKind.RAMP -> RAMP_S; TestKind.HOIST -> HOIST_S; else -> SHAKE_S + SETTLE_S } || crossed
    /** ramp test: everything free is past the finish line (the test ends there, before the cart runs off the table) */
    private var crossed = false
    /** how far the table is tilted now, in degrees (ramp test) */
    val tiltDeg get() = if (kind == TestKind.RAMP) RAMP_DEG * minOf(1f, t / RAMP_RISE_S) else 0f
    val shaking get() = kind == TestKind.SHAKE && t < SHAKE_S
    /** a loud contact this step (for clank sounds): speed in holes per second, or 0 */
    var lastImpact = 0f; private set
    private var loadBody: PhysicsRigidBody? = null
    /** how many single-bolt hinges the build has (for the diary) */
    var hingeCount = 0; private set
    private val hingeJoints = ArrayList<HingeJoint>()
    // the lift test
    private var winch: HingeJoint? = null
    private var deckId = -1
    private var deckStartY = 0f
    private var winchSign = 1f; private var released = false
    /** the widest the drawbridge opened, in degrees (lift test) */
    var opened = 0f; private set
    /** did the lift test find a hinge to turn? */
    val hasWinch get() = winch != null
    private val cordSims = ArrayList<CordSim>()
    // the hoist test
    private var hook: CordSim? = null
    private var blockId = -1
    private var blockStartY = 0f
    /** the highest the iron block rose, in holes (hoist test) */
    var lifted = 0f; private set
    /** did the hoist test find a string tied to the block? */
    val hasHook get() = hook != null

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
            for (p in g) { val pc = p.massCentre(); m += p.mass; for (k in 0..2) c[k] += pc[k] * p.mass }
            for (k in 0..2) c[k] /= m
            val shape = CompoundCollisionShape(g.size + 1)
            val offs = ArrayList<FloatArray>()
            for (p in g) {
                val pc = p.centre()
                when (p.kind) {
                    Kind.WHEEL, Kind.PULLEY -> {   // round, so it rolls (a pulley turns on its hub)
                        val cyl = CylinderCollisionShape(1.5f - GAP, 1f - 2 * GAP, p.axis.ordinal); cyl.margin = 0.01f
                        shape.addChildShape(cyl, pc[0] - c[0], pc[1] - c[1], pc[2] - c[2])
                    }
                    Kind.AXLE -> {    // a round rod along its own line
                        val cyl = CylinderCollisionShape(AXLE_R, p.kind.len - 2 * GAP, p.axis.ordinal); cyl.margin = 0.01f
                        shape.addChildShape(cyl, pc[0] - c[0], pc[1] - c[1], pc[2] - c[2])
                    }
                    Kind.BRACE -> {   // a thin strip along the slant, flat against the frame
                        val f = braceFrame(p)
                        val box = BoxCollisionShape(Vector3f(f.halfLen, BRACE_HALF_W, BRACE_HALF_T)); box.margin = 0.01f
                        val rot = Matrix3f(); rot.fromAxes(Vector3f(f.u[0], f.u[1], f.u[2]), Vector3f(f.w[0], f.w[1], f.w[2]), Vector3f(f.k[0], f.k[1], f.k[2]))
                        shape.addChildShape(box, Vector3f(f.c[0] - c[0], f.c[1] - c[1], f.c[2] - c[2]), rot)
                    }
                    else -> for (bx in p.boxes()) {   // a bracket is two boxes (its arms), everything else one
                        val box = BoxCollisionShape(Vector3f((bx[3] - bx[0]) / 2f - GAP, (bx[4] - bx[1]) / 2f - GAP, (bx[5] - bx[2]) / 2f - GAP)); box.margin = 0.01f
                        shape.addChildShape(box, (bx[0] + bx[3]) / 2f - c[0], (bx[1] + bx[4]) / 2f - c[1], (bx[2] + bx[5]) / 2f - c[2])
                    }
                }
                val off = floatArrayOf(pc[0] - c[0], pc[1] - c[1], pc[2] - c[2])
                offs.add(off)
                startCentre[p.id] = pc
            }
            val rb = PhysicsRigidBody(shape, m)
            rb.setPhysicsLocation(Vector3f(c[0], c[1], c[2]))
            rb.friction = if (g.any { it.kind == Kind.WHEEL }) 1.0f else 0.6f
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
            hj.setCollisionBetweenLinkedBodies(true)   // hinged pieces sit in their own layers, so they can still hit the rest of what they hang from (a drawbridge landing on its far bank, when both banks are one solid body)
            space.addJoint(hj)
            hingeJoints.add(hj)
            hingeCount++
        }
        // strings and springs: forces between the holes they are tied into
        for (cp in build.cords()) {
            val ties = cp.points().map { pt -> val (b, _) = bodyOf[build.at(pt[0], pt[1], pt[2]) ?: -1] ?: return@map null
                Tie(b, floatArrayOf(pt[0] + 0.5f - b.c[0], pt[1] + 0.5f - b.c[1], pt[2] + 0.5f - b.c[2])) }
            if (ties.any { it == null }) continue
            val tt = ties.filterNotNull()
            if (tt.zipWithNext().any { (a, b) -> a.body === b.body } && tt.size == 2) continue   // both ends in one solid body: it does nothing
            val k = if (cp.kind == Kind.SPRING) SPRING_K else STRING_K
            val mMin = tt.minOf { it.body.rb.mass.let { m -> if (m <= 0f) 1e6f else m } }.coerceAtMost(1e5f)
            cordSims.add(CordSim(cp, tt, build.cordLength(cp), k, CORD_DAMP * 2f * sqrt(k * mMin)))
        }
        // the crane: the winch reels in the string tied to the iron block
        if (kind == TestKind.HOIST) {
            val blk = build.pieces.firstOrNull { it.kind == Kind.WEIGHT }
            if (blk != null) {
                blockId = blk.id; blockStartY = blk.centre()[1]
                hook = cordSims.firstOrNull { c -> c.piece.kind == Kind.STRING && c.ties.any { t -> t.body.members.any { it.id == blk.id } } }
            }
        }
        // the drawbridge: the winch sits on the deck's front-back hinge
        if (kind == TestKind.LIFT) {
            val deck = Drawbridge.deck(build)
            val db = deck?.let { bodyOf[it]?.first }
            if (deck != null && db != null) {
                deckId = deck
                val bi = bodies.indexOf(db)
                val i = joints.hinges.indexOfFirst { (it.a == bi || it.b == bi) && it.axis == 2 }
                if (i >= 0) {
                    winch = hingeJoints[i]; deckStartY = build.piece(deck)!!.centre()[1]
                    // the hinge drives body A relative to body B about +z. "Up" turns the deck's far side upward:
                    // anticlockwise (seen from the front) when the deck lies to the right of its hinge.
                    val h = joints.hinges[i]
                    val right = db.c[0] > h.px
                    winchSign = (if (h.a == bi) 1f else -1f) * (if (right) 1f else -1f)
                }
            }
        }
        // the push: every free body starts moving towards +x; wheels already turning, so they roll instead of skid
        if (kind == TestKind.PUSH) for (b in bodies) {
            if (b.members.any { it.id == Build.BASE_ID }) continue
            b.rb.setLinearVelocity(Vector3f(PUSH_V, 0f, 0f))
            b.rb.setDamping(ROLL_DRAG, ROLL_DRAG)
            // a lone wheel, or a wheelset (wheels fixed on an axle), rolling left-right
            val rolls = b.members.any { it.kind == Kind.WHEEL } && b.members.all { (it.kind == Kind.WHEEL || it.kind == Kind.AXLE) && it.axis == Axis.Z }
            if (rolls) b.rb.setAngularVelocity(Vector3f(0f, 0f, -PUSH_V / 1.5f))
        }
        // the ramp: free bodies coast with the same bearing drag as the push
        if (kind == TestKind.RAMP) for (b in bodies) if (b.members.none { it.id == Build.BASE_ID }) b.rb.setDamping(ROLL_DRAG, ROLL_DRAG)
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
            val k = if (shaking) SHAKE_G * G * sin(PI.toFloat() * t / SHAKE_S) else 0f   // swells and fades
            val w = 2f * PI.toFloat() * 1.6f
            if (kind == TestKind.RAMP) {
                // tilting the table = gravity leaning towards +x in the table's own frame
                val th = Math.toRadians(tiltDeg.toDouble()).toFloat()
                space.setGravity(Vector3f(G * sin(th), -G * cos(th), 0f))
            } else space.setGravity(Vector3f(k * sin(w * t), -G, 0.6f * k * cos(w * 0.73f * t)))
            if (kind == TestKind.LIFT) winchStep()
            if (kind == TestKind.HOIST) hoistStep(h)
            cordForces()
            space.update(h, 0)
            t += h; left -= h
        }
        // checked once per frame, not every physics step
        if (kind == TestKind.RAMP && t > RAMP_RISE_S && build.pieces.filter { it.id != Build.BASE_ID }.let { f -> f.isNotEmpty() && f.all { centreNow(it.id)[0] > Cart.FINISH_X + 0.5f } }) crossed = true
        for ((i, b) in bodies.withIndex()) {
            val dv = before[i] - b.rb.getLinearVelocity(null).length()
            if (dv > lastImpact) lastImpact = dv
        }
    }

    /** the winch: turn the hinge until the deck is well open, then let it fall back */
    private fun winchStep() {
        val w = winch ?: return
        if (deckId < 0) return
        val open = movement(deckId)[1]
        if (open > opened) opened = open
        if (released) return
        if (open >= LIFT_LET_GO_DEG || t >= LIFT_PULL_S) { w.enableMotor(false, 0f, 0f); released = true; return }
        w.enableMotor(true, winchSign * LIFT_W, 2000f)
    }

    /** the hoist: wait, reel in, hold */
    private fun hoistStep(h: Float) {
        val c = hook ?: return
        val stall = HOIST_STALL * (build.piece(blockId)?.mass ?: 20f) * G / c.k   // stretch at which the winch's motor gives up
        if (t >= HOIST_WAIT && t < HOIST_WAIT + HOIST_PULL_S && c.len - c.rest < stall) c.rest = maxOf(1f, c.rest - HOIST_V * h)
        if (blockId >= 0) { val up = centreNow(blockId)[1] - blockStartY; if (up > lifted) lifted = up }
    }

    private val cp0 = Vector3f(); private val cv0 = Vector3f(); private val cw0 = Vector3f()
    /** where a tie point is now (world) and how fast it moves */
    private fun tieNow(t: Tie, pos: FloatArray, vel: FloatArray, r: FloatArray) {
        t.body.rb.getPhysicsLocation(cp0); t.body.rb.getPhysicsRotationMatrix(tmpM)
        for (i in 0..2) r[i] = tmpM.get(i, 0) * t.off[0] + tmpM.get(i, 1) * t.off[1] + tmpM.get(i, 2) * t.off[2]
        pos[0] = cp0.x + r[0]; pos[1] = cp0.y + r[1]; pos[2] = cp0.z + r[2]
        t.body.rb.getLinearVelocity(cv0); t.body.rb.getAngularVelocity(cw0)
        vel[0] = cv0.x + cw0.y * r[2] - cw0.z * r[1]; vel[1] = cv0.y + cw0.z * r[0] - cw0.x * r[2]; vel[2] = cv0.z + cw0.x * r[1] - cw0.y * r[0]
    }
    /** every cord pulls (and a spring pushes) on the bodies it is tied into */
    private fun cordForces() {
        for (c in cordSims) {
            val n = c.ties.size
            val p = Array(n) { FloatArray(3) }; val v = Array(n) { FloatArray(3) }; val r = Array(n) { FloatArray(3) }
            for (i in 0 until n) tieNow(c.ties[i], p[i], v[i], r[i])
            // along each part: unit direction from tie i to tie i+1
            val u = Array(n - 1) { FloatArray(3) }
            var len = 0f; var rate = 0f
            for (i in 0 until n - 1) {
                val d = FloatArray(3) { p[i + 1][it] - p[i][it] }
                val l = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]).coerceAtLeast(1e-4f)
                for (k in 0..2) u[i][k] = d[k] / l
                len += l; rate += (0..2).sumOf { ((v[i + 1][it] - v[i][it]) * u[i][it]).toDouble() }.toFloat()
            }
            c.len = len
            val stretch = len - c.rest
            var f = c.k * stretch + c.c * rate
            if (c.piece.kind == Kind.STRING && (stretch <= 0f || f < 0f)) f = maxOf(0f, if (stretch <= 0f) 0f else f)
            if (f == 0f) continue
            // each tie is pulled towards its neighbours along the cord
            for (i in 0 until n) {
                var fx = 0f; var fy = 0f; var fz = 0f
                if (i < n - 1) { fx += u[i][0] * f; fy += u[i][1] * f; fz += u[i][2] * f }
                if (i > 0) { fx -= u[i - 1][0] * f; fy -= u[i - 1][1] * f; fz -= u[i - 1][2] * f }
                val rb = c.ties[i].body.rb
                if (rb.mass > 0f) rb.applyForce(Vector3f(fx, fy, fz), Vector3f(r[i][0], r[i][1], r[i][2]))
            }
        }
    }
    /** a cord's ends (and pulley) now, in cell units, for drawing: x, y, z for each tie point; empty when not in the test */
    fun cordNow(id: Int): FloatArray {
        val c = cordSims.firstOrNull { it.piece.id == id } ?: return FloatArray(0)
        val out = FloatArray(c.ties.size * 3); val pos = FloatArray(3); val vel = FloatArray(3); val r = FloatArray(3)
        for ((i, t) in c.ties.withIndex()) { tieNow(t, pos, vel, r); out[i * 3] = pos[0]; out[i * 3 + 1] = pos[1]; out[i * 3 + 2] = pos[2] }
        return out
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
            val x = p.lo[0] + i * p.size[0].toFloat(); val y = p.lo[1] + j * p.size[1].toFloat(); val z = p.lo[2] + k * p.size[2].toFloat()
            val nx = m[0] * x + m[4] * y + m[8] * z + m[12]
            val ny = m[1] * x + m[5] * y + m[9] * z + m[13]
            val nz = m[2] * x + m[6] * y + m[10] * z + m[14]
            d = maxOf(d, sqrt((nx - x) * (nx - x) + (ny - y) * (ny - y) + (nz - z) * (nz - z)))
        }
        val tilt = Math.toDegrees(acos(((m[0] + m[5] + m[10] - 1f) / 2f).coerceIn(-1f, 1f).toDouble())).toFloat()
        return floatArrayOf(d, tilt)
    }

    /** how far a piece leans away from upright now, in degrees (turning around the vertical does not count) */
    fun lean(id: Int): Float {
        val m = FloatArray(16); pieceMatrix(id, m)
        return Math.toDegrees(acos(m[5].coerceIn(-1f, 1f).toDouble())).toFloat()
    }
    /** where a piece's centre is now (cell units) */
    fun centreNow(id: Int): FloatArray {
        val m = FloatArray(16); pieceMatrix(id, m)
        val c = build.piece(id)?.centre() ?: return floatArrayOf(0f, 0f, 0f)
        return floatArrayOf(m[0] * c[0] + m[4] * c[1] + m[8] * c[2] + m[12], m[1] * c[0] + m[5] * c[1] + m[9] * c[2] + m[13], m[2] * c[0] + m[6] * c[1] + m[10] * c[2] + m[14])
    }

    fun verdict(finishX: Float = Cart.FINISH_X): Verdict {
        val moving = build.pieces.filter { it.id != Build.BASE_ID && !it.kind.cord }
        if (kind == TestKind.PUSH || kind == TestKind.RAMP) {
            val tipped = moving.filter { it.kind != Kind.WHEEL && it.kind != Kind.AXLE && lean(it.id) > TIP_DEG }.map { it.id }   // wheels and axles spin: not a tip
            val behind = moving.filter { centreNow(it.id)[0] < finishX }.map { it.id }
            return Verdict(tipped, null, behind)
        }
        if (kind == TestKind.LIFT) {
            // the deck must be back down, level, where it was built; everything else must not have moved
            val deckGroup = if (deckId >= 0) bodyOf[deckId]?.first?.members?.map { it.id }?.toSet() ?: emptySet() else emptySet()
            val fell = moving.filter { p ->
                if (p.id in deckGroup) movement(p.id).let { it[1] > LEVEL_DEG || it[0] > FELL } else movement(p.id)[0] > FELL
            }.map { it.id }
            return Verdict(fell, null, emptyList(), opened)
        }
        if (kind == TestKind.HOIST) {
            // the crane must stand (round pieces may turn in place: only their centre counts); the block must hang high
            val fell = moving.filter { it.kind != Kind.WEIGHT && !it.kind.cord }.filter { p ->
                if (p.kind.round) { val a = p.centre(); val b = centreNow(p.id); sqrt((0..2).sumOf { ((a[it] - b[it]) * (a[it] - b[it])).toDouble() }).toFloat() > FELL }
                else movement(p.id)[0] > FELL
            }.map { it.id }
            val up = if (blockId >= 0) centreNow(blockId)[1] - blockStartY else 0f
            return Verdict(fell, null, emptyList(), null, if (hook == null) 0f else up)
        }
        val fell = moving.filter { !it.kind.cord && movement(it.id)[0] > FELL }.map { it.id }
        return Verdict(fell, loadHeld())
    }

    fun close() { runCatching { space.destroy() } }
}

/** [loadHeld]: null when there was no weight to carry */
/** [behind]: pieces that did not reach the finish line (push test only) */
/** [opened]: how far the drawbridge opened, in degrees (lift test only) */
/** [raised]: how high the iron block hangs at the end, in holes (hoist test only) */
class Verdict(val fell: List<Int>, val loadHeld: Boolean? = null, val behind: List<Int> = emptyList(), val opened: Float? = null, val raised: Float? = null) {
    val stood get() = fell.isEmpty() && loadHeld != false && behind.isEmpty() && (opened == null || opened >= Sim.OPEN_DEG) && (raised == null || raised >= Sim.HOIST_RISE)
}

/** a brace's strip in cell units: centre [c], along [u], across [w], through the frame [k], half its length */
class BraceFrame(val c: FloatArray, val u: FloatArray, val w: FloatArray, val k: FloatArray, val halfLen: Float)

fun braceFrame(p: Piece): BraceFrame {
    val e = p.end!!
    val a = floatArrayOf(p.x + 0.5f, p.y + 0.5f, p.z + 0.5f); val b = floatArrayOf(e[0] + 0.5f, e[1] + 0.5f, e[2] + 0.5f)
    val d = FloatArray(3) { b[it] - a[it] }
    val len = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
    val u = FloatArray(3) { d[it] / len }
    val k = FloatArray(3).also { it[p.axis.ordinal] = 1f }
    val w = floatArrayOf(k[1] * u[2] - k[2] * u[1], k[2] * u[0] - k[0] * u[2], k[0] * u[1] - k[1] * u[0])
    return BraceFrame(FloatArray(3) { (a[it] + b[it]) / 2f }, u, w, k, len / 2f + 0.45f)
}
