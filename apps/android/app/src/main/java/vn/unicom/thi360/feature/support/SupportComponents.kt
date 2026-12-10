package vn.unicom.thi360.feature.support

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import vn.unicom.thi360.R
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.Thi360Button
import vn.unicom.thi360.core.ui.Thi360IconButton
import vn.unicom.thi360.core.ui.Thi360OutlinedButton
import vn.unicom.thi360.core.ui.thi360DialogEnter
import vn.unicom.thi360.feature.login.LoginIcons

internal object SupportIcons {
    val Copy: ImageVector by lazy {
        ImageVector.Builder(
            name = "SupportCopy",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(9f, 9f)
                horizontalLineTo(19f)
                verticalLineTo(19f)
                horizontalLineTo(9f)
                close()
                moveTo(5f, 15f)
                horizontalLineTo(4f)
                verticalLineTo(5f)
                horizontalLineTo(14f)
                verticalLineTo(6f)
            }
        }.build()
    }
}

@Composable
internal fun SupportStatusChip(
    label: String,
    tone: SupportStatusTone,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val status = Thi360Theme.statusColors
    val (bg, fg) = when (tone) {
        SupportStatusTone.SUCCESS -> status.successBg to status.success
        SupportStatusTone.INFO -> status.infoBg to status.info
        SupportStatusTone.DANGER -> colors.dangerBg to colors.dangerText
        SupportStatusTone.NEUTRAL -> colors.bgSubtle to colors.textMuted
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun SupportCodeCopyRow(
    code: String,
    modifier: Modifier = Modifier,
    onCopied: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val colors = Thi360Theme.colors
    val status = Thi360Theme.statusColors
    var copied by remember(code) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500L)
            copied = false
        }
    }

    val copyLabel = stringResource(R.string.support_copy_code, code)
    val copiedLabel = stringResource(R.string.support_copied_code)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = code,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontFeatureSettings = "tnum",
            ),
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Thi360IconButton(
            onClick = {
                val manager = context.getSystemService(ClipboardManager::class.java)
                manager?.setPrimaryClip(ClipData.newPlainText("support_code", code))
                copied = true
                onCopied?.invoke()
            },
            modifier = Modifier
                .size(36.dp)
                .semantics {
                    contentDescription = if (copied) copiedLabel else copyLabel
                    if (copied) liveRegion = LiveRegionMode.Polite
                },
        ) {
            Icon(
                imageVector = if (copied) LoginIcons.Check else SupportIcons.Copy,
                contentDescription = null,
                tint = if (copied) status.success else colors.textMuted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun SupportDiscardDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.thi360DialogEnter(),
        containerColor = colors.bgSurface,
        title = {
            Text(
                text = stringResource(R.string.support_discard_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.text,
            )
        },
        text = {
            Text(
                text = stringResource(R.string.support_discard_description),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
            )
        },
        confirmButton = {
            Thi360Button(
                onClick = onConfirm,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = statusColors.dangerSolid,
                    contentColor = statusColors.onDanger,
                ),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = stringResource(R.string.support_discard_confirm))
            }
        },
        dismissButton = {
            Thi360OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, colors.borderStrong),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = stringResource(R.string.support_stay))
            }
        },
    )
}
