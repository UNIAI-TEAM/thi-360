package vn.unicom.thi360.feature.support

import android.content.ContentResolver
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.CreateTicket
import vn.unicom.thi360.core.network.generated.model.SourceRef
import vn.unicom.thi360.core.network.generated.model.SupportUploadStatus
import vn.unicom.thi360.core.ui.keepFocusedFieldAboveKeyboard
import vn.unicom.thi360.core.ui.thi360DialogEnter
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.AppRoute

@Composable
internal fun SupportEditor(repo: SupportRepository, route: AppRoute.SupportForm, ticket: UUID?, navigator: AppNavigator, afterReply: () -> Unit = {}) {
    val slot = ticket?.let { "reply:$it" } ?: "new:${route.category}:${route.source}:${route.related}"
    var draft by remember { mutableStateOf<SupportDraft?>(null) }
    var baseline by remember { mutableStateOf<SupportDraft?>(null) }
    var editingText by remember { mutableStateOf("") }
    var sources by remember { mutableStateOf(emptyList<SourceRef>()) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var leave by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var notify by remember { mutableIntStateOf(0) }
    val queue = remember(repo, slot) { Channel<suspend () -> Unit>(Channel.UNLIMITED) }
    fun finish(id: UUID) {
        if (ticket == null) {
            navigator.back()
            navigator.openSupport(AppRoute.SupportTicket(id))
        } else afterReply()
    }
    suspend fun reload() {
        val category = CreateTicket.Category.entries.find { it.name == route.category } ?: CreateTicket.Category.OTHER
        val initial = SupportDraft(ticket = ticket?.toString(), related = route.related?.toString(),
            source = route.source?.toString(), category = category)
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
    fun action(block: suspend () -> Unit) {
        if (busy || !repo.permitted()) return
        busy = true
        error = false
        notify = 0
        queue.trySend { try { block() } finally { busy = false } }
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
            val selected = withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }.orEmpty()
                repo.select(slot, key, name) { checkNotNull(resolver.openInputStream(uri)) }
            }
            draft = selected
            draft = withContext(Dispatchers.IO) { repo.upload(slot, key, selected.files.last().key) }
        }
    }
    val base = baseline
    val dirty = d != null && (editingText.isNotBlank() || d.files.isNotEmpty() || d.checking ||
        d.source != base?.source || d.category != base?.category)
    fun back() { if (dirty) leave = true else navigator.back() }
    BackHandler(enabled = dirty) { leave = true }
    if (leave) AlertDialog(onDismissRequest = { leave = false }, modifier = Modifier.thi360DialogEnter(), text = { Text(stringResource(R.string.support_leave)) },
        confirmButton = { SupportAction(R.string.support_back) { leave = false; navigator.back() } },
        dismissButton = { SupportAction(R.string.support_stay) { leave = false } })
    val scroll = rememberScrollState()
    Column(if (ticket == null) Modifier.fillMaxSize().verticalScroll(scroll).keepFocusedFieldAboveKeyboard(scroll).padding(16.dp) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ticket == null) SupportAction(R.string.support_back, click = ::back)
        Text(stringResource(if (ticket == null) R.string.support_new else R.string.support_reply), style = MaterialTheme.typography.titleLarge)
        if (error) {
            Notice(stringResource(R.string.support_error))
            SupportAction(R.string.common_retry, !busy) { retry++ }
        }
        if (d == null) return@Column
        val canEdit = !busy && !d.checking && !d.retryOriginal && repo.permitted()
        if (ticket == null) {
            var expanded by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { expanded = true }, enabled = canEdit) { Text(stringResource(categoryLabel(d.category.name))) }
                DropdownMenu(expanded, { expanded = false }) {
                    CreateTicket.Category.entries.forEach { category ->
                        DropdownMenuItem({ Text(stringResource(categoryLabel(category.name))) }, onClick = {
                            expanded = false
                            action {
                                val options = repo.sources(category)
                                val next = if (category == CreateTicket.Category.AI && options.isEmpty()) CreateTicket.Category.OTHER else category
                                sources = options
                                draft = withContext(Dispatchers.IO) { repo.edit(slot, d.key) { it.changeCategory(next) } }
                                if (d.source != null && next != d.category) notify = R.string.support_unlinked
                            }
                        })
                    }
                }
            }
            var choosing by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { choosing = true }, enabled = canEdit) { Text(d.source?.let { sourceLabel(d.category.name, it) } ?: stringResource(R.string.support_source)) }
                DropdownMenu(choosing, { choosing = false }) {
                    (listOf(null) + sources).forEach { ref ->
                        DropdownMenuItem({ Text(ref?.let { sourceLabel(it.kind.name, it.id.toString()) } ?: stringResource(R.string.support_none)) }, onClick = {
                            choosing = false
                            action { draft = withContext(Dispatchers.IO) { repo.edit(slot, d.key) { it.copy(source = ref?.id?.toString()) } } }
                        })
                    }
                }
            }
        }
        OutlinedTextField(value = editingText, onValueChange = { value ->
            if (value.length <= 8000 && repo.permitted()) {
                editingText = value
                notify = 0
                queue.trySend { draft = withContext(Dispatchers.IO) { repo.edit(slot, d.key) { it.copy(text = value) } } }
            }
        }, enabled = canEdit, label = { Text(stringResource(R.string.support_description)) }, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.support_file_hint))
        SupportAction(R.string.support_pick, canEdit && d.files.size < MAX_FILES) {
            if (repo.permitted() && !busy && pickerKey == null) {
                pickerKey = d.key
                picker.launch(arrayOf("application/pdf", "image/jpeg", "image/png"))
            }
        }
        d.files.forEachIndexed { index, file ->
            Text(file.name.ifBlank { stringResource(R.string.support_file_number, index + 1) })
            Text(stringResource(when (file.state) {
                SupportUploadStatus.State.READY -> R.string.support_ready
                SupportUploadStatus.State.PENDING -> R.string.support_scanning
                null -> R.string.support_unsent
                else -> R.string.support_unsafe
            }))
            // Only an unsent file or one still being scanned has anything left to check.
            if (file.state == null || file.state == SupportUploadStatus.State.PENDING) {
                SupportAction(R.string.common_retry, canEdit) { action { draft = withContext(Dispatchers.IO) { repo.upload(slot, d.key, file.key) } } }
            }
            SupportAction(R.string.support_remove, canEdit) { action { draft = withContext(Dispatchers.IO) { repo.remove(slot, d.key, file.key) } } }
        }
        Notice(stringResource(if (d.checking) R.string.support_checking else R.string.support_unsent))
        if (notify != 0) Notice(stringResource(notify))
        if (d.checking) SupportAction(R.string.common_retry, !busy) { retry++ }
        else SupportAction(R.string.support_send, !busy && repo.permitted() && d.ready && editingText.isNotBlank()) {
            action { finish(withContext(Dispatchers.IO) { repo.send(slot, d.key) }) }
        }
    }
}

/** References carry only a kind and an id: show the localized kind with a short id, never a raw UUID. */
@Composable
private fun sourceLabel(kind: String, id: String) = stringResource(categoryLabel(kind)) + " · " + id.take(8)
