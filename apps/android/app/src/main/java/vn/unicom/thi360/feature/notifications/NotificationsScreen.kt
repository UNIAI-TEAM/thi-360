package vn.unicom.thi360.feature.notifications

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.LoadStateView
import vn.unicom.thi360.core.ui.LocalShellWidth
import vn.unicom.thi360.core.ui.ShellWidth
import vn.unicom.thi360.core.ui.Thi360IconButton
import vn.unicom.thi360.core.ui.Thi360OutlinedButton
import vn.unicom.thi360.core.ui.Thi360TextButton
import vn.unicom.thi360.feature.login.LoginIcons
import vn.unicom.thi360.feature.result.ResultFormat
import vn.unicom.thi360.feature.result.ResultIcons

@Composable
fun NotificationsScreen(
    uiState: NotificationBellState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onMarkAllRead: () -> Unit,
    onNotificationClick: (NotificationItem) -> Unit,
    modifier: Modifier = Modifier,
    unavailableMessage: String? = null,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val shellWidth = LocalShellWidth.current
    val horizontalPadding = when (shellWidth) {
        ShellWidth.Narrow -> 16.dp
        ShellWidth.Wide -> 24.dp
        ShellWidth.TwoColumn -> 28.dp
    }
    val errorTitle = stringResource(R.string.notifications_errorTitle)
    val errorDescription = stringResource(R.string.notifications_errorDescription)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPage)
            .testTag(NotificationTestTags.SCREEN),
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
                            .testTag(NotificationTestTags.BACK_BUTTON),
                    ) {
                        Icon(
                            imageVector = ResultIcons.ArrowBack,
                            contentDescription = stringResource(R.string.notifications_back),
                            tint = colors.text,
                        )
                    }
                    Text(
                        text = stringResource(R.string.notifications_pageTitle),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    if (uiState.hasUnread) {
                        Thi360TextButton(
                            onClick = onMarkAllRead,
                            enabled = !uiState.isMarkingAllRead,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(NotificationTestTags.MARK_ALL_READ_BUTTON),
                        ) {
                            Text(
                                text = stringResource(R.string.notifications_markAllRead),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.primaryText,
                            )
                        }
                    }
                }
                HorizontalDivider(color = colors.border)
            }
        }

        if (!unavailableMessage.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = statusColors.warningBg,
                    border = BorderStroke(1.dp, statusColors.warning.copy(alpha = 0.3f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 760.dp)
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                        .testTag(NotificationTestTags.UNAVAILABLE_BANNER),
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
                            text = unavailableMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = statusColors.warning,
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            when (val load = uiState.listState) {
                LoadState.Loading -> {
                    val loadingLabel = stringResource(R.string.notifications_loading)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .semantics { contentDescription = loadingLabel }
                            .testTag(NotificationTestTags.LOADING),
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

                LoadState.Empty -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp)
                            .testTag(NotificationTestTags.EMPTY),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = colors.bgSurface,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.widthIn(max = 420.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = NotificationIcons.Bell,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(32.dp),
                                )
                                Text(
                                    text = stringResource(R.string.notifications_emptyTitle),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.text,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = stringResource(R.string.notifications_emptyDescription),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textMuted,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }

                is LoadState.Failed -> {
                    LoadStateView(
                        state = load,
                        onRetry = onRetry,
                        emptyContent = {},
                        customErrorTitle = { failed ->
                            if (failed.kind == LoadFailureKind.Offline) null else errorTitle
                        },
                        customErrorDescription = { failed ->
                            if (failed.kind == LoadFailureKind.Offline) null else errorDescription
                        },
                        content = {},
                    )
                }

                is LoadState.Loaded -> {
                    val data = load.value
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 760.dp)
                            .testTag(NotificationTestTags.LIST),
                        contentPadding = PaddingValues(
                            horizontal = horizontalPadding,
                            vertical = 16.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(data.items, key = { it.id.toString() }) { notification ->
                            NotificationItemCard(
                                notification = notification,
                                onClick = { onNotificationClick(notification) },
                            )
                        }
                        if (data.hasMore) {
                            item(key = "load_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Thi360OutlinedButton(
                                        onClick = onLoadMore,
                                        enabled = !uiState.isLoadingMore,
                                        shape = RoundedCornerShape(24.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag(NotificationTestTags.LOAD_MORE_BUTTON),
                                    ) {
                                        if (uiState.isLoadingMore) {
                                            CircularProgressIndicator(
                                                color = colors.primaryFill,
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                            )
                                            Spacer(modifier = Modifier.size(8.dp))
                                        }
                                        Text(text = stringResource(R.string.notifications_loadMore))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationItemCard(
    notification: NotificationItem,
    onClick: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val locale = LocalAppLocale.current
    val isUnread = notification.readAt == null
    val title: String
    val body: String
    when (notification) {
        is NotificationItem.Announcement -> {
            title = notification.title
            body = notification.body
        }
        is NotificationItem.System -> {
            val parsed = NotificationFormat.parsePayload(notification)
            val examName = parsed.examName ?: stringResource(R.string.notifications_defaultExamName)
            title = when (notification.kind) {
                NotificationItem.SystemKind.ESSAY_GRADED ->
                    stringResource(R.string.notifications_essayGraded_title)
                NotificationItem.SystemKind.ESSAY_REGRADED -> if (parsed.isAppeal) {
                    stringResource(R.string.notifications_essayRegraded_appealTitle)
                } else {
                    stringResource(R.string.notifications_essayRegraded_title)
                }
                NotificationItem.SystemKind.APPEAL_APPROVED ->
                    stringResource(R.string.notifications_appealApproved_title)
                NotificationItem.SystemKind.APPEAL_REJECTED ->
                    stringResource(R.string.notifications_appealRejected_title)
            }
            body = when (notification.kind) {
                NotificationItem.SystemKind.ESSAY_GRADED -> {
                    val score = parsed.score
                    val scaleMax = parsed.scaleMax
                    if (score != null && scaleMax != null) {
                        stringResource(
                            R.string.notifications_essayGraded_body,
                            examName,
                            ResultFormat.formatScore(score, locale),
                            ResultFormat.formatScore(scaleMax, locale),
                        )
                    } else {
                        stringResource(R.string.notifications_essayGraded_bodyNoScore, examName)
                    }
                }
                NotificationItem.SystemKind.ESSAY_REGRADED -> {
                    val before = parsed.before
                    val after = parsed.after
                    val scaleMax = parsed.scaleMax
                    when {
                        before != null && after != null && scaleMax != null -> stringResource(
                            R.string.notifications_essayRegraded_bodyWithScale,
                            examName,
                            ResultFormat.formatScore(before, locale),
                            ResultFormat.formatScore(after, locale),
                            ResultFormat.formatScore(scaleMax, locale),
                        )
                        before != null && after != null -> stringResource(
                            R.string.notifications_essayRegraded_body,
                            examName,
                            ResultFormat.formatScore(before, locale),
                            ResultFormat.formatScore(after, locale),
                        )
                        else -> stringResource(R.string.notifications_essayRegraded_bodyNoScore, examName)
                    }
                }
                NotificationItem.SystemKind.APPEAL_APPROVED -> {
                    if (parsed.itemNumbers.isNotEmpty()) {
                        stringResource(
                            R.string.notifications_appealApproved_body,
                            examName,
                            parsed.itemNumbers.joinToString(", "),
                        )
                    } else {
                        stringResource(R.string.notifications_appealApproved_bodyNoItems, examName)
                    }
                }
                NotificationItem.SystemKind.APPEAL_REJECTED -> {
                    if (parsed.rejectReason != null) {
                        stringResource(
                            R.string.notifications_appealRejected_body,
                            examName,
                            parsed.rejectReason,
                        )
                    } else {
                        stringResource(R.string.notifications_appealRejected_bodyNoReason, examName)
                    }
                }
            }
        }
        is NotificationItem.Unknown -> {
            title = stringResource(R.string.unknown_notification_message)
            body = ""
        }
    }

    val timestampText = ResultFormat.formatDateTime(notification.createdAt)
    val cardId = notification.id.toString()

    if (notification is NotificationItem.Announcement) {
        AnnouncementItemCard(
            notification = notification,
            timestampText = timestampText,
            onClick = onClick,
        )
        return
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isUnread) colors.primaryContainer.copy(alpha = 0.35f) else colors.bgSurface,
        border = BorderStroke(
            width = if (isUnread) 1.5.dp else 1.dp,
            color = if (isUnread) colors.primaryFill.copy(alpha = 0.5f) else colors.border,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(NotificationTestTags.itemCard(cardId)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (isUnread) {
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(colors.primaryFill)
                        .testTag(NotificationTestTags.unreadDot(cardId)),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isUnread) FontWeight.Bold else FontWeight.SemiBold,
                    color = colors.text,
                )
                if (body.isNotEmpty()) {
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
                if (!timestampText.isNullOrBlank()) {
                    Text(
                        text = timestampText,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnnouncementItemCard(
    notification: NotificationItem.Announcement,
    timestampText: String?,
    onClick: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val isUnread = notification.readAt == null
    val cardId = notification.id.toString()

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isUnread) colors.primaryContainer.copy(alpha = 0.35f) else colors.bgSurface,
        border = BorderStroke(
            width = if (isUnread) 1.5.dp else 1.dp,
            color = if (isUnread) colors.primaryFill.copy(alpha = 0.5f) else colors.border,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(NotificationTestTags.itemCard(cardId)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.primaryContainer,
                    modifier = Modifier.testTag(NotificationTestTags.announcementBadge(cardId)),
                ) {
                    Text(
                        text = stringResource(R.string.notifications_announcement_badge),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primaryText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                if (isUnread) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(colors.primaryFill)
                            .testTag(NotificationTestTags.unreadDot(cardId)),
                    )
                }
            }
            Text(
                text = notification.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isUnread) FontWeight.Bold else FontWeight.SemiBold,
                color = colors.text,
            )
            Text(
                text = notification.body,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!timestampText.isNullOrBlank()) {
                    Text(
                        text = timestampText,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
                if (isUnread) {
                    Text(
                        text = stringResource(R.string.notifications_unread),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }
        }
    }
}
