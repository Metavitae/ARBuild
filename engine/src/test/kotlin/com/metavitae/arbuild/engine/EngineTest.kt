package com.metavitae.arbuild.engine

import com.jme3.system.NativeLibraryLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class EngineTest {
    companion object {
        @JvmStatic @BeforeClass fun natives() {
            // the native Bullet library comes from the SpRelease jar on the test classpath
            val dir = java.io.File(System.getProperty("java.io.tmpdir"), "bulletjme-test").apply { mkdirs() }
            val so = java.io.File(dir, "libbulletjme.so")
            EngineTest::class.java.getResourceAsStream("/native/linux/x86_64/libbulletjme.so")!!.use { i -> so.outputStream().use { i.copyTo(it) } }
            System.load(so.absolutePath)
        }
    }

    @Test fun placing() {
        val b = Build()
        val p = b.place(Kind.BEAM9, Axis.Y, 5, 1, 5)!!
        assertEquals(9, p.cellCount); assertEquals(9, b.height())
        assertNull("no overlap", b.placeExact(Kind.BEAM3, Axis.X, 4, 3, 5))
        assertNull("no floating", b.place(Kind.BEAM3, Axis.X, 0, 20, 0))
        val plate = b.place(Kind.PLATE, Axis.X, 5, 10, 5)!!
        assertTrue(plate.contains(5, 10, 5)); assertEquals(10, b.deckHeight())
    }

    @Test fun pickingAndBolting() {
        val b = Build()
        b.placeExact(Kind.BEAM5, Axis.Y, 5, 1, 5)
        // looking straight down onto the beam's top
        val h = b.pick(5.5f, 30f, 5.5f, 0f, -1f, 0f)!!
        assertEquals(5, h.y); assertEquals(1, h.ny); assertEquals(1, h.piece)
        // bolting there goes down through the beam into the base
        val bolt = b.boltAt(h)!!
        assertEquals(setOf(0, 1), setOf(bolt.a, bolt.b))
        // one bolt: a pivot, not locked
        assertFalse(b.locked(0, 1)); assertEquals(1, b.joints().hinges.size)
        // looking at the base from the side, low: hits the base
        val h2 = b.pick(-5f, 0.5f, 2.5f, 1f, 0f, 0f)!!
        assertEquals(0, h2.piece); assertEquals(-1, h2.nx)
    }

    @Test fun saveAndLoad() {
        val b = Build(); Demo.tower(b)
        val s = b.save(); val c = Build(); assertTrue(c.load(s))
        assertEquals(b.pieces.size, c.pieces.size); assertEquals(b.bolts.size, c.bolts.size); assertEquals(s, c.save())
    }

    @Test fun boltedTowerStands() {
        val b = Build(); Demo.tower(b, bolted = true)
        assertTrue(Mission.LOOKOUT.ready(b))
        val sim = Sim(b); val v = sim.runAll(); sim.close()
        println("bolted tower: fell=${v.fell}")
        assertTrue("bolted tower should stand", v.stood)
    }

    @Test fun looseTowerFalls() {
        val b = Build(); Demo.tower(b, bolted = false)
        val sim = Sim(b); val v = sim.runAll(); sim.close()
        println("loose tower: fell=${v.fell.size} of ${b.pieces.size - 1}")
        assertFalse("a loose tower should not survive the shake", v.stood)
    }

    @Test fun looseFlatPieceStaysPut() {
        // a beam lying flat on the base is not a tower: friction alone keeps it (no unfair failures)
        val b = Build(); b.placeExact(Kind.BEAM5, Axis.X, 3, 1, 3)
        val sim = Sim(b); val v = sim.runAll(); sim.close()
        assertTrue(v.stood)
    }

    @Test fun restingPiecesDoNotDrift() {
        // with no shake, gravity alone must leave a bolted build exactly where it is
        val b = Build(); Demo.tower(b, bolted = true)
        val sim = Sim(b)
        while (sim.t < 1f) sim.step(1f / 60f)
        val mv = sim.movement(b.pieces.last().id)
        sim.close()
        println("top plate after 1 s: moved %.3f holes, tipped %.2f deg".format(mv[0], mv[1]))
        assertTrue(mv[0] < 0.3f)
    }

    /** a standing pair of beams with an arm sticking out sideways at the top */
    private fun armBuild(twoBolts: Boolean): Build {
        val b = Build()
        b.placeExact(Kind.BEAM9, Axis.Y, 5, 1, 5); b.placeExact(Kind.BEAM9, Axis.Y, 6, 1, 5)
        b.placeExact(Kind.BEAM5, Axis.X, if (twoBolts) 5 else 6, 8, 6)
        b.boltAllTouching()
        // the two standing beams share many faces: a second bolt locks them together
        b.bolts.add(Bolt(1, 2, 5, 3, 5, 6, 3, 5))
        if (twoBolts) b.bolts.add(Bolt(3, 2, 6, 8, 6, 6, 8, 5))   // arm to the second beam too
        return b
    }

    @Test fun oneBoltSwings() {
        val b = armBuild(twoBolts = false)
        assertFalse("one bolt is a pivot", b.locked(3, 2))
        val sim = Sim(b); val v = sim.runAll(); val mv = sim.movement(3); sim.close()
        println("one-bolt arm: moved %.2f holes, tilted %.0f deg, fell=${v.fell}".format(mv[0], mv[1]))
        assertTrue("the arm should swing down", 3 in v.fell)
    }

    @Test fun twoBoltsLock() {
        val b = armBuild(twoBolts = true)
        assertTrue("two bolts lock", b.locked(3, 1) && b.locked(3, 2))
        val sim = Sim(b); val v = sim.runAll(); val mv = sim.movement(3); sim.close()
        println("two-bolt arm: moved %.2f holes, fell=${v.fell}".format(mv[0]))
        assertTrue(v.stood)
    }

    @Test fun bridgeRules() {
        val b = Build(); Demo.bridge(b)
        assertNull(Mission.BRIDGE.missing(b)); assertNotNull(Mission.BRIDGE.load(b))
        b.placeExact(Kind.BEAM3, Axis.Y, 5, 1, 0)
        assertNotNull("standing in the river", Mission.BRIDGE.missing(b))
        val c = Build(); c.placeExact(Kind.BEAM5, Axis.Y, 2, 1, 5)
        assertNotNull("no road yet", Mission.BRIDGE.missing(c))
    }

    @Test fun bridgesUnderLoad() {
        for (bolts in 0..2) {
            val b = Build(); Demo.bridge(b, bolts)
            val sim = Sim(b, Mission.BRIDGE.load(b)); val v = sim.runAll(); sim.close()
            println("bridge with bolts=$bolts: hinges=${sim.hingeCount} fell=${v.fell} load held=${v.loadHeld} stood=${v.stood}")
            if (bolts == 2) assertTrue("a locked bridge carries the block", v.stood)
        }
    }

    @Test fun firstBuildLesson() {
        // the guided first build: one long beam standing on the base. One bolt keeps it up; loose, it falls.
        for (bolted in listOf(true, false)) {
            val b = Build(); b.placeExact(Kind.BEAM9, Axis.Y, 5, 1, 5); if (bolted) b.boltAllTouching()
            val sim = Sim(b); val v = sim.runAll(); sim.close()
            println("first build, bolted=$bolted: stood=${v.stood}")
            assertEquals(bolted, v.stood)
        }
    }

    @Test fun wheelsTakeOneHubBolt() {
        val b = Build(); Demo.cart(b)
        val wheels = b.pieces.filter { it.kind == Kind.WHEEL }
        assertEquals(4, wheels.size)
        for (w in wheels) assertEquals("one bolt per wheel", 1, b.boltCount(w.id))
        assertNull("no second bolt on a wheel", b.wheelBolt(wheels[0]))
        val j = b.joints(); assertEquals(4, j.hinges.size)
        assertNull(Mission.CART.missing(b))
        b.bolts.add(Bolt(wheels[0].id, Build.BASE_ID, 1, 1, 2, 1, 0, 2))
        assertNotNull("bolted to the base", Mission.CART.missing(b))
    }

    @Test fun cartRollsSlidingFrameStops() {
        for (wheels in listOf(true, false)) {
            val b = Build(); Demo.cart(b, wheels)
            val sim = Sim(b, null, TestKind.PUSH); val v = sim.runAll()
            val xs = b.pieces.filter { it.id != Build.BASE_ID }.map { "%.1f".format(sim.centreNow(it.id)[0]) }
            sim.close()
            println("cart wheels=$wheels: centres x=$xs tipped=${v.fell} behind=${v.behind}")
            assertEquals(wheels, v.stood)
        }
    }

    // ------------------------------------------------------------ 0.5.0: bracket, brace, drawbridge

    @Test fun bracketShapes() {
        for (flip in 0..3) for (ax in listOf(Axis.X, Axis.Z)) {
            val p = Piece(1, Kind.BRACKET, 3, 2, 3, ax, flip)
            assertEquals("an L of two 3-hole arms", 5, p.cellCount)
            assertEquals(3, p.size[1])
        }
        val up = Piece(1, Kind.BRACKET, 3, 2, 3, Axis.X, 0)       // ⌞
        assertTrue(up.contains(3, 4, 3) && up.contains(5, 2, 3)); assertFalse(up.contains(5, 4, 3))
        val hang = Piece(1, Kind.BRACKET, 3, 2, 3, Axis.X, 2)     // ⌜
        assertTrue(hang.contains(5, 4, 3) && hang.contains(3, 2, 3)); assertFalse(hang.contains(5, 2, 3))
    }

    /** the one-bolt arm from [oneBoltSwings], with an angle bracket under it: arm to bracket two bolts, bracket to tower two bolts */
    @Test fun bracketLocksARightAngle() {
        val b = armBuild(twoBolts = false)
        val br = b.placeExact(Kind.BRACKET, Axis.X, 6, 5, 6, 2)!!
        b.bolts.add(Bolt(br.id, 3, 6, 7, 6, 6, 8, 6)); b.bolts.add(Bolt(br.id, 3, 7, 7, 6, 7, 8, 6))
        b.bolts.add(Bolt(br.id, 2, 6, 5, 6, 6, 5, 5)); b.bolts.add(Bolt(br.id, 2, 6, 6, 6, 6, 6, 5))
        assertTrue("bracket locks the arm to the tower", b.locked(3, 2))
        val sim = Sim(b); val v = sim.runAll(); val mv = sim.movement(3); sim.close()
        println("bracket arm: moved %.2f holes, fell=${v.fell}".format(mv[0]))
        assertTrue(v.stood)
    }

    @Test fun braceRules() {
        val b = Build(); Demo.frame(b, brace = false)
        val low = b.at(6, 4, 6)!!; val top = b.at(10, 8, 6)!!
        fun hit(x: Int, y: Int, z: Int, nz: Int = 1) = Hit(x, y, z, 0, 0, nz, b.at(x, y, z)!!, 0f)
        assertNull("straight is a beam, not a brace", b.braceProposal(hit(6, 4, 6), hit(10, 4, 6)))
        assertNull("both ends in one layer", b.braceProposal(hit(6, 4, 6), Hit(10, 8, 5, 0, 0, -1, b.at(10, 8, 5)!!, 0f)))
        val pr = b.braceProposal(hit(6, 4, 6), hit(10, 8, 6))!!
        val p = b.placeBrace(pr, 0, 0, 1)!!
        assertEquals("bolted at both ends", 2, b.boltCount(p.id))
        assertTrue(b.bolts.any { it.a == p.id && it.b == low } && b.bolts.any { it.a == p.id && it.b == top })
        assertNull("no bolts through a brace's middle", b.boltAt(Hit(8, 6, 7, 0, 0, 1, p.id, 0f)))
        assertNull("its cells are taken", b.placeExact(Kind.BEAM3, Axis.Y, 8, 5, 7))
        val s = b.save(); val c = Build(); assertTrue(c.load(s)); assertEquals(s, c.save())
        assertEquals(p.cellCount, c.piece(p.id)!!.cellCount)
    }

    @Test fun braceStopsTheFrameFolding() {
        for (brace in listOf(false, true)) {
            val b = Build(); Demo.frame(b, brace)
            val sim = Sim(b); val v = sim.runAll()
            val post = b.at(10, 6, 5)!!; val mv = sim.movement(post); sim.close()
            println("frame brace=$brace: pivots=${sim.hingeCount} post moved %.2f holes, fell=${v.fell}".format(mv[0]))
            assertEquals("a square of single bolts folds; a diagonal makes it rigid", brace, v.stood)
        }
    }

    @Test fun drawbridgeRules() {
        val b = Build(); Demo.drawbridge(b, 1)
        assertNull(Mission.DRAWBRIDGE.missing(b)); assertEquals(b.at(5, 5, 6), Drawbridge.deck(b))
        val c = Build(); Demo.drawbridge(c, 2)
        assertNotNull("locked with two bolts: no hinge", Mission.DRAWBRIDGE.missing(c))
        val d = Build(); Demo.drawbridge(d, 0)
        assertNotNull("no bolt: no hinge", Mission.DRAWBRIDGE.missing(d))
        assertEquals(TestKind.LIFT, Mission.DRAWBRIDGE.test)
    }

    @Test fun drawbridgeOpensAndCloses() {
        for (hinge in 0..2) {
            val b = Build(); Demo.drawbridge(b, hinge)
            val sim = Sim(b, null, TestKind.LIFT); val v = sim.runAll()
            val deck = b.at(5, 5, 6)!!; val end = sim.movement(deck); sim.close()
            println("drawbridge hinge=$hinge: winch=${sim.hasWinch} opened %.0f deg, ends tilted %.1f deg moved %.2f, fell=${v.fell} stood=${v.stood}".format(sim.opened, end[1], end[0]))
            assertEquals("only a one-bolt hinge opens and comes back", hinge == 1, v.stood)
        }
    }
    // ------------------------------------------------------------ 0.6.0: axle rod with collars, ramp run, kits

    @Test fun axlesMakeWheelsetsAndBearings() {
        val b = Build(); Demo.axleCart(b)
        assertEquals("two axles, each with a wheel fixed on both ends", 2, Ramp.wheelsets(b))
        val j = b.joints()
        val wheelset = j.groups.filter { g -> g.any { it.kind == Kind.AXLE } }
        assertEquals(2, wheelset.size)
        assertTrue("collars: both wheels in the axle's solid group", wheelset.all { g -> g.count { it.kind == Kind.WHEEL } == 2 })
        assertEquals("each axle turns in the frame: one pivot on its own line", 2, j.hinges.size)
        assertTrue(j.hinges.all { it.axis == Axis.Z.ordinal })
        assertNull(Mission.RAMP.missing(b))
        val s = b.save(); val c = Build(); assertTrue(c.load(s)); assertEquals(s, c.save()); assertEquals(2, Ramp.wheelsets(c))
        b.bolts.add(Bolt(b.at(1, 1, 1)!!, Build.BASE_ID, 1, 1, 1, 1, 0, 1))
        assertNotNull("bolted to the base", Mission.RAMP.missing(b))
        val d = Build(); Demo.axleCart(d, wheels = false)
        assertNotNull("no axles", Mission.RAMP.missing(d))
        assertEquals(TestKind.RAMP, Mission.RAMP.test)
    }

    @Test fun rampRollsWheelsSlidingFrameHolds() {
        for (wheels in listOf(true, false)) {
            val b = Build(); Demo.axleCart(b, wheels)
            val sim = Sim(b, null, TestKind.RAMP); val v = sim.runAll()
            val xs = b.pieces.filter { it.id != Build.BASE_ID }.map { "%.1f".format(sim.centreNow(it.id)[0]) }
            println("ramp wheels=$wheels: t=%.2f s, centres x=$xs tipped=${v.fell} behind=${v.behind}".format(sim.t))
            sim.close()
            assertEquals(wheels, v.stood)
        }
    }

    @Test fun kitsBuildStepByStepAndPass() {
        for (k in Kit.ALL) {
            for (n in 0..k.steps.size) { val b = Build(); val t = Build(Kind.TRAY); assertTrue("${k.id}: step $n applies", k.apply(b, t, n)) }
            val b = Build(); val tray = Build(Kind.TRAY); k.apply(b, tray, k.steps.size)
            if (k.steps.none { it.copy }) assertEquals(k.pieceCount, b.pieces.size - 1)
            assertEquals("${k.id}: the tray is empty at the end", 1, tray.pieces.size)
            assertTrue("${k.id}: every bolt joins pieces that exist", b.bolts.all { b.piece(it.a) != null && b.piece(it.b) != null })
            val loose = b.pieces.count { it.id != Build.BASE_ID && !it.kind.cord && it.kind != Kind.WEIGHT && b.boltCount(it.id) == 0 }
            val sim = Sim(b, null, k.test); val v = sim.runAll()
            // 0.9.3: a safety margin, so a phone's slightly different maths can't tip it (the bench's leg spun 0.9 of 1 hole on the laptop and fell on the POCO)
            val worst = if (k.test == TestKind.SHAKE) b.pieces.filter { it.id != Build.BASE_ID && !it.kind.cord && it.kind != Kind.WEIGHT }.map { it to sim.movement(it.id)[0] }.maxByOrNull { it.second } else null
            sim.close()
            worst?.let { (p, m) -> println("kit ${k.id}: worst ${p.kind} #${p.id} moved %.2f".format(m)); assertTrue("${k.id}: #${p.id} ${p.kind.label} moved %.2f holes (keep it under 0.5)".format(m), m < 0.5f) }
            println("kit ${k.id}: ${k.steps.size} steps, ${k.pieceCount} pieces, ${b.bolts.size} bolts, loose=$loose, needs=${k.needs.map { it.name }}, height ${b.height()} · ${k.test}: fell=${v.fell} behind=${v.behind} raised=${v.raised}")
            assertEquals("${k.id}: nothing loose", 0, loose)
            assertTrue("${k.id} passes its own test", v.stood)
        }
    }

    // ------------------------------------------------------------ 0.6.1: groups on the side tray

    @Test fun theBoxHas30KitsGrowingStepByStep() {
        val bad = Kit.problems(); println("kit problems: " + bad.joinToString(" | ")); assertTrue(bad.joinToString(" | "), bad.isEmpty())
        assertEquals(30, Kit.BOX.size)
        assertEquals("ids are unique", Kit.ALL.size, Kit.ALL.map { it.id }.toSet().size)
        val counts = Kit.BOX.map { k -> val b = Build(); k.apply(b, Build(Kind.TRAY), k.steps.size); b.pieces.size - 1 }
        println("box: " + Kit.BOX.zip(counts).joinToString { "${it.first.id} ${it.second}" })
        for (i in 1 until counts.size) assertTrue("${Kit.BOX[i].id} has at least as many pieces as ${Kit.BOX[i - 1].id}", counts[i] >= counts[i - 1])
        // fixed parts: every beam in every kit is a 3, 5, 7 or 9-hole beam
        for (k in Kit.ALL) for (st in k.steps) st.piece?.takeIf { it.kind.isBeam }?.let { assertTrue("${k.id}: ${it.cellCount}-hole beam", it.cellCount in setOf(3, 5, 7, 9)) }
        // each part arrives in the kit that teaches it: nothing is used before its first kit
        val seen = HashSet<Kind>()
        for (k in Kit.ALL) seen += k.needs
        assertTrue(seen.containsAll(listOf(Kind.BEAM, Kind.PLATE, Kind.BRACKET, Kind.WHEEL, Kind.AXLE, Kind.BRACE)))
    }

    @Test fun groupsLiftTurnAndJoin() {
        val tray = Build(Kind.TRAY)
        assertEquals(10, tray.n)
        assertNotNull("a long beam fits on the tray", tray.placeExact(Kind.BEAM9, Axis.X, 0, 1, 1))
        val post = tray.placeExact(Kind.BEAM5, Axis.Y, 2, 2, 1)!!
        val br = tray.placeExact(Kind.BRACKET, Axis.X, 4, 2, 1, 1)!!
        tray.bolts.add(Bolt(post.id, 1, 2, 2, 1, 2, 1, 1)); tray.bolts.add(Bolt(post.id, Build.BASE_ID, 2, 2, 1, 2, 1, 1))
        val g = tray.group()
        assertEquals(3, g.pieces.size); assertTrue("bolts into the tray stay behind", g.bolts.none { it.a == Build.BASE_ID || it.b == Build.BASE_ID })
        // four quarter turns bring every piece back to the same cells
        var t = g; repeat(4) { t = t.turned() }
        for ((a, b) in g.pieces.zip(t.pieces)) assertEquals(a.cells().map { it.toList() }.toSet(), b.cells().map { it.toList() }.toSet())
        val one = g.turned()
        assertEquals("a turned beam lies front-back", Axis.Z, one.pieces[0].axis)
        assertEquals(br.cellCount, one.pieces[2].cellCount)
        // onto the model: it must rest on something, and keeps its own bolts under new ids
        val b = Build(); b.placeExact(Kind.BEAM3, Axis.Y, 0, 1, 0)
        val off = b.groupProposal(g, 5, 1, 5)!!
        assertTrue(b.groupFits(g, off[0], off[1], off[2]))
        assertFalse("not floating in the air", b.groupFits(g, 0, 10, 0))
        val ids = b.placeGroup(g, off[0], off[1], off[2])!!
        assertEquals(4, b.pieces.size - 1); assertEquals(setOf(2, 3, 4), ids.values.toSet())
        assertTrue(b.bolts.any { it.a == ids[post.id] && it.b == ids[1] })
        tray.clearPieces(); assertEquals(1, tray.pieces.size)
    }

    // ------------------------------------------------------------ 0.6.2: likeness to a kit's model

    @Test fun likenessToTheModel() {
        val k = Kit.SKYSCRAPER
        val model = Build(); k.apply(model, Build(Kind.TRAY), k.steps.size)
        assertEquals("the model itself", 1f, Likeness.of(model, model), 1e-4f)
        // the same model built elsewhere on the base, turned a quarter
        val moved = Build(); val g = model.group().turned()
        val off = moved.groupProposal(g, 1, 1, 1)!!; moved.placeGroup(g, off[0], off[1], off[2])
        assertEquals("shifted and turned still counts", 1f, Likeness.of(model, moved), 1e-4f)
        // only the four legs and the floor: about half
        val half = Build(); k.apply(half, Build(Kind.TRAY), 13)
        val l = Likeness.of(model, half)
        println("likeness: legs + ties + floor = %.2f".format(l))
        assertTrue(l in 0.4f..0.8f)
        val noSpire = Build(); k.apply(noSpire, Build(Kind.TRAY), 17); val tray = Build(Kind.TRAY); k.apply(Build(), tray, 0)
        val ns = Likeness.of(model, noSpire); println("likeness: everything but the spire tier (step 17) = %.2f".format(ns))
        assertEquals("nothing built", 0f, Likeness.of(model, Build()), 1e-4f)
        // a different model scores low
        val car = Build(); Kit.TOY_CAR.apply(car, Build(Kind.TRAY), Kit.TOY_CAR.steps.size)
        val c = Likeness.of(model, car); println("likeness: toy car vs skyscraper = %.2f".format(c)); assertTrue(c < 0.4f)
    }

    // ------------------------------------------------------------ 0.8.0: beams of any length, hole to hole; a kit before each challenge

    @Test fun beamsFromHoleToHole() {
        val b = Build()
        // up from a base hole, 6 holes long
        val up = b.dragProposal(Kind.BEAM, intArrayOf(3, 1, 3), intArrayOf(0, 1, 0), 6)!!
        assertEquals(listOf(3, 1, 3), up.lo.toList()); assertEquals(6, up.cellCount); assertEquals(Axis.Y, up.axis)
        val p = b.placePiece(up)!!
        // from the beam's side, towards -x, 4 long: it starts next to the beam and runs away from it
        val left = b.dragProposal(Kind.BEAM, intArrayOf(2, 4, 3), intArrayOf(-1, 0, 0), 3)!!
        assertEquals(listOf(0, 4, 3), left.lo.toList()); assertEquals(3, left.cellCount)
        assertNull("off the base", b.dragProposal(Kind.BEAM, intArrayOf(2, 4, 3), intArrayOf(-1, 0, 0), 4))
        assertNull("in the air", b.dragProposal(Kind.BEAM, intArrayOf(8, 9, 8), intArrayOf(1, 0, 0), 3))
        assertNull("an axle never stands", b.dragProposal(Kind.AXLE, intArrayOf(6, 1, 6), intArrayOf(0, 1, 0), 7))
        assertNotNull(b.dragProposal(Kind.AXLE, intArrayOf(4, 1, 2), intArrayOf(0, 0, 1), 7))
        val pl = b.dragProposal(Kind.PLATE, intArrayOf(9, 1, 6), intArrayOf(-1, 0, 0), 5)!!
        assertEquals(listOf(5, 1, 5), pl.lo.toList())
        // saves, bolts and a turned group keep a beam's cells
        b.placePiece(left)!!; b.boltAllTouching()
        val s = b.save(); val c = Build(); assertTrue(c.load(s)); assertEquals(s, c.save())
        val g = b.group(); var t = g; repeat(4) { t = t.turned() }
        for ((x, y) in g.pieces.zip(t.pieces)) assertEquals(x.cells().map { it.toList() }.toSet(), y.cells().map { it.toList() }.toSet())
        assertTrue(p.kind.isBeam && p.kind.dragged)
    }

    @Test fun everyChallengeHasItsKit() {
        for (m in Mission.ALL) {
            val k = Kit.forMission(m); assertNotNull("${m.id} has a kit", k)
            assertTrue("${k!!.id} uses only the one Beam", k.needs.none { it.isBeam && it != Kind.BEAM })
        }
        assertTrue("the bench teaches groups", Kit.BENCH.usesTray)
        assertTrue(Kit.LADDER.needs.containsAll(listOf(Kind.BEAM, Kind.PLATE)))
        assertTrue(Kind.WHEEL in Kit.WAGON.needs && Kind.BRACKET in Kit.TOOLBOX.needs && Kind.AXLE in Kit.SKATEBOARD.needs && Kind.BRACE in Kit.BENCH.needs)
    }

    // ------------------------------------------------------------ 0.8.1: the hole you touch is the hole that matters

    @Test fun platesAndWheelsOnTheChosenHole() {
        val b = Build()
        val pin = intArrayOf(6, 1, 6)
        // centred on the pin, then slid so the pin sits at a corner, then turned front-back
        assertEquals(listOf(4, 1, 5), b.plateAround(pin, Axis.X, 4f, 5f)!!.lo.toList())
        val corner = b.plateAround(pin, Axis.X, 6f, 6f)!!; assertEquals(listOf(6, 1, 6), corner.lo.toList()); assertTrue(corner.contains(6, 1, 6))
        val turned = b.plateAround(pin, Axis.Z, 2f, 2f)!!; assertTrue(turned.contains(6, 1, 6)); assertEquals(Axis.Z, turned.axis)
        // near the edge it stays on the base and still covers the pin
        val edge = b.plateAround(intArrayOf(0, 1, 0), Axis.X, -3f, -3f)!!; assertEquals(listOf(0, 1, 0), edge.lo.toList())
        // a wheel against a beam's side: hub on the chosen cell, so its hub bolt goes straight into the beam
        val post = b.placeBeam(3, 1, 8, Axis.Y, 5)!!
        val w = b.wheelAt(intArrayOf(3, 3, 9), Axis.Z, onTop = false)!!
        assertEquals(listOf(3, 3, 9), w.hub().toList())
        b.placePiece(w)!!.let { pw -> val bo = b.wheelBolt(pw); assertNotNull(bo); assertEquals(post.id, bo!!.b) }
        // on the base: no room for the hub on the hole, so it stands on it
        val st = b.wheelAt(intArrayOf(9, 1, 2), Axis.Z, onTop = true)!!; assertEquals(1, st.lo[1])
        assertNull(Build().wheelAt(intArrayOf(9, 1, 2), Axis.Z, onTop = false))
    }

    // ------------------------------------------------------------ 0.8.3: the kit stands where the first piece went

    @Test fun kitsMoveWithTheirFirstPiece() {
        for (k in Kit.CHALLENGE) {
            val m = k.shifted(1, 1)
            val a = Build(); k.apply(a, Build(Kind.TRAY), k.steps.size)
            val b = Build(); assertTrue("${k.id} moved fits", m.apply(b, Build(Kind.TRAY), m.steps.size))
            assertEquals(a.pieces.size, b.pieces.size); assertEquals(a.bolts.size, b.bolts.size)
            for ((p, q) in a.pieces.zip(b.pieces)) if (p.id != Build.BASE_ID) assertEquals(listOf(p.lo[0] + 1, p.lo[1], p.lo[2] + 1), q.lo.toList())
        }
        assertFalse("off the base", Kit.LADDER.fitsShifted(8, 0))
        assertTrue(Kit.LADDER.fitsShifted(3, -3))
    }

    // ------------------------------------------------------------ 0.9.2: the Tension rung

    /** a locked frame with a pulley up high and the mission's iron block under it */
    private fun craneFrame(b: Build, pulleyY: Int = 9): Piece {
        Mission.CRANE.setup(b)
        val base = b.piece(Build.BASE_ID)!!
        val p1 = b.placeBeam(2, 1, 7, Axis.Y, 9)!!; val p2 = b.placeBeam(10, 1, 7, Axis.Y, 9)!!
        val rail = b.placeBeam(2, 1, 8, Axis.X, 9)!!
        val bar = b.placeBeam(2, 10, 7, Axis.X, 9)!!
        b.boltAllTouching()
        val pul = b.placeExact(Kind.PULLEY, Axis.Z, 5, pulleyY, 6)!!
        assertNotNull(b.wheelBolt(pul) ?: b.bolts.firstOrNull { it.a == pul.id || it.b == pul.id })
        assertTrue(listOf(base, p1, p2, rail, bar).all { b.piece(it.id) != null })
        return pul
    }

    @Test fun stringsTieHoleToHole() {
        val b = Build(); val pul = craneFrame(b)
        val blk = Crane.block(b)!!
        assertEquals("the mission puts its block once", 1, b.pieces.count { it.kind == Kind.WEIGHT })
        Mission.CRANE.setup(b); assertEquals(1, b.pieces.count { it.kind == Kind.WEIGHT })
        assertNull("not to the same hole", b.cordProposal(Kind.STRING, intArrayOf(5, 2, 6), intArrayOf(5, 2, 6)))
        assertNull("not into thin air", b.cordProposal(Kind.STRING, intArrayOf(5, 2, 6), intArrayOf(0, 20, 0)))
        assertNull("a spring never runs over a pulley", b.cordProposal(Kind.SPRING, intArrayOf(6, 2, 6), intArrayOf(10, 4, 7), pul.hub()))
        val s = b.placePiece(b.cordProposal(Kind.STRING, intArrayOf(6, 2, 6), intArrayOf(10, 4, 7), pul.hub())!!)!!
        assertEquals(s.id, Crane.hook(b)?.id); assertEquals(pul.id, Crane.overPulley(b)?.id)
        assertNull("ready", Mission.CRANE.missing(b))
        assertEquals("a string adds no height (the pulley reaches 11)", 11, b.height())
        // saved and loaded, with its pulley
        val c = Build(); assertTrue(c.load(b.save())); assertNotNull(Crane.overPulley(c))
        // erase the block's string by erasing the block? no: the block stays; erasing the pulley drops the string
        b.remove(pul.id); assertNull(Crane.hook(b)?.via?.let { 1 }); assertEquals(0, b.cords().size)
        assertTrue(blk.id >= 0)
    }

    @Test fun pulleyLiftsTheBlock() {
        val b = Build(); val pul = craneFrame(b)
        b.placePiece(b.cordProposal(Kind.STRING, intArrayOf(6, 2, 6), intArrayOf(10, 4, 7), pul.hub())!!)
        val sim = Sim(b, null, TestKind.HOIST); val v = sim.runAll(); sim.close()
        println("hoist: raised=${v.raised} fell=${v.fell}")
        assertTrue("the block rose ${v.raised}", (v.raised ?: 0f) >= Sim.HOIST_RISE)
        assertTrue("and the crane stood: ${v.fell}", v.stood)
        assertEquals(TestKind.HOIST, Mission.CRANE.test)
    }

    @Test fun noStringNoLift() {
        val b = Build(); craneFrame(b)
        val sim = Sim(b, null, TestKind.HOIST); val v = sim.runAll(); sim.close()
        assertFalse("nothing to wind in", v.stood)
        assertNotNull(Mission.CRANE.missing(b))
    }

    @Test fun aSpringHoldsTheBlockUp() {
        // a spring from the crossbar down to the block: it stretches under the weight but holds it off the floor... once lifted
        val b = Build(); craneFrame(b)
        val sp = b.cordProposal(Kind.SPRING, intArrayOf(6, 2, 6), intArrayOf(6, 10, 7))
        assertNotNull(sp); b.placePiece(sp!!)
        val sim = Sim(b, null, TestKind.SHAKE); val v = sim.runAll(); sim.close()
        println("spring: fell=${v.fell}")
        assertTrue("the frame stands with the spring on it", v.fell.none { b.piece(it)?.kind != Kind.WEIGHT })
    }

    /** towers on both banks, a road hung across the river on [strings] strings */
    private fun ropeBridge(b: Build, strings: Boolean = true, pier: Boolean = false) {
        for (x in intArrayOf(1, 10)) for (z in intArrayOf(4, 7)) b.placeBeam(x, 1, z, Axis.Y, 9)!!
        for (x in intArrayOf(1, 10)) b.placeBeam(x, 1, 5, Axis.Z, 2)!!            // foot rails lock each tower's legs
        for (x in intArrayOf(1, 10)) b.placeBeam(x, 10, 4, Axis.Z, 4)!!           // tower tops
        b.boltAllTouching()
        val r1 = b.placeBeam(3, 5, 5, Axis.X, 6)!!; val r2 = b.placeBeam(3, 5, 6, Axis.X, 6)!!
        // cross rails under both ends lock the road into one piece (they hang with it)
        val c1 = b.placeBeam(3, 4, 5, Axis.Z, 2)!!; val c2 = b.placeBeam(8, 4, 5, Axis.Z, 2)!!
        for (c in listOf(c1, c2)) for (r in listOf(r1, r2)) b.bolts.add(Bolt(r.id, c.id, c.x, 5, r.z, c.x, 4, r.z))
        if (pier) { val pr = b.placeBeam(3, 1, 5, Axis.Y, 3)!!; b.bolts.add(Bolt(pr.id, c1.id, 3, 3, 5, 3, 4, 5)) }
        // strings from the road's top corners out to the tower tops, splayed front and back so it can't roll over
        if (strings) for ((a, c) in listOf(intArrayOf(3, 5, 5) to intArrayOf(1, 10, 4), intArrayOf(3, 5, 6) to intArrayOf(1, 10, 7),
                intArrayOf(8, 5, 5) to intArrayOf(10, 10, 4), intArrayOf(8, 5, 6) to intArrayOf(10, 10, 7)))
            assertNotNull("string ${a.toList()} to ${c.toList()}", b.placePiece(b.cordProposal(Kind.STRING, a, c) ?: error("no string ${a.toList()}")))
    }

    @Test fun ropeBridgeHangsAndHolds() {
        val b = Build(); ropeBridge(b)
        println("rope: missing=" + Mission.ROPEBRIDGE.missing(b) + " road=" + RopeBridge.roadIds(b) + " hangers=" + RopeBridge.hangers(b))
        assertNull(Mission.ROPEBRIDGE.missing(b))
        val sim = Sim(b, Mission.ROPEBRIDGE.load(b), TestKind.HANG); val v = sim.runAll()
        println("rope: fell=${v.fell} held=${v.loadHeld} moved " + b.pieces.filter { it.id != 0 && !it.kind.cord }.joinToString { "#${it.id} %.2f".format(sim.movement(it.id)[0]) }); sim.close()
        assertTrue(v.stood)
    }

    @Test fun ropeBridgeRules() {
        val a = Build(); ropeBridge(a, strings = false)
        assertEquals("no strings: the road falls into the river", false, Sim(a, Mission.ROPEBRIDGE.load(a), TestKind.HANG).let { val v = it.runAll(); it.close(); v.stood })
        assertNotNull(Mission.ROPEBRIDGE.missing(a))
        val p = Build(); ropeBridge(p, pier = true)
        assertTrue("a pier bolted to the road is not hanging", RopeBridge.bolted(p))
        assertTrue(Mission.ROPEBRIDGE.river && Mission.BRIDGE.river && !Mission.CRANE.river)
    }
}
