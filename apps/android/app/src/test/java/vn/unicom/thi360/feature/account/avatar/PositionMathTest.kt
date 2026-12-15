package vn.unicom.thi360.feature.account.avatar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.feature.account.AvatarFocus

class PositionMathTest {

    @Test
    fun portraitOverflowAllowsOnlyVerticalMovementAndDoesNotDriftX() {
        val overflow = PositionMath.overflow(imageWidth = 300f, imageHeight = 900f, frameWidth = 300f)
        assertEquals(0f, overflow.dx, 0.001f)
        assertEquals(600f, overflow.dy, 0.001f)
        assertFalse(overflow.canMoveX)
        assertTrue(overflow.canMoveY)

        val dragged = PositionMath.drag(
            current = AvatarFocus(0.5, 0.5),
            deltaX = 120f,
            deltaY = -150f,
            overflow = overflow,
        )
        assertEquals(0.5, dragged.x, 0.0001)
        assertEquals(0.75, dragged.y, 0.0001)
    }

    @Test
    fun landscapeOverflowAllowsOnlyHorizontalMovementAndClampsToUnitInterval() {
        val overflow = PositionMath.overflow(imageWidth = 900f, imageHeight = 300f, frameWidth = 300f)
        assertEquals(600f, overflow.dx, 0.001f)
        assertEquals(0f, overflow.dy, 0.001f)
        assertTrue(overflow.canMoveX)
        assertFalse(overflow.canMoveY)

        val draggedRightPastEdge = PositionMath.drag(
            current = AvatarFocus(0.2, 0.5),
            deltaX = 500f,
            deltaY = 90f,
            overflow = overflow,
        )
        assertEquals(0.0, draggedRightPastEdge.x, 0.0001)
        assertEquals(0.5, draggedRightPastEdge.y, 0.0001)

        val draggedLeftPastEdge = PositionMath.drag(
            current = AvatarFocus(0.8, 0.5),
            deltaX = -500f,
            deltaY = -90f,
            overflow = overflow,
        )
        assertEquals(1.0, draggedLeftPastEdge.x, 0.0001)
        assertEquals(0.5, draggedLeftPastEdge.y, 0.0001)
    }

    @Test
    fun squareImageHasZeroOverflowAndDragNeverProducesNaN() {
        val overflow = PositionMath.overflow(imageWidth = 512f, imageHeight = 512f, frameWidth = 300f)
        assertFalse(overflow.canMoveX)
        assertFalse(overflow.canMoveY)
        assertFalse(overflow.canMoveAny)

        val afterDrag = PositionMath.drag(AvatarFocus(0.5, 0.5), deltaX = 40f, deltaY = -40f, overflow = overflow)
        assertEquals(AvatarFocus(0.5, 0.5), afterDrag)
        assertFalse(afterDrag.x.isNaN())
        assertFalse(afterDrag.y.isNaN())
    }

    @Test
    fun subPixelOverflowBelowOnePixelIsTreatedAsZero() {
        val overflow = PositionMath.overflow(imageWidth = 300.4f, imageHeight = 300f, frameWidth = 300f)
        assertEquals(0f, overflow.dx, 0.001f)
        assertEquals(0f, overflow.dy, 0.001f)
        assertFalse(overflow.canMoveAny)
    }

    @Test
    fun accessibilityStepMovesImageInRequestedDirectionOnlyOnOverflowAxis() {
        val vertical = PositionMath.overflow(imageWidth = 300f, imageHeight = 600f, frameWidth = 300f)
        assertEquals(0.55, PositionMath.step(AvatarFocus.Center, MoveDirection.UP, vertical).y, 0.0001)
        assertEquals(0.45, PositionMath.step(AvatarFocus.Center, MoveDirection.DOWN, vertical).y, 0.0001)
        assertEquals(0.5, PositionMath.step(AvatarFocus.Center, MoveDirection.LEFT, vertical).x, 0.0001)
        assertEquals(0.5, PositionMath.step(AvatarFocus.Center, MoveDirection.RIGHT, vertical).x, 0.0001)

        val horizontal = PositionMath.overflow(imageWidth = 600f, imageHeight = 300f, frameWidth = 300f)
        assertEquals(0.55, PositionMath.step(AvatarFocus.Center, MoveDirection.LEFT, horizontal).x, 0.0001)
        assertEquals(0.45, PositionMath.step(AvatarFocus.Center, MoveDirection.RIGHT, horizontal).x, 0.0001)
        assertEquals(0.5, PositionMath.step(AvatarFocus.Center, MoveDirection.UP, horizontal).y, 0.0001)
        assertEquals(0.5, PositionMath.step(AvatarFocus.Center, MoveDirection.DOWN, horizontal).y, 0.0001)
    }

    @Test
    fun round3SameFocusAndPercentFollowSpecRules() {
        assertEquals(AvatarFocus(0.123, 0.877), PositionMath.round3(AvatarFocus(0.1234, 0.8766)))
        assertTrue(PositionMath.sameFocus(null, AvatarFocus(0.5, 0.5)))
        assertTrue(PositionMath.sameFocus(AvatarFocus(0.25, 0.75), AvatarFocus(0.2504, 0.7496)))
        assertFalse(PositionMath.sameFocus(AvatarFocus(0.25, 0.75), AvatarFocus(0.26, 0.75)))
        assertEquals(30, PositionMath.percent(0.3))
        assertEquals(100, PositionMath.percent(1.2))
        assertEquals(0, PositionMath.percent(-0.2))
    }

    @Test
    fun sameFocusDistinguishesAdjacentThousandths() {
        assertFalse(PositionMath.sameFocus(AvatarFocus(0.0, 0.5), AvatarFocus(0.001, 0.5)))
        assertFalse(PositionMath.sameFocus(AvatarFocus(0.5, 0.0), AvatarFocus(0.5, 0.001)))
        for (i in 0 until 1000) {
            val a = i / 1000.0
            val b = (i + 1) / 1000.0
            assertFalse("Adjacent thousandths $a and $b must not be treated as equal", PositionMath.sameFocus(AvatarFocus(a, 0.5), AvatarFocus(b, 0.5)))
        }
    }
}
