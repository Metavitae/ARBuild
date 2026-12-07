package com.metavitae.arbuild.engine

import kotlin.math.abs
import kotlin.math.floor

/**
 * The workshop: a square metal base on the table and the pieces bolted to it.
 * Everything lives on a grid of "holes": one hole = one cell = [Build.HOLE_M] metres (1.6 cm).
 * The base fills the bottom layer (y = 0); building starts at y = 1.
 */
enum class Axis(val dx: Int, val dy: Int, val dz: Int) { X(1, 0, 0), Y(0, 1, 0), Z(0, 0, 1) }

enum class Kind(val label: String, val len: Int, val wid: Int, val massPerCell: Float) {
    BEAM3("Beam 3", 3, 1, 1f),
    BEAM5("Beam 5", 5, 1, 1f),
    BEAM9("Beam 9", 9, 1, 1f),
    BEAM("Beam", 9, 1, 1f),          // 0.8.0: any length, from the hole you touch to the hole you slide to ([Piece.end] = its far end)
    PLATE("Plate", 5, 3, 0.55f),     // a flanged deck plate, 5 x 3 holes, always lies flat
    WHEEL("Wheel", 3, 3, 0.45f),     // a rubber-tyred wheel, 3 holes across, 1 thick; [Piece.axis] is its axle line
    BRACKET("Bracket", 3, 3, 0.6f),  // an angle bracket: an L of two 3-hole arms standing upright; [Piece.axis] is the flat arm's line
    BRACE("Brace", 5, 1, 0.45f),     // a diagonal strip from one frame corner to another, bolted only at its two ends
    AXLE("Axle", 7, 1, 0.35f),       // a round rod lying flat (along x or z); wheels on its ends are fixed by collars, it turns in a frame's holes
    BASE("Base", Build.N, Build.N, 0.6f),
    TRAY("Tray", Build.TRAY_N, Build.TRAY_N, 0.6f),   // 0.6.1: the side tray, where a group is built before it joins the model
    // 0.9.0, the Tension lessons (founder 12-07: families; crane first, then the rope bridge)
    PULLEY("Pulley", 3, 3, 0.35f),   // a grooved wheel that turns on its hub bolt; a string runs over it ([Piece.via])
    STRING("String", 1, 1, 0f),      // a cord from a hole in one piece ((x, y, z), inside it) to a hole in another ([Piece.end]); pulls, never pushes
    SPRING("Spring", 1, 1, 0f),      // a coil between two holes: pulls back when stretched, pushes back when squeezed
    WEIGHT("Iron block", 2, 2, 2.5f);  // the crane's load: a 2 x 2 x 2 iron block the mission sets on the base (not a tool)

    /** turns on one hub bolt (wheels and pulleys follow the same hole rules) */
    val round get() = this == WHEEL || this == PULLEY
    /** a string or a spring: no cells of its own, tied into holes of the pieces it joins */
    val cord get() = this == STRING || this == SPRING

    val flatOnly get() = this == PLATE || this == BASE || this == TRAY
    /** a straight beam of any kind (the old fixed 3, 5, 9 hole ones still load from saves) */
    val isBeam get() = this == BEAM3 || this == BEAM5 || this == BEAM9 || this == BEAM
    /** 0.8.0 (founder 12-01): placed by sliding from one hole to another */
    val dragged get() = this == BEAM || this == AXLE || this == PLATE
}

/**
 * One piece. Most pieces are boxes: (x, y, z) is their lowest corner cell and [size] their extent.
 * - BRACKET: an L inside its 3 x 3 box. [flip] bit 0: the upright arm stands at the far end of the flat arm;
 *   bit 1: the flat arm is on top and the upright arm hangs down (⌞ ⌟ ⌜ ⌝).
 * - BRACE: a straight strip from end cell (x, y, z) to end cell [end], diagonal across a frame; [axis] is the
 *   bolt line (the strip lies flat against the frame, in one layer across that axis).
 */
class Piece(val id: Int, val kind: Kind, val x: Int, val y: Int, val z: Int, val axis: Axis, val flip: Int = 0, val end: IntArray? = null, val via: IntArray? = null) {
    /** the lowest corner of the piece's box */
    val lo: IntArray = if (end != null) intArrayOf(minOf(x, end[0]), minOf(y, end[1]), minOf(z, end[2])) else intArrayOf(x, y, z)
    /** size in cells along x, y, z (the box around it) */
    val size: IntArray = when {
        end != null -> intArrayOf(abs(end[0] - x) + 1, abs(end[1] - y) + 1, abs(end[2] - z) + 1)
        kind.round -> when (axis) { Axis.X -> intArrayOf(1, 3, 3); Axis.Z -> intArrayOf(3, 3, 1); Axis.Y -> intArrayOf(3, 1, 3) }
        kind == Kind.WEIGHT -> intArrayOf(2, 2, 2)
        kind == Kind.BRACKET -> if (axis == Axis.Z) intArrayOf(1, 3, 3) else intArrayOf(3, 3, 1)
        kind.flatOnly -> if (axis == Axis.Z) intArrayOf(kind.wid, 1, kind.len) else intArrayOf(kind.len, 1, kind.wid)
        else -> intArrayOf(if (axis == Axis.X) kind.len else 1, if (axis == Axis.Y) kind.len else 1, if (axis == Axis.Z) kind.len else 1)
    }
    private val cellList: List<IntArray> by lazy { makeCells() }
    private val cellKeys: Set<Long> by lazy { cellList.map { k(it[0], it[1], it[2]) }.toSet() }
    private fun k(a: Int, b: Int, c: Int) = ((a + 64).toLong() shl 16) or ((b + 64).toLong() shl 8) or (c + 64).toLong()
    private fun makeCells(): List<IntArray> {
        val out = ArrayList<IntArray>()
        when {
            kind.cord -> {}   // a cord fills no cells: it is tied into its pieces' holes
            end != null -> {
                // walk the straight line between the two end cells' centres and keep every cell it passes
                val seen = HashSet<Long>()
                val n = 40 * maxOf(size[0], size[1], size[2])
                for (i in 0..n) {
                    val t = i / n.toFloat()
                    val c = intArrayOf(Math.round(x + (end[0] - x) * t), Math.round(y + (end[1] - y) * t), Math.round(z + (end[2] - z) * t))
                    if (seen.add(k(c[0], c[1], c[2]))) out.add(c)
                }
            }
            kind == Kind.BRACKET -> {
                val along = if (axis == Axis.Z) 2 else 0
                val corner = if (flip and 1 != 0) 2 else 0
                val flatV = if (flip and 2 != 0) 2 else 0
                for (h in 0..2) for (v in 0..2) if (v == flatV || h == corner) {
                    val c = intArrayOf(x, y + v, z); c[along] += h; out.add(c)
                }
            }
            else -> for (i in 0 until size[0]) for (j in 0 until size[1]) for (k in 0 until size[2]) out.add(intArrayOf(x + i, y + j, z + k))
        }
        return out
    }
    val cellCount get() = cellList.size
    /** a cord's tie points, in order: its first hole, the pulley's hub it runs over (if any), its last hole (cells) */
    fun points(): List<IntArray> = listOfNotNull(intArrayOf(x, y, z), via, end)
    val mass get() = cellCount * kind.massPerCell
    fun cells(): List<IntArray> = cellList
    fun contains(cx: Int, cy: Int, cz: Int) = k(cx, cy, cz) in cellKeys
    /** centre of its box, in cell units */
    fun centre() = floatArrayOf(lo[0] + size[0] / 2f, lo[1] + size[1] / 2f, lo[2] + size[2] / 2f)
    /** where its weight sits (the middle of its metal), in cell units */
    fun massCentre(): FloatArray {
        val c = FloatArray(3)
        if (cellList.isEmpty()) return centre()
        for (p in cellList) for (i in 0..2) c[i] += p[i] + 0.5f
        for (i in 0..2) c[i] /= cellList.size
        return if (kind == Kind.BRACE) centre() else c
    }
    val top get() = lo[1] + size[1]
    /** a wheel's middle cell, where its axle bolt goes */
    fun hub() = intArrayOf(x + size[0] / 2, y + size[1] / 2, z + size[2] / 2)
    /** the solid boxes it is made of (min x, y, z, max x, y, z in cell units); a brace is not a box, see [Build.braceFrame] */
    fun boxes(): List<FloatArray> {
        if (kind != Kind.BRACKET) return listOf(floatArrayOf(lo[0].toFloat(), lo[1].toFloat(), lo[2].toFloat(), (lo[0] + size[0]).toFloat(), (lo[1] + size[1]).toFloat(), (lo[2] + size[2]).toFloat()))
        val along = if (axis == Axis.Z) 2 else 0
        val corner = if (flip and 1 != 0) 2 else 0
        val flatV = if (flip and 2 != 0) 2 else 0
        val flat = floatArrayOf(x.toFloat(), (y + flatV).toFloat(), z.toFloat(), x + 1f, y + flatV + 1f, z + 1f); flat[3 + along] += 2f
        val up = floatArrayOf(x.toFloat(), y.toFloat(), z.toFloat(), x + 1f, y + 3f, z + 1f); up[along] += corner; up[3 + along] += corner
        return listOf(flat, up)
    }
    /** the save line's extra fields */
    fun saveTail() = (if (flip != 0 || end != null) " $flip" else "") + (end?.let { " ${it[0]} ${it[1]} ${it[2]}" } ?: "") + (via?.let { " ${it[0]} ${it[1]} ${it[2]}" } ?: "")
    /** the same piece moved (dx, dy, dz) cells */
    fun moved(dx: Int, dy: Int, dz: Int, newId: Int = id) = Piece(newId, kind, x + dx, y + dy, z + dz, axis, flip,
        end?.let { intArrayOf(it[0] + dx, it[1] + dy, it[2] + dz) }, via?.let { intArrayOf(it[0] + dx, it[1] + dy, it[2] + dz) })
}

/** a bolt through the shared face of two neighbouring cells, one in piece a, one in piece b */
data class Bolt(val a: Int, val b: Int, val ax: Int, val ay: Int, val az: Int, val bx: Int, val by: Int, val bz: Int) {
    fun same(o: Bolt) = (ax == o.ax && ay == o.ay && az == o.az && bx == o.bx && by == o.by && bz == o.bz) ||
        (ax == o.bx && ay == o.by && az == o.bz && bx == o.ax && by == o.ay && bz == o.az)
    /** the bolt's line: 0 = x, 1 = y, 2 = z (it goes straight through the shared face) */
    val axis get() = if (ax != bx) 0 else if (ay != by) 1 else 2
    /** the middle of the shared face, in cell units */
    val px get() = (ax + bx) / 2f + 0.5f
    val py get() = (ay + by) / 2f + 0.5f
    val pz get() = (az + bz) / 2f + 0.5f
}

/** a single-bolt pivot between two solid groups (indexes into [Joints.groups]) */
class Hinge(val a: Int, val b: Int, val px: Float, val py: Float, val pz: Float, val axis: Int, val bolt: Bolt)
class Joints(val groups: List<List<Piece>>, val hinges: List<Hinge>)

class Hit(val x: Int, val y: Int, val z: Int, val nx: Int, val ny: Int, val nz: Int, val piece: Int, val t: Float)

/**
 * A group lifted off the side tray (founder Nov 30: "assemble pieces by groups first, for later join those groups";
 * muse: Lego sub-assemblies). Its pieces and the bolts between them, in the tray's cells.
 */
class Group(val pieces: List<Piece>, val bolts: List<Bolt>) {
    val isEmpty get() = pieces.isEmpty()
    /** min x, y, z and max x, y, z (inclusive) of its cells */
    fun bounds(): IntArray {
        val b = intArrayOf(999, 999, 999, -999, -999, -999)
        for (p in pieces) for (c in p.cells()) for (i in 0..2) { b[i] = minOf(b[i], c[i]); b[3 + i] = maxOf(b[3 + i], c[i]) }
        if (b[0] > b[3]) for (p in pieces) for (c in p.points()) for (i in 0..2) { b[i] = minOf(b[i], c[i]); b[3 + i] = maxOf(b[3 + i], c[i]) }
        return b
    }
    /** the same group shifted by (dx, dy, dz) cells (ids kept) */
    fun moved(dx: Int, dy: Int, dz: Int) = Group(
        pieces.map { it.moved(dx, dy, dz) },
        bolts.map { Bolt(it.a, it.b, it.ax + dx, it.ay + dy, it.az + dz, it.bx + dx, it.by + dy, it.bz + dz) })

    /** a quarter turn about the vertical, in place (its box keeps its lowest corner) */
    fun turned(): Group {
        val bb = bounds()
        // (x, z) -> (-z, x), then shifted back so the box starts where it did
        val sx = bb[0] + bb[5]; val sz = bb[2] - bb[0]
        fun r(x: Int, z: Int) = intArrayOf(sx - z, x + sz)
        fun rc(c: IntArray) = r(c[0], c[2]).let { intArrayOf(it[0], c[1], it[1]) }
        val ps = pieces.map { p ->
            if (p.end != null) {
                val a = rc(intArrayOf(p.x, p.y, p.z)); val e = rc(p.end)
                Piece(p.id, p.kind, a[0], a[1], a[2], swap(p.axis), 0, e, p.via?.let { rc(it) })
            } else {
                val want = p.cells().map { rc(it) }.map { Triple(it[0], it[1], it[2]) }.toSet()
                val lo = intArrayOf(want.minOf { it.first }, want.minOf { it.second }, want.minOf { it.third })
                // the same kind, turned: find the axis (and bracket shape) whose cells match
                if (want.isEmpty()) return@map p
                val cand = Axis.entries.flatMap { ax -> (0..3).map { f -> Piece(p.id, p.kind, lo[0], lo[1], lo[2], ax, if (p.kind == Kind.BRACKET) f else 0) } }
                cand.firstOrNull { c -> c.cells().map { Triple(it[0], it[1], it[2]) }.toSet() == want } ?: p
            }
        }
        val bs = bolts.map { b -> val a = rc(intArrayOf(b.ax, b.ay, b.az)); val c = rc(intArrayOf(b.bx, b.by, b.bz)); Bolt(b.a, b.b, a[0], a[1], a[2], c[0], c[1], c[2]) }
        return Group(ps, bs)
    }
    private fun swap(a: Axis) = when (a) { Axis.X -> Axis.Z; Axis.Z -> Axis.X; Axis.Y -> Axis.Y }
}

class Build(val baseKind: Kind = Kind.BASE) {
    /** the mat's width in holes: the base (12) or the side tray (10) */
    val n = baseKind.len
    companion object {
        const val N = 12          // the base is 12 x 12 holes (about 19 cm square)
        const val TRAY_N = 10     // the side tray: 10 x 10 holes, room for a long beam
        const val H = 28          // tallest allowed build, in holes
        const val HOLE_M = 0.016f // one hole step in metres
        const val BASE_ID = 0
        const val BRACE_MAX = 10   // the longest brace, in holes each way
        const val BEAM_MIN = 2     // 0.8.0: a beam is 2 to 12 holes long
        const val BEAM_MAX = 12
        const val CORD_MAX = 30    // 0.9.0: the longest string, in holes (over a pulley, both parts together)
        const val SPRING_MAX = 10
        /** a straight beam from (x, y, z), [len] holes along +[axis] */
        fun beam(id: Int, x: Int, y: Int, z: Int, axis: Axis, len: Int) =
            Piece(id, Kind.BEAM, x, y, z, axis, 0, intArrayOf(x + axis.dx * (len - 1), y + axis.dy * (len - 1), z + axis.dz * (len - 1)))
    }

    val pieces = ArrayList<Piece>()
    val bolts = ArrayList<Bolt>()
    private val occ = HashMap<Int, Int>()
    private var nextId = 1

    init { reset() }

    fun reset() {
        pieces.clear(); bolts.clear(); occ.clear(); nextId = 1
        add(Piece(BASE_ID, baseKind, 0, 0, 0, Axis.X))
    }

    private fun key(x: Int, y: Int, z: Int) = (x + 64) or ((y + 64) shl 8) or ((z + 64) shl 16)
    fun at(x: Int, y: Int, z: Int): Int? = occ[key(x, y, z)]
    fun piece(id: Int) = pieces.firstOrNull { it.id == id }
    private fun inBounds(x: Int, y: Int, z: Int) = x in 0 until n && z in 0 until n && y in 0 until H

    private fun add(p: Piece) { pieces.add(p); for (c in p.cells()) occ[key(c[0], c[1], c[2])] = p.id }

    fun fits(p: Piece) = p.cells().all { inBounds(it[0], it[1], it[2]) && at(it[0], it[1], it[2]) == null }

    /**
     * Where would a [kind] lying along [axis] go if it must cover the cell (ax, ay, az)?
     * Standing beams grow upward from that cell; flat pieces centre on it, sliding over if needed.
     */
    fun proposal(kind: Kind, axis: Axis, ax: Int, ay: Int, az: Int, flip: Int = 0): Piece? {
        val probe = Piece(-1, kind, 0, 0, 0, axis, flip)
        val sx = probe.size[0]; val sz = probe.size[2]; val sy = probe.size[1]
        val offs = ArrayList<IntArray>()
        for (i in 0 until sx) for (k in 0 until sz) for (j in 0 until sy) offs.add(intArrayOf(i, j, k))
        // standing pieces: bottom first; everything else: centred first
        offs.sortBy { o -> abs(o[0] - (sx - 1) / 2f) + abs(o[2] - (sz - 1) / 2f) + o[1] * 100f }
        for (o in offs) {
            val p = Piece(-1, kind, ax - o[0], ay - o[1], az - o[2], axis, flip)
            if (p.contains(ax, ay, az) && fits(p) && rests(p)) return p
        }
        return null
    }

    /** a new piece must touch something already there (no floating in the air) */
    private fun rests(p: Piece): Boolean {
        for (c in p.cells()) for (d in DIRS) {
            val o = at(c[0] + d[0], c[1] + d[1], c[2] + d[2]) ?: continue
            if (o != p.id) return true
        }
        return false
    }

    fun place(kind: Kind, axis: Axis, ax: Int, ay: Int, az: Int, flip: Int = 0): Piece? {
        val pr = proposal(kind, axis, ax, ay, az, flip) ?: return null
        val p = Piece(nextId++, kind, pr.x, pr.y, pr.z, axis, flip)
        add(p); return p
    }

    fun placeExact(kind: Kind, axis: Axis, x: Int, y: Int, z: Int, flip: Int = 0): Piece? {
        val p = Piece(nextId, kind, x, y, z, axis, flip)
        if (!fits(p)) return null
        nextId++; add(p); return p
    }

    fun placeBeam(x: Int, y: Int, z: Int, axis: Axis, len: Int): Piece? = placePiece(beam(-1, x, y, z, axis, len))

    /**
     * 0.8.0 (founder 12-01: "set the pieces on whatever hole we choose to set it to and from"): a piece that starts in the
     * cell [s] and runs along the direction [d] (a unit step). A beam is [len] holes long; an axle or a plate keeps its own
     * size (a plate's width sits centred on the start). It must fit and rest on something.
     */
    fun dragProposal(kind: Kind, s: IntArray, d: IntArray, len: Int): Piece? {
        val k = d.indexOfFirst { it != 0 }; if (k < 0) return null
        val axis = Axis.entries[k]; val neg = d[k] < 0
        val cands = ArrayList<Piece>()
        when (kind) {
            Kind.BEAM -> {
                val n = len.coerceIn(BEAM_MIN, BEAM_MAX)
                val lo = s.copyOf(); if (neg) lo[k] -= n - 1
                cands.add(beam(-1, lo[0], lo[1], lo[2], axis, n))
            }
            Kind.AXLE -> {
                if (axis == Axis.Y) return null
                val lo = s.copyOf(); if (neg) lo[k] -= kind.len - 1
                cands.add(Piece(-1, kind, lo[0], lo[1], lo[2], axis))
            }
            Kind.PLATE -> {
                if (axis == Axis.Y) return null
                val w = if (axis == Axis.X) 2 else 0   // the width runs across the drag
                for (off in intArrayOf(-1, 0, -2)) {
                    val lo = s.copyOf(); if (neg) lo[k] -= kind.len - 1; lo[w] += off
                    cands.add(Piece(-1, kind, lo[0], lo[1], lo[2], axis))
                }
            }
            else -> return null
        }
        return cands.firstOrNull { fits(it) && rests(it) }
    }

    /**
     * 0.8.1, pin and slide (founder 12-01: "how do I choose the hole in the plates?"): a plate lying along [axis] that
     * always covers the pinned cell [pin]; of its 15 places around the pin, the one nearest the wanted lowest corner
     * ([wx], [wz], in cells) that fits and rests.
     */
    fun plateAround(pin: IntArray, axis: Axis, wx: Float, wz: Float): Piece? {
        if (axis == Axis.Y) return null
        val probe = Piece(-1, Kind.PLATE, 0, 0, 0, axis)
        val sx = probe.size[0]; val sz = probe.size[2]
        val c = ArrayList<Piece>()
        for (i in 0 until sx) for (k in 0 until sz) c.add(Piece(-1, Kind.PLATE, pin[0] - i, pin[1], pin[2] - k, axis))
        c.sortBy { (it.x - wx) * (it.x - wx) + (it.z - wz) * (it.z - wz) }
        return c.firstOrNull { fits(it) && rests(it) }
    }

    /**
     * 0.8.1 (founder 12-01): a wheel whose hub sits exactly on the chosen cell [c], so its hub bolt lines up. When that has
     * no room and the hole was on top of something ([onTop]), the wheel stands on the hole instead (its bottom on it).
     */
    fun wheelAt(c: IntArray, axis: Axis, onTop: Boolean, kind: Kind = Kind.WHEEL): Piece? {
        val probe = Piece(-1, kind, 0, 0, 0, axis)
        val hub = Piece(-1, kind, c[0] - probe.size[0] / 2, c[1] - probe.size[1] / 2, c[2] - probe.size[2] / 2, axis)
        if (fits(hub) && rests(hub)) return hub
        if (!onTop) return null
        val stand = Piece(-1, kind, c[0] - probe.size[0] / 2, c[1], c[2] - probe.size[2] / 2, axis)
        return if (fits(stand) && rests(stand)) stand else null
    }

    /** put in a ready-made piece (a kit step) under the next id; false when it does not fit */
    fun placePiece(t: Piece): Piece? {
        val p = Piece(nextId, t.kind, t.x, t.y, t.z, t.axis, t.flip, t.end?.copyOf(), t.via?.copyOf())
        if (!fits(p)) return null
        if (p.kind.cord && !cordTied(p)) return null
        nextId++; add(p); return p
    }

    // ------------------------------------------------------------ groups (0.6.1): build on the tray, join to the model
    /** everything on this mat but the mat itself, and the bolts among those pieces (bolts into the mat stay behind) */
    fun group(): Group = Group(pieces.filter { it.id != BASE_ID && !(it.kind.cord && it.points().any { c -> at(c[0], c[1], c[2]) == BASE_ID }) } , bolts.filter { it.a != BASE_ID && it.b != BASE_ID })
    /** take every piece off the mat */
    fun clearPieces() = reset()

    /** does [g] moved by (dx, dy, dz) fit here, resting on something already here? */
    fun groupFits(g: Group, dx: Int, dy: Int, dz: Int): Boolean {
        val m = g.moved(dx, dy, dz)
        if (!m.pieces.all { fits(it) }) return false
        val mine = HashSet<Long>(); for (p in m.pieces) for (c in p.cells()) mine.add(ck(c[0], c[1], c[2]))
        return m.pieces.any { p -> p.cells().any { c -> DIRS.any { d -> val o = at(c[0] + d[0], c[1] + d[1], c[2] + d[2]); o != null && ck(c[0] + d[0], c[1] + d[1], c[2] + d[2]) !in mine } } }
    }
    private fun ck(x: Int, y: Int, z: Int) = ((x + 64).toLong() shl 16) or ((y + 64).toLong() shl 8) or (z + 64).toLong()

    /** where to put [g] so it covers the cell (ax, ay, az): one of its bottom cells lands there first, nearest its middle first */
    fun groupProposal(g: Group, ax: Int, ay: Int, az: Int): IntArray? {
        if (g.isEmpty) return null
        val bb = g.bounds(); val mx = (bb[0] + bb[3]) / 2f; val mz = (bb[2] + bb[5]) / 2f
        val cells = g.pieces.flatMap { it.cells() }.sortedBy { c -> (c[1] - bb[1]) * 100f + kotlin.math.abs(c[0] - mx) + kotlin.math.abs(c[2] - mz) }
        for (c in cells) { val dx = ax - c[0]; val dy = ay - c[1]; val dz = az - c[2]; if (groupFits(g, dx, dy, dz)) return intArrayOf(dx, dy, dz) }
        return null
    }

    /** put [g] in, moved by (dx, dy, dz), under new ids; returns old id -> new id (null when it does not fit) */
    fun placeGroup(g: Group, dx: Int, dy: Int, dz: Int): Map<Int, Int>? {
        val m = g.moved(dx, dy, dz)
        if (!m.pieces.all { fits(it) }) return null
        val ids = LinkedHashMap<Int, Int>()
        for (p in m.pieces) { val q = placePiece(p) ?: return null; ids[p.id] = q.id }
        for (b in m.bolts) { val a = ids[b.a] ?: continue; val c = ids[b.b] ?: continue; bolts.add(Bolt(a, c, b.ax, b.ay, b.az, b.bx, b.by, b.bz)) }
        return ids
    }

    // ------------------------------------------------------------ the diagonal brace
    /**
     * A brace from the corner the finger went down on ([a]) to the one it lifted on ([b]).
     * Each end sits in front of the face that was touched, so both faces must look the same way and the
     * strip lies in one layer, flat against the frame. It must run on a slant (a straight strip is a beam),
     * every cell it crosses must be free, and each end must have a piece behind it to bolt into.
     */
    fun braceProposal(a: Hit, b: Hit): Piece? {
        if (a.nx != b.nx || a.ny != b.ny || a.nz != b.nz) return null
        val n = intArrayOf(a.nx, a.ny, a.nz)
        val k = n.indexOfFirst { it != 0 }; if (k < 0) return null
        val ea = intArrayOf(a.x + a.nx, a.y + a.ny, a.z + a.nz); val eb = intArrayOf(b.x + b.nx, b.y + b.ny, b.z + b.nz)
        if (ea[k] != eb[k]) return null
        val d = IntArray(3) { abs(eb[it] - ea[it]) }
        if ((0..2).count { it != k && d[it] >= 1 } < 2) return null          // on a slant across both directions
        if (d.max() > BRACE_MAX) return null
        val p = Piece(-1, Kind.BRACE, ea[0], ea[1], ea[2], Axis.entries[k], 0, eb)
        if (!fits(p)) return null
        for (e in listOf(ea, eb)) {
            val o = at(e[0] - n[0], e[1] - n[1], e[2] - n[2]) ?: return null
            if (piece(o)?.kind == Kind.BRACE) return null
        }
        return p
    }

    /** put the brace in and bolt both its ends into the pieces behind them */
    fun placeBrace(pr: Piece, nx: Int, ny: Int, nz: Int): Piece? {
        val e = pr.end ?: return null
        val p = Piece(nextId, Kind.BRACE, pr.x, pr.y, pr.z, pr.axis, 0, e.copyOf())
        if (!fits(p)) return null
        nextId++; add(p)
        for (c in listOf(intArrayOf(p.x, p.y, p.z), e)) {
            val o = at(c[0] - nx, c[1] - ny, c[2] - nz) ?: continue
            bolts.add(Bolt(p.id, o, c[0], c[1], c[2], c[0] - nx, c[1] - ny, c[2] - nz))
        }
        return p
    }

    // ------------------------------------------------------------ 0.9.0: strings and springs
    /** the piece a tie point is in (a pulley point counts as its pulley) */
    fun tiedTo(c: IntArray): Int? = at(c[0], c[1], c[2])
    /** every end and pulley point of the cord is in a piece, the ends in two different pieces, a via in a pulley */
    fun cordTied(p: Piece): Boolean {
        val e = p.end ?: return false
        val a = at(p.x, p.y, p.z) ?: return false; val b = at(e[0], e[1], e[2]) ?: return false
        if (p.via != null) { val v = at(p.via[0], p.via[1], p.via[2]) ?: return false; if (piece(v)?.kind != Kind.PULLEY || v == a || v == b) return false }
        return a != b || p.via != null
    }
    /** the cords tied into piece [id] (at an end or running over it) */
    fun cordsOn(id: Int): List<Piece> = pieces.filter { c -> c.kind.cord && c.points().any { at(it[0], it[1], it[2]) == id } }
    /** the cords */
    fun cords(): List<Piece> = pieces.filter { it.kind.cord }
    /** a cord's length along its points, in holes */
    fun cordLength(p: Piece): Float {
        val pts = p.points(); var l = 0f
        for (i in 1 until pts.size) l += kotlin.math.sqrt((0..2).sumOf { val d = (pts[i][it] - pts[i - 1][it]).toDouble(); d * d }).toFloat()
        return l
    }
    /**
     * A string or spring from the hole [a] (a cell in one piece) to the hole [b] (in another), optionally over the pulley
     * whose hub is [via]. A string is 1 to [CORD_MAX] holes long; a spring 2 to [SPRING_MAX] and never over a pulley.
     */
    fun cordProposal(kind: Kind, a: IntArray, b: IntArray, via: IntArray? = null): Piece? {
        if (!kind.cord || (kind == Kind.SPRING && via != null)) return null
        if (a.contentEquals(b)) return null
        val p = Piece(-1, kind, a[0], a[1], a[2], Axis.Y, 0, b.copyOf(), via?.copyOf())
        if (!cordTied(p)) return null
        if (piece(at(a[0], a[1], a[2])!!)?.kind == Kind.PULLEY && via == null) return null   // tie to a pulley's frame, not the pulley
        val len = cordLength(p)
        if (len < 1f || len > (if (kind == Kind.SPRING) SPRING_MAX else CORD_MAX).toFloat()) return null
        if (kind == Kind.SPRING && len < 2f) return null
        // the same two holes are tied once
        if (cords().any { c -> c.kind == kind && c.points().first().contentEquals(p.points().first()) && c.points().last().contentEquals(p.points().last()) }) return null
        return p
    }

    fun remove(id: Int): Boolean {
        if (id == BASE_ID) return false
        val p = piece(id) ?: return false
        val tied = if (p.kind.cord) emptyList() else cordsOn(id)
        pieces.remove(p); for (c in p.cells()) occ.remove(key(c[0], c[1], c[2]))
        bolts.removeAll { it.a == id || it.b == id }
        for (c in tied) pieces.remove(c)
        return true
    }

    /**
     * A bolt where the player tapped (cell of piece A, face normal n pointing at the player).
     * It goes in through that hole: first choice the piece straight behind, then the piece
     * underneath, then any other neighbour of that cell not yet bolted there.
     */
    fun boltAt(h: Hit): Bolt? {
        val a = at(h.x, h.y, h.z) ?: return null
        val pa = piece(a)
        // a brace is bolted at both ends when it goes on: no more bolts through it
        if (pa?.kind == Kind.BRACE || pa?.kind == Kind.WEIGHT) return null
        // a wheel (or pulley) only ever takes one bolt, straight through its hub along its axle
        if (pa?.kind?.round == true) return wheelBolt(pa, if (axisOf(h.nx, h.ny, h.nz) == pa.axis.ordinal) -(h.nx + h.ny + h.nz) else 0)
        val order = ArrayList<IntArray>()
        order.add(intArrayOf(-h.nx, -h.ny, -h.nz)); order.add(intArrayOf(0, -1, 0))
        for (d in DIRS) order.add(d)
        // straight through a beam along its length: walk to its far end first
        for (d in order) {
            var cx = h.x; var cy = h.y; var cz = h.z
            var steps = 0
            while (at(cx + d[0], cy + d[1], cz + d[2]) == a && steps < 30) { cx += d[0]; cy += d[1]; cz += d[2]; steps++ }
            val b = at(cx + d[0], cy + d[1], cz + d[2]) ?: continue
            if (b == a) continue
            if (piece(b)?.kind == Kind.BRACE || piece(b)?.kind == Kind.WEIGHT) continue
            // bolting into a wheel from its neighbour: only through the hub, and only once
            piece(b)?.let { pb -> if (pb.kind.round) { val hb = pb.hub(); if (cx + d[0] != hb[0] || cy + d[1] != hb[1] || cz + d[2] != hb[2] || bolts.any { it.a == b || it.b == b }) continue } }
            val bolt = Bolt(a, b, cx, cy, cz, cx + d[0], cy + d[1], cz + d[2])
            if (bolts.any { it.same(bolt) }) continue
            bolts.add(bolt); return bolt
        }
        return null
    }

    private fun axisOf(nx: Int, ny: Int, nz: Int) = if (nx != 0) 0 else if (ny != 0) 1 else 2

    /** the hub bolt of wheel [w]: towards [sign] along its axle (0 = whichever side has a piece) */
    fun wheelBolt(w: Piece, sign: Int = 0): Bolt? {
        if (bolts.any { it.a == w.id || it.b == w.id }) return null
        val h = w.hub(); val k = w.axis.ordinal
        for (sg in if (sign != 0) intArrayOf(sign) else intArrayOf(1, -1)) {
            // walk out of the wheel along the axle to the first other piece
            val d = IntArray(3); d[k] = sg
            var cx = h[0]; var cy = h[1]; var cz = h[2]
            while (at(cx + d[0], cy + d[1], cz + d[2]) == w.id) { cx += d[0]; cy += d[1]; cz += d[2] }
            val b = at(cx + d[0], cy + d[1], cz + d[2]) ?: continue
            if (piece(b)?.kind == Kind.WEIGHT) continue
            val bolt = Bolt(w.id, b, cx, cy, cz, cx + d[0], cy + d[1], cz + d[2])
            bolts.add(bolt); return bolt
        }
        return null
    }

    /** bolt every touching pair once (used by the demo build and tests) */
    fun boltAllTouching(): Int {
        var n = 0
        for (w in pieces.filter { it.kind.round }) if (wheelBolt(w) != null) n++
        for (p in pieces.toList()) for (c in p.cells()) for (d in DIRS) {
            if (p.kind.round || p.kind == Kind.BRACE || p.kind == Kind.WEIGHT) continue
            piece(at(c[0] + d[0], c[1] + d[1], c[2] + d[2]) ?: -1)?.let { if (it.kind.round || it.kind == Kind.BRACE || it.kind == Kind.WEIGHT) null else it } ?: continue
            val b = at(c[0] + d[0], c[1] + d[1], c[2] + d[2]) ?: continue
            if (b == p.id || bolts.any { (it.a == p.id && it.b == b) || (it.a == b && it.b == p.id) }) continue
            bolts.add(Bolt(p.id, b, c[0], c[1], c[2], c[0] + d[0], c[1] + d[1], c[2] + d[2])); n++
        }
        return n
    }

    fun boltCount(id: Int) = bolts.count { it.a == id || it.b == id }

    /**
     * How the bolts hold things together, like real ones:
     * - two or more bolts between the same pieces lock them solid (they cannot turn);
     * - a single bolt is a pivot: the pieces can swing about the bolt's line, like a hinge.
     * Solid groups joined to each other through bolts in different places also lock solid.
     */
    fun joints(): Joints {
        val parent = HashMap<Int, Int>()
        val solid = pieces.filter { !it.kind.cord }
        for (p in solid) parent[p.id] = p.id
        fun find(i: Int): Int { var r = i; while (parent[r] != r) r = parent[r]!!; return r }
        fun union(a: Int, b: Int) { val ra = find(a); val rb = find(b); if (ra != rb) parent[ra] = rb }
        // 0.6.0, axles: a wheel's hub bolt into the end of an axle on the same line has a collar, so the wheel turns WITH the
        // axle (one solid wheelset); an axle bolted to anything else turns in that piece's holes, about its own line (a bearing)
        for (bo in bolts) if (collar(bo)) union(bo.a, bo.b)
        val plain = bolts.filter { !bearing(it) }
        fun between(): HashMap<Pair<Int, Int>, MutableList<Bolt>> {
            val m = LinkedHashMap<Pair<Int, Int>, MutableList<Bolt>>()
            for (bo in plain) {
                val ra = find(bo.a); val rb = find(bo.b)
                if (ra != rb) m.getOrPut(minOf(ra, rb) to maxOf(ra, rb)) { ArrayList() }.add(bo)
            }
            return m
        }
        var changed = true
        while (changed) {
            changed = false
            for ((k, l) in between()) if (l.size >= 2 && !onOneLine(l)) { union(k.first, k.second); changed = true; break }
        }
        val roots = solid.map { find(it.id) }.distinct()
        val index = HashMap<Int, Int>(); roots.forEachIndexed { i, r -> index[r] = i }
        val groups = roots.map { r -> solid.filter { find(it.id) == r } }
        val hinges = between().map { (k, l) ->
            val b = l[0]
            Hinge(index[k.first]!!, index[k.second]!!, b.px, b.py, b.pz, b.axis, b)
        }.toMutableList()
        // bearings: one pivot per axle group and frame group, on the axle's own line through the middle of its cell
        val seen = HashSet<Pair<Int, Int>>()
        for (bo in bolts.filter { bearing(it) }) {
            val ra = find(bo.a); val rb = find(bo.b); if (ra == rb) continue
            if (!seen.add(minOf(ra, rb) to maxOf(ra, rb))) continue
            val axleA = piece(bo.a)!!.kind == Kind.AXLE
            val ax = piece(if (axleA) bo.a else bo.b)!!
            val c = if (axleA) intArrayOf(bo.ax, bo.ay, bo.az) else intArrayOf(bo.bx, bo.by, bo.bz)
            hinges.add(Hinge(index[ra]!!, index[rb]!!, c[0] + 0.5f, c[1] + 0.5f, c[2] + 0.5f, ax.axis.ordinal, bo))
        }
        return Joints(groups, hinges)
    }

    /** a wheel hub-bolted onto an axle lying along the wheel's own axle line: the collar fixes it to the axle */
    fun collar(bo: Bolt): Boolean {
        val pa = piece(bo.a) ?: return false; val pb = piece(bo.b) ?: return false
        return pa.axis == pb.axis && ((pa.kind.round && pb.kind == Kind.AXLE) || (pa.kind == Kind.AXLE && pb.kind.round))
    }
    /** an axle bolted to a frame piece (not a wheel): it turns in the holes, however many bolts */
    fun bearing(bo: Bolt): Boolean {
        val pa = piece(bo.a) ?: return false; val pb = piece(bo.b) ?: return false
        if (pa.kind.round || pb.kind.round) return false
        return (pa.kind == Kind.AXLE) != (pb.kind == Kind.AXLE)
    }

    /** bolts that all sit on one straight line along their own direction act as one pivot */
    private fun onOneLine(l: List<Bolt>): Boolean {
        val k = l[0].axis
        if (l.any { it.axis != k }) return false
        val c0 = floatArrayOf(l[0].px, l[0].py, l[0].pz)
        return l.all { b -> val c = floatArrayOf(b.px, b.py, b.pz); (0..2).all { it == k || abs(c[it] - c0[it]) < 1e-3f } }
    }

    /** solid groups only (pieces locked together); see [joints] for the pivots */
    fun groups(): List<List<Piece>> = joints().groups

    /** true when pieces a and b are locked solid together (not just pivoting) */
    fun locked(a: Int, b: Int): Boolean = joints().groups.any { g -> g.any { it.id == a } && g.any { it.id == b } }

    /** how high the build reaches above the base, in holes */
    fun height(): Int = pieces.filter { it.id != BASE_ID && !it.kind.cord && it.kind != Kind.WEIGHT }.maxOfOrNull { it.top - 1 } ?: 0

    /** the tallest plate's top, above the base, in holes (0 when there is none) */
    fun deckHeight(): Int = pieces.filter { it.kind == Kind.PLATE }.maxOfOrNull { it.top - 1 } ?: 0

    /**
     * The ray from the eye, in cell units, to the first piece it meets.
     * Grid walk (Amanatides & Woo): steps cell by cell, never misses one.
     */
    fun pick(ox: Float, oy: Float, oz: Float, dx: Float, dy: Float, dz: Float): Hit? {
        // clip to the building box first
        var t0 = 0f; var t1 = 1e6f
        val o = floatArrayOf(ox, oy, oz); val d = floatArrayOf(dx, dy, dz)
        val hi = floatArrayOf(n.toFloat(), H.toFloat(), n.toFloat())
        var enterAxis = -1
        for (k in 0..2) {
            if (abs(d[k]) < 1e-9f) { if (o[k] < 0f || o[k] > hi[k]) return null; continue }
            var a = (0f - o[k]) / d[k]; var b = (hi[k] - o[k]) / d[k]
            if (a > b) { val s = a; a = b; b = s }
            if (a > t0) { t0 = a; enterAxis = k }
            if (b < t1) t1 = b
            if (t0 > t1) return null
        }
        val eps = 1e-4f
        val p = FloatArray(3) { o[it] + d[it] * (t0 + eps) }
        val c = IntArray(3) { floor(p[it]).toInt().coerceIn(0, hi[it].toInt() - 1) }
        val step = IntArray(3) { if (d[it] > 0) 1 else -1 }
        val tMax = FloatArray(3); val tDelta = FloatArray(3)
        for (k in 0..2) {
            if (abs(d[k]) < 1e-9f) { tMax[k] = Float.MAX_VALUE; tDelta[k] = Float.MAX_VALUE; continue }
            val edge = if (step[k] > 0) c[k] + 1f else c[k].toFloat()
            tMax[k] = (edge - o[k]) / d[k]; tDelta[k] = abs(1f / d[k])
        }
        var lastAxis = enterAxis
        var t = t0
        while (t <= t1 + eps) {
            val id = at(c[0], c[1], c[2])
            if (id != null) {
                val n = IntArray(3)
                if (lastAxis >= 0) n[lastAxis] = -step[lastAxis] else n[1] = 1
                return Hit(c[0], c[1], c[2], n[0], n[1], n[2], id, t)
            }
            val k = if (tMax[0] < tMax[1]) (if (tMax[0] < tMax[2]) 0 else 2) else (if (tMax[1] < tMax[2]) 1 else 2)
            t = tMax[k]; c[k] += step[k]; tMax[k] += tDelta[k]; lastAxis = k
            if (c[k] < 0 || c[k] >= hi[k].toInt()) return null
        }
        return null
    }

    // ------------------------------------------------------------ saving (a short text line)
    fun save(): String = buildString {
        for (p in pieces) if (p.id != BASE_ID) append("P ${p.id} ${p.kind.name} ${p.x} ${p.y} ${p.z} ${p.axis.name}${p.saveTail()};")
        for (b in bolts) append("B ${b.a} ${b.b} ${b.ax} ${b.ay} ${b.az} ${b.bx} ${b.by} ${b.bz};")
    }

    fun load(s: String): Boolean = runCatching {
        reset()
        var maxId = 0
        for (part in s.split(';')) {
            val f = part.trim().split(' ')
            if (f.size < 2) continue
            when (f[0]) {
                "P" -> { val flip = f.getOrNull(7)?.toInt() ?: 0
                         val end = if (f.size >= 11) intArrayOf(f[8].toInt(), f[9].toInt(), f[10].toInt()) else null
                         val via = if (f.size >= 14) intArrayOf(f[11].toInt(), f[12].toInt(), f[13].toInt()) else null
                         val p = Piece(f[1].toInt(), Kind.valueOf(f[2]), f[3].toInt(), f[4].toInt(), f[5].toInt(), Axis.valueOf(f[6]), flip, end, via)
                         if (fits(p)) { add(p); maxId = maxOf(maxId, p.id) } }
                "B" -> { val v = f.drop(1).map { it.toInt() }
                         if (piece(v[0]) != null && piece(v[1]) != null) bolts.add(Bolt(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7])) }
            }
        }
        pieces.removeAll { it.kind.cord && !cordTied(it) }
        nextId = maxId + 1
        true
    }.getOrElse { reset(); false }
}

val DIRS = arrayOf(intArrayOf(1, 0, 0), intArrayOf(-1, 0, 0), intArrayOf(0, 1, 0), intArrayOf(0, -1, 0), intArrayOf(0, 0, 1), intArrayOf(0, 0, -1))
