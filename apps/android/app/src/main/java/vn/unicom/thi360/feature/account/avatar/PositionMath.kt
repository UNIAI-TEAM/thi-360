package vn.unicom.thi360.feature.account.avatar

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round
import kotlin.math.roundToInt
import vn.unicom.thi360.feature.account.AvatarFocus

data class Overflow(
    val dx: Float,
    val dy: Float,
) {
    val canMoveX: Boolean get() = dx > 0f
    val canMoveY: Boolean get() = dy > 0f
    val canMoveAny: Boolean get() = canMoveX || canMoveY
}

data class CoverDrawRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

enum class MoveDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

object PositionMath {
    const val ACCESSIBILITY_STEP: Double = 0.05
    private const val MIN_OVERFLOW_PX: Float = 1f
    private const val FOCUS_EPSILON: Double = 0.001

    fun overflow(
        imageWidth: Float,
        imageHeight: Float,
        frameWidth: Float,
        frameHeight: Float = frameWidth,
    ): Overflow {
        if (imageWidth <= 0f || imageHeight <= 0f || frameWidth <= 0f || frameHeight <= 0f) {
            return Overflow(0f, 0f)
        }
        val scale = max(frameWidth / imageWidth, frameHeight / imageHeight)
        val rawDx = imageWidth * scale - frameWidth
        val rawDy = imageHeight * scale - frameHeight
        return Overflow(
            dx = if (rawDx < MIN_OVERFLOW_PX) 0f else rawDx,
            dy = if (rawDy < MIN_OVERFLOW_PX) 0f else rawDy,
        )
    }

    fun coverDrawRect(
        imageWidth: Float,
        imageHeight: Float,
        frameWidth: Float,
        frameHeight: Float = frameWidth,
        focus: AvatarFocus,
    ): CoverDrawRect {
        if (imageWidth <= 0f || imageHeight <= 0f || frameWidth <= 0f || frameHeight <= 0f) {
            return CoverDrawRect(0f, 0f, frameWidth.coerceAtLeast(0f), frameHeight.coerceAtLeast(0f))
        }
        val scale = max(frameWidth / imageWidth, frameHeight / imageHeight)
        val scaledW = imageWidth * scale
        val scaledH = imageHeight * scale
        val dx = (scaledW - frameWidth).coerceAtLeast(0f)
        val dy = (scaledH - frameHeight).coerceAtLeast(0f)
        val clampedX = focus.x.coerceIn(0.0, 1.0).toFloat()
        val clampedY = focus.y.coerceIn(0.0, 1.0).toFloat()
        return CoverDrawRect(
            left = -dx * clampedX,
            top = -dy * clampedY,
            width = scaledW,
            height = scaledH,
        )
    }

    fun drag(
        current: AvatarFocus,
        deltaX: Float,
        deltaY: Float,
        overflow: Overflow,
    ): AvatarFocus {
        val nextX = if (overflow.dx > 0f) {
            (current.x - deltaX / overflow.dx).coerceIn(0.0, 1.0)
        } else {
            current.x
        }
        val nextY = if (overflow.dy > 0f) {
            (current.y - deltaY / overflow.dy).coerceIn(0.0, 1.0)
        } else {
            current.y
        }
        return AvatarFocus(x = nextX, y = nextY)
    }

    fun step(
        current: AvatarFocus,
        direction: MoveDirection,
        overflow: Overflow,
        stepSize: Double = ACCESSIBILITY_STEP,
    ): AvatarFocus = when (direction) {
        MoveDirection.RIGHT -> if (overflow.canMoveX) {
            current.copy(x = (current.x - stepSize).coerceIn(0.0, 1.0))
        } else {
            current
        }
        MoveDirection.LEFT -> if (overflow.canMoveX) {
            current.copy(x = (current.x + stepSize).coerceIn(0.0, 1.0))
        } else {
            current
        }
        MoveDirection.DOWN -> if (overflow.canMoveY) {
            current.copy(y = (current.y - stepSize).coerceIn(0.0, 1.0))
        } else {
            current
        }
        MoveDirection.UP -> if (overflow.canMoveY) {
            current.copy(y = (current.y + stepSize).coerceIn(0.0, 1.0))
        } else {
            current
        }
    }

    fun round3(focus: AvatarFocus): AvatarFocus = AvatarFocus(
        x = round(focus.x.coerceIn(0.0, 1.0) * 1000.0) / 1000.0,
        y = round(focus.y.coerceIn(0.0, 1.0) * 1000.0) / 1000.0,
    )

    fun sameFocus(a: AvatarFocus?, b: AvatarFocus?): Boolean {
        val ra = round3(a ?: AvatarFocus.Center)
        val rb = round3(b ?: AvatarFocus.Center)
        return abs(ra.x - rb.x) <= FOCUS_EPSILON && abs(ra.y - rb.y) <= FOCUS_EPSILON
    }

    fun percent(value: Double): Int = (value.coerceIn(0.0, 1.0) * 100.0).roundToInt()
}
