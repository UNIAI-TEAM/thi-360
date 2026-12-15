package vn.unicom.thi360.feature.account.avatar

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

internal object AvatarEditorIcons {
    private val stroke = SolidColor(Color.Black)

    val Move: ImageVector by lazy {
        ImageVector.Builder(
            name = "AvatarMove",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 2f)
                verticalLineTo(22f)
                moveTo(2f, 12f)
                horizontalLineTo(22f)
                moveTo(12f, 2f)
                lineTo(9f, 5f)
                moveTo(12f, 2f)
                lineTo(15f, 5f)
                moveTo(12f, 22f)
                lineTo(9f, 19f)
                moveTo(12f, 22f)
                lineTo(15f, 19f)
                moveTo(2f, 12f)
                lineTo(5f, 9f)
                moveTo(2f, 12f)
                lineTo(5f, 15f)
                moveTo(22f, 12f)
                lineTo(19f, 9f)
                moveTo(22f, 12f)
                lineTo(19f, 15f)
            }
        }.build()
    }

    val Center: ImageVector by lazy {
        ImageVector.Builder(
            name = "AvatarCenter",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(15f, 12f)
                arcTo(3f, 3f, 0f, true, true, 9f, 12f)
                arcTo(3f, 3f, 0f, true, true, 15f, 12f)
                moveTo(12f, 2f)
                verticalLineTo(6f)
                moveTo(12f, 18f)
                verticalLineTo(22f)
                moveTo(2f, 12f)
                horizontalLineTo(6f)
                moveTo(18f, 12f)
                horizontalLineTo(22f)
            }
        }.build()
    }

    val InfoCircle: ImageVector by lazy {
        ImageVector.Builder(
            name = "AvatarInfoCircle",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(21f, 12f)
                arcTo(9f, 9f, 0f, true, true, 3f, 12f)
                arcTo(9f, 9f, 0f, true, true, 21f, 12f)
                moveTo(12f, 16f)
                verticalLineTo(11f)
                moveTo(12f, 8f)
                horizontalLineTo(12.01f)
            }
        }.build()
    }
}
