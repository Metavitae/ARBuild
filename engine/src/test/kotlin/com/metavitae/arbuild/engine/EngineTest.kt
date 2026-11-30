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
        assertEquals(1, b.groups().count { g -> g.any { it.id == 1 } && g.any { it.id == 0 } })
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
}
