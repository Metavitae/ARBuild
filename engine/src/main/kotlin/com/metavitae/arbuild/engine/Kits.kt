package com.metavitae.arbuild.engine

/**
 * Kits (0.6.0, founder Nov 30: "builds like Lego does but for solo games"): known models built step by step, like a
 * printed kit manual inside the AR view. Generic names only (the real landmarks' names and designs can carry rights).
 * Two sets: famous-style structures and moving art. Each model needs its rung's parts, so sets open with the ladder.
 *
 * A kit is an ordered list of steps, recorded from a real build so every step is known to fit:
 * a piece step puts in one piece (a brace comes with the two bolts at its ends), a bolt step fastens the newest piece.
 */
class KitStep(val piece: Piece?, val bolts: List<Bolt>)

enum class KitSet(val title: String, val titleEs: String) { LANDMARKS("Landmarks", "Monumentos"), MOVERS("Moving art", "Arte en movimiento") }

class Kit(
    val id: String, val set: KitSet,
    val title: String, val titleEs: String,
    val inspired: String, val inspiredEs: String,
    val lesson: String, val lessonEs: String,
    val test: TestKind, val steps: List<KitStep>,
) {
    /** every kind of piece the model uses (the kit opens once all of them are in the player's toolbox) */
    val needs: Set<Kind> = steps.mapNotNull { it.piece?.kind }.toSet()
    val pieceCount get() = steps.count { it.piece != null }

    /** a fresh build with the first [n] steps done (ids come out the same as when the kit was recorded) */
    fun apply(b: Build, n: Int): Boolean {
        b.reset()
        for (st in steps.take(n)) if (!applyStep(b, st)) return false
        return true
    }
    private fun applyStep(b: Build, st: KitStep): Boolean {
        st.piece?.let { if (b.placePiece(it) == null) return false }
        b.bolts.addAll(st.bolts); return true
    }

    companion object {
        val SKYSCRAPER by lazy { skyscraper() }
        val LATTICE by lazy { lattice() }
        val TOY_CAR by lazy { toyCar() }
        val ALL by lazy { listOf(SKYSCRAPER, LATTICE, TOY_CAR) }
        fun byId(id: String?) = ALL.firstOrNull { it.id == id }

        /** an Art Deco-style stepped tower: four legs on a wide tied base, a floor, a narrower tier, a spire */
        private fun skyscraper() = Maker().run {
            // each leg is bolted to the base right after it goes in
            val l = ArrayList<Piece>()
            for ((x, z) in listOf(3 to 4, 7 to 4, 3 to 6, 7 to 6)) { val leg = p(Kind.BEAM9, Axis.Y, x, 1, z); bolt(leg, base); l += leg }
            val t1 = p(Kind.BEAM3, Axis.X, 4, 1, 4); bolt(t1, l[0], l[1])
            val t2 = p(Kind.BEAM3, Axis.X, 4, 1, 6); bolt(t2, l[2], l[3])
            val floor = p(Kind.PLATE, Axis.X, 3, 10, 4); bolt(floor, *l.toTypedArray())
            val c1 = p(Kind.BEAM5, Axis.Y, 4, 11, 5); bolt(c1, floor)
            val c2 = p(Kind.BEAM5, Axis.Y, 6, 11, 5); bolt(c2, floor)
            val cap = p(Kind.BEAM3, Axis.X, 4, 16, 5); bolt(cap, c1, c2)
            val spire = p(Kind.BEAM5, Axis.Y, 5, 17, 5); bolt(spire, cap)
            Kit("skyscraper", KitSet.LANDMARKS, "Stepped skyscraper", "Rascacielos escalonado",
                "Inspired by an Art Deco skyscraper", "Inspirado en un rascacielos art déco",
                "A wide base and floors that step in as they rise keep the weight low and over the middle, so a tall tower stays up in a shake.",
                "Una base ancha y pisos que se estrechan al subir mantienen el peso abajo y al centro, así una torre alta aguanta la sacudida.",
                TestKind.SHAKE, steps.toList())
        }

        /** a 19th-century-style iron lattice tower: four legs, a ring, a diagonal brace on every side, a platform, a spire */
        private fun lattice() = Maker().run {
            val l = ArrayList<Piece>()
            for ((x, z) in listOf(3 to 3, 9 to 3, 3 to 9, 9 to 9)) { val leg = p(Kind.BEAM9, Axis.Y, x, 1, z); bolt(leg, base); l += leg }
            // legs: 0 = front left, 1 = front right, 2 = back left, 3 = back right
            val front = p(Kind.BEAM5, Axis.X, 4, 9, 3); bolt(front, l[0], l[1])
            val back = p(Kind.BEAM5, Axis.X, 4, 9, 9); bolt(back, l[2], l[3])
            val left = p(Kind.BEAM5, Axis.Z, 3, 9, 4); bolt(left, l[0], l[2])
            val right = p(Kind.BEAM5, Axis.Z, 9, 9, 4); bolt(right, l[1], l[3])
            // one diagonal on each side, from a leg's foot to the far end of that side's ring beam
            brace(hit(3, 1, 3, 0, 0, -1), hit(8, 9, 3, 0, 0, -1))
            brace(hit(9, 1, 9, 0, 0, 1), hit(4, 9, 9, 0, 0, 1))
            brace(hit(3, 1, 9, -1, 0, 0), hit(3, 9, 4, -1, 0, 0))
            brace(hit(9, 1, 3, 1, 0, 0), hit(9, 9, 8, 1, 0, 0))
            val top1 = p(Kind.BEAM9, Axis.X, 2, 10, 4); bolt(top1, left, right)
            val top2 = p(Kind.BEAM9, Axis.X, 2, 10, 8); bolt(top2, left, right)
            val deck = p(Kind.PLATE, Axis.Z, 5, 11, 4); bolt(deck, top1, top2)
            val spire = p(Kind.BEAM9, Axis.Y, 6, 12, 6); bolt(spire, deck)
            Kit("lattice", KitSet.LANDMARKS, "Iron lattice tower", "Torre de celosía de hierro",
                "Inspired by a 19th-century iron tower", "Inspirada en una torre de hierro del siglo XIX",
                "A square frame can fold into a diamond; a diagonal turns it into two triangles, and a triangle can't change shape. That is why iron towers are full of crosses.",
                "Un marco cuadrado puede doblarse en rombo; una diagonal lo vuelve dos triángulos, y un triángulo no cambia de forma. Por eso las torres de hierro están llenas de cruces.",
                TestKind.SHAKE, steps.toList())
        }

        /** a toy car: four wheels on hub bolts, a chassis, a deck and a roll bar */
        private fun toyCar() = Maker().run {
            val wa = p(Kind.WHEEL, Axis.Z, 1, 1, 2); val wb = p(Kind.WHEEL, Axis.Z, 5, 1, 2)
            p(Kind.BEAM5, Axis.X, 2, 2, 3); hubs(wa, wb)
            val wc = p(Kind.WHEEL, Axis.Z, 1, 1, 6); val wd = p(Kind.WHEEL, Axis.Z, 5, 1, 6)
            p(Kind.BEAM5, Axis.X, 2, 2, 5); hubs(wc, wd)
            val f1 = b.piece(b.at(2, 2, 3)!!)!!; val f2 = b.piece(b.at(2, 2, 5)!!)!!
            val deck = p(Kind.PLATE, Axis.X, 2, 3, 3); bolt(deck, f1, f2)
            val bar = p(Kind.BEAM3, Axis.Z, 3, 4, 3); bolt(bar, deck)
            Kit("car", KitSet.MOVERS, "Toy car", "Carrito de juguete",
                "A classic toy car", "Un carrito de juguete clásico",
                "Each wheel turns on one bolt through its hub, so the car rolls instead of sliding. Four wheels, low and wide, keep it from tipping.",
                "Cada rueda gira sobre un perno en su centro, así el carrito rueda en vez de arrastrarse. Cuatro ruedas, bajo y ancho, no se vuelca.",
                TestKind.PUSH, steps.toList())
        }
    }
}

/** records a kit from a real build: every piece must fit, every bolt must join touching pieces */
private class Maker {
    val b = Build()
    val steps = ArrayList<KitStep>()
    val base get() = b.piece(Build.BASE_ID)!!

    fun p(k: Kind, ax: Axis, x: Int, y: Int, z: Int, flip: Int = 0): Piece {
        val p = b.placeExact(k, ax, x, y, z, flip) ?: error("kit: ${k.label} at $x,$y,$z $ax does not fit")
        steps.add(KitStep(p, emptyList())); return p
    }

    /** one bolt step: [p] to each of [others], two bolts where their faces allow (locks), else one */
    fun bolt(p: Piece, vararg others: Piece) {
        val out = ArrayList<Bolt>()
        for (o in others) { val t = touching(p, o); require(t.isNotEmpty()) { "kit: #${p.id} ${p.kind.label} does not touch #${o.id} ${o.kind.label}" }; out += t }
        b.bolts.addAll(out); steps.add(KitStep(null, out))
    }

    /** the hub bolts of wheels, in one step */
    fun hubs(vararg ws: Piece) {
        val out = ws.map { b.wheelBolt(it) ?: error("kit: wheel #${it.id} has nothing on its axle line") }
        steps.add(KitStep(null, out))
    }

    fun hit(x: Int, y: Int, z: Int, nx: Int, ny: Int, nz: Int) = Hit(x, y, z, nx, ny, nz, b.at(x, y, z) ?: error("kit: no piece at $x,$y,$z"), 0f)

    fun brace(a: Hit, c: Hit) {
        val pr = b.braceProposal(a, c) ?: error("kit: no brace from ${a.x},${a.y},${a.z} to ${c.x},${c.y},${c.z}")
        val p = b.placeBrace(pr, a.nx, a.ny, a.nz)!!
        steps.add(KitStep(p, b.bolts.filter { it.a == p.id || it.b == p.id }))
    }

    /** up to two bolts between p and o through faces they share, as far apart as possible */
    private fun touching(p: Piece, o: Piece): List<Bolt> {
        val c = ArrayList<Bolt>()
        for (cell in p.cells()) for (d in DIRS) {
            if (b.at(cell[0] + d[0], cell[1] + d[1], cell[2] + d[2]) == o.id)
                c.add(Bolt(p.id, o.id, cell[0], cell[1], cell[2], cell[0] + d[0], cell[1] + d[1], cell[2] + d[2]))
        }
        if (c.size <= 1) return c
        val first = c[0]
        val far = c.maxBy { (it.px - first.px) * (it.px - first.px) + (it.py - first.py) * (it.py - first.py) + (it.pz - first.pz) * (it.pz - first.pz) }
        return if (far.same(first)) listOf(first) else listOf(first, far)
    }
}
