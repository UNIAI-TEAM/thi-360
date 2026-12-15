package vn.unicom.thi360.feature.support

import android.content.ContentResolver
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.CreateTicket
import vn.unicom.thi360.core.network.generated.model.SourceRef
import vn.unicom.thi360.core.network.generated.model.SupportUploadStatus
import vn.unicom.thi360.core.realtime.RealtimeHub
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.SyncReason
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.Thi360Button
import vn.unicom.thi360.core.ui.Thi360IconButton
import vn.unicom.thi360.core.ui.Thi360OutlinedButton
import vn.unicom.thi360.core.ui.keepFocusedFieldAboveKeyboard
import vn.unicom.thi360.feature.account.AccountIcons
import vn.unicom.thi360.feature.myexams.MyExamsIcons
import vn.unicom.thi360.feature.password.RecoveryTopBar
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.AppRoute

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SupportEditor(
    repo: SupportRepository,
    route: AppRoute.SupportForm,
    ticket: UUID?,
    navigator: AppNavigator,
    afterReply: () -> Unit = {},
    realtimeHub: RealtimeHub? = AppSessionContainer.currentRealtimeHubOrNull(),
) {
    val slot = ticket?.let { "reply:$it" } ?: "new:${route.category}:${route.source}:${route.related}"
    var draft by remember(repo, slot) { mutableStateOf<SupportDraft?>(null) }
    var baseline by remember(repo, slot) { mutableStateOf<SupportDraft?>(null) }
    var editingText by remember(repo, slot) { mutableStateOf("") }
    var sources by remember(repo, slot) { mutableStateOf(emptyList<SourceRef>()) }
    var error by remember(repo, slot) { mutableStateOf(false) }
    var fileError by remember(repo, slot) { mutableStateOf<SupportFileErrorKind?>(null) }
    var busy by remember(repo, slot) { mutableStateOf(false) }
    var confirmDiscard by remember(repo, slot) { mutableStateOf(false) }
    var retry by remember(repo, slot) { mutableIntStateOf(0) }
    var pollTrigger by remember(repo, slot) { mutableIntStateOf(0) }
    var notify by remember(repo, slot) { mutableIntStateOf(0) }
    val queue = remember(repo, slot) { Channel<suspend () -> Unit>(Channel.UNLIMITED) }

    fun freshInitial(): SupportDraft {
        val category = CreateTicket.Category.entries.find {
            it != CreateTicket.Category.UNKNOWN_DEFAULT_OPEN_API && it.name == route.category
        } ?: CreateTicket.Category.OTHER
        return SupportDraft(
            ticket = ticket?.toString(),
            related = route.related?.toString(),
            source = route.source?.toString(),
            category = category,
        )
    }

    suspend fun finish(id: UUID) {
        if (ticket == null) {
            navigator.back()
            navigator.openSupport(AppRoute.SupportTicket(id))
        } else {
            val fresh = freshInitial()
            val stored = withContext(Dispatchers.IO) { repo.restore(slot, fresh) }
            draft = stored
            baseline = fresh
            editingText = stored.text
            fileError = null
            notify = 0
            afterReply()
        }
    }

    suspend fun reload() {
        val initial = freshInitial()
        // The stored draft comes first: it is local and must open even when the network does not.
        var stored = withContext(Dispatchers.IO) { repo.restore(slot, initial) }
        editingText = stored.text
        draft = stored
        baseline = initial
        if (stored.checking) {
            val recorded = withContext(Dispatchers.IO) { repo.reconcile(slot, stored.key) }
            if (recorded != null) { finish(recorded); return }
            stored = withContext(Dispatchers.IO) { repo.restore(slot, initial) }
            draft = stored
        }
        if (ticket != null || stored.retryOriginal) return
        // An unreachable source list leaves the references as they are; only a list that loaded can drop one.
        val options = (try { withContext(Dispatchers.IO) { repo.sources(stored.category) } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { null }) ?: return
        val explicitAiSource = route.source?.takeIf {
            stored.category == CreateTicket.Category.AI && stored.source == it.toString()
        }
        val effectiveOptions = if (explicitAiSource != null && options.none { it.id == explicitAiSource }) {
            listOf(SourceRef(kind = SourceRef.Kind.AI, id = explicitAiSource)) + options
        } else {
            options
        }
        sources = effectiveOptions
        val fix: ((SupportDraft) -> SupportDraft)? = when {
            stored.category == CreateTicket.Category.AI && effectiveOptions.isEmpty() -> { it -> it.changeCategory(CreateTicket.Category.OTHER) }
            stored.source != null && effectiveOptions.none { it.id.toString() == stored.source } -> { it -> it.copy(source = null) }
            else -> null
        }
        if (fix != null) {
            baseline = fix(initial)
            draft = withContext(Dispatchers.IO) { repo.edit(slot, stored.key, fix) }
        }
    }

    LaunchedEffect(repo, slot, retry) {
        busy = true
        error = false
        try { reload() } catch (e: CancellationException) { throw e } catch (_: Exception) { error = true }
        busy = false
        for (operation in queue) {
            try { operation() } catch (e: CancellationException) { throw e } catch (_: Exception) {
                error = true
                val prior = draft
                if (prior != null && repo.permitted()) draft = withContext(Dispatchers.IO) { repo.restore(slot, prior) }
            }
        }
    }

    val pendingFileKeys = remember(draft?.files) {
        draft?.files?.filter { it.state == SupportUploadStatus.State.PENDING }?.map { it.key }.orEmpty()
    }
    val activeDraftKey = draft?.key
    val isEditableForPoll = draft != null && !draft!!.checking && !draft!!.retryOriginal && repo.permitted()
    LaunchedEffect(repo, slot, activeDraftKey, pendingFileKeys, isEditableForPoll, pollTrigger, realtimeHub) {
        if (activeDraftKey == null || pendingFileKeys.isEmpty() || !isEditableForPoll) return@LaunchedEffect
        runSupportPendingUploadPoll(
            pendingFileKeys = pendingFileKeys,
            draftKey = activeDraftKey,
            realtimeHub = realtimeHub,
            pollFile = { fileKey ->
                withContext(Dispatchers.IO) { repo.pollFileStatus(slot, activeDraftKey, fileKey) }
            },
            onDraftUpdated = { updated -> draft = updated },
        )
    }

    fun action(block: suspend () -> Unit) {
        if (busy || !repo.permitted()) return
        busy = true
        error = false
        notify = 0
        queue.trySend { try { block() } finally { busy = false } }
    }

    suspend fun uploadFile(key: String, fileKey: String) {
        fileError = null
        try {
            draft = withContext(Dispatchers.IO) { repo.upload(slot, key, fileKey) }
            pollTrigger++
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val kind = classifyFileError(e)
            fileError = kind
            if (kind == SupportFileErrorKind.INVALID_FILE) {
                runCatching { draft = withContext(Dispatchers.IO) { repo.remove(slot, key, fileKey) } }
            } else if (repo.permitted()) {
                draft?.let { prior ->
                    draft = withContext(Dispatchers.IO) { repo.restore(slot, prior) }
                }
            }
        }
    }

    val d = draft
    val context = LocalContext.current
    var pickerKey by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val key = pickerKey
        pickerKey = null
        if (uri != null && uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank() &&
            !uri.authority.orEmpty().startsWith(context.packageName + ".") &&
            key != null && key == draft?.key && repo.permitted()) action {
            fileError = null
            val selected = try {
                withContext(Dispatchers.IO) {
                    val resolver = context.contentResolver
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }.orEmpty()
                    repo.select(slot, key, name) { checkNotNull(resolver.openInputStream(uri)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fileError = classifyFileError(e)
                return@action
            }
            draft = selected
            uploadFile(key, selected.files.last().key)
        }
    }

    val colors = Thi360Theme.colors
    val base = baseline
    val dirty = d != null && (editingText.isNotBlank() || d.files.isNotEmpty() ||
        (ticket == null && (d.source != base?.source || d.category != base?.category)))

    if (confirmDiscard && d != null) {
        SupportDiscardDialog(
            onConfirm = {
                confirmDiscard = false
                action {
                    val fresh = freshInitial()
                    val reset = withContext(Dispatchers.IO) { repo.discard(slot, d.key, fresh) }
                    draft = reset
                    baseline = fresh
                    editingText = ""
                    fileError = null
                    notify = 0
                }
            },
            onDismiss = { confirmDiscard = false },
        )
    }

    val content: @Composable ColumnScope.() -> Unit = {
        if (ticket != null) {
            Text(
                text = stringResource(R.string.support_reply),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )
        }
        if (error) {
            Notice(stringResource(R.string.support_error), color = colors.dangerText)
            SupportAction(R.string.common_retry, !busy) { retry++ }
        }
        if (d != null) {
            val canEdit = !busy && !d.checking && !d.retryOriginal && repo.permitted()
            if (ticket == null) {
                var expanded by remember { mutableStateOf(false) }
                Box {
                    Thi360OutlinedButton(
                        onClick = { expanded = true },
                        enabled = canEdit,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(categoryLabel(d.category.name)),
                            color = colors.text,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    DropdownMenu(expanded, { expanded = false }) {
                        CreateTicket.Category.entries
                            .filter { it != CreateTicket.Category.UNKNOWN_DEFAULT_OPEN_API }
                            .forEach { category ->
                            DropdownMenuItem(
                                text = { Text(stringResource(categoryLabel(category.name))) },
                                onClick = {
                                    expanded = false
                                    action {
                                        val options = repo.sources(category)
                                        val next = if (category == CreateTicket.Category.AI && options.isEmpty()) CreateTicket.Category.OTHER else category
                                        sources = options
                                        draft = withContext(Dispatchers.IO) { repo.edit(slot, d.key) { it.changeCategory(next) } }
                                        if (d.source != null && next != d.category) notify = R.string.support_unlinked
                                    }
                                },
                            )
                        }
                    }
                }
                if (d.category != CreateTicket.Category.OTHER) {
                    var choosing by remember { mutableStateOf(false) }
                    Box {
                        Thi360OutlinedButton(
                            onClick = { choosing = true },
                            enabled = canEdit,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            val selectedSource = d.source?.let { id -> sources.find { it.id.toString() == id } }
                            Text(
                                text = when {
                                    selectedSource != null -> sourceLabel(selectedSource)
                                    d.source != null -> sourceLabel(d.category.name, null)
                                    else -> stringResource(R.string.support_source)
                                },
                                color = if (d.source != null) colors.text else colors.textMuted,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        DropdownMenu(choosing, { choosing = false }) {
                            (listOf(null) + sources).forEach { ref ->
                                DropdownMenuItem(
                                    text = { Text(ref?.let { sourceLabel(it) } ?: stringResource(R.string.support_none)) },
                                    onClick = {
                                        choosing = false
                                        action { draft = withContext(Dispatchers.IO) { repo.edit(slot, d.key) { it.copy(source = ref?.id?.toString()) } } }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = editingText,
                onValueChange = { value ->
                    if (value.length <= 8000 && repo.permitted()) {
                        editingText = value
                        notify = 0
                        queue.trySend {
                            draft = withContext(NonCancellable + Dispatchers.IO) {
                                repo.edit(slot, d.key) { it.copy(text = value) }
                            }
                        }
                    }
                },
                enabled = canEdit,
                minLines = 4,
                label = { Text(stringResource(if (ticket == null) R.string.support_description else R.string.support_reply)) },
                modifier = Modifier.fillMaxWidth(),
            )

            // Attachments section matching web attachments.tsx
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.support_files),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                    )
                    Text(
                        text = "${d.files.size}/$MAX_FILES",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.textMuted,
                    )
                }

                val full = d.files.size >= MAX_FILES
                val pickerEnabled = canEdit && !full
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.bgSubtle,
                    border = BorderStroke(1.dp, if (pickerEnabled) colors.borderStrong else colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (pickerEnabled) 1f else 0.6f)
                        .clickable(
                            enabled = pickerEnabled,
                            role = Role.Button,
                            onClick = {
                                if (repo.permitted() && !busy && pickerKey == null) {
                                    pickerKey = d.key
                                    picker.launch(arrayOf("application/pdf", "image/jpeg", "image/png"))
                                }
                            },
                        ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = AccountIcons.Upload,
                            contentDescription = null,
                            tint = colors.primaryText,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(if (full) R.string.support_files_full else R.string.support_pick),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primaryText,
                        )
                        Text(
                            text = stringResource(R.string.support_file_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                fileError?.let { kind ->
                    val messageId = when (kind) {
                        SupportFileErrorKind.INVALID_FILE -> R.string.support_file_invalid
                        SupportFileErrorKind.UPLOAD_FAILED -> R.string.support_file_upload_failed
                        SupportFileErrorKind.CLOSED -> R.string.support_channel_closed
                    }
                    Notice(stringResource(messageId), color = colors.dangerText)
                }

                d.files.forEachIndexed { index, file ->
                    val displayName = file.name.ifBlank { stringResource(R.string.support_file_number, index + 1) }
                    val isPdf = file.name.endsWith(".pdf", ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.bgSurface,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = if (isPdf) AccountIcons.Document else AccountIcons.Gallery,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.text,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                val removeDesc = stringResource(R.string.support_remove)
                                Thi360IconButton(
                                    onClick = {
                                        action {
                                            fileError = null
                                            draft = withContext(Dispatchers.IO) { repo.remove(slot, d.key, file.key) }
                                        }
                                    },
                                    enabled = canEdit,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .semantics { contentDescription = removeDesc },
                                ) {
                                    Icon(
                                        imageVector = MyExamsIcons.Close,
                                        contentDescription = null,
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                SupportStatusChip(
                                    label = stringResource(attachmentLabelRes(file.state)),
                                    tone = attachmentTone(file.state),
                                )
                                if (file.state == null) {
                                    SupportAction(R.string.common_retry, canEdit) {
                                        action { uploadFile(d.key, file.key) }
                                    }
                                } else if (file.state == SupportUploadStatus.State.PENDING) {
                                    SupportAction(R.string.support_file_check, canEdit) {
                                        action { uploadFile(d.key, file.key) }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val hasUnreadyFiles = d.files.any { it.fileId == null || it.state != SupportUploadStatus.State.READY }
            if (hasUnreadyFiles) {
                Notice(stringResource(R.string.support_not_ready), color = colors.textSecondary)
            }
            if (d.checking) {
                Notice(stringResource(R.string.support_checking), color = colors.textSecondary)
            } else if (busy) {
                Notice(stringResource(R.string.support_busy), color = colors.textSecondary)
            }
            if (notify != 0) {
                Notice(stringResource(notify), color = colors.dangerText)
            }

            HorizontalDivider(color = colors.border)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (d.checking) {
                    Thi360Button(
                        onClick = { retry++ },
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryFill,
                            contentColor = colors.onPrimary,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.common_retry))
                    }
                } else {
                    Thi360Button(
                        onClick = {
                            if (hasUnreadyFiles) {
                                notify = R.string.support_not_ready
                            } else if (ticket == null && d.category == CreateTicket.Category.AI && d.source == null) {
                                notify = R.string.support_source_required
                            } else {
                                action { finish(withContext(Dispatchers.IO) { repo.send(slot, d.key) }) }
                            }
                        },
                        enabled = !busy && repo.permitted() && editingText.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryFill,
                            contentColor = colors.onPrimary,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.support_send))
                    }
                }

                if (canEdit && dirty) {
                    Thi360OutlinedButton(
                        onClick = { confirmDiscard = true },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.borderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.support_discard))
                    }
                }
            }
        }
    }

    if (ticket == null) {
        val scroll = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.bgPage),
        ) {
            RecoveryTopBar(
                title = stringResource(R.string.support_new),
                onNavigationClick = { navigator.back() },
                navigationContentDescription = stringResource(R.string.support_back),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .keepFocusedFieldAboveKeyboard(scroll)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    } else {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.bgSurface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun sourceLabel(ref: SourceRef) = sourceLabel(ref.kind.name, ref.label)

@Composable
private fun sourceLabel(kind: String, label: String?) =
    label?.trim()?.takeIf { it.isNotEmpty() } ?: stringResource(categoryLabel(kind))

internal suspend fun runSupportPendingUploadPoll(
    pendingFileKeys: List<String>,
    draftKey: String,
    realtimeHub: RealtimeHub?,
    delaysMs: LongArray = PENDING_POLL_DELAYS_MS,
    clockMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    pollFile: suspend (String) -> SupportDraft?,
    onDraftUpdated: (SupportDraft) -> Unit,
) {
    if (pendingFileKeys.isEmpty() || delaysMs.isEmpty()) return
    val signalWake = Channel<Unit>(Channel.CONFLATED)
    val inPass = AtomicBoolean(false)
    val signalDuringPass = AtomicBoolean(false)
    val subscription = realtimeHub?.subscribe(
        topic = RealtimeTopic.SUPPORT_UPLOAD,
        key = draftKey,
    ) { reasons ->
        if (SyncReason.SIGNAL in reasons || SyncReason.RESYNC in reasons) {
            if (inPass.get()) {
                signalDuringPass.set(true)
            } else {
                signalWake.trySend(Unit)
            }
        }
    }

    try {
        var remaining = pendingFileKeys

        suspend fun runPass(): Boolean {
            inPass.set(true)
            return try {
                val stillPending = mutableListOf<String>()
                for (fileKey in remaining) {
                    try {
                        val updated = pollFile(fileKey)
                        if (updated != null) {
                            onDraftUpdated(updated)
                            val state = updated.files.find { it.key == fileKey }?.state
                            if (state == SupportUploadStatus.State.PENDING) {
                                stillPending += fileKey
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        stillPending += fileKey
                    }
                }
                remaining = stillPending
                remaining.isNotEmpty()
            } finally {
                inPass.set(false)
            }
        }

        var scheduleIndex = 0
        var nextDueAt = clockMillis() + delaysMs[0]

        while (remaining.isNotEmpty() && scheduleIndex < delaysMs.size) {
            val waitMs = (nextDueAt - clockMillis()).coerceAtLeast(0L)
            val wokeBySignal = if (waitMs > 0L) {
                coroutineScope {
                    val timer = launch { delay(waitMs) }
                    try {
                        select {
                            signalWake.onReceiveCatching { true }
                            timer.onJoin { false }
                        }
                    } finally {
                        timer.cancel()
                    }
                }
            } else {
                false
            }

            if (!runPass()) break

            if (!wokeBySignal) {
                scheduleIndex += 1
                if (scheduleIndex < delaysMs.size) {
                    nextDueAt = clockMillis() + delaysMs[scheduleIndex]
                }
            }

            if (remaining.isNotEmpty() && signalDuringPass.getAndSet(false)) {
                runPass()
            }
        }
    } finally {
        subscription?.close()
        signalWake.close()
    }
}
