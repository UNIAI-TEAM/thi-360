package vn.unicom.thi360.feature.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.UUID
import vn.unicom.thi360.R
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.Thi360TextButton
import vn.unicom.thi360.shell.routes.AppRoute
import vn.unicom.thi360.shell.routes.LocalAppNavigator

@Composable
fun AiFeedbackLink(
    outputId: String,
    modifier: Modifier = Modifier,
    onReport: ((String) -> Unit)? = null,
) {
    val colors = Thi360Theme.colors
    val navigator = LocalAppNavigator.current
    val label = stringResource(R.string.ai_reportLink)

    Thi360TextButton(
        onClick = {
            if (onReport != null) {
                onReport(outputId)
            } else {
                val sourceUuid = runCatching { UUID.fromString(outputId) }.getOrNull()
                navigator?.openSupport(AppRoute.SupportForm(category = "AI", source = sourceUuid))
            }
        },
        colors = ButtonDefaults.textButtonColors(contentColor = colors.primaryText),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(AiTestTags.REPORT_LINK),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AiIcons.Flag,
                contentDescription = null,
                tint = colors.primaryText,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.primaryText,
            )
        }
    }
}
