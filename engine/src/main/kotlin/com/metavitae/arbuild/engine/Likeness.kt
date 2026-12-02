package com.metavitae.arbuild.engine

/**
 * How alike a player's build is to a kit's model (founder Nov 30: with no manual, "qualify the work to the resemblance
 * to our model or its structural integrity", for badges and points).
 * Filled cells only (not the base). The player's build may stand anywhere on the base and face any way: the quarter turn
 * and shift that line up the most cells count. Then two measures, averaged, 0..1:
 * - cells: shared cells / cells either one fills (missing and extra metal both lower it);
 * - pieces: model pieces matched by a piece of the same kind in exactly the same cells / pieces either one has.
 * Volume alone was too kind (legs and floor without the upper tier = 0.86); pieces make every part count.
 */
object Likeness {
    fun of(model: Build, mine: Build): Float {
        val a = cells(model); val b = cells(mine)
        if (a.isEmpty() || b.isEmpty()) return 0f
        val aSet = a.map { key(it[0], it[1], it[2]) }.toHashSet()
        val ax0 = a.minOf { it[0] }; val ax1 = a.maxOf { it[0] }; val az0 = a.minOf { it[2] }; val az1 = a.maxOf { it[2] }
        var best = -1; var bestR = 0; var bestDx = 0; var bestDz = 0
        var r = b
        for (turn in 0..3) {
            val bx0 = r.minOf { it[0] }; val bx1 = r.maxOf { it[0] }; val bz0 = r.minOf { it[2] }; val bz1 = r.maxOf { it[2] }
            for (dx in (ax0 - bx1)..(ax1 - bx0)) for (dz in (az0 - bz1)..(az1 - bz0)) {
                var n = 0
                for (c in r) if (key(c[0] + dx, c[1], c[2] + dz) in aSet) n++
                if (n > best) { best = n; bestR = turn; bestDx = dx; bestDz = dz }
            }
            r = r.map { turned(it) }
        }
        val cellScore = best.toFloat() / (a.size + b.size - best)
        // the pieces, lined up the same way: same kind, same cells
        val want = HashMap<String, Int>()
        for (p in model.pieces) if (p.id != Build.BASE_ID) { val k = pieceKey(p.kind, p.cells()); want[k] = (want[k] ?: 0) + 1 }
        val minePieces = mine.pieces.filter { it.id != Build.BASE_ID }
        var matched = 0
        for (p in minePieces) {
            var cs = p.cells(); repeat(bestR) { cs = cs.map { turned(it) } }
            val k = pieceKey(p.kind, cs.map { intArrayOf(it[0] + bestDx, it[1], it[2] + bestDz) })
            val left = want[k] ?: 0
            if (left > 0) { want[k] = left - 1; matched++ }
        }
        val modelCount = model.pieces.size - 1
        val pieceScore = matched.toFloat() / (modelCount + minePieces.size - matched)
        return (cellScore + pieceScore) / 2f
    }

    private fun turned(c: IntArray) = intArrayOf(-c[2], c[1], c[0])   // a quarter turn about the vertical
    private fun pieceKey(k: Kind, cs: List<IntArray>) = (if (k.isBeam) "BEAM" else k.name) + ":" + cs.map { key(it[0], it[1], it[2]) }.sorted().joinToString(",")
    private fun cells(b: Build) = b.pieces.filter { it.id != Build.BASE_ID }.flatMap { it.cells() }
    private fun key(x: Int, y: Int, z: Int) = ((x + 512).toLong() shl 20) or ((y + 512).toLong() shl 10) or (z + 512).toLong()
}
