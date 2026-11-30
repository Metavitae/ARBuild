package com.metavitae.arbuild.engine

/**
 * The mission ladder (founder, round 2): stationary, movable, tension, motorized, robotics.
 * Version 0.4.0: two still missions (tower, bridge) and the first moving one (rolling cart).
 * Each unlocks when the one before it is passed.
 */
enum class Rung { STATIONARY, MOVABLE, TENSION, MOTORIZED, ROBOTICS }

/** a heavy iron block the bridge test lowers onto the road (min corner and size in cells) */
class Load(val x: Float, val y: Float, val z: Float, val sx: Float, val sy: Float, val sz: Float, val mass: Float, val restY: Float) {
    fun centre() = floatArrayOf(x + sx / 2f, y + sy / 2f, z + sz / 2f)
}

class Mission(
    val id: String, val number: Int, val rung: Rung,
    val title: String, val titleEs: String,
    val goal: String, val goalEs: String,
    val lesson: String, val lessonEs: String,
) {
    /** what is still missing before the test can be passed (null = ready) */
    fun missing(b: Build, es: Boolean = false): String? = when (id) {
        "lookout" -> if (b.deckHeight() < LOOKOUT_DECK)
            (if (es) "plataforma a ${b.deckHeight()} de $LOOKOUT_DECK agujeros" else "lookout deck at ${b.deckHeight()} of $LOOKOUT_DECK holes") else null
        "cart" -> when {
            b.pieces.size < 2 -> if (es) "construye un carrito sobre la base" else "build a cart on the base"
            b.bolts.any { it.a == Build.BASE_ID || it.b == Build.BASE_ID } ->
                if (es) "desatornilla el carrito de la base, para que pueda moverse" else "unbolt the cart from the base, so it is free to move"
            else -> null
        }
        else -> when {
            Bridge.inRiver(b) -> if (es) "nada puede apoyarse en el río (la franja azul)" else "nothing may stand in the river (the blue strip)"
            Bridge.road(b) == null -> if (es) "un camino plano de lado a lado del río, a ${Bridge.ROAD_MIN} agujeros o más de altura"
                                      else "a flat road all the way across the river, at least ${Bridge.ROAD_MIN} holes up"
            else -> null
        }
    }
    fun ready(b: Build) = missing(b) == null
    /** the weight this mission puts on the build during the test, if any */
    fun load(b: Build): Load? = if (id == "bridge") Bridge.load(b) else null
    /** which test this mission runs */
    val test get() = if (rung == Rung.MOVABLE) TestKind.PUSH else TestKind.SHAKE

    companion object {
        const val LOOKOUT_DECK = 12
        val LOOKOUT = Mission(
            "lookout", 1, Rung.STATIONARY, "Lookout tower", "Torre mirador",
            "Put a plate at least 12 holes above the base (about 19 cm), then pass the shake test.",
            "Pon una placa a 12 agujeros o más sobre la base (unos 19 cm) y pasa la prueba de sacudida.",
            "A pile of loose metal falls in a shake. Bolts turn many pieces into one solid body, and a wide, heavy base keeps it upright.",
            "Una pila de metal suelto se cae al sacudirse. Los pernos convierten muchas piezas en un solo cuerpo sólido, y una base ancha y pesada lo mantiene en pie.",
        )
        val BRIDGE = Mission(
            "bridge", 2, Rung.STATIONARY, "River bridge", "Puente del río",
            "Build a flat road across the blue river, at least 4 holes up, without touching the water. A heavy iron block will sit in the middle during the shake.",
            "Construye un camino plano sobre el río azul, a 4 agujeros o más de altura, sin tocar el agua. Un bloque de hierro pesado se pondrá en medio durante la sacudida.",
            "One bolt is a pivot: the pieces can still turn around it, like a door hinge. Two bolts in different holes lock a joint solid, so it can carry weight.",
            "Un perno es un pivote: las piezas aún pueden girar a su alrededor, como una bisagra. Dos pernos en agujeros distintos dejan la unión rígida para cargar peso.",
        )
        val CART = Mission(
            "cart", 3, Rung.MOVABLE, "Rolling cart", "Carrito rodante",
            "Build a cart that is not bolted to the base. The test gives it one push to the right: it must roll off the base, past the yellow line, without tipping over.",
            "Construye un carrito que no esté atornillado a la base. La prueba le da un empujón a la derecha: debe rodar fuera de la base, pasar la línea amarilla y no volcarse.",
            "Metal sliding on metal stops almost at once: friction. A wheel turning on one bolt (its axle) rolls instead of sliding, so a small push carries it far. Wheels must face the way you want to go.",
            "El metal que se arrastra sobre metal se detiene casi enseguida: es la fricción. Una rueda que gira sobre un perno (su eje) rueda en vez de arrastrarse, así que un empujón la lleva lejos. Las ruedas deben mirar hacia donde quieres ir.",
        )
        val ALL = listOf(LOOKOUT, BRIDGE, CART)
        fun byId(id: String?) = ALL.firstOrNull { it.id == id } ?: LOOKOUT
    }
}

/** the river bridge: a blue strip across the middle of the base that nothing may stand in */
object Bridge {
    const val RIVER_X0 = 4          // the river covers cells x = 4..7 (4 holes, about 6.4 cm wide)
    const val RIVER_X1 = 7
    const val ROAD_MIN = 4          // the road must be at least this many holes above the base
    const val LOAD_MASS = 20f       // the iron block weighs as much as 20 holes of beam (about two long beams)

    fun inRiver(b: Build) = b.pieces.any { p -> p.id != Build.BASE_ID && p.cells().any { it[1] == 1 && it[0] in RIVER_X0..RIVER_X1 } }

    private fun flatAt(b: Build, x: Int, y: Int, z: Int): Boolean {
        val id = b.at(x, y, z) ?: return false
        if (id == Build.BASE_ID) return false
        return b.piece(id)?.size?.get(1) == 1
    }
    private fun roadRow(b: Build, y: Int, z: Int) = (RIVER_X0 - 1..RIVER_X1 + 1).all { flatAt(b, it, y, z) }

    /** the highest flat road across the river: (y, z) of one row, or null */
    fun road(b: Build): IntArray? {
        for (y in Build.H - 1 downTo ROAD_MIN) for (z in 0 until Build.N) if (roadRow(b, y, z)) return intArrayOf(y, z)
        return null
    }

    /** the iron block, held just above the middle of the road; it drops onto it when the test starts */
    fun load(b: Build): Load? {
        val r = road(b) ?: return null
        val y = r[0]; val z = r[1]
        val zc = if (z + 1 < Build.N && roadRow(b, y, z + 1)) z + 1f else z + 0.5f
        val mid = (RIVER_X0 + RIVER_X1 + 1) / 2f
        // it lands on whatever is highest under it (a plate on the road, say)
        var top = y + 1
        for (cx in (mid - 1f).toInt() until (mid + 1f).toInt()) for (cz in kotlin.math.floor(zc - 1f).toInt() until kotlin.math.ceil(zc + 1f).toInt())
            for (cy in Build.H - 1 downTo y) if (b.at(cx, cy, cz) != null) { top = maxOf(top, cy + 1); break }
        return Load(mid - 1f, top + 0.6f, zc - 1f, 2f, 1.4f, 2f, LOAD_MASS, top.toFloat())
    }
}

/** the rolling cart: the finish line is painted on the table, a little past the base's right edge */
object Cart {
    const val FINISH_X = Build.N + 3f
}

/** ready-made builds, for the demo and the tests (not shown to players as solutions) */
object Demo {
    fun tower(b: Build, bolted: Boolean = true) {
        b.reset()
        b.placeExact(Kind.BEAM9, Axis.Y, 4, 1, 4); b.placeExact(Kind.BEAM9, Axis.Y, 7, 1, 4)
        b.placeExact(Kind.BEAM9, Axis.Y, 4, 1, 6); b.placeExact(Kind.BEAM9, Axis.Y, 7, 1, 6)
        b.placeExact(Kind.BEAM3, Axis.Y, 4, 10, 4); b.placeExact(Kind.BEAM3, Axis.Y, 7, 10, 4)
        b.placeExact(Kind.BEAM3, Axis.Y, 4, 10, 6); b.placeExact(Kind.BEAM3, Axis.Y, 7, 10, 6)
        b.placeExact(Kind.BEAM5, Axis.X, 3, 5, 5); b.placeExact(Kind.BEAM5, Axis.Z, 5, 9, 3)
        b.placeExact(Kind.PLATE, Axis.X, 3, 13, 4)
        if (bolted) b.boltAllTouching()
    }

    /**
     * A four-wheeled cart: two beams for a chassis, a plate across them, wheels on hub bolts.
     * [wheels] false: the same frame sliding on two more beams instead (to show friction).
     */
    fun cart(b: Build, wheels: Boolean = true) {
        b.reset()
        if (wheels) {
            b.placeExact(Kind.WHEEL, Axis.Z, 1, 1, 2); b.placeExact(Kind.WHEEL, Axis.Z, 5, 1, 2)
            b.placeExact(Kind.WHEEL, Axis.Z, 1, 1, 6); b.placeExact(Kind.WHEEL, Axis.Z, 5, 1, 6)
            b.placeExact(Kind.BEAM5, Axis.X, 2, 2, 3); b.placeExact(Kind.BEAM5, Axis.X, 2, 2, 5)
            b.placeExact(Kind.PLATE, Axis.X, 2, 3, 3)
        } else {
            b.placeExact(Kind.BEAM5, Axis.X, 2, 1, 3); b.placeExact(Kind.BEAM5, Axis.X, 2, 1, 5)
            b.placeExact(Kind.PLATE, Axis.X, 2, 2, 3)
        }
        // chassis and plate: locked with two bolts each; wheels: one hub bolt each
        b.boltAllTouching()
        for (p in b.pieces.filter { it.kind == Kind.BEAM5 }) {
            val c = p.cells().last(); val o = b.at(c[0], c[1] + 1, c[2]) ?: continue
            b.bolts.add(Bolt(p.id, o, c[0], c[1], c[2], c[0], c[1] + 1, c[2]))
        }
        b.bolts.removeAll { it.a == Build.BASE_ID || it.b == Build.BASE_ID }
    }

    /**
     * Two short towers on the banks and a long beam road across, with a plate on top.
     * [bolts]: 0 = loose, 1 = one bolt per joint, 2 = every joint locked with two bolts where it can be.
     */
    fun bridge(b: Build, bolts: Int = 2) {
        b.reset()
        // banks: two standing beams side by side on each bank, so joints can take two bolts
        b.placeExact(Kind.BEAM5, Axis.Y, 2, 1, 5); b.placeExact(Kind.BEAM5, Axis.Y, 3, 1, 5)
        b.placeExact(Kind.BEAM5, Axis.Y, 8, 1, 5); b.placeExact(Kind.BEAM5, Axis.Y, 9, 1, 5)
        // the road: a long beam lying across on the pillars, a plate on top in the middle
        b.placeExact(Kind.BEAM9, Axis.X, 2, 6, 5)
        b.placeExact(Kind.PLATE, Axis.X, 3, 7, 4)
        if (bolts >= 1) b.boltAllTouching()
        if (bolts >= 2) {
            // a second bolt wherever two pieces share more than one face
            for (p in b.pieces.toList()) for (c in p.cells()) for (d in DIRS) {
                val o = b.at(c[0] + d[0], c[1] + d[1], c[2] + d[2]) ?: continue
                if (o == p.id) continue
                val bolt = Bolt(p.id, o, c[0], c[1], c[2], c[0] + d[0], c[1] + d[1], c[2] + d[2])
                if (b.bolts.none { it.same(bolt) } && b.bolts.count { (it.a == p.id && it.b == o) || (it.a == o && it.b == p.id) } < 2) b.bolts.add(bolt)
            }
        }
    }
}
