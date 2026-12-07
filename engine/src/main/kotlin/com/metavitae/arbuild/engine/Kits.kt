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
        fun mv(p: Piece) = p.moved(dx, 0, dz)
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
        val WELL by lazy { well() }
        val SWING by lazy { swing() }
        /** one kit before each challenge, in mission order */
        val CHALLENGE by lazy { listOf(LADDER, BENCH, WAGON, TOOLBOX, SKATEBOARD, WELL, SWING) }
        /**
         * 0.9.0 (founder 12-07: "the experience of opening a box of legos and following a manual… each model more challenging
         * and with more pieces… we need 30 kits"): one row of 30 models, each opening when the one before it is built.
         * Every new part arrives in the kit that teaches it (bracket, wheel, axle, brace and the side tray).
         */
        private val MAKERS: List<() -> Kit> = listOf(
            { LADDER }, ::stool, { TOOLBOX }, ::birdTable, { WAGON }, ::goKart, { SKATEBOARD }, { BENCH }, { TOY_CAR }, { SKYSCRAPER },
            ::picnicTable, ::bunkBed, ::gardenArch, ::dumpTruck, { LATTICE }, ::pergola, ::van, ::waterTower, ::lighthouse, ::footbridge,
            ::gazebo, ::fireTruck, ::grandstand, ::jungleGym, ::marketHall, ::crane, ::house, ::clockTower, ::castleGate, ::grandTower,
        )
        /** the box of 30 */
        val BOX by lazy { MAKERS.map { it() } }
        /** 0.9.2: the Tension rung's kits come after the box (new parts: string, pulley, spring, iron block) */
        val TENSION by lazy { listOf(WELL, SWING) }
        val ALL by lazy { BOX + TENSION }
        /** for the checks: every kit that can't be built, with why */
        fun problems(): List<String> = (MAKERS + listOf<() -> Kit>(::well, ::swing)).mapIndexedNotNull { i, m -> runCatching { m() }.exceptionOrNull()?.let { "#${i + 1}: ${it.message}" } }
        fun byId(id: String?) = ALL.firstOrNull { it.id == id }
        fun forMission(m: Mission) = CHALLENGE.firstOrNull { it.forMission == m.id }


        // ------------------------------------------------------------ 0.9.0: the box of 30 (fixed parts: 3, 5, 7, 9-hole beams)

        /** a garden stool: four legs, one rail touching all four, a footrest, a plate seat */
        private fun stool() = Maker().run {
            val l = listOf(4 to 5, 8 to 5, 4 to 7, 8 to 7).map { (x, z) -> leg(x, z, 5) }
            val rail = bm(5, Axis.X, 4, 1, 6); bolt(rail, base, *l.toTypedArray())
            val foot = bm(5, Axis.X, 4, 3, 4); bolt(foot, l[0], l[1])
            val seat = p(Kind.PLATE, Axis.X, 4, 6, 5); bolt(seat, *l.toTypedArray())
            box("stool", "Garden stool", "Taburete de jardín", "Four legs, one seat", "Cuatro patas, un asiento",
                "One rail touching all four legs locks them to the base, so the seat can't wobble.",
                "Un riel que toca las cuatro patas las fija a la base, así el asiento no se tambalea.", TestKind.SHAKE)
        }

        /** a bird table: twin posts on corner brackets, an arm and a plate on top, two perches */
        private fun birdTable() = Maker().run {
            val p1 = bm(9, Axis.Y, 5, 1, 5); bolt(p1, base)
            val p2 = bm(9, Axis.Y, 6, 1, 5); bolt(p2, base, p1)
            val b1 = p(Kind.BRACKET, Axis.X, 7, 1, 5); bolt(b1, base, p2)
            val b2 = p(Kind.BRACKET, Axis.X, 2, 1, 5, 1); bolt(b2, base, p1)
            val per1 = bm(3, Axis.X, 4, 6, 6); bolt(per1, p1, p2)
            val per2 = bm(3, Axis.X, 4, 6, 4); bolt(per2, p1, p2)
            val arm = bm(5, Axis.X, 3, 10, 5); bolt(arm, p1, p2)
            val top = p(Kind.PLATE, Axis.X, 3, 11, 4); bolt(top, arm)
            box("birdtable", "Bird table", "Comedero de pájaros", "A garden bird table", "Un comedero de jardín",
                "Two posts bolted together twice act as one thick post. Brackets at the foot keep it from leaning.",
                "Dos postes atornillados dos veces son un solo poste grueso. Las escuadras al pie evitan que se incline.", TestKind.SHAKE)
        }

        /** a go-kart: four wheels on hub bolts, a chassis, a floor, a steering column and wheel bar */
        private fun goKart() = Maker().run {
            val wa = p(Kind.WHEEL, Axis.Z, 1, 1, 2); val wb = p(Kind.WHEEL, Axis.Z, 5, 1, 2)
            val f1 = bm(5, Axis.X, 2, 2, 3); hubs(wa, wb)
            val wc = p(Kind.WHEEL, Axis.Z, 1, 1, 6); val wd = p(Kind.WHEEL, Axis.Z, 5, 1, 6)
            val f2 = bm(5, Axis.X, 2, 2, 5); hubs(wc, wd)
            val floor = p(Kind.PLATE, Axis.X, 2, 3, 3); bolt(floor, f1, f2)
            val col = bm(3, Axis.Y, 6, 4, 4); bolt(col, floor)
            val bar = bm(3, Axis.Z, 6, 7, 3); bolt(bar, col)
            box("gokart", "Go-kart", "Go-kart", "A little racing kart", "Un pequeño kart de carreras",
                "Low and wide rolls fast without tipping. The steering column stands on one bolt.",
                "Bajo y ancho rueda rápido sin volcarse. La columna del volante va sobre un perno.", TestKind.PUSH)
        }

        /** a picnic table: four legs, two rails, two top beams, two plates, two seats */
        private fun picnicTable() = Maker().run {
            val l = listOf(2 to 4, 8 to 4, 2 to 7, 8 to 7).map { (x, z) -> leg(x, z, 5) }
            val r1 = bm(7, Axis.X, 2, 1, 5); bolt(r1, base, l[0], l[1])
            val r2 = bm(7, Axis.X, 2, 1, 6); bolt(r2, base, l[2], l[3])
            val t1 = bm(7, Axis.X, 2, 6, 4); bolt(t1, l[0], l[1])
            val t2 = bm(7, Axis.X, 2, 6, 7); bolt(t2, l[2], l[3])
            val s1 = bm(7, Axis.X, 2, 3, 3); bolt(s1, l[0], l[1])
            val s2 = bm(7, Axis.X, 2, 3, 8); bolt(s2, l[2], l[3])
            val pa = p(Kind.PLATE, Axis.Z, 2, 7, 4); bolt(pa, t1, t2)
            val pb = p(Kind.PLATE, Axis.Z, 5, 7, 4); bolt(pb, t1, t2)
            box("picnic", "Picnic table", "Mesa de picnic", "A park picnic table", "Una mesa de picnic de parque",
                "Seats hang off the legs' sides: each one bolted to two locked legs is locked too.",
                "Los asientos cuelgan del costado de las patas: cada uno atornillado a dos patas fijas queda fijo.", TestKind.SHAKE)
        }

        /** a bunk bed: four tall posts, rails, two bed frames with plates, a guard rail */
        private fun bunkBed() = Maker().run {
            val l = listOf(2 to 3, 10 to 3, 2 to 7, 10 to 7).map { (x, z) -> leg(x, z, 9) }
            val r1 = bm(9, Axis.X, 2, 1, 4); bolt(r1, base, l[0], l[1])
            val r2 = bm(9, Axis.X, 2, 1, 6); bolt(r2, base, l[2], l[3])
            val a1 = bm(9, Axis.X, 2, 4, 4); bolt(a1, l[0], l[1])
            val a2 = bm(9, Axis.X, 2, 4, 6); bolt(a2, l[2], l[3])
            val low = p(Kind.PLATE, Axis.X, 4, 5, 4); bolt(low, a1, a2)
            val b1 = bm(9, Axis.X, 2, 8, 4); bolt(b1, l[0], l[1])
            val b2 = bm(9, Axis.X, 2, 8, 6); bolt(b2, l[2], l[3])
            val up = p(Kind.PLATE, Axis.X, 4, 9, 4); bolt(up, b1, b2)
            val guard = bm(9, Axis.X, 2, 10, 3); bolt(guard, l[0], l[1])
            box("bunkbed", "Bunk bed", "Litera", "Two beds, one above the other", "Dos camas, una sobre otra",
                "Tall posts need bracing low and high: each bed frame ties the posts together again.",
                "Los postes altos necesitan amarre abajo y arriba: cada marco de cama vuelve a unirlos.", TestKind.SHAKE)
        }

        /** a garden arch: four posts, a rail, two top beams, three slats, four braces */
        private fun gardenArch() = Maker().run {
            val l = listOf(2 to 5, 10 to 5, 2 to 7, 10 to 7).map { (x, z) -> leg(x, z, 7) }
            val rail = bm(9, Axis.X, 2, 1, 6); bolt(rail, base, *l.toTypedArray())
            val t1 = bm(9, Axis.X, 2, 8, 5); bolt(t1, l[0], l[1])
            val t2 = bm(9, Axis.X, 2, 8, 7); bolt(t2, l[2], l[3])
            for (x in intArrayOf(4, 6, 8)) { val sl = bm(3, Axis.Z, x, 9, 5); bolt(sl, t1, t2) }
            brace(hit(2, 1, 5, 0, 0, -1), hit(5, 8, 5, 0, 0, -1)); brace(hit(10, 1, 5, 0, 0, -1), hit(7, 8, 5, 0, 0, -1))
            brace(hit(2, 1, 7, 0, 0, 1), hit(5, 8, 7, 0, 0, 1)); brace(hit(10, 1, 7, 0, 0, 1), hit(7, 8, 7, 0, 0, 1))
            box("arch", "Garden arch", "Arco de jardín", "A rose arch over a path", "Un arco de rosas sobre un camino",
                "Braces turn the open frames into triangles, and a triangle can't fold.",
                "Los tirantes vuelven triángulos los marcos abiertos, y un triángulo no se dobla.", TestKind.SHAKE)
        }

        /** a dump truck: four wheels, a long chassis, two decks, a bed with walls, a cab */
        private fun dumpTruck() = Maker().run {
            val wa = p(Kind.WHEEL, Axis.Z, 1, 1, 2); val wb = p(Kind.WHEEL, Axis.Z, 7, 1, 2)
            val c1 = bm(9, Axis.X, 1, 2, 3); hubs(wa, wb)
            val wc = p(Kind.WHEEL, Axis.Z, 1, 1, 6); val wd = p(Kind.WHEEL, Axis.Z, 7, 1, 6)
            val c2 = bm(9, Axis.X, 1, 2, 5); hubs(wc, wd)
            val d1 = p(Kind.PLATE, Axis.X, 1, 3, 3); bolt(d1, c1, c2)
            val d2 = p(Kind.PLATE, Axis.X, 6, 3, 3); bolt(d2, c1, c2)
            val w1 = bm(5, Axis.X, 1, 4, 3); bolt(w1, d1)
            val w2 = bm(5, Axis.X, 1, 4, 5); bolt(w2, d1)
            val fw = bm(3, Axis.Z, 6, 4, 3); bolt(fw, d2, w1, w2)
            val k1 = bm(3, Axis.Y, 7, 4, 3); bolt(k1, d2, fw)
            val k2 = bm(3, Axis.Y, 7, 4, 5); bolt(k2, d2, fw)
            val roof = p(Kind.PLATE, Axis.X, 6, 7, 3); bolt(roof, k1, k2)
            box("dumptruck", "Dump truck", "Camión de volteo", "A building-site truck", "Un camión de obra",
                "A long chassis carries two decks; the cab's posts lean on the front wall, so they're locked.",
                "Un chasis largo carga dos plataformas; los postes de la cabina se apoyan en la pared delantera y quedan fijos.", TestKind.PUSH)
        }

        /** a pergola: four posts, two rails, two top beams, five roof slats, four braces */
        private fun pergola() = Maker().run {
            val l = listOf(2 to 2, 10 to 2, 2 to 10, 10 to 10).map { (x, z) -> leg(x, z, 7) }
            val r1 = bm(9, Axis.X, 2, 1, 3); bolt(r1, base, l[0], l[1])
            val r2 = bm(9, Axis.X, 2, 1, 9); bolt(r2, base, l[2], l[3])
            val t1 = bm(9, Axis.X, 2, 8, 2); bolt(t1, l[0], l[1])
            val t2 = bm(9, Axis.X, 2, 8, 10); bolt(t2, l[2], l[3])
            for (x in intArrayOf(2, 4, 6, 8, 10)) { val sl = bm(9, Axis.Z, x, 9, 2); bolt(sl, t1, t2) }
            brace(hit(2, 1, 2, 0, 0, -1), hit(5, 8, 2, 0, 0, -1)); brace(hit(10, 1, 2, 0, 0, -1), hit(7, 8, 2, 0, 0, -1))
            brace(hit(2, 1, 10, 0, 0, 1), hit(5, 8, 10, 0, 0, 1)); brace(hit(10, 1, 10, 0, 0, 1), hit(7, 8, 10, 0, 0, 1))
            box("pergola", "Pergola", "Pérgola", "A shady garden roof", "Un techo de sombra para el jardín",
                "Long slats spread across both top beams; braces at the corners keep the posts square.",
                "Las tablas largas cruzan las dos vigas de arriba; los tirantes en las esquinas mantienen los postes rectos.", TestKind.SHAKE)
        }

        /** a water tower: four tall legs, rails low and in the middle, a deck, a tank on four posts, a ladder */
        private fun waterTower() = Maker().run {
            val l = listOf(3 to 3, 7 to 3, 3 to 7, 7 to 7).map { (x, z) -> leg(x, z, 9) }
            val r1 = bm(5, Axis.X, 3, 1, 4); bolt(r1, base, l[0], l[1])
            val r2 = bm(5, Axis.X, 3, 1, 6); bolt(r2, base, l[2], l[3])
            val m1 = bm(5, Axis.X, 3, 5, 4); bolt(m1, l[0], l[1])
            val m2 = bm(5, Axis.X, 3, 5, 6); bolt(m2, l[2], l[3])
            val ladder = bm(9, Axis.Y, 8, 1, 4); bolt(ladder, base, r1, m1)
            val t1 = bm(5, Axis.X, 3, 10, 3); bolt(t1, l[0], l[1])
            val t2 = bm(5, Axis.X, 3, 10, 7); bolt(t2, l[2], l[3])
            val d1 = p(Kind.PLATE, Axis.X, 3, 11, 3); bolt(d1, t1)
            val d2 = p(Kind.PLATE, Axis.X, 3, 11, 6); bolt(d2, t2, d1)
            val posts = listOf(4 to 4, 6 to 4, 4 to 6, 6 to 6).map { (x, z) -> val q = bm(3, Axis.Y, x, 12, z); bolt(q, if (z < 6) d1 else d2); q }
            val roof = p(Kind.PLATE, Axis.X, 4, 15, 4); bolt(roof, *posts.toTypedArray())
            box("watertower", "Water tower", "Torre de agua", "A tank high on four legs", "Un tanque en alto sobre cuatro patas",
                "The heavy tank sits high: rails low and in the middle keep the tall legs from bending.",
                "El tanque pesado va arriba: rieles abajo y en medio evitan que las patas largas se doblen.", TestKind.SHAKE)
        }

        /** a delivery van: four wheels, a chassis, a floor, two-high walls, a roof, a front, a bumper, a roof sign */
        private fun van() = Maker().run {
            val wa = p(Kind.WHEEL, Axis.Z, 1, 1, 2); val wb = p(Kind.WHEEL, Axis.Z, 7, 1, 2)
            val c1 = bm(9, Axis.X, 1, 2, 3); hubs(wa, wb)
            val wc = p(Kind.WHEEL, Axis.Z, 1, 1, 6); val wd = p(Kind.WHEEL, Axis.Z, 7, 1, 6)
            val c2 = bm(9, Axis.X, 1, 2, 5); hubs(wc, wd)
            val f1 = p(Kind.PLATE, Axis.X, 1, 3, 3); bolt(f1, c1, c2)
            val f2 = p(Kind.PLATE, Axis.X, 6, 3, 3); bolt(f2, c1, c2)
            val lw1 = bm(9, Axis.X, 1, 4, 3); bolt(lw1, f1, f2)
            val lw2 = bm(9, Axis.X, 1, 4, 5); bolt(lw2, f1, f2)
            val uw1 = bm(9, Axis.X, 1, 5, 3); bolt(uw1, lw1)
            val uw2 = bm(9, Axis.X, 1, 5, 5); bolt(uw2, lw2)
            val front = bm(3, Axis.Z, 10, 4, 3); bolt(front, f2, lw1, lw2)
            val r1 = p(Kind.PLATE, Axis.X, 1, 6, 3); bolt(r1, uw1, uw2)
            val r2 = p(Kind.PLATE, Axis.X, 6, 6, 3); bolt(r2, uw1, uw2)
            val bump = bm(3, Axis.Z, 10, 2, 3); bolt(bump, c1, c2)
            val sign = bm(3, Axis.X, 4, 7, 4); bolt(sign, r1)
            box("van", "Delivery van", "Camioneta de reparto", "A box van for parcels", "Una camioneta de caja para paquetes",
                "Walls bolted to the floor and the roof make a box, and a box is stiff.",
                "Las paredes atornilladas al piso y al techo forman una caja, y una caja es rígida.", TestKind.PUSH)
        }

        /** a lighthouse: two storeys of four legs, decks, a gallery rail, a lantern, braces */
        private fun lighthouse() = Maker().run {
            val l = listOf(4 to 4, 6 to 4, 4 to 6, 6 to 6).map { (x, z) -> leg(x, z, 9) }
            val rail = bm(3, Axis.X, 4, 1, 5); bolt(rail, base, *l.toTypedArray())
            brace(hit(4, 1, 4, 0, 0, -1), hit(6, 5, 4, 0, 0, -1)); brace(hit(4, 1, 6, 0, 0, 1), hit(6, 5, 6, 0, 0, 1))
            val d1 = p(Kind.PLATE, Axis.X, 3, 10, 4); bolt(d1, *l.toTypedArray())
            val u = listOf(4 to 4, 6 to 4, 4 to 6, 6 to 6).map { (x, z) -> val q = bm(5, Axis.Y, x, 11, z); bolt(q, d1); q }
            val g1 = bm(5, Axis.X, 3, 11, 3); bolt(g1, u[0], u[1])
            val g2 = bm(5, Axis.X, 3, 11, 7); bolt(g2, u[2], u[3])
            val d2 = p(Kind.PLATE, Axis.X, 3, 16, 4); bolt(d2, *u.toTypedArray())
            val lan = listOf(4 to 4, 6 to 4, 4 to 6, 6 to 6).map { (x, z) -> val q = bm(3, Axis.Y, x, 17, z); bolt(q, d2); q }
            val cap = p(Kind.PLATE, Axis.X, 3, 20, 4); bolt(cap, *lan.toTypedArray())
            box("lighthouse", "Lighthouse", "Faro", "A tall light by the sea", "Una luz alta junto al mar",
                "Each storey stands on a deck bolted to the one below; the braces at the foot stop the sway.",
                "Cada piso se apoya en una plataforma atornillada a la de abajo; los tirantes al pie frenan el vaivén.", TestKind.SHAKE)
        }

        /** a footbridge: four legs, a rail, a deck on two beams, posts and handrails, braces */
        private fun footbridge() = Maker().run {
            val l = listOf(1 to 4, 9 to 4, 1 to 6, 9 to 6).map { (x, z) -> leg(x, z, 5) }
            val rail = bm(9, Axis.X, 1, 1, 5); bolt(rail, base, *l.toTypedArray())
            val b1 = bm(9, Axis.X, 1, 6, 4); bolt(b1, l[0], l[1])
            val b2 = bm(9, Axis.X, 1, 6, 6); bolt(b2, l[2], l[3])
            brace(hit(1, 1, 4, 0, 0, -1), hit(4, 6, 4, 0, 0, -1)); brace(hit(9, 1, 4, 0, 0, -1), hit(6, 6, 4, 0, 0, -1))
            brace(hit(1, 1, 6, 0, 0, 1), hit(4, 6, 6, 0, 0, 1)); brace(hit(9, 1, 6, 0, 0, 1), hit(6, 6, 6, 0, 0, 1))
            val d1 = p(Kind.PLATE, Axis.X, 1, 7, 4); bolt(d1, b1, b2)
            val d2 = p(Kind.PLATE, Axis.X, 6, 7, 4); bolt(d2, b1, b2)
            val ps = listOf(1 to 4, 5 to 4, 9 to 4, 1 to 6, 5 to 6, 9 to 6).map { (x, z) -> val q = bm(3, Axis.Y, x, 8, z); bolt(q, if (x < 6) d1 else d2); q }
            val h1 = bm(9, Axis.X, 1, 11, 4); bolt(h1, ps[0], ps[2])
            val h2 = bm(9, Axis.X, 1, 11, 6); bolt(h2, ps[3], ps[5])
            box("footbridge", "Footbridge", "Puente peatonal", "A walkway on two piers", "Un paso peatonal sobre dos pilares",
                "The deck beams span from pier to pier; handrails on posts make it safe to cross.",
                "Las vigas del paso van de pilar a pilar; los pasamanos sobre postes lo hacen seguro.", TestKind.SHAKE)
        }

        /** a gazebo: four posts, rails, top beams, cross beams, a roof of four plates, braces, benches */
        private fun gazebo() = Maker().run {
            val l = listOf(2 to 2, 8 to 2, 2 to 8, 8 to 8).map { (x, z) -> leg(x, z, 7) }
            val r1 = bm(7, Axis.X, 2, 1, 3); bolt(r1, base, l[0], l[1])
            val r2 = bm(7, Axis.X, 2, 1, 7); bolt(r2, base, l[2], l[3])
            val s1 = bm(7, Axis.X, 2, 3, 3); bolt(s1, l[0], l[1])
            val s2 = bm(7, Axis.X, 2, 3, 7); bolt(s2, l[2], l[3])
            val sb = bm(7, Axis.X, 2, 2, 3); bolt(sb, r1, s1)
            val t1 = bm(7, Axis.X, 2, 8, 2); bolt(t1, l[0], l[1])
            val t2 = bm(7, Axis.X, 2, 8, 8); bolt(t2, l[2], l[3])
            brace(hit(2, 1, 2, 0, 0, -1), hit(4, 8, 2, 0, 0, -1)); brace(hit(8, 1, 2, 0, 0, -1), hit(6, 8, 2, 0, 0, -1))
            brace(hit(2, 1, 8, 0, 0, 1), hit(4, 8, 8, 0, 0, 1)); brace(hit(8, 1, 8, 0, 0, 1), hit(6, 8, 8, 0, 0, 1))
            val cr = intArrayOf(2, 5, 8).map { x -> val q = bm(7, Axis.Z, x, 9, 2); bolt(q, t1, t2); q }
            for ((x, z) in listOf(2 to 2, 2 to 5, 7 to 2, 7 to 5)) { val pl = p(Kind.PLATE, Axis.X, x, 10, z); bolt(pl, *cr.filter { it.x in x..x + 4 }.toTypedArray()) }
            box("gazebo", "Gazebo", "Quiosco", "A garden pavilion with a roof", "Un quiosco de jardín con techo",
                "Cross beams carry the roof plates; four braces and the benches keep the posts upright.",
                "Las vigas cruzadas cargan las placas del techo; cuatro tirantes y las bancas mantienen los postes rectos.", TestKind.SHAKE)
        }

        /** a fire truck: six wheels, a chassis, decks, a cab, a bed with a ladder on top, a bumper, a siren */
        private fun fireTruck() = Maker().run {
            val wa = p(Kind.WHEEL, Axis.Z, 1, 1, 2); val wb = p(Kind.WHEEL, Axis.Z, 4, 1, 2); val we = p(Kind.WHEEL, Axis.Z, 7, 1, 2)
            val c1 = bm(9, Axis.X, 1, 2, 3); hubs(wa, wb, we)
            val wc = p(Kind.WHEEL, Axis.Z, 1, 1, 6); val wd = p(Kind.WHEEL, Axis.Z, 4, 1, 6); val wf = p(Kind.WHEEL, Axis.Z, 7, 1, 6)
            val c2 = bm(9, Axis.X, 1, 2, 5); hubs(wc, wd, wf)
            val d1 = p(Kind.PLATE, Axis.X, 1, 3, 3); bolt(d1, c1, c2)
            val d2 = p(Kind.PLATE, Axis.X, 6, 3, 3); bolt(d2, c1, c2)
            val w1 = bm(5, Axis.X, 1, 4, 3); bolt(w1, d1)
            val w2 = bm(5, Axis.X, 1, 4, 5); bolt(w2, d1)
            val fw = bm(3, Axis.Z, 6, 4, 3); bolt(fw, d2, w1, w2)
            val k1 = bm(3, Axis.Y, 7, 4, 3); bolt(k1, d2, fw)
            val k2 = bm(3, Axis.Y, 7, 4, 5); bolt(k2, d2, fw)
            val roof = p(Kind.PLATE, Axis.X, 6, 7, 3); bolt(roof, k1, k2)
            val lr1 = bm(5, Axis.X, 1, 5, 3); bolt(lr1, w1)
            val lr2 = bm(5, Axis.X, 1, 5, 5); bolt(lr2, w2)
            for (x in intArrayOf(1, 3, 5)) { val rung = bm(3, Axis.Z, x, 6, 3); bolt(rung, lr1, lr2) }
            val bump = bm(3, Axis.Z, 10, 2, 3); bolt(bump, c1, c2)
            val siren = bm(3, Axis.X, 7, 8, 4); bolt(siren, roof)
            box("firetruck", "Fire truck", "Camión de bomberos", "A six-wheeled fire engine with a ladder", "Un camión de bomberos de seis ruedas con escalera",
                "Six wheels share the weight of a long truck; the ladder is a frame of rails and rungs.",
                "Seis ruedas reparten el peso de un camión largo; la escalera es un marco de rieles y peldaños.", TestKind.PUSH)
        }

        /** a jungle gym: nine posts, rails, a top grid, monkey bars, four braces */
        private fun jungleGym() = Maker().run {
            val l = ArrayList<Piece>()
            for (z in intArrayOf(2, 6, 10)) for (x in intArrayOf(2, 6, 10)) l += leg(x, z, 9)
            val r1 = bm(9, Axis.X, 2, 1, 3); bolt(r1, base, l[0], l[1], l[2])
            val r2 = bm(9, Axis.X, 2, 1, 5); bolt(r2, base, l[3], l[4], l[5])
            val r3 = bm(9, Axis.X, 2, 1, 9); bolt(r3, base, l[6], l[7], l[8])
            val t = intArrayOf(2, 6, 10).mapIndexed { i, z -> val q = bm(9, Axis.X, 2, 10, z); bolt(q, l[i * 3], l[i * 3 + 1], l[i * 3 + 2]); q }
            for (x in intArrayOf(2, 4, 6, 8, 10)) { val c = bm(9, Axis.Z, x, 11, 2); bolt(c, *t.toTypedArray()) }
            brace(hit(2, 1, 2, 0, 0, -1), hit(6, 10, 2, 0, 0, -1)); brace(hit(10, 1, 2, 0, 0, -1), hit(7, 10, 2, 0, 0, -1))
            brace(hit(2, 1, 10, 0, 0, 1), hit(6, 10, 10, 0, 0, 1)); brace(hit(10, 1, 10, 0, 0, 1), hit(7, 10, 10, 0, 0, 1))
            box("junglegym", "Jungle gym", "Escaladora", "A climbing frame for a playground", "Una estructura para trepar en el parque",
                "A grid of posts and beams: every crossing is bolted, so the whole frame is one solid piece.",
                "Una cuadrícula de postes y vigas: cada cruce va atornillado, así todo el marco es una sola pieza.", TestKind.SHAKE)
        }

        /** a grandstand: three rows of posts stepping up, rails, tier beams, seat plates, side braces, a back rail */
        private fun grandstand() = Maker().run {
            val rows = listOf(2 to 3, 5 to 5, 8 to 7)   // z to height
            val l = rows.map { (z, h) -> listOf(leg(1, z, h), leg(9, z, h)) }
            val ra = bm(9, Axis.X, 1, 1, 3); bolt(ra, base, l[0][0], l[0][1])
            val rb = bm(9, Axis.X, 1, 1, 6); bolt(rb, base, l[1][0], l[1][1])
            val rc = bm(9, Axis.X, 1, 1, 7); bolt(rc, base, l[2][0], l[2][1], rb)
            val tiers = rows.mapIndexed { i, (z, h) -> val q = bm(9, Axis.X, 1, h + 1, z); bolt(q, l[i][0], l[i][1]); q }
            for ((i, t) in tiers.withIndex()) { val y = t.y + 1; val z0 = t.z - 1
                val a = p(Kind.PLATE, Axis.X, 1, y, z0); bolt(a, t); val c = p(Kind.PLATE, Axis.X, 6, y, z0); bolt(c, t, a)
                if (i == 2) { val q1 = bm(3, Axis.Y, 1, y + 1, z0 + 2); bolt(q1, a); val q2 = bm(3, Axis.Y, 9, y + 1, z0 + 2); bolt(q2, c)
                              val back = bm(9, Axis.X, 1, y + 4, z0 + 2); bolt(back, q1, q2) } }
            brace(hit(1, 1, 2, -1, 0, 0), hit(1, 6, 5, -1, 0, 0)); brace(hit(9, 1, 2, 1, 0, 0), hit(9, 6, 5, 1, 0, 0))
            box("grandstand", "Grandstand", "Tribuna", "Stepped seats by a sports field", "Gradas escalonadas junto a una cancha",
                "Each row of seats stands a step higher than the one in front, on its own posts.",
                "Cada fila de asientos queda un escalón más alta que la de enfrente, sobre sus propios postes.", TestKind.SHAKE)
        }

        /** a market hall: six posts, rails, counters, top beams, five cross beams, a roof of four plates, braces */
        private fun marketHall() = Maker().run {
            val f = listOf(1, 5, 9).map { x -> leg(x, 2, 7) }; val bk = listOf(1, 5, 9).map { x -> leg(x, 8, 7) }
            val r1 = bm(9, Axis.X, 1, 1, 3); bolt(r1, base, *f.toTypedArray())
            val r2 = bm(9, Axis.X, 1, 1, 7); bolt(r2, base, *bk.toTypedArray())
            val k1 = bm(9, Axis.X, 1, 3, 3); bolt(k1, *f.toTypedArray())
            val k2 = bm(9, Axis.X, 1, 3, 7); bolt(k2, *bk.toTypedArray())
            val top = p(Kind.PLATE, Axis.X, 1, 4, 3); bolt(top, k1)
            val t1 = bm(9, Axis.X, 1, 8, 2); bolt(t1, *f.toTypedArray())
            val t2 = bm(9, Axis.X, 1, 8, 8); bolt(t2, *bk.toTypedArray())
            brace(hit(1, 1, 2, 0, 0, -1), hit(3, 8, 2, 0, 0, -1)); brace(hit(9, 1, 2, 0, 0, -1), hit(7, 8, 2, 0, 0, -1))
            brace(hit(1, 1, 8, 0, 0, 1), hit(3, 8, 8, 0, 0, 1)); brace(hit(9, 1, 8, 0, 0, 1), hit(7, 8, 8, 0, 0, 1))
            val cr = intArrayOf(1, 3, 5, 7, 9).map { x -> val q = bm(7, Axis.Z, x, 9, 2); bolt(q, t1, t2); q }
            for ((x, z) in listOf(1 to 2, 1 to 5, 6 to 2, 6 to 5)) { val pl = p(Kind.PLATE, Axis.X, x, 10, z); bolt(pl, *cr.filter { it.x in x..x + 4 }.toTypedArray()) }
            box("market", "Market hall", "Mercado", "An open market roof on six posts", "Un techo de mercado abierto sobre seis postes",
                "Six posts share a big roof; the counters and braces tie them into one frame.",
                "Seis postes comparten un techo grande; los mostradores y tirantes los unen en un solo marco.", TestKind.SHAKE)
        }

        /** a two-storey house: six posts, rails, a first floor, top beams, cross beams, a roof, a ridge, a chimney, braces */
        private fun house() = Maker().run {
            val f = listOf(1, 5, 9).map { x -> leg(x, 2, 9) }; val bk = listOf(1, 5, 9).map { x -> leg(x, 8, 9) }
            val r1 = bm(9, Axis.X, 1, 1, 3); bolt(r1, base, *f.toTypedArray())
            val r2 = bm(9, Axis.X, 1, 1, 7); bolt(r2, base, *bk.toTypedArray())
            val j1 = bm(9, Axis.X, 1, 5, 3); bolt(j1, *f.toTypedArray())
            val j2 = bm(9, Axis.X, 1, 5, 7); bolt(j2, *bk.toTypedArray())
            for (x in intArrayOf(1, 4, 7)) { val fl = p(Kind.PLATE, Axis.Z, x, 6, 3); bolt(fl, j1, j2) }
            val t1 = bm(9, Axis.X, 1, 10, 2); bolt(t1, *f.toTypedArray())
            val t2 = bm(9, Axis.X, 1, 10, 8); bolt(t2, *bk.toTypedArray())
            brace(hit(1, 1, 2, 0, 0, -1), hit(3, 10, 2, 0, 0, -1)); brace(hit(9, 1, 2, 0, 0, -1), hit(7, 10, 2, 0, 0, -1))
            brace(hit(1, 1, 8, 0, 0, 1), hit(3, 10, 8, 0, 0, 1)); brace(hit(9, 1, 8, 0, 0, 1), hit(7, 10, 8, 0, 0, 1))
            val cr = intArrayOf(1, 5, 9).map { x -> val q = bm(7, Axis.Z, x, 11, 2); bolt(q, t1, t2); q }
            val roofs = listOf(1 to 2, 1 to 5, 6 to 2, 6 to 5).map { (x, z) -> val pl = p(Kind.PLATE, Axis.X, x, 12, z); bolt(pl, *cr.filter { it.x in x..x + 4 }.toTypedArray()); pl }
            val ridge = bm(9, Axis.X, 1, 13, 4); bolt(ridge, roofs[0], roofs[2])
            val chim = bm(3, Axis.Y, 8, 13, 2); bolt(chim, roofs[2])
            box("house", "Two-storey house", "Casa de dos pisos", "A house frame with an upstairs floor", "El armazón de una casa con planta alta",
                "Joists carry the upstairs floor halfway up the posts; the roof sits on cross beams.",
                "Las vigas del entrepiso cargan la planta alta a media altura; el techo va sobre vigas cruzadas.", TestKind.SHAKE)
        }

        /** a clock tower: a braced lower frame, a deck, an upper tower on it, a roof */
        private fun clockTower() = Maker().run {
            val l = listOf(3 to 3, 9 to 3, 3 to 9, 9 to 9).map { (x, z) -> leg(x, z, 9) }
            val r1 = bm(7, Axis.X, 3, 1, 4); bolt(r1, base, l[0], l[1])
            val r2 = bm(7, Axis.X, 3, 1, 8); bolt(r2, base, l[2], l[3])
            val m1 = bm(7, Axis.X, 3, 5, 4); bolt(m1, l[0], l[1])
            val m2 = bm(7, Axis.X, 3, 5, 8); bolt(m2, l[2], l[3])
            val t1 = bm(7, Axis.X, 3, 10, 3); bolt(t1, l[0], l[1])
            val t2 = bm(7, Axis.X, 3, 10, 9); bolt(t2, l[2], l[3])
            brace(hit(3, 1, 3, 0, 0, -1), hit(5, 10, 3, 0, 0, -1)); brace(hit(9, 1, 3, 0, 0, -1), hit(7, 10, 3, 0, 0, -1))
            brace(hit(3, 1, 9, 0, 0, 1), hit(5, 10, 9, 0, 0, 1)); brace(hit(9, 1, 9, 0, 0, 1), hit(7, 10, 9, 0, 0, 1))
            val cr = intArrayOf(3, 6, 9).map { x -> val q = bm(7, Axis.Z, x, 11, 3); bolt(q, t1, t2); q }
            val dk = intArrayOf(3, 6, 9).mapIndexed { i, x -> val pl = p(Kind.PLATE, Axis.Z, x, 12, 3); bolt(pl, cr[i]); pl }
            val u = listOf(4 to 4, 8 to 4, 4 to 7, 8 to 7).map { (x, z) -> val q = bm(9, Axis.Y, x, 13, z); bolt(q, if (x < 6) dk[0] else dk[1]); q }
            val ur1 = bm(5, Axis.X, 4, 17, 5); bolt(ur1, u[0], u[1])
            val ur2 = bm(5, Axis.X, 4, 17, 6); bolt(ur2, u[2], u[3])
            val c1 = p(Kind.PLATE, Axis.X, 4, 22, 4); bolt(c1, u[0], u[1])
            val c2 = p(Kind.PLATE, Axis.X, 4, 22, 7); bolt(c2, u[2], u[3])
            box("clocktower", "Clock tower", "Torre del reloj", "A tall town tower on a wide frame", "Una torre alta de pueblo sobre un marco ancho",
                "A wide, braced frame below carries a narrower tower above: weight low, top light.",
                "Un marco ancho y arriostrado abajo carga una torre más angosta arriba: el peso abajo, arriba ligero.", TestKind.SHAKE)
        }

        /** a tower crane (standing still): two braced tower sections, decks, a long jib, a hook line, ballast */
        private fun crane() = Maker().run {
            val bal1 = p(Kind.PLATE, Axis.X, 6, 1, 1); bolt(bal1, base)
            val bal2 = p(Kind.PLATE, Axis.X, 6, 1, 6); bolt(bal2, base)
            val l = listOf(2 to 2, 4 to 2, 2 to 4, 4 to 4).map { (x, z) -> leg(x, z, 9) }
            val rail = bm(3, Axis.X, 2, 1, 3); bolt(rail, base, *l.toTypedArray())
            brace(hit(2, 1, 2, 0, 0, -1), hit(4, 9, 2, 0, 0, -1)); brace(hit(2, 1, 4, 0, 0, 1), hit(4, 9, 4, 0, 0, 1))
            brace(hit(2, 1, 2, -1, 0, 0), hit(2, 9, 4, -1, 0, 0)); brace(hit(4, 1, 2, 1, 0, 0), hit(4, 9, 4, 1, 0, 0))
            val d1 = p(Kind.PLATE, Axis.X, 2, 10, 2); bolt(d1, *l.toTypedArray())
            val u = listOf(2 to 2, 4 to 2, 2 to 4, 4 to 4).map { (x, z) -> val q = bm(9, Axis.Y, x, 11, z); bolt(q, d1); q }
            val ur = bm(3, Axis.X, 2, 11, 3); bolt(ur, d1, *u.toTypedArray())
            brace(hit(2, 11, 2, 0, 0, -1), hit(4, 19, 2, 0, 0, -1)); brace(hit(2, 11, 4, 0, 0, 1), hit(4, 19, 4, 0, 0, 1))
            brace(hit(2, 11, 2, -1, 0, 0), hit(2, 19, 4, -1, 0, 0)); brace(hit(4, 11, 2, 1, 0, 0), hit(4, 19, 4, 1, 0, 0))
            val d2 = p(Kind.PLATE, Axis.X, 2, 20, 2); bolt(d2, *u.toTypedArray())
            val j1 = bm(9, Axis.X, 2, 21, 2); bolt(j1, d2)
            val j2 = bm(9, Axis.X, 2, 21, 4); bolt(j2, d2)
            val j3 = bm(9, Axis.X, 2, 21, 3); bolt(j3, d2, j1, j2)
            val hook = bm(5, Axis.Y, 9, 16, 3); bolt(hook, j3)
            box("crane", "Tower crane", "Grúa torre", "A building-site crane, standing still", "Una grúa de obra, quieta",
                "A long arm reaching out tries to tip the tower: a locked, braced tower and heavy ballast plates hold it.",
                "Un brazo largo hacia afuera intenta volcar la torre: una torre fija y arriostrada y placas de lastre la sostienen.", TestKind.SHAKE)
        }

        /** a castle gate: two braced towers, a wall walk across, battlements front and back */
        private fun castleGate() = Maker().run {
            val lt = listOf(1 to 3, 3 to 3, 1 to 5, 3 to 5).map { (x, z) -> leg(x, z, 9) }
            val rt = listOf(8 to 3, 10 to 3, 8 to 5, 10 to 5).map { (x, z) -> leg(x, z, 9) }
            val r1 = bm(3, Axis.X, 1, 1, 4); bolt(r1, base, *lt.toTypedArray())
            val r2 = bm(3, Axis.X, 8, 1, 4); bolt(r2, base, *rt.toTypedArray())
            brace(hit(1, 1, 3, 0, 0, -1), hit(3, 9, 3, 0, 0, -1)); brace(hit(1, 1, 5, 0, 0, 1), hit(3, 9, 5, 0, 0, 1))
            brace(hit(8, 1, 3, 0, 0, -1), hit(10, 9, 3, 0, 0, -1)); brace(hit(8, 1, 5, 0, 0, 1), hit(10, 9, 5, 0, 0, 1))
            brace(hit(1, 1, 3, -1, 0, 0), hit(1, 9, 5, -1, 0, 0)); brace(hit(10, 1, 3, 1, 0, 0), hit(10, 9, 5, 1, 0, 0))
            val pl = p(Kind.PLATE, Axis.X, 1, 10, 3); bolt(pl, *lt.toTypedArray())
            val pr = p(Kind.PLATE, Axis.X, 6, 10, 3); bolt(pr, *rt.toTypedArray())
            val w1 = bm(9, Axis.X, 1, 11, 3); bolt(w1, pl, pr)
            val w2 = bm(9, Axis.X, 1, 11, 5); bolt(w2, pl, pr)
            for (z in intArrayOf(3, 5)) for (x in intArrayOf(1, 3, 5, 7, 9)) { val m = bm(3, Axis.Y, x, 12, z); bolt(m, if (z == 3) w1 else w2) }
            box("castle", "Castle gate", "Puerta del castillo", "Two towers and a wall walk", "Dos torres y un adarve",
                "The wall walk is two beams spanning both towers' decks, bolted at each end: a bridge high in the air.",
                "El adarve son dos vigas que cruzan las plataformas de ambas torres, atornilladas en cada punta: un puente en lo alto.", TestKind.SHAKE)
        }

        /** a grand lattice tower: a braced lower stage with two rings, a deck, a braced upper stage, a roof and a spire */
        private fun grandTower() = Maker().run {
            val l = listOf(3 to 3, 9 to 3, 3 to 9, 9 to 9).map { (x, z) -> leg(x, z, 9) }
            for (y in intArrayOf(5, 9)) {
                val f = bm(5, Axis.X, 4, y, 3); bolt(f, l[0], l[1]); val b = bm(5, Axis.X, 4, y, 9); bolt(b, l[2], l[3])
                val le = bm(5, Axis.Z, 3, y, 4); bolt(le, l[0], l[2]); val ri = bm(5, Axis.Z, 9, y, 4); bolt(ri, l[1], l[3])
            }
            brace(hit(3, 1, 3, 0, 0, -1), hit(8, 9, 3, 0, 0, -1)); brace(hit(9, 1, 9, 0, 0, 1), hit(4, 9, 9, 0, 0, 1))
            brace(hit(3, 1, 9, -1, 0, 0), hit(3, 9, 4, -1, 0, 0)); brace(hit(9, 1, 3, 1, 0, 0), hit(9, 9, 8, 1, 0, 0))
            val cr = intArrayOf(3, 6, 9).map { x -> val q = bm(7, Axis.Z, x, 10, 3); boltDown(q); q }
            val dk = intArrayOf(3, 6, 9).mapIndexed { i, x -> val pl = p(Kind.PLATE, Axis.Z, x, 11, 3); bolt(pl, cr[i]); pl }
            val u = listOf(4 to 4, 8 to 4, 4 to 7, 8 to 7).map { (x, z) -> val q = bm(9, Axis.Y, x, 12, z); bolt(q, if (x < 6) dk[0] else dk[1]); q }
            val ur1 = bm(5, Axis.X, 4, 13, 5); bolt(ur1, u[0], u[1])
            val ur2 = bm(5, Axis.X, 4, 13, 6); bolt(ur2, u[2], u[3])
            brace(hit(4, 12, 4, 0, 0, -1), hit(8, 20, 4, 0, 0, -1)); brace(hit(4, 12, 7, 0, 0, 1), hit(8, 20, 7, 0, 0, 1))
            val c1 = p(Kind.PLATE, Axis.X, 4, 21, 4); bolt(c1, u[0], u[1])
            val c2 = p(Kind.PLATE, Axis.X, 4, 21, 7); bolt(c2, u[2], u[3])
            val spire = bm(5, Axis.Y, 6, 22, 5); bolt(spire, c1)
            box("grandtower", "Grand iron tower", "Gran torre de hierro", "A two-stage iron lattice tower", "Una torre de celosía de hierro de dos etapas",
                "Two stages, each a braced box: the wide one carries the narrow one, rings tie the legs every few holes.",
                "Dos etapas, cada una una caja arriostrada: la ancha carga a la angosta, los anillos amarran las patas cada pocos agujeros.", TestKind.SHAKE)
        }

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
            braceT(thit(2, 1, 2, 1, 0, 0), thit(2, 5, 6, 1, 0, 0))   // 0.9.3: ends on the far leg, not the bar: a leg held only on its own line spun like an axle (POCO, 12-07)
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

        /**
         * 0.9.2, before the Crane lift: a garden well. A locked frame (two posts, a low rail, a crossbar), a pulley on the
         * crossbar's front, the iron block under it, and a string from the block over the pulley, tied to the right post.
         * The test winds the string in. Teaches the string, the pulley and the iron block.
         */
        private fun well() = Maker().run {
            val blk = p(Kind.WEIGHT, Axis.X, 5, 1, 3)
            val p1 = bm(9, Axis.Y, 2, 1, 5); bolt(p1, base)
            val p2 = bm(9, Axis.Y, 10, 1, 5); bolt(p2, base)
            val rail = bm(9, Axis.X, 2, 1, 6); bolt(rail, base, p1, p2)
            val bar = bm(9, Axis.X, 2, 10, 5); bolt(bar, p1, p2)
            val pul = p(Kind.PULLEY, Axis.Z, 5, 9, 4); hubs(pul)
            cord(Kind.STRING, intArrayOf(6, 2, 4), intArrayOf(10, 4, 5), pul.hub())
            Kit("well", KitSet.CHALLENGE, "Garden well", "Pozo de jardín",
                "Before the Crane lift", "Antes de la Grúa",
                "The string runs from the iron block up over the pulley and down to the post. Wind it in and the block rises: the pulley turns your pull around the corner.",
                "La cuerda va del bloque de hierro, sube por la polea y baja al poste. Al enrollarla, el bloque sube: la polea dobla tu jalón en la esquina.",
                TestKind.HOIST, steps.toList(), forMission = "crane")
        }

        /**
         * 0.9.3, before the Rope bridge: a porch swing. A locked frame with a top bar; a seat (a beam with a plate on it)
         * hangs from the bar on two strings, touching nothing else. Teaches that strings can hold a part up.
         */
        private fun swing() = Maker().run {
            val p1 = bm(9, Axis.Y, 2, 1, 5); bolt(p1, base)
            val p2 = bm(9, Axis.Y, 10, 1, 5); bolt(p2, base)
            val rail = bm(9, Axis.X, 2, 1, 6); bolt(rail, base, p1, p2)
            val bar = bm(9, Axis.X, 2, 10, 5); bolt(bar, p1, p2)
            val seat = bm(5, Axis.X, 4, 5, 5)
            val top = p(Kind.PLATE, Axis.X, 4, 6, 4); bolt(top, seat)
            // tied at the seat's top corners, front and back: hung from below its weight, a seat flips over
            cord(Kind.STRING, intArrayOf(4, 6, 4), intArrayOf(4, 10, 5))
            cord(Kind.STRING, intArrayOf(4, 6, 6), intArrayOf(4, 10, 5))
            cord(Kind.STRING, intArrayOf(8, 6, 4), intArrayOf(8, 10, 5))
            cord(Kind.STRING, intArrayOf(8, 6, 6), intArrayOf(8, 10, 5))
            Kit("swing", KitSet.CHALLENGE, "Porch swing", "Columpio de porche",
                "Before the Rope bridge", "Antes del Puente colgante",
                "The seat touches nothing but its four strings, tied at its top corners: they hold it up from the bar. Strings only pull, so they carry weight hanging below them, and tied high and wide they keep it from flipping.",
                "El asiento no toca nada más que sus cuatro cuerdas, atadas en sus esquinas de arriba: lo sostienen desde la barra. Las cuerdas solo jalan, así que cargan el peso que cuelga debajo, y atadas arriba y separadas evitan que se voltee.",
                TestKind.HANG, steps.toList(), forMission = "ropebridge")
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
            val dk = b.piece(ids[deck.id]!!)!!
            bolt(dk, f1, f2)
            // 0.9.0: bumpers and a windscreen, so the box grows steadily (11 pieces)
            val fb = bm(3, Axis.Z, 7, 2, 3); bolt(fb, f1, f2)
            val rb = bm(3, Axis.Z, 1, 2, 3); bolt(rb, f1, f2)
            val ws = bm(3, Axis.Z, 6, 4, 3); bolt(ws, dk)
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

    /** 0.9.0: a fixed beam from the box: 3, 5, 7 or 9 holes */
    fun bm(len: Int, ax: Axis, x: Int, y: Int, z: Int): Piece { require(len in intArrayOf(3, 5, 7, 9)) { "kit: a $len-hole beam is not in the box" }; return beam(x, y, z, ax, len) }
    /** a standing leg of [h] holes on the base, bolted down (one bolt: it needs a rail to lock it) */
    fun leg(x: Int, z: Int, h: Int): Piece { val l = bm(h, Axis.Y, x, 1, z); bolt(l, base); return l }
    /** bolt [p] to every piece right under it */
    fun boltDown(p: Piece) {
        val ids = p.cells().mapNotNull { b.at(it[0], it[1] - 1, it[2]) }.filter { it != p.id }.distinct()
        bolt(p, *ids.map { b.piece(it)!! }.toTypedArray())
    }
    /** a box kit (no mission): the steps so far */
    fun box(id: String, t: String, tEs: String, ins: String, insEs: String, les: String, lesEs: String, test: TestKind) =
        Kit(id, KitSet.LANDMARKS, t, tEs, ins, insEs, les, lesEs, test, steps.toList())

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

    /** a string or spring from hole [a] to hole [c], over the pulley hub [via] if given (one step: tie it) */
    fun cord(k: Kind, a: IntArray, c: IntArray, via: IntArray? = null): Piece {
        val pr = b.cordProposal(k, a, c, via) ?: error("kit: no ${k.label} from ${a.toList()} to ${c.toList()}")
        val p = b.placePiece(pr) ?: error("kit: ${k.label} does not tie")
        steps.add(KitStep(p, emptyList())); return p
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
