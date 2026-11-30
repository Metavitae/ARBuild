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
}
