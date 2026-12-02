package com.metavitae.arbuild.engine

/**
 * Kits (0.6.0, founder Nov 30: "builds like Lego does but for solo games"): known models built step by step, like a
 * printed kit manual inside the AR view. Generic names only (the real landmarks' names and designs can carry rights).
 * Two sets: famous-style structures and moving art. Each model needs its rung's parts, so sets open with the ladder.
 *
 * A kit is an ordered list of steps, recorded from a real build so every step is known to fit:
 * a piece step puts in one piece (a brace comes with the two bolts at its ends), a bolt step fastens the newest piece.
 * 0.6.1 (founder: groups first, then join them; muses Lego for building, IKEA for manuals): steps can happen on the
 * side tray ([onTray]), and an [attach] step lifts the tray's group onto the model, moved by (dx, dy, dz).
 */
class KitStep(val piece: Piece?, val bolts: List<Bolt>, val onTray: Boolean = false, val attach: IntArray? = null, val copy: Boolean = false)

enum class KitSet(val title: String, val titleEs: String) {
    CHALLENGE("Before each challenge", "Antes de cada reto"), LANDMARKS("Landmarks", "Monumentos"), MOVERS("Moving art", "Arte en movimiento")
}

/**
 * 0.8.0 (founder 12-01: "kits as tutorials for each challenge… a kit will teach by building something relatable to the
 * actual challenge"): every mission has a kit ([forMission]) built first, step by step with the manual. It is not the
 * mission's answer: it teaches the skill the mission needs, and its new pieces join the toolbox once it is done.
 */
class Kit(
    val id: String, val set: KitSet,
    val title: String, val titleEs: String,
    val inspired: String, val inspiredEs: String,
    val lesson: String, val lessonEs: String,
    val test: TestKind, val steps: List<KitStep>,
    val forMission: String? = null,
) {
    /** it builds on the side tray: doing it teaches groups (Lift group, Copy group) */
    val usesTray get() = steps.any { it.onTray }
    /** every kind of piece the model uses (the kit opens once all of them are in the player's toolbox) */
    val needs: Set<Kind> = steps.mapNotNull { it.piece?.kind }.toSet()
    val pieceCount get() = steps.count { it.piece != null }

    /** a fresh model and tray with the first [n] steps done (ids come out the same as when the kit was recorded) */
    fun apply(b: Build, tray: Build, n: Int): Boolean {
        b.reset(); tray.reset()
        for (st in steps.take(n)) if (!applyStep(b, tray, st)) return false
        return true
    }
    private fun applyStep(b: Build, tray: Build, st: KitStep): Boolean {
        st.attach?.let { d -> b.placeGroup(tray.group(), d[0], d[1], d[2]) ?: return false; if (!st.copy) tray.reset(); return true }
        val on = if (st.onTray) tray else b
        st.piece?.let { if (on.placePiece(it) == null) return false }
        on.bolts.addAll(st.bolts); return true
    }
    /**
     * 0.8.3 (founder 12-01: "I wanted to move the beam from the spot it's set"): the same kit moved (dx, dz) holes on the
     * base, so the model stands wherever the player put its first piece. Tray steps stay where they are; groups land moved.
     */
    fun shifted(dx: Int, dz: Int): Kit {
        if (dx == 0 && dz == 0) return this
        fun mv(p: Piece) = Piece(p.id, p.kind, p.x + dx, p.y, p.z + dz, p.axis, p.flip, p.end?.let { intArrayOf(it[0] + dx, it[1], it[2] + dz) })
        fun mvb(b: Bolt) = Bolt(b.a, b.b, b.ax + dx, b.ay, b.az + dz, b.bx + dx, b.by, b.bz + dz)
        val st = steps.map { s ->
            when {
                s.onTray -> s
                s.attach != null -> KitStep(null, emptyList(), attach = intArrayOf(s.attach[0] + dx, s.attach[1], s.attach[2] + dz), copy = s.copy)
                else -> KitStep(s.piece?.let { mv(it) }, s.bolts.map { mvb(it) })
            }
        }
        return Kit(id, set, title, titleEs, inspired, inspiredEs, lesson, lessonEs, test, st, forMission)
    }
    /** does the whole model, moved (dx, dz), fit on the base? */
    fun fitsShifted(dx: Int, dz: Int): Boolean = shifted(dx, dz).apply(Build(), Build(Kind.TRAY), steps.size)

    /** the group an attach step lifts: the tray's pieces after the steps before it */
    fun groupAt(n: Int): Group? {
        if (steps.getOrNull(n)?.attach == null) return null
        val b = Build(); val t = Build(Kind.TRAY); apply(b, t, n); return t.group()
    }

    companion object {
        val SKYSCRAPER by lazy { skyscraper() }
        val LATTICE by lazy { lattice() }
        val TOY_CAR by lazy { toyCar() }
        val LADDER by lazy { ladder() }
        val BENCH by lazy { bench() }
        val WAGON by lazy { wagon() }
        val TOOLBOX by lazy { toolbox() }
        val SKATEBOARD by lazy { skateboard() }
        /** one kit before each challenge, in mission order */
        val CHALLENGE by lazy { listOf(LADDER, BENCH, WAGON, TOOLBOX, SKATEBOARD) }
        val ALL by lazy { CHALLENGE + listOf(SKYSCRAPER, LATTICE, TOY_CAR) }
        fun byId(id: String?) = ALL.firstOrNull { it.id == id }
        fun forMission(m: Mission) = CHALLENGE.firstOrNull { it.forMission == m.id }

        // ------------------------------------------------------------ 0.8.0: the challenge kits

        /** before the Lookout tower: a step ladder. Two rails, rungs, a shelf on top. Teaches beams, bolts that lock, the plate. */
        private fun ladder() = Maker().run {
            val r1 = p(Kind.BEAM9, Axis.Y, 4, 1, 5); bolt(r1, base)
            val r2 = p(Kind.BEAM9, Axis.Y, 8, 1, 5); bolt(r2, base)
            val low = p(Kind.BEAM5, Axis.X, 4, 1, 6); bolt(low, base, r1, r2)
            val mid = p(Kind.BEAM5, Axis.X, 4, 4, 6); bolt(mid, r1, r2)
            val high = p(Kind.BEAM5, Axis.X, 4, 7, 6); bolt(high, r1, r2)
            val shelf = p(Kind.PLATE, Axis.X, 4, 10, 4); bolt(shelf, r1, r2)
            Kit("ladder", KitSet.CHALLENGE, "Step ladder", "Escalera de tijera",
                "Before the Lookout tower", "Antes de la Torre mirador",
                "A rung bolted low to the base and to both rails locks the frame: two bolts in different places can't turn. A plate on top makes a deck, like the lookout's.",
                "Un peldaño atornillado abajo a la base y a los dos rieles fija el marco: dos pernos en distintos lugares no giran. Una placa arriba hace una plataforma, como la del mirador.",
                TestKind.SHAKE, steps.toList(), forMission = "lookout")
        }

        /** before the River bridge: a park bench. Twin leg frames built on the tray (one copied), a seat spanning them. Teaches groups and the brace. */
        private fun bench() = Maker().run {
            val l1 = pt(Kind.BEAM5, Axis.Y, 2, 1, 2); boltT(l1, tbase)
            val l2 = pt(Kind.BEAM5, Axis.Y, 2, 1, 6); boltT(l2, tbase)
            val bar = pt(Kind.BEAM5, Axis.Z, 2, 6, 2); boltT(bar, l1, l2)
            braceT(thit(2, 1, 2, 1, 0, 0), thit(2, 6, 6, 1, 0, 0))
            val a = attach(0, 0, 1, copy = true)
            bolt(b.piece(a[l1.id]!!)!!, base); bolt(b.piece(a[l2.id]!!)!!, base)
            val c = attach(7, 0, 1)
            bolt(b.piece(c[l1.id]!!)!!, base); bolt(b.piece(c[l2.id]!!)!!, base)
            val barA = b.piece(a[bar.id]!!)!!; val barB = b.piece(c[bar.id]!!)!!
            val s1 = p(Kind.BEAM9, Axis.X, 1, 7, 4); bolt(s1, barA, barB)
            val s2 = p(Kind.BEAM9, Axis.X, 1, 7, 6); bolt(s2, barA, barB)
            Kit("bench", KitSet.CHALLENGE, "Park bench", "Banca de parque",
                "Before the River bridge", "Antes del Puente del río",
                "Build one leg frame on the tray, copy it, and the seat spans the gap between them, like a road between two banks. The brace keeps each frame square.",
                "Arma un marco de patas en la bandeja, cópialo, y el asiento cruza el hueco entre ellos, como un camino entre dos orillas. El tirante mantiene cada marco firme.",
                TestKind.SHAKE, steps.toList(), forMission = "bridge")
        }

        /** before the Rolling cart: a garden wagon. Four wheels on hub bolts, a chassis, a deck, a pull handle. Teaches wheels. */
        private fun wagon() = Maker().run {
            val wa = p(Kind.WHEEL, Axis.Z, 1, 1, 2); val wb = p(Kind.WHEEL, Axis.Z, 5, 1, 2)
            p(Kind.BEAM5, Axis.X, 2, 2, 3); hubs(wa, wb)
            val wc = p(Kind.WHEEL, Axis.Z, 1, 1, 6); val wd = p(Kind.WHEEL, Axis.Z, 5, 1, 6)
            p(Kind.BEAM5, Axis.X, 2, 2, 5); hubs(wc, wd)
            val f1 = b.piece(b.at(2, 2, 3)!!)!!; val f2 = b.piece(b.at(2, 2, 5)!!)!!
            val deck = p(Kind.PLATE, Axis.X, 2, 3, 3); bolt(deck, f1, f2)
            val handle = beam(0, 4, 4, Axis.X, 7); bolt(handle, deck)
            Kit("wagon", KitSet.CHALLENGE, "Garden wagon", "Carrito de jardín",
                "Before the Rolling cart", "Antes del Carrito rodante",
                "Each wheel turns on one bolt through its hub, so the wagon rolls instead of sliding. Nothing is bolted to the base: it is free to go.",
                "Cada rueda gira sobre un perno en su centro, así el carrito rueda en vez de arrastrarse. Nada va atornillado a la base: queda libre.",
                TestKind.PUSH, steps.toList(), forMission = "cart")
        }

        /** before the Drawbridge: a toolbox. Two locked end walls, a corner bracket, a lid on one front-back bolt. Teaches the hinge and the bracket. */
        private fun toolbox() = Maker().run {
            val n1 = p(Kind.BEAM5, Axis.Y, 2, 1, 5); bolt(n1, base)
            val n2 = p(Kind.BEAM5, Axis.Y, 3, 1, 5); bolt(n2, base, n1)
            val br = p(Kind.BRACKET, Axis.X, 4, 1, 5); bolt(br, base, n2)
            val f1 = p(Kind.BEAM3, Axis.Y, 8, 1, 6); bolt(f1, base)
            val f2 = p(Kind.BEAM3, Axis.Y, 9, 1, 6); bolt(f2, base, f1)
            val ft = p(Kind.BEAM3, Axis.X, 8, 4, 6); bolt(ft, f1, f2)
            val lid = p(Kind.BEAM9, Axis.X, 2, 5, 6)
            one(lid, n1, intArrayOf(2, 5, 6), intArrayOf(2, 5, 5))
            Kit("toolbox", KitSet.CHALLENGE, "Toolbox", "Caja de herramientas",
                "Before the Drawbridge", "Antes del Puente levadizo",
                "One bolt is a hinge: the lid swings on it and comes back down. The bracket locks the wall's corner so only the lid moves.",
                "Un perno es una bisagra: la tapa gira en él y vuelve a bajar. La escuadra fija la esquina de la pared para que solo se mueva la tapa.",
                TestKind.LIFT, steps.toList(), forMission = "drawbridge")
        }

        /** before the Ramp run: a skateboard. Two axles with a wheel locked on each end, rails turning on them, a deck. Teaches the axle. */
        private fun skateboard() = Maker().run {
            val axles = ArrayList<Piece>()
            for (x in intArrayOf(2, 7)) {
                val w1 = p(Kind.WHEEL, Axis.Z, x - 1, 1, 1)
                val ax = p(Kind.AXLE, Axis.Z, x, 2, 2)
                val w2 = p(Kind.WHEEL, Axis.Z, x - 1, 1, 9)
                one(w1, ax, intArrayOf(x, 2, 1), intArrayOf(x, 2, 2)); one(w2, ax, intArrayOf(x, 2, 9), intArrayOf(x, 2, 8))
                axles += ax
            }
            val r1 = p(Kind.BEAM9, Axis.X, 1, 3, 3); val r2 = p(Kind.BEAM9, Axis.X, 1, 3, 5)
            for (r in listOf(r1, r2)) { val bs = axles.map { ax -> Bolt(r.id, ax.id, ax.x, 3, r.z, ax.x, 2, r.z) }; b.bolts.addAll(bs); steps.add(KitStep(null, bs)) }
            val deck = p(Kind.PLATE, Axis.X, 3, 4, 3); bolt(deck, r1, r2)
            Kit("skateboard", KitSet.CHALLENGE, "Skateboard", "Patineta",
                "Before the Ramp run", "Antes de la Bajada en rampa",
                "A wheel bolted on an axle's end is fixed to it (a collar), so they turn together. The rails bolted to the axles let them spin in their holes.",
                "Una rueda atornillada en la punta de un eje queda fija (un collarín), así giran juntos. Los rieles atornillados a los ejes los dejan girar en sus agujeros.",
                TestKind.RAMP, steps.toList(), forMission = "ramp")
        }

        /** an Art Deco-style stepped tower: four legs on a wide tied base, a floor, a narrower tier, a spire */
        private fun skyscraper() = Maker().run {
            // each leg is bolted to the base right after it goes in
            val l = ArrayList<Piece>()
            for ((x, z) in listOf(3 to 4, 7 to 4, 3 to 6, 7 to 6)) { val leg = p(Kind.BEAM9, Axis.Y, x, 1, z); bolt(leg, base); l += leg }
            val t1 = p(Kind.BEAM3, Axis.X, 4, 1, 4); bolt(t1, l[0], l[1])
            val t2 = p(Kind.BEAM3, Axis.X, 4, 1, 6); bolt(t2, l[2], l[3])
            val floor = p(Kind.PLATE, Axis.X, 3, 10, 4); bolt(floor, *l.toTypedArray())
            // the upper tier is a group: built on the tray, then set on the floor and bolted down
            val c1 = pt(Kind.BEAM5, Axis.Y, 2, 1, 3); val c2 = pt(Kind.BEAM5, Axis.Y, 4, 1, 3)
            val cap = pt(Kind.BEAM3, Axis.X, 2, 6, 3); boltT(cap, c1, c2)
            val spire = pt(Kind.BEAM5, Axis.Y, 3, 7, 3); boltT(spire, cap)
            val ids = attach(2, 10, 2)
            bolt(floor, b.piece(ids[c1.id]!!)!!, b.piece(ids[c2.id]!!)!!)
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
            // the top platform and spire are a group: built on the tray, lifted onto the ring, bolted down
            val top1 = pt(Kind.BEAM9, Axis.X, 0, 1, 1); val top2 = pt(Kind.BEAM9, Axis.X, 0, 1, 5)
            val deck = pt(Kind.PLATE, Axis.Z, 3, 2, 1); boltT(deck, top1, top2)
            val spire = pt(Kind.BEAM9, Axis.Y, 4, 3, 3); boltT(spire, deck)
            val ids = attach(2, 9, 3)
            bolt(b.piece(ids[top1.id]!!)!!, left, right)
            bolt(b.piece(ids[top2.id]!!)!!, left, right)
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
            // the deck and roll bar are a group: built on the tray, set on the chassis, bolted down
            val deck = pt(Kind.PLATE, Axis.X, 2, 1, 2)
            val bar = pt(Kind.BEAM3, Axis.Z, 3, 2, 2); boltT(bar, deck)
            val ids = attach(0, 2, 1)
            bolt(b.piece(ids[deck.id]!!)!!, f1, f2)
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
    val t = Build(Kind.TRAY)
    val steps = ArrayList<KitStep>()
    val base get() = b.piece(Build.BASE_ID)!!
    val tbase get() = t.piece(Build.BASE_ID)!!

    /** 0.8.0: the old fixed beams become the one Beam of any length (the toolbox only has that one now) */
    private fun make(on: Build, k: Kind, ax: Axis, x: Int, y: Int, z: Int, flip: Int): Piece? =
        if (k.isBeam) on.placeBeam(x, y, z, ax, k.len) else on.placeExact(k, ax, x, y, z, flip)

    fun p(k: Kind, ax: Axis, x: Int, y: Int, z: Int, flip: Int = 0): Piece {
        val p = make(b, k, ax, x, y, z, flip) ?: error("kit: ${k.label} at $x,$y,$z $ax does not fit")
        steps.add(KitStep(p, emptyList())); return p
    }
    /** a beam of any length */
    fun beam(x: Int, y: Int, z: Int, ax: Axis, len: Int): Piece {
        val p = b.placeBeam(x, y, z, ax, len) ?: error("kit: beam $len at $x,$y,$z $ax does not fit")
        steps.add(KitStep(p, emptyList())); return p
    }

    /** a piece on the side tray */
    fun pt(k: Kind, ax: Axis, x: Int, y: Int, z: Int, flip: Int = 0): Piece {
        val p = make(t, k, ax, x, y, z, flip) ?: error("kit: ${k.label} at $x,$y,$z $ax does not fit on the tray")
        steps.add(KitStep(p, emptyList(), onTray = true)); return p
    }
    /** exactly one bolt (a hinge, or a collar), between the cells [a] (of p) and [c] (of q) */
    fun one(p: Piece, q: Piece, a: IntArray, c: IntArray) {
        val bo = Bolt(p.id, q.id, a[0], a[1], a[2], c[0], c[1], c[2])
        require(b.at(a[0], a[1], a[2]) == p.id && b.at(c[0], c[1], c[2]) == q.id) { "kit: bolt cells do not match" }
        b.bolts.add(bo); steps.add(KitStep(null, listOf(bo)))
    }

    /** one bolt step: [p] to each of [others], two bolts where their faces allow (locks), else one */
    fun bolt(p: Piece, vararg others: Piece) = boltOn(b, false, p, *others)
    /** the same on the tray */
    fun boltT(p: Piece, vararg others: Piece) = boltOn(t, true, p, *others)
    private fun boltOn(on: Build, tray: Boolean, p: Piece, vararg others: Piece) {
        val out = ArrayList<Bolt>()
        for (o in others) { val tc = touching(on, p, o); require(tc.isNotEmpty()) { "kit: #${p.id} ${p.kind.label} does not touch #${o.id} ${o.kind.label}" }; out += tc }
        on.bolts.addAll(out); steps.add(KitStep(null, out, onTray = tray))
    }

    /** lift the tray's group onto the model, moved by (dx, dy, dz): it must fit and rest on the model; returns tray id -> model id */
    fun attach(dx: Int, dy: Int, dz: Int, copy: Boolean = false): Map<Int, Int> {
        val g = t.group()
        require(b.groupFits(g, dx, dy, dz)) { "kit: the group does not fit or rest at $dx,$dy,$dz" }
        val ids = b.placeGroup(g, dx, dy, dz)!!
        if (!copy) t.reset()
        steps.add(KitStep(null, emptyList(), attach = intArrayOf(dx, dy, dz), copy = copy)); return ids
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
    fun thit(x: Int, y: Int, z: Int, nx: Int, ny: Int, nz: Int) = Hit(x, y, z, nx, ny, nz, t.at(x, y, z) ?: error("kit: no tray piece at $x,$y,$z"), 0f)
    /** a brace on the tray */
    fun braceT(a: Hit, c: Hit) {
        val pr = t.braceProposal(a, c) ?: error("kit: no tray brace from ${a.x},${a.y},${a.z} to ${c.x},${c.y},${c.z}")
        val p = t.placeBrace(pr, a.nx, a.ny, a.nz)!!
        steps.add(KitStep(p, t.bolts.filter { it.a == p.id || it.b == p.id }, onTray = true))
    }

    /** up to two bolts between p and o through faces they share, as far apart as possible */
    private fun touching(on: Build, p: Piece, o: Piece): List<Bolt> {
        val c = ArrayList<Bolt>()
        for (cell in p.cells()) for (d in DIRS) {
            if (on.at(cell[0] + d[0], cell[1] + d[1], cell[2] + d[2]) == o.id)
                c.add(Bolt(p.id, o.id, cell[0], cell[1], cell[2], cell[0] + d[0], cell[1] + d[1], cell[2] + d[2]))
        }
        if (c.size <= 1) return c
        val first = c[0]
        val far = c.maxBy { (it.px - first.px) * (it.px - first.px) + (it.py - first.py) * (it.py - first.py) + (it.pz - first.pz) * (it.pz - first.pz) }
        return if (far.same(first)) listOf(first) else listOf(first, far)
    }
}
