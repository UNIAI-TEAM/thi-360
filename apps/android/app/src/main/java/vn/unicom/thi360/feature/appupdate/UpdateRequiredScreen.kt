package vn.unicom.thi360.feature.appupdate

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import vn.unicom.thi360.R

@Composable
fun UpdateRequiredScreen(
    onUpdateClick: () -> Unit,
    onResumeClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(AppUpdateTestTags.REQUIRED_SCREEN),
    ) {
        Text(
            text = stringResource(R.string.app_update_required_title),
            modifier = Modifier.testTag(AppUpdateTestTags.REQUIRED_TITLE),
        )
        Text(
            text = stringResource(R.string.app_update_required_body),
            modifier = Modifier.testTag(AppUpdateTestTags.REQUIRED_BODY),
        )
        Button(
            onClick = onUpdateClick,
            modifier = Modifier.testTag(AppUpdateTestTags.REQUIRED_UPDATE_BUTTON),
        ) {
            Text(text = stringResource(R.string.app_update_action_update))
        }
        TextButton(
            onClick = onResumeClick,
            modifier = Modifier.testTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON),
        ) {
            Text(text = stringResource(R.string.app_update_action_resume))
        }
    }
}
