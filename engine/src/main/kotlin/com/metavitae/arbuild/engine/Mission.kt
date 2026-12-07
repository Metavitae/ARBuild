package com.metavitae.arbuild.engine

/**
 * The mission ladder (founder, round 2): stationary, movable, tension, motorized, robotics.
 * Version 0.5.0: two still missions (tower, bridge) and two moving ones (rolling cart, drawbridge).
 * Version 0.6.0: Mission 5, Ramp run (a cart on axle rods rolls down a tilted table).
 * Version 0.9.2: Mission 6, Crane lift (the Tension rung): an iron block sits on the base; a string over a pulley
 * must lift it when the winch reels the string in.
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
        "ramp" -> when {
            b.pieces.size < 2 -> if (es) "construye un carrito sobre ejes" else "build a cart on axles"
            b.bolts.any { it.a == Build.BASE_ID || it.b == Build.BASE_ID } ->
                if (es) "desatornilla el carrito de la base, para que pueda rodar" else "unbolt the cart from the base, so it is free to roll"
            Ramp.wheelsets(b) == 0 -> if (es) "un eje con una rueda atornillada en cada punta" else "an axle rod with a wheel bolted on each end"
            else -> null
        }
        "crane" -> when {
            Crane.block(b) == null -> if (es) "falta el bloque de hierro (Empezar de nuevo lo devuelve)" else "the iron block is missing (Start over puts it back)"
            Crane.hook(b) == null -> if (es) "una cuerda atada al bloque de hierro" else "a string tied to the iron block"
            Crane.overPulley(b) == null -> if (es) "pasa la cuerda por una polea, a ${Crane.PULLEY_MIN} agujeros o más de altura"
                                           else "run the string over a pulley at least ${Crane.PULLEY_MIN} holes up"
            else -> null
        }
        "ropebridge" -> when {
            Bridge.inRiver(b) -> if (es) "nada puede apoyarse en el río (la franja azul)" else "nothing may stand in the river (the blue strip)"
            Bridge.road(b) == null -> if (es) "un camino plano de lado a lado del río, a ${Bridge.ROAD_MIN} agujeros o más de altura"
                                      else "a flat road all the way across the river, at least ${Bridge.ROAD_MIN} holes up"
            RopeBridge.bolted(b) -> if (es) "el camino no debe ir atornillado a nada que esté en la base: debe colgar de cuerdas"
                                    else "the road must not be bolted to anything standing on the base: it must hang from strings"
            RopeBridge.hangers(b) < RopeBridge.HANGERS -> if (es) "${RopeBridge.HANGERS} cuerdas o más que sostengan el camino (tienes ${RopeBridge.hangers(b)})"
                                                         else "${RopeBridge.HANGERS} or more strings holding up the road (you have ${RopeBridge.hangers(b)})"
            else -> null
        }
        "drawbridge" -> when {
            Bridge.inRiver(b) -> if (es) "nada puede apoyarse en el río (la franja azul)" else "nothing may stand in the river (the blue strip)"
            Bridge.road(b) == null -> if (es) "un tablero plano sobre el río, a ${Bridge.ROAD_MIN} agujeros o más de altura"
                                      else "a flat deck across the river, at least ${Bridge.ROAD_MIN} holes up"
            !Drawbridge.hinged(b) -> if (es) "una bisagra: un solo perno de frente a fondo que una el tablero a una orilla"
                                     else "a hinge: one front-to-back bolt joining the deck to one bank"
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
    fun load(b: Build): Load? = if (id == "bridge" || id == "ropebridge") Bridge.load(b) else null
    /** this mission has the blue river across its base */
    val river get() = id == "bridge" || id == "drawbridge" || id == "ropebridge"
    /** which test this mission runs */
    val test get() = when { id == "drawbridge" -> TestKind.LIFT; id == "ramp" -> TestKind.RAMP; id == "crane" -> TestKind.HOIST; id == "ropebridge" -> TestKind.HANG; rung == Rung.MOVABLE -> TestKind.PUSH; else -> TestKind.SHAKE }
    /** what the mission puts on the base before you build (the crane's iron block); call after every reset */
    fun setup(b: Build) { if (id == "crane" && Crane.block(b) == null) Crane.putBlock(b) }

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
        val DRAWBRIDGE = Mission(
            "drawbridge", 4, Rung.MOVABLE, "Drawbridge", "Puente levadizo",
            "Build a deck across the river that swings on one bolt at one bank and rests on the other. The test winches it open, then lets it go: it must open wide and come back down level.",
            "Construye un tablero sobre el río que gire sobre un perno en una orilla y se apoye en la otra. La prueba lo abre con un torno y lo suelta: debe abrirse mucho y volver a bajar nivelado.",
            "A hinge is a joint you want to move: one bolt, with its line across the way the deck swings. Lock it with two bolts and it can't open; forget the far bank and it won't land level. Gravity brings it home.",
            "Una bisagra es una unión que debe moverse: un perno, atravesado al sentido en que gira el tablero. Con dos pernos no abre; sin la otra orilla no baja nivelado. La gravedad lo trae de vuelta.",
        )
        val RAMP = Mission(
            "ramp", 5, Rung.MOVABLE, "Ramp run", "Bajada en rampa",
            "Build a cart on axle rods: each axle carries a wheel bolted on each end. The test tilts the table like a ramp: the cart must roll down by itself, past the yellow line, without tipping.",
            "Construye un carrito sobre ejes: cada eje lleva una rueda atornillada en cada punta. La prueba inclina la mesa como una rampa: el carrito debe bajar rodando solo, pasar la línea amarilla y no volcarse.",
            "An axle is a rod through the frame's holes: it turns in them however many bolts hold it. Collars fix the wheels to the axle, so both wheels turn together and stay lined up. On a slope, gravity pulls downhill: wheels turn that pull into rolling.",
            "Un eje es una varilla que pasa por los agujeros del marco: gira en ellos aunque la sujeten varios pernos. Los collarines fijan las ruedas al eje, así que ambas giran juntas y alineadas. En una pendiente la gravedad tira hacia abajo: las ruedas convierten ese tirón en rodar.",
        )
        val CRANE = Mission(
            "crane", 6, Rung.TENSION, "Crane lift", "Grúa",
            "An iron block sits on the base. Tie a string to it, run the string over a pulley at least 10 holes up, and tie the other end to your crane. The test winds the string in: the block must rise 5 holes (8 cm) and the crane must stay standing.",
            "Un bloque de hierro está sobre la base. Átale una cuerda, pásala por una polea a 10 agujeros o más de altura y ata la otra punta a tu grúa. La prueba enrolla la cuerda: el bloque debe subir 5 agujeros (8 cm) y la grúa debe seguir en pie.",
            "A string only pulls, and it pulls the same all along its length. A pulley turns that pull around a corner: pull down on one side, the load goes up on the other. The pulley's bolt carries both pulls, so the crane must be strong where the pulley hangs.",
            "Una cuerda solo jala, y jala igual en todo su largo. Una polea dobla ese jalón en una esquina: jalas hacia abajo de un lado y la carga sube del otro. El perno de la polea carga ambos jalones, así que la grúa debe ser fuerte donde cuelga la polea.",
        )
        val ROPEBRIDGE = Mission(
            "ropebridge", 7, Rung.TENSION, "Rope bridge", "Puente colgante",
            "Build a flat road across the river, at least 4 holes up, that hangs from strings: no bolt may join it to anything standing on the base. Tie 4 or more strings from tall posts on the banks to the road. The iron block is set down in the middle: the road must hold it.",
            "Construye un camino plano sobre el río, a 4 agujeros o más de altura, que cuelgue de cuerdas: ningún perno puede unirlo a algo que esté en la base. Ata 4 cuerdas o más desde postes altos en las orillas hasta el camino. El bloque de hierro se pone en medio: el camino debe aguantarlo.",
            "Strings only pull, so a road can hang from them like a hammock. The posts carry the pull down to the ground: they must be tall, and locked so the strings can't bend them inward. Strings on both sides keep the road from swinging.",
            "Las cuerdas solo jalan, así que un camino puede colgar de ellas como una hamaca. Los postes llevan ese jalón al suelo: deben ser altos y estar fijos para que las cuerdas no los doblen hacia dentro. Cuerdas en ambos lados evitan que el camino se balancee.",
        )
        val ALL = listOf(LOOKOUT, BRIDGE, CART, DRAWBRIDGE, RAMP, CRANE, ROPEBRIDGE)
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
        val p = b.piece(id) ?: return false
        return p.kind != Kind.BRACE && p.size[1] == 1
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

/**
 * The drawbridge: the same river as the bridge. The deck is whatever carries the road over the middle of the
 * river; it must hang on a front-back bolt (a pivot whose line runs along z, across the river) so it can swing up.
 */
/** 0.9.3, Mission 7: a road across the river that hangs from strings */
object RopeBridge {
    const val HANGERS = 4
    /** the pieces of the road row and everything bolted to them (not through the base) */
    fun roadIds(b: Build): Set<Int> {
        val r = Bridge.road(b) ?: return emptySet()
        val start = (Bridge.RIVER_X0..Bridge.RIVER_X1).mapNotNull { b.at(it, r[0], r[1]) }.toSet()
        val seen = HashSet(start); val todo = ArrayDeque(start)
        while (todo.isNotEmpty()) { val id = todo.removeFirst()
            for (bo in b.bolts) { val o = if (bo.a == id) bo.b else if (bo.b == id) bo.a else continue
                if (o == Build.BASE_ID || o in seen) continue
                // the road may carry plates and rails at its own height; anything reaching down to the base is a pier, not road
                val p = b.piece(o) ?: continue
                if (p.lo[1] < r[0] - 1) continue
                seen += o; todo += o } }
        return seen
    }
    /** a bolt joins the road to something that stands on the base (a pier or a bank post) */
    fun bolted(b: Build): Boolean {
        val road = roadIds(b); if (road.isEmpty()) return false
        return b.bolts.any { bo -> (bo.a in road) != (bo.b in road) }
    }
    /** strings tied to the road at one end and to something else at the other */
    fun hangers(b: Build): Int {
        val road = roadIds(b)
        return b.cords().count { c -> c.kind == Kind.STRING && c.points().let { pts -> val ends = listOf(pts.first(), pts.last()).map { b.at(it[0], it[1], it[2]) }
            ends.count { it in road } == 1 } }
    }
}

/** 0.9.2, Mission 6: the crane's iron block, the string tied to it, and the pulley it runs over */
object Crane {
    const val PULLEY_MIN = 10          // the pulley's hub must be at least this many holes above the base
    val BLOCK_AT = intArrayOf(5, 1, 5) // where the mission puts the 2 x 2 x 2 iron block
    fun block(b: Build) = b.pieces.firstOrNull { it.kind == Kind.WEIGHT }
    fun putBlock(b: Build) = b.placeExact(Kind.WEIGHT, Axis.X, BLOCK_AT[0], BLOCK_AT[1], BLOCK_AT[2])
    /** the string tied to the block */
    fun hook(b: Build): Piece? { val k = block(b) ?: return null; return b.cords().firstOrNull { c -> c.kind == Kind.STRING && c.points().any { b.at(it[0], it[1], it[2]) == k.id } } }
    /** the pulley the hook string runs over, if high enough */
    fun overPulley(b: Build): Piece? { val h = hook(b)?.via ?: return null; val p = b.piece(b.at(h[0], h[1], h[2]) ?: return null) ?: return null
        return if (p.kind == Kind.PULLEY && p.hub()[1] >= PULLEY_MIN) p else null }
}

object Drawbridge {
    /** the piece of the road over the river's middle (null when there is no road) */
    fun deck(b: Build): Int? {
        val r = Bridge.road(b) ?: return null
        return b.at((Bridge.RIVER_X0 + Bridge.RIVER_X1) / 2, r[0], r[1])
    }
    /** the deck swings on a front-back pivot */
    fun hinged(b: Build): Boolean {
        val d = deck(b) ?: return false
        val j = b.joints()
        val gi = j.groups.indexOfFirst { g -> g.any { it.id == d } }
        return j.hinges.any { (it.a == gi || it.b == gi) && it.axis == 2 }
    }
}

/** the ramp run: wheelsets are axles with a wheel fixed (collar) on each end */
object Ramp {
    fun wheelsets(b: Build): Int = b.pieces.count { ax ->
        ax.kind == Kind.AXLE && b.bolts.count { bo -> (bo.a == ax.id || bo.b == ax.id) && b.collar(bo) } >= 2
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
     * A cart on two axle rods (front-back), a wheel on each end of each axle, two beams across the axles
     * (bolted on: bearings), and a plate on top locked to the beams. [wheels] false: the same frame on the base, no wheels or axles.
     */
    fun axleCart(b: Build, wheels: Boolean = true) {
        b.reset()
        fun bolt(p: Piece, q: Piece, a: IntArray, c: IntArray) = b.bolts.add(Bolt(p.id, q.id, a[0], a[1], a[2], c[0], c[1], c[2]))
        if (wheels) {
            for (x in intArrayOf(2, 7)) {
                val w1 = b.placeExact(Kind.WHEEL, Axis.Z, x - 1, 1, 1)!!
                val ax = b.placeExact(Kind.AXLE, Axis.Z, x, 2, 2)!!
                val w2 = b.placeExact(Kind.WHEEL, Axis.Z, x - 1, 1, 9)!!
                bolt(w1, ax, intArrayOf(x, 2, 1), intArrayOf(x, 2, 2)); bolt(w2, ax, intArrayOf(x, 2, 9), intArrayOf(x, 2, 8))
            }
            val f1 = b.placeExact(Kind.BEAM9, Axis.X, 1, 3, 3)!!; val f2 = b.placeExact(Kind.BEAM9, Axis.X, 1, 3, 5)!!
            val a1 = b.piece(b.at(2, 2, 3)!!)!!; val a2 = b.piece(b.at(7, 2, 3)!!)!!
            for (f in listOf(f1, f2)) for (ax in listOf(a1, a2)) bolt(f, ax, intArrayOf(ax.x, 3, f.z), intArrayOf(ax.x, 2, f.z))
            val deck = b.placeExact(Kind.PLATE, Axis.X, 3, 4, 3)!!
            for (f in listOf(f1, f2)) { bolt(deck, f, intArrayOf(3, 4, f.z), intArrayOf(3, 3, f.z)); bolt(deck, f, intArrayOf(7, 4, f.z), intArrayOf(7, 3, f.z)) }
        } else {
            val f1 = b.placeExact(Kind.BEAM9, Axis.X, 1, 1, 3)!!; val f2 = b.placeExact(Kind.BEAM9, Axis.X, 1, 1, 5)!!
            val deck = b.placeExact(Kind.PLATE, Axis.X, 3, 2, 3)!!
            for (f in listOf(f1, f2)) { bolt(deck, f, intArrayOf(3, 2, f.z), intArrayOf(3, 1, f.z)); bolt(deck, f, intArrayOf(7, 2, f.z), intArrayOf(7, 1, f.z)) }
        }
    }

    /**
     * A drawbridge: a locked pair of pillars on the near bank, a deck lying in front of them on one front-back
     * bolt, and a locked low stand on the far bank for it to rest on.
     * [hinge]: 1 = one bolt (it swings), 2 = a second bolt locks it, 0 = no bolt at all.
     */
    fun drawbridge(b: Build, hinge: Int = 1) {
        b.reset()
        val n1 = b.placeExact(Kind.BEAM5, Axis.Y, 2, 1, 5)!!; val n2 = b.placeExact(Kind.BEAM5, Axis.Y, 3, 1, 5)!!
        val f1 = b.placeExact(Kind.BEAM3, Axis.Y, 8, 1, 6)!!; val f2 = b.placeExact(Kind.BEAM3, Axis.Y, 9, 1, 6)!!
        val ft = b.placeExact(Kind.BEAM3, Axis.X, 8, 4, 6)!!
        val deck = b.placeExact(Kind.BEAM9, Axis.X, 2, 5, 6)!!
        fun bolt(p: Piece, q: Piece, a: IntArray, c: IntArray) = b.bolts.add(Bolt(p.id, q.id, a[0], a[1], a[2], c[0], c[1], c[2]))
        val base = b.piece(Build.BASE_ID)!!
        // near pillars: to the base, and two bolts to each other
        bolt(n1, base, intArrayOf(2, 1, 5), intArrayOf(2, 0, 5)); bolt(n2, base, intArrayOf(3, 1, 5), intArrayOf(3, 0, 5))
        bolt(n1, n2, intArrayOf(2, 2, 5), intArrayOf(3, 2, 5)); bolt(n1, n2, intArrayOf(2, 4, 5), intArrayOf(3, 4, 5))
        // far stand: the same, with a short beam across the top for the deck to land on
        bolt(f1, base, intArrayOf(8, 1, 6), intArrayOf(8, 0, 6)); bolt(f2, base, intArrayOf(9, 1, 6), intArrayOf(9, 0, 6))
        bolt(f1, f2, intArrayOf(8, 1, 6), intArrayOf(9, 1, 6)); bolt(f1, f2, intArrayOf(8, 3, 6), intArrayOf(9, 3, 6))
        bolt(ft, f1, intArrayOf(8, 4, 6), intArrayOf(8, 3, 6)); bolt(ft, f2, intArrayOf(9, 4, 6), intArrayOf(9, 3, 6))
        // the hinge: the deck's near end to the near pillar, front to back
        if (hinge >= 1) bolt(deck, n1, intArrayOf(2, 5, 6), intArrayOf(2, 5, 5))
        if (hinge >= 2) bolt(deck, n2, intArrayOf(3, 5, 6), intArrayOf(3, 5, 5))
    }

    /**
     * A square frame hanging off a locked tower: two arms out from the tower and a post joining their ends,
     * every corner one front-back bolt, so it folds like a parallelogram. [brace]: a diagonal strip across it.
     */
    fun frame(b: Build, brace: Boolean) {
        b.reset()
        val t1 = b.placeExact(Kind.BEAM9, Axis.Y, 5, 1, 5)!!; val t2 = b.placeExact(Kind.BEAM9, Axis.Y, 6, 1, 5)!!
        val top = b.placeExact(Kind.BEAM5, Axis.X, 6, 8, 6)!!; val low = b.placeExact(Kind.BEAM5, Axis.X, 6, 4, 6)!!
        val post = b.placeExact(Kind.BEAM5, Axis.Y, 10, 4, 5)!!
        val base = b.piece(Build.BASE_ID)!!
        fun bolt(p: Piece, q: Piece, a: IntArray, c: IntArray) = b.bolts.add(Bolt(p.id, q.id, a[0], a[1], a[2], c[0], c[1], c[2]))
        bolt(t1, base, intArrayOf(5, 1, 5), intArrayOf(5, 0, 5)); bolt(t2, base, intArrayOf(6, 1, 5), intArrayOf(6, 0, 5))
        bolt(t1, t2, intArrayOf(5, 2, 5), intArrayOf(6, 2, 5)); bolt(t1, t2, intArrayOf(5, 7, 5), intArrayOf(6, 7, 5))
        bolt(top, t2, intArrayOf(6, 8, 6), intArrayOf(6, 8, 5)); bolt(low, t2, intArrayOf(6, 4, 6), intArrayOf(6, 4, 5))
        bolt(top, post, intArrayOf(10, 8, 6), intArrayOf(10, 8, 5)); bolt(low, post, intArrayOf(10, 4, 6), intArrayOf(10, 4, 5))
        if (brace) {
            // from the low arm's tower end to the top arm's far end, in front of the arms
            val a = Hit(6, 4, 6, 0, 0, 1, low.id, 0f); val c = Hit(10, 8, 6, 0, 0, 1, top.id, 0f)
            b.placeBrace(b.braceProposal(a, c)!!, 0, 0, 1)
        }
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
