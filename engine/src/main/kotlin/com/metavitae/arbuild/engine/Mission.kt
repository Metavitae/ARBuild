package com.metavitae.arbuild.engine

/**
 * The mission ladder (founder, round 2): stationary, movable, tension, motorized, robotics.
 * Cycle 1 plays the first stationary mission only; the rest show as locked.
 */
enum class Rung { STATIONARY, MOVABLE, TENSION, MOTORIZED, ROBOTICS }

class Mission(val rung: Rung, val title: String, val goal: String, val deck: Int, val lesson: String) {
    /** what is still missing before the shake test can be passed */
    fun missing(b: Build): String? = when {
        b.deckHeight() < deck -> "Lookout deck at ${b.deckHeight()} of $deck holes"
        else -> null
    }
    fun ready(b: Build) = missing(b) == null

    companion object {
        val LOOKOUT = Mission(
            Rung.STATIONARY, "Lookout tower",
            "Put a plate at least 12 holes above the base (about 19 cm), then pass the shake test.",
            12,
            "A pile of loose metal falls in a shake. Bolts turn many pieces into one solid body, and a wide, heavy base keeps it upright.",
        )
    }
}

/** a ready-made tower, for the demo and the tests (not shown to players as a solution) */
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
}
