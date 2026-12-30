package cn.xm1221.abadoned_greatwork.casting.circles

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AmbitPolygonShapeTest {

    @Test
    fun `rectangle computes exact inclusive area, volume, and NBT round-trip`() {
        val anchors = listOf(
            BlockPos(0, 64, 0),
            BlockPos(3, 64, 0),
            BlockPos(3, 66, 2),
            BlockPos(0, 65, 2),
        )
        val res = AmbitPolygonShape.computeAndValidate(anchors, budgetVolume = 100L)
        assertTrue(res is AmbitPolygonShape.ValidationResult.Valid)
        val shape = (res as AmbitPolygonShape.ValidationResult.Valid).shape
        assertEquals(12L, shape.areaBlocks) // 4 x 3 blocks inclusive
        assertEquals(3, shape.height)       // y in [64, 66]
        assertEquals(36L, shape.volumeBlocks)

        assertTrue(shape.contains(Vec3(0.5, 64.5, 0.5)))
        assertTrue(shape.contains(Vec3(3.5, 66.5, 2.5)))
        assertFalse(shape.contains(Vec3(4.5, 65.5, 1.5)))
        assertFalse(shape.contains(Vec3(1.5, 67.5, 1.5)))

        val reloaded = AmbitPolygonShape.fromNbt(shape.toNbt())
        assertNotNull(reloaded)
        assertEquals(shape.areaBlocks, reloaded!!.areaBlocks)
        assertEquals(shape.volumeBlocks, reloaded.volumeBlocks)
        assertTrue(reloaded.contains(Vec3(2.5, 65.5, 1.5)))
    }

    @Test
    fun `concave C-shape excludes inner notch and respects budget cap`() {
        // 5x5 outer square with a 3x3 notch cut out of the east side
        val anchors = listOf(
            BlockPos(0, 10, 0),
            BlockPos(4, 10, 0),
            BlockPos(4, 10, 1),
            BlockPos(1, 10, 1),
            BlockPos(1, 10, 3),
            BlockPos(4, 10, 3),
            BlockPos(4, 10, 4),
            BlockPos(0, 10, 4),
        )
        val ok = AmbitPolygonShape.computeAndValidate(anchors, budgetVolume = 50L)
        assertTrue(ok is AmbitPolygonShape.ValidationResult.Valid)
        val shape = (ok as AmbitPolygonShape.ValidationResult.Valid).shape
        assertTrue(shape.contains(Vec3(0.5, 10.5, 2.5)))  // spine of the C
        assertFalse(shape.contains(Vec3(3.5, 10.5, 2.5))) // inside open notch

        val over = AmbitPolygonShape.computeAndValidate(anchors, budgetVolume = shape.volumeBlocks - 1L)
        assertTrue(over is AmbitPolygonShape.ValidationResult.OverBudget)
    }

    @Test
    fun `fewer than 3 anchors returns Empty or TooFewAnchors`() {
        assertTrue(AmbitPolygonShape.computeAndValidate(emptyList(), 100L) is AmbitPolygonShape.ValidationResult.Empty)
        val two = AmbitPolygonShape.computeAndValidate(listOf(BlockPos(0, 0, 0), BlockPos(2, 0, 0)), 100L)
        assertTrue(two is AmbitPolygonShape.ValidationResult.TooFewAnchors)
        assertEquals(2, (two as AmbitPolygonShape.ValidationResult.TooFewAnchors).count)
    }
}
