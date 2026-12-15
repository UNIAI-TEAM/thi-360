package vn.unicom.thi360.feature.notifications

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.AnnouncementNotificationLink
import vn.unicom.thi360.core.push.PushIcons
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LocalShellWidth
import vn.unicom.thi360.core.ui.ShellWidth
import vn.unicom.thi360.core.ui.Thi360Button
import vn.unicom.thi360.core.ui.Thi360IconButton
import vn.unicom.thi360.core.ui.Thi360OutlinedButton
import vn.unicom.thi360.feature.login.LoginIcons
import vn.unicom.thi360.feature.result.ResultFormat
import vn.unicom.thi360.feature.result.ResultIcons

@Immutable
sealed interface AnnouncementDetailUiState {
    data object Loading : AnnouncementDetailUiState
    data object Error : AnnouncementDetailUiState
    data class Loaded(
        val announcement: NotificationItem.Announcement,
        val browserOpenFailed: Boolean = false,
    ) : AnnouncementDetailUiState
}

@Composable
fun AnnouncementDetailScreen(
    uiState: AnnouncementDetailUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onViewExamClick: (AnnouncementNotificationLink) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val shellWidth = LocalShellWidth.current
    val horizontalPadding = when (shellWidth) {
        ShellWidth.Narrow -> 16.dp
        ShellWidth.Wide -> 24.dp
        ShellWidth.TwoColumn -> 28.dp
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPage)
            .testTag(NotificationTestTags.DETAIL_SCREEN),
    ) {
        Surface(
            color = colors.bgSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Thi360IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag(NotificationTestTags.DETAIL_BACK_BUTTON),
                    ) {
                        Icon(
                            imageVector = ResultIcons.ArrowBack,
                            contentDescription = stringResource(R.string.notifications_back),
                            tint = colors.text,
                        )
                    }
                    Text(
                        text = stringResource(R.string.notifications_detail_pageTitle),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                }
                HorizontalDivider(color = colors.border)
            }
        }

        when (uiState) {
            AnnouncementDetailUiState.Loading -> {
                val loadingLabel = stringResource(R.string.notifications_detail_loading)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .semantics { contentDescription = loadingLabel }
                        .testTag(NotificationTestTags.DETAIL_LOADING),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = colors.primaryFill)
                        Text(
                            text = loadingLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted,
                        )
                    }
                }
            }

            AnnouncementDetailUiState.Error -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPadding, vertical = 20.dp)
                        .testTag(NotificationTestTags.DETAIL_ERROR),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.bgSurface,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.dangerBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Icon(
                                        imageVector = LoginIcons.AlertCircle,
                                        contentDescription = null,
                                        tint = colors.dangerText,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = stringResource(R.string.notifications_errorTitle),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.dangerText,
                                        )
                                        Text(
                                            text = stringResource(R.string.notifications_errorDescription),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.text,
                                        )
                                    }
                                }
                            }
                            Thi360OutlinedButton(
                                onClick = onRetry,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag(NotificationTestTags.DETAIL_RETRY_BUTTON),
                            ) {
                                Text(text = stringResource(R.string.notifications_detail_retry))
                            }
                        }
                    }
                }
            }

            is AnnouncementDetailUiState.Loaded -> {
                val item = uiState.announcement
                val timestampText = ResultFormat.formatDateTime(item.createdAt)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 760.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = horizontalPadding, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (uiState.browserOpenFailed) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = statusColors.warningBg,
                                border = BorderStroke(1.dp, statusColors.warning.copy(alpha = 0.3f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                                    .testTag(NotificationTestTags.DETAIL_BROWSER_ERROR),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = LoginIcons.AlertCircle,
                                        contentDescription = null,
                                        tint = statusColors.warning,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.notifications_detail_openBrowserError),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = statusColors.warning,
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = colors.bgSurface,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = colors.primaryContainer,
                                    modifier = Modifier.testTag(NotificationTestTags.DETAIL_BADGE),
                                ) {
                                    Text(
                                        text = stringResource(R.string.notifications_announcement_badge),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.primaryText,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                    )
                                }

                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.text,
                                    modifier = Modifier.testTag(NotificationTestTags.DETAIL_TITLE),
                                )

                                if (!timestampText.isNullOrBlank()) {
                                    Text(
                                        text = timestampText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.textMuted,
                                        modifier = Modifier.testTag(NotificationTestTags.DETAIL_TIMESTAMP),
                                    )
                                }

                                HorizontalDivider(color = colors.border)

                                Text(
                                    text = item.body,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = colors.text,
                                    modifier = Modifier.testTag(NotificationTestTags.DETAIL_BODY),
                                )

                                item.link?.let { link ->
                                    val linkedName = when (link.type) {
                                        AnnouncementNotificationLink.Type.EXAM ->
                                            stringResource(R.string.notifications_detail_linkedExam, link.code)
                                        AnnouncementNotificationLink.Type.BUNDLE ->
                                            stringResource(R.string.notifications_detail_linkedBundle, link.code)
                                        AnnouncementNotificationLink.Type.UNKNOWN_DEFAULT_OPEN_API ->
                                            stringResource(R.string.unknown_update_app_to_view)
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = colors.bgSubtle,
                                        border = BorderStroke(1.dp, colors.border),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag(NotificationTestTags.DETAIL_LINK_CARD),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = colors.primaryContainer,
                                                modifier = Modifier.size(36.dp),
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = PushIcons.BookOpen,
                                                        contentDescription = null,
                                                        tint = colors.primaryText,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = stringResource(R.string.notifications_detail_opensInBrowser),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.textMuted,
                                                )
                                                Text(
                                                    text = linkedName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.text,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item.link?.takeIf { it.type != AnnouncementNotificationLink.Type.UNKNOWN_DEFAULT_OPEN_API }?.let { link ->
                    val viewExamLabel = stringResource(R.string.notifications_detail_viewExam)
                    Surface(
                        color = colors.bgSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column {
                            HorizontalDivider(color = colors.border)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = horizontalPadding, vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Thi360Button(
                                    onClick = { onViewExamClick(link) },
                                    shape = RoundedCornerShape(24.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.primaryFill,
                                        contentColor = colors.onPrimary,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 760.dp)
                                        .heightIn(min = 48.dp)
                                        .semantics { contentDescription = viewExamLabel }
                                        .testTag(NotificationTestTags.DETAIL_VIEW_EXAM_BUTTON),
                                ) {
                                    Text(
                                        text = viewExamLabel,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = PushIcons.ExternalLink,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
