package vn.unicom.thi360.feature.result

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.UUID
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.AttemptAppealStatus
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.Thi360Button
import vn.unicom.thi360.core.ui.Thi360IconButton
import vn.unicom.thi360.core.ui.Thi360OutlinedButton

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResultAppealCard(
    appeal: AttemptAppealStatus,
    onOpenAppeal: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val locale = LocalAppLocale.current

    val openState = appeal.openCase?.state?.trim()?.uppercase()
    val lastAppeal = appeal.last
    val lastState = lastAppeal?.state?.trim()?.uppercase()

    val statusText: String? = when (openState) {
        "SUBMITTED" -> stringResource(R.string.result_appeal_statusSubmitted)
        "APPROVED" -> stringResource(R.string.result_appeal_statusApproved)
        else -> when (lastState) {
            "RESOLVED" -> {
                val before = lastAppeal.before
                val after = lastAppeal.after
                if (before != null && after != null) {
                    stringResource(
                        R.string.result_appeal_statusResolved,
                        ResultFormat.formatScore(before, locale),
                        ResultFormat.formatScore(after, locale),
                    )
                } else {
                    stringResource(R.string.result_appeal_statusResolvedNoScore)
                }
            }
            "REJECTED" -> {
                val reason = lastAppeal.rejectReason?.trim()?.takeIf { it.isNotEmpty() }
                if (reason != null) {
                    stringResource(R.string.result_appeal_statusRejected, reason)
                } else {
                    stringResource(R.string.result_appeal_statusRejectedNoReason)
                }
            }
            else -> null
        }
    }

    val statusColorsPair = when {
        openState == "SUBMITTED" -> statusColors.infoBg to statusColors.info
        openState == "APPROVED" -> statusColors.warningBg to statusColors.warning
        lastState == "RESOLVED" -> statusColors.successBg to statusColors.success
        lastState == "REJECTED" -> colors.dangerBg to colors.dangerText
        else -> colors.bgSubtle to colors.textSecondary
    }

    val canSubmit = appeal.canSubmit == true
    val windowText = if (canSubmit) {
        ResultFormat.formatDateTime(appeal.windowEndsAt)?.let { formatted ->
            stringResource(R.string.result_appeal_windowEndsAt, formatted)
        }
    } else {
        null
    }
    val remaining = appeal.remaining

    if (!canSubmit && statusText == null && remaining == null) return

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag(ResultTestTags.APPEAL_CARD),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.result_appeal_sectionTitle),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                    modifier = Modifier.semantics { heading() },
                )
                if (remaining != null) {
                    ResultPill(
                        text = stringResource(R.string.result_appeal_remaining, remaining),
                        containerColor = colors.bgSubtle,
                        contentColor = colors.textSecondary,
                        modifier = Modifier.testTag(ResultTestTags.APPEAL_REMAINING),
                    )
                }
            }

            if (statusText != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = statusColorsPair.first,
                    border = BorderStroke(1.dp, statusColorsPair.second.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {}
                        .testTag(ResultTestTags.APPEAL_STATUS),
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColorsPair.second,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }

            if (windowText != null) {
                Text(
                    text = windowText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    modifier = Modifier.testTag(ResultTestTags.APPEAL_WINDOW),
                )
            }

            if (canSubmit && onOpenAppeal != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Thi360OutlinedButton(
                        onClick = onOpenAppeal,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(ResultTestTags.APPEAL_BUTTON),
                    ) {
                        Text(text = stringResource(R.string.result_appeal_button))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppealBottomSheet(
    sheetState: AppealSheetState,
    onDismiss: () -> Unit,
    onRetryLoadItems: () -> Unit,
    onToggleItem: (UUID) -> Unit,
    onUpdateReason: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val isSubmitting by rememberUpdatedState(sheetState.isSubmitting)
    val modalState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> target != SheetValue.Hidden || !isSubmitting },
    )

    ModalBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        sheetState = modalState,
        sheetGesturesEnabled = !isSubmitting,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !isSubmitting),
        containerColor = colors.bgSurface,
        modifier = Modifier.testTag(ResultTestTags.APPEAL_SHEET),
    ) {
        AppealSheetContent(
            sheetState = sheetState,
            onDismiss = onDismiss,
            onRetryLoadItems = onRetryLoadItems,
            onToggleItem = onToggleItem,
            onUpdateReason = onUpdateReason,
            onSubmit = onSubmit,
        )
    }
}

@Composable
internal fun AppealSheetContent(
    sheetState: AppealSheetState,
    onDismiss: () -> Unit,
    onRetryLoadItems: () -> Unit,
    onToggleItem: (UUID) -> Unit,
    onUpdateReason: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val locale = LocalAppLocale.current
    val trimmedLength = sheetState.reason.trim().length

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.result_appeal_sheetTitle),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            Thi360IconButton(
                onClick = onDismiss,
                enabled = !sheetState.isSubmitting,
                modifier = Modifier
                    .size(48.dp)
                    .testTag(ResultTestTags.APPEAL_SHEET_CLOSE),
            ) {
                Icon(
                    imageVector = ResultIcons.Close,
                    contentDescription = stringResource(R.string.result_appeal_closeSheet),
                    tint = colors.textSecondary,
                )
            }
        }

        HorizontalDivider(color = colors.border)

        Text(
            text = stringResource(R.string.result_appeal_selectItemsLabel),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
        )

        when (val itemsLoad = sheetState.itemsState) {
            LoadState.Loading -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        color = colors.primaryFill,
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = stringResource(R.string.result_appeal_loadingItems),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted,
                    )
                }
            }

            LoadState.Empty -> {
                Text(
                    text = stringResource(R.string.result_appeal_noEligibleItems),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                )
            }

            is LoadState.Failed -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.result_appeal_loadItemsError),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.dangerText,
                    )
                    Thi360OutlinedButton(
                        onClick = onRetryLoadItems,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(text = stringResource(R.string.common_retry))
                    }
                }
            }

            is LoadState.Loaded -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsLoad.value.forEach { item ->
                        val checked = item.itemId in sheetState.selectedItemIds
                        val scoreLabel = if (item.earnedPoints != null && item.maxPoints != null) {
                            stringResource(
                                R.string.result_appeal_itemOptionScore,
                                item.displayNo,
                                ResultFormat.formatScore(item.earnedPoints, locale),
                                ResultFormat.formatScore(item.maxPoints, locale),
                            )
                        } else {
                            stringResource(R.string.result_preliminary_itemTitle, item.displayNo)
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (checked) colors.primaryContainer else colors.bgSubtle,
                            border = BorderStroke(
                                width = if (checked) 1.5.dp else 1.dp,
                                color = if (checked) colors.primaryFill else colors.border,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(
                                    enabled = !sheetState.isSubmitting,
                                    role = Role.Checkbox,
                                    onClick = { onToggleItem(item.itemId) },
                                )
                                .testTag(ResultTestTags.appealItemRow(item.displayNo)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = null,
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = colors.primaryFill,
                                        checkmarkColor = colors.onPrimary,
                                        uncheckedColor = colors.textSecondary,
                                    ),
                                )
                                Text(
                                    text = scoreLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                                    color = colors.text,
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.result_appeal_reasonLabel),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )
            OutlinedTextField(
                value = sheetState.reason,
                onValueChange = onUpdateReason,
                enabled = !sheetState.isSubmitting,
                placeholder = {
                    Text(
                        text = stringResource(R.string.result_appeal_reasonPlaceholder),
                        color = colors.textMuted,
                    )
                },
                minLines = 3,
                maxLines = 6,
                isError = sheetState.validationError == AppealValidationError.REASON_TOO_SHORT ||
                    sheetState.validationError == AppealValidationError.REASON_TOO_LONG,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.primaryFill,
                    unfocusedBorderColor = colors.borderStrong,
                    errorBorderColor = colors.dangerText,
                    focusedTextColor = colors.text,
                    unfocusedTextColor = colors.text,
                    cursorColor = colors.primaryFill,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(ResultTestTags.APPEAL_REASON_INPUT),
            )
            Text(
                text = stringResource(R.string.result_appeal_reasonCount, trimmedLength),
                style = MaterialTheme.typography.labelSmall,
                color = if (trimmedLength > ResultViewModel.APPEAL_REASON_MAX_LENGTH) {
                    colors.dangerText
                } else {
                    colors.textMuted
                },
            )
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = statusColors.warningBg,
            border = BorderStroke(1.dp, statusColors.warning.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.result_appeal_scoreMayChangeNote),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = statusColors.warning,
                )
                Text(
                    text = stringResource(R.string.result_appeal_anonymityNote),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        sheetState.validationError?.let { validationError ->
            Text(
                text = appealValidationMessage(validationError),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = colors.dangerText,
                modifier = Modifier
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(ResultTestTags.APPEAL_VALIDATION_ERROR),
            )
        }

        sheetState.submitError?.let { submitError ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.dangerBg,
                border = BorderStroke(1.dp, colors.dangerText.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                    .testTag(ResultTestTags.APPEAL_SUBMIT_ERROR),
            ) {
                Text(
                    text = appealSubmitErrorMessage(submitError),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.dangerText,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
        ) {
            Thi360Button(
                onClick = onSubmit,
                enabled = !sheetState.isSubmitting && sheetState.itemsState is LoadState.Loaded,
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primaryFill,
                    contentColor = colors.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(ResultTestTags.APPEAL_SUBMIT_BUTTON),
            ) {
                if (sheetState.isSubmitting) {
                    CircularProgressIndicator(
                        color = colors.onPrimary,
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(text = stringResource(R.string.result_appeal_submitting))
                } else {
                    Text(text = stringResource(R.string.result_appeal_submit))
                }
            }
        }
    }
}

@Composable
private fun appealValidationMessage(error: AppealValidationError): String = when (error) {
    AppealValidationError.NO_ITEMS_SELECTED -> stringResource(R.string.result_appeal_validation_noItems)
    AppealValidationError.REASON_TOO_SHORT -> stringResource(R.string.result_appeal_validation_reasonTooShort)
    AppealValidationError.REASON_TOO_LONG -> stringResource(R.string.result_appeal_validation_reasonTooLong)
}

@Composable
private fun appealSubmitErrorMessage(error: AppealSubmitError): String = when (error) {
    AppealSubmitError.WindowClosed -> stringResource(R.string.result_appeal_error_windowClosed)
    AppealSubmitError.LimitReached -> stringResource(R.string.result_appeal_error_limitReached)
    AppealSubmitError.AlreadyOpen -> stringResource(R.string.result_appeal_error_alreadyOpen)
    AppealSubmitError.NotAllowed -> stringResource(R.string.result_appeal_error_notAllowed)
    AppealSubmitError.ItemInvalid -> stringResource(R.string.result_appeal_error_itemInvalid)
    AppealSubmitError.ReasonInvalid -> stringResource(R.string.result_appeal_error_reasonInvalid)
    AppealSubmitError.Offline -> stringResource(R.string.result_appeal_error_offline)
    AppealSubmitError.Generic -> stringResource(R.string.result_appeal_error_generic)
}
