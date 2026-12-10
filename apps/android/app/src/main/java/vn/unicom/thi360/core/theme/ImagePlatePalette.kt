package vn.unicom.thi360.core.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class ImagePlateColors(
    val onDarkSurface: Color,
    val onLightSurface: Color,
)

object ImagePlatePalette {
    val Default = ImagePlateColors(
        onDarkSurface = Color(0xFFFFFFFF),
        onLightSurface = Color(0xFF1F2328),
    )
}
