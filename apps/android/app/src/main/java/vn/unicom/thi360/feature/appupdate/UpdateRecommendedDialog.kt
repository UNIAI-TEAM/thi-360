package vn.unicom.thi360.feature.appupdate

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.Thi360Button
import vn.unicom.thi360.core.ui.Thi360TextButton

@Composable
fun UpdateRecommendedDialog(
    onUpdateClick: () -> Unit,
    onLaterClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors

    AlertDialog(
        onDismissRequest = onLaterClick,
        containerColor = colors.bgSurface,
        shape = RoundedCornerShape(28.dp),
        modifier = modifier.testTag(AppUpdateTestTags.RECOMMENDED_DIALOG),
        title = {
            Text(
                text = stringResource(R.string.app_update_recommended_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
                modifier = Modifier
                    .semantics { heading() }
                    .testTag(AppUpdateTestTags.RECOMMENDED_TITLE),
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.app_update_recommended_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.testTag(AppUpdateTestTags.RECOMMENDED_BODY),
                )
            }
        },
        confirmButton = {
            Thi360Button(
                onClick = onUpdateClick,
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primaryFill,
                    contentColor = colors.onPrimary,
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(AppUpdateTestTags.RECOMMENDED_UPDATE_BUTTON),
            ) {
                Text(
                    text = stringResource(R.string.app_update_action_update),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
            }
        },
        dismissButton = {
            Thi360TextButton(
                onClick = onLaterClick,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(AppUpdateTestTags.RECOMMENDED_LATER_BUTTON),
            ) {
                Text(
                    text = stringResource(R.string.app_update_action_later),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primaryText,
                    textAlign = TextAlign.Center,
                )
            }
        },
    )
}
