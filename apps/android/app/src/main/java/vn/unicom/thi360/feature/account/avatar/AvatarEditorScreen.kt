package vn.unicom.thi360.feature.account.avatar

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import kotlin.math.roundToInt
import vn.unicom.thi360.R
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.Thi360Button as Button
import vn.unicom.thi360.core.ui.Thi360OutlinedButton as OutlinedButton
import vn.unicom.thi360.core.ui.Thi360TextButton as TextButton
import vn.unicom.thi360.feature.account.AvatarFocus
import vn.unicom.thi360.feature.account.ProfileErrorAlertBanner
import vn.unicom.thi360.feature.password.RecoveryTopBar

private const val DEFAULT_STAGE_REFERENCE_PX = 360f

@Composable
internal fun AvatarEditorScreen(
    sourceBitmap: ImageBitmap,
    focus: AvatarFocus,
    saveState: SaveState,
    onDrag: (Float, Float, Overflow) -> Unit,
    onMoveAction: (MoveDirection, Overflow) -> Unit,
    onCenter: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onRetryReconcile: () -> Unit,
    modifier: Modifier = Modifier,
    systemInsets: WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
) {
    val colors = Thi360Theme.colors
    val isDark = Thi360Theme.themeMode == ThemeMode.DARK
    val view = LocalView.current
    SideEffect {
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window
        if (dialogWindow != null && !view.isInEditMode) {
            val controller = WindowCompat.getInsetsController(dialogWindow, view)
            val useLightBars = !isDark
            controller.isAppearanceLightStatusBars = useLightBars
            controller.isAppearanceLightNavigationBars = useLightBars
        }
    }
    val isSaving = saveState is SaveState.Saving
    val isUnknown = saveState is SaveState.Unknown
    val inlineError = (saveState as? SaveState.Idle)?.inlineError

    BackHandler(enabled = true) {
        if (!isSaving) {
            onCancel()
        }
    }

    var stageSize by remember { mutableStateOf(IntSize.Zero) }
    val referenceSide = if (stageSize.width > 0) stageSize.width.toFloat() else DEFAULT_STAGE_REFERENCE_PX
    val overflow = remember(sourceBitmap.width, sourceBitmap.height, referenceSide) {
        PositionMath.overflow(
            imageWidth = sourceBitmap.width.toFloat(),
            imageHeight = sourceBitmap.height.toFloat(),
            frameWidth = referenceSide,
            frameHeight = referenceSide,
        )
    }

    val stageBg = if (isDark) colors.bgSubtle else colors.text
    val scrimColor = if (isDark) colors.bgPage.copy(alpha = 0.65f) else colors.text.copy(alpha = 0.55f)
    val ringColor = if (isDark) colors.text else colors.bgSurface
    val hintBg = if (isDark) colors.bgPage.copy(alpha = 0.80f) else colors.text.copy(alpha = 0.72f)
    val hintFg = if (isDark) colors.text else colors.bgSurface

    val descriptionText = when {
        isSaving -> stringResource(R.string.account_profile_avatar_editorDescriptionSaving)
        !overflow.canMoveAny -> stringResource(R.string.account_profile_avatar_editorDescriptionFit)
        else -> stringResource(R.string.account_profile_avatar_editorDescription)
    }
    val frameLabel = stringResource(R.string.account_profile_avatar_editorFrameLabel)
    val positionValue = stringResource(
        R.string.account_profile_avatar_editorPositionValue,
        PositionMath.percent(focus.x),
        PositionMath.percent(focus.y),
    )
    val actionUpLabel = stringResource(R.string.account_profile_avatar_editorActionUp)
    val actionDownLabel = stringResource(R.string.account_profile_avatar_editorActionDown)
    val actionLeftLabel = stringResource(R.string.account_profile_avatar_editorActionLeft)
    val actionRightLabel = stringResource(R.string.account_profile_avatar_editorActionRight)
    val saveLabel = stringResource(R.string.account_profile_avatar_editorSave)

    val stageContentDescription = when {
        isSaving -> "$frameLabel. $descriptionText"
        !overflow.canMoveAny -> "$frameLabel. $descriptionText"
        else -> frameLabel
    }

    val stageActions = remember(
        isSaving,
        isUnknown,
        overflow,
        actionUpLabel,
        actionDownLabel,
        actionLeftLabel,
        actionRightLabel,
        onMoveAction,
    ) {
        if (isSaving || isUnknown) {
            emptyList()
        } else {
            buildList {
                if (overflow.canMoveY) {
                    add(
                        CustomAccessibilityAction(actionUpLabel) {
                            onMoveAction(MoveDirection.UP, overflow)
                            true
                        },
                    )
                    add(
                        CustomAccessibilityAction(actionDownLabel) {
                            onMoveAction(MoveDirection.DOWN, overflow)
                            true
                        },
                    )
                }
                if (overflow.canMoveX) {
                    add(
                        CustomAccessibilityAction(actionLeftLabel) {
                            onMoveAction(MoveDirection.LEFT, overflow)
                            true
                        },
                    )
                    add(
                        CustomAccessibilityAction(actionRightLabel) {
                            onMoveAction(MoveDirection.RIGHT, overflow)
                            true
                        },
                    )
                }
            }
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag(AvatarEditorTestTags.SCREEN),
        containerColor = colors.bgPage,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.bgPage)
                    .windowInsetsPadding(
                        systemInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    ),
            ) {
                RecoveryTopBar(
                    title = stringResource(R.string.account_profile_avatar_editorTitle),
                    onNavigationClick = {
                        if (!isSaving) {
                            onCancel()
                        }
                    },
                    navigationContentDescription = stringResource(R.string.recovery_back),
                    navigationTestTag = AvatarEditorTestTags.BACK_BUTTON,
                    navigationEnabled = !isSaving,
                )
            }
        },
        bottomBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.bgPage)
                    .windowInsetsPadding(
                        systemInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    enabled = !isSaving,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(AvatarEditorTestTags.CANCEL_BUTTON),
                ) {
                    Text(text = stringResource(R.string.account_profile_avatar_editorCancel))
                }

                Button(
                    onClick = onSave,
                    enabled = !isSaving && !isUnknown,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primaryFill,
                        contentColor = colors.onPrimary,
                        disabledContainerColor = if (isSaving) colors.primaryFill else colors.border,
                        disabledContentColor = if (isSaving) colors.onPrimary else colors.textMuted,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .then(
                            if (isSaving) {
                                Modifier.semantics { contentDescription = saveLabel }
                            } else {
                                Modifier
                            },
                        )
                        .testTag(AvatarEditorTestTags.SAVE_BUTTON),
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = colors.onPrimary,
                            modifier = Modifier
                                .size(18.dp)
                                .testTag(AvatarEditorTestTags.SAVE_PROGRESS),
                        )
                    } else {
                        Text(text = saveLabel)
                    }
                }
            }
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(systemInsets.only(WindowInsetsSides.Horizontal)),
        ) {
            val availableWidth = (maxWidth - 32.dp).coerceAtLeast(0.dp)
            val contentMaxWidth = minOf(availableWidth, 520.dp)
            val useWideLandscape = maxWidth > maxHeight && maxHeight < 420.dp && maxWidth >= 600.dp

            if (useWideLandscape) {
                val landscapeStageSide = minOf(
                    (maxHeight - 16.dp).coerceAtLeast(180.dp),
                    availableWidth * 0.48f,
                    320.dp,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier
                            .widthIn(max = 840.dp)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AvatarEditorStage(
                            sourceBitmap = sourceBitmap,
                            focus = focus,
                            overflow = overflow,
                            isSaving = isSaving,
                            isUnknown = isUnknown,
                            stageBg = stageBg,
                            scrimColor = scrimColor,
                            ringColor = ringColor,
                            hintBg = hintBg,
                            hintFg = hintFg,
                            stageContentDescription = stageContentDescription,
                            positionValue = positionValue,
                            stageActions = stageActions,
                            onStageSizeChanged = { stageSize = it },
                            onDrag = onDrag,
                            modifier = Modifier.size(landscapeStageSide),
                        )

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = descriptionText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textMuted,
                                modifier = Modifier.testTag(AvatarEditorTestTags.DESCRIPTION),
                            )
                            AvatarEditorPreviewRow(
                                sourceBitmap = sourceBitmap,
                                focus = focus,
                                overflow = overflow,
                                isSaving = isSaving,
                                isUnknown = isUnknown,
                                onCenter = onCenter,
                            )
                            AvatarEditorStatusBanners(
                                inlineError = inlineError,
                                isUnknown = isUnknown,
                                onRetryReconcile = onRetryReconcile,
                            )
                        }
                    }
                }
            } else {
                // Keep 360x640 and regular portrait screens full-width; only shrink on short/landscape heights.
                val maxStageForHeight = (maxHeight - 156.dp).coerceAtLeast(180.dp)
                val shouldShrinkStage = maxStageForHeight < contentMaxWidth

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 520.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            text = descriptionText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted,
                            modifier = Modifier.testTag(AvatarEditorTestTags.DESCRIPTION),
                        )

                        AvatarEditorStage(
                            sourceBitmap = sourceBitmap,
                            focus = focus,
                            overflow = overflow,
                            isSaving = isSaving,
                            isUnknown = isUnknown,
                            stageBg = stageBg,
                            scrimColor = scrimColor,
                            ringColor = ringColor,
                            hintBg = hintBg,
                            hintFg = hintFg,
                            stageContentDescription = stageContentDescription,
                            positionValue = positionValue,
                            stageActions = stageActions,
                            onStageSizeChanged = { stageSize = it },
                            onDrag = onDrag,
                            modifier = if (shouldShrinkStage) {
                                Modifier
                                    .size(maxStageForHeight)
                                    .align(Alignment.CenterHorizontally)
                            } else {
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                            },
                        )

                        AvatarEditorPreviewRow(
                            sourceBitmap = sourceBitmap,
                            focus = focus,
                            overflow = overflow,
                            isSaving = isSaving,
                            isUnknown = isUnknown,
                            onCenter = onCenter,
                        )

                        AvatarEditorStatusBanners(
                            inlineError = inlineError,
                            isUnknown = isUnknown,
                            onRetryReconcile = onRetryReconcile,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AvatarEditorStage(
    sourceBitmap: ImageBitmap,
    focus: AvatarFocus,
    overflow: Overflow,
    isSaving: Boolean,
    isUnknown: Boolean,
    stageBg: Color,
    scrimColor: Color,
    ringColor: Color,
    hintBg: Color,
    hintFg: Color,
    stageContentDescription: String,
    positionValue: String,
    stageActions: List<CustomAccessibilityAction>,
    onStageSizeChanged: (IntSize) -> Unit,
    onDrag: (Float, Float, Overflow) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestOverflow by rememberUpdatedState(overflow)
    val latestIsSaving by rememberUpdatedState(isSaving)
    val latestIsUnknown by rememberUpdatedState(isUnknown)
    val latestOnDrag by rememberUpdatedState(onDrag)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(stageBg)
            .onSizeChanged(onStageSizeChanged)
            .pointerInput(overflow.canMoveX, overflow.canMoveY, isSaving, isUnknown) {
                if (isSaving || isUnknown) return@pointerInput
                when {
                    overflow.canMoveX && overflow.canMoveY -> {
                        detectDragGestures { change, dragAmount ->
                            if (!latestIsSaving && !latestIsUnknown) {
                                change.consume()
                                latestOnDrag(dragAmount.x, dragAmount.y, latestOverflow)
                            }
                        }
                    }

                    overflow.canMoveX -> {
                        detectHorizontalDragGestures { change, dragAmount ->
                            if (!latestIsSaving && !latestIsUnknown) {
                                change.consume()
                                latestOnDrag(dragAmount, 0f, latestOverflow)
                            }
                        }
                    }

                    overflow.canMoveY -> {
                        detectVerticalDragGestures { change, dragAmount ->
                            if (!latestIsSaving && !latestIsUnknown) {
                                change.consume()
                                latestOnDrag(0f, dragAmount, latestOverflow)
                            }
                        }
                    }
                }
            }
            .semantics {
                role = Role.Image
                contentDescription = stageContentDescription
                if (!isSaving && !isUnknown && overflow.canMoveAny) {
                    stateDescription = positionValue
                }
                if (stageActions.isNotEmpty()) {
                    customActions = stageActions
                }
            }
            .testTag(AvatarEditorTestTags.STAGE),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val rect = PositionMath.coverDrawRect(
                imageWidth = sourceBitmap.width.toFloat(),
                imageHeight = sourceBitmap.height.toFloat(),
                frameWidth = size.width,
                frameHeight = size.height,
                focus = focus,
            )
            drawImage(
                image = sourceBitmap,
                dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                dstSize = IntSize(
                    rect.width.roundToInt().coerceAtLeast(1),
                    rect.height.roundToInt().coerceAtLeast(1),
                ),
            )

            val maskPath = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height))
                addOval(Rect(0f, 0f, size.width, size.height))
            }
            drawPath(path = maskPath, color = scrimColor)

            val strokePx = 2.dp.toPx()
            drawCircle(
                color = ringColor,
                radius = (size.minDimension - strokePx) / 2f,
                style = Stroke(width = strokePx),
            )
        }

        if (!isSaving && !isUnknown && overflow.canMoveAny) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = hintBg,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
                    .testTag(AvatarEditorTestTags.DRAG_HINT),
            ) {
                Text(
                    text = stringResource(R.string.account_profile_avatar_editorDragHint),
                    style = MaterialTheme.typography.labelMedium,
                    color = hintFg,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun AvatarEditorPreviewRow(
    sourceBitmap: ImageBitmap,
    focus: AvatarFocus,
    overflow: Overflow,
    isSaving: Boolean,
    isUnknown: Boolean,
    onCenter: () -> Unit,
) {
    val colors = Thi360Theme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.primaryContainerStrong)
                    .testTag(AvatarEditorTestTags.PREVIEW),
            ) {
                val rect = PositionMath.coverDrawRect(
                    imageWidth = sourceBitmap.width.toFloat(),
                    imageHeight = sourceBitmap.height.toFloat(),
                    frameWidth = size.width,
                    frameHeight = size.height,
                    focus = focus,
                )
                drawImage(
                    image = sourceBitmap,
                    dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                    dstSize = IntSize(
                        rect.width.roundToInt().coerceAtLeast(1),
                        rect.height.roundToInt().coerceAtLeast(1),
                    ),
                )
            }
            Text(
                text = stringResource(R.string.account_profile_avatar_editorPreview),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
        }

        if (overflow.canMoveAny) {
            TextButton(
                onClick = onCenter,
                enabled = !isSaving && !isUnknown,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(AvatarEditorTestTags.CENTER_BUTTON),
            ) {
                Icon(
                    imageVector = AvatarEditorIcons.Center,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.account_profile_avatar_editorCenter))
            }
        }
    }
}

@Composable
private fun AvatarEditorStatusBanners(
    inlineError: EditorInlineError?,
    isUnknown: Boolean,
    onRetryReconcile: () -> Unit,
) {
    val colors = Thi360Theme.colors
    if (inlineError != null) {
        ProfileErrorAlertBanner(
            message = stringResource(R.string.account_profile_avatar_focusSaveFailed),
            testTag = AvatarEditorTestTags.ERROR_BANNER,
        )
    }

    if (isUnknown) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.dangerBg,
            border = BorderStroke(1.dp, colors.dangerText.copy(alpha = 0.3f)),
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite }
                .testTag(AvatarEditorTestTags.EDITOR_UNKNOWN_BANNER),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.account_profile_avatar_saveUnknown),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.dangerText,
                )
                OutlinedButton(
                    onClick = onRetryReconcile,
                    border = BorderStroke(1.dp, colors.dangerText.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(AvatarEditorTestTags.EDITOR_UNKNOWN_RETRY_BUTTON),
                ) {
                    Text(
                        text = stringResource(R.string.common_retry),
                        color = colors.dangerText,
                    )
                }
            }
        }
    }
}
