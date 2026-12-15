package vn.unicom.thi360.feature.account.avatar

import vn.unicom.thi360.feature.account.AvatarFocus

data class Overflow(
    val dx: Float,
    val dy: Float,
) {
    val canMoveX: Boolean get() = dx > 0f
    val canMoveY: Boolean get() = dy > 0f
    val canMoveAny: Boolean get() = canMoveX || canMoveY
}

enum class MoveDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

object PositionMath {
    const val ACCESSIBILITY_STEP: Double = 0.05

    fun overflow(
        imageWidth: Float,
        imageHeight: Float,
        frameWidth: Float,
        frameHeight: Float = frameWidth,
    ): Overflow = Overflow(0f, 0f)

    fun drag(
        current: AvatarFocus,
        deltaX: Float,
        deltaY: Float,
        overflow: Overflow,
    ): AvatarFocus = current

    fun step(
        current: AvatarFocus,
        direction: MoveDirection,
        overflow: Overflow,
        stepSize: Double = ACCESSIBILITY_STEP,
    ): AvatarFocus = current

    fun round3(focus: AvatarFocus): AvatarFocus = focus

    fun sameFocus(a: AvatarFocus?, b: AvatarFocus?): Boolean = false

    fun percent(value: Double): Int = 50
}
