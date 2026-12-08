package vn.unicom.thi360.feature.support

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import retrofit2.HttpException
import vn.unicom.thi360.R
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.network.generated.model.*
import vn.unicom.thi360.core.ui.*
import vn.unicom.thi360.feature.result.ResultFormat
import vn.unicom.thi360.shell.routes.*

private sealed interface SupportChannel {
    data object Opening : SupportChannel
    data object Closed : SupportChannel
    data class Open(val repo: SupportRepository) : SupportChannel
}

/** One repository per active account session: connectivity changes must not rebuild it (or the editor). */
@Composable
private fun supportChannel(): SupportChannel {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as? vn.unicom.thi360.Thi360Application
        ?: return SupportChannel.Closed
    val stack = remember(app) { vn.unicom.thi360.core.session.AppSessionContainer.get(app) }
    val generation by stack.sessionManager.sessionGeneration.collectAsState()
    val active = stack.sessionManager.state.collectAsState().value is vn.unicom.thi360.core.session.SessionState.Active
    val account = stack.sessionManager.currentAccountIdOrNull()
    return key(stack, generation, account, active) {
        produceState<SupportChannel>(SupportChannel.Opening) {
            value = SupportRepository.openForCurrentSession(stack, app.accountScopedStoreProvider)
                ?.let(SupportChannel::Open) ?: SupportChannel.Closed
        }.value
    }
}

@Composable
internal fun SupportEntry(category: String, id: String?) {
    val navigator = LocalAppNavigator.current ?: return
    val source = id?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    TextButton(onClick = { navigator.openSupport(AppRoute.SupportForm(category, source)) }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.support_report))
    }
}

@Composable
internal fun SupportPage(route: AppRoute?, navigator: AppNavigator) {
    val channel = supportChannel()
    if (channel == SupportChannel.Opening) {
        LoadStateView(LoadState.Loading, onRetry = {}, emptyContent = {}) {}
        return
    }
    val repo = (channel as? SupportChannel.Open)?.repo
    // Ticket and form routes hold an editor: they keep it and show their own error and retry instead.
    val unavailable = repo != null && repo.closed.collectAsState().value && route == AppRoute.Support
    if (repo == null || unavailable || !repo.permitted() || route == null) {
        val scope = rememberCoroutineScope()
        var checking by remember(repo) { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SupportAction(R.string.support_back) { navigator.back() }
            Text(stringResource(R.string.support_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.support_closed))
            Text(AppEnvironment.supportContact.formattedSummary() ?: stringResource(R.string.landing_support_pending))
            if (unavailable) SupportAction(R.string.common_retry, !checking) {
                checking = true
                scope.launch {
                    try { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { checkNotNull(repo).recheck() } }
                    catch (e: CancellationException) { throw e } catch (_: Exception) {}
                    finally { checking = false }
                }
            }
        }
        return
    }
    key(repo, route) {
        when (route) {
            is AppRoute.SupportForm -> SupportEditor(repo, route, null, navigator)
            AppRoute.Support, is AppRoute.SupportTicket -> ListDetailLayout(
                selected = (route as? AppRoute.SupportTicket)?.id,
                list = { TicketList(repo, navigator) },
                detail = { TicketDetail(repo, it, navigator) },
                emptyDetail = { Text(stringResource(R.string.support_choose), Modifier.padding(16.dp)) },
            )
            else -> Unit
        }
    }
}

@Composable
internal fun SupportAction(label: Int, enabled: Boolean = true, click: () -> Unit) {
    TextButton(onClick = click, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(label)) }
}

@Composable
internal fun Notice(text: String) { Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }

@Composable
private fun <T> SupportLoad(load: suspend () -> T, content: @Composable (T, () -> Unit) -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<LoadState<T>>(LoadState.Loading) }
    val retry = { version++; Unit }
    LaunchedEffect(version) {
        state = LoadState.Loading
        state = try { LoadState.Loaded(load()) } catch (e: CancellationException) { throw e }
        catch (e: HttpException) { LoadState.Failed(if (e.code() == 404) LoadFailureKind.NotFound else LoadFailureKind.Server) }
        catch (_: Exception) { LoadState.Failed(LoadFailureKind.Offline) }
    }
    LoadStateView(state, onRetry = retry, emptyContent = {}) { content(it, retry) }
}

@Composable
internal fun TicketList(repo: SupportRepository, navigator: AppNavigator) {
    SupportLoad(load = { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repo.ticketSummary() } }) { (snapshot, stale), reload ->
        val tickets = snapshot.items
        var filter by remember { mutableStateOf<TicketView.State?>(null) }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SupportAction(R.string.support_back) { navigator.back() }
            Text(stringResource(R.string.support_title), style = MaterialTheme.typography.headlineSmall)
            if (stale) Notice(stringResource(R.string.support_offline, ResultFormat.formatDateTime(
                java.time.Instant.ofEpochMilli(snapshot.checkedAt).atOffset(java.time.ZoneOffset.UTC)).orEmpty()))
            SupportAction(R.string.support_new) { navigator.openSupport(AppRoute.SupportForm()) }
            SupportAction(R.string.common_retry, click = reload)
            var expanded by remember { mutableStateOf(false) }
            Box {
                TextButton({ expanded = true }) { Text(stringResource(filter?.let { stateLabel(it) } ?: R.string.support_all)) }
                DropdownMenu(expanded, { expanded = false }) {
                    (listOf(null) + TicketView.State.entries).forEach {
                        DropdownMenuItem(text = { Text(stringResource(it?.let(::stateLabel) ?: R.string.support_all)) },
                            onClick = { filter = it; expanded = false })
                    }
                }
            }
            var showReceipts by remember { mutableStateOf(false) }
            SupportAction(R.string.support_receipts) { showReceipts = !showReceipts }
            if (showReceipts) {
                var receipts by remember { mutableStateOf<List<TicketReceipt>>(emptyList()) }
                var failed by remember { mutableStateOf(false) }
                LaunchedEffect(repo) {
                    try {
                        var cursor: String? = null
                        do {
                            val page = repo.receipts(cursor)
                            receipts += page.items
                            cursor = page.nextCursor
                        } while (cursor != null)
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
                }
                if (failed) Notice(stringResource(R.string.support_error))
                receipts.forEach { receipt ->
                    receipt.ticketId?.let { id -> TextButton({ navigator.openSupport(AppRoute.SupportTicket(id)) }) {
                        Text(listOfNotNull(id.toString(), ResultFormat.formatDateTime(receipt.receivedAt)).joinToString(" · "))
                    } }
                }
            }
            val visible = tickets.filter { filter == null || it.state == filter }
            if (visible.isEmpty()) Text(stringResource(R.string.support_empty))
            visible.forEach { ticket ->
                TextButton(onClick = { navigator.openSupport(AppRoute.SupportTicket(ticket.ticketId)) }) {
                    Text(listOfNotNull(ticket.shortTitle, ticket.ticketId.toString(), stringResource(categoryLabel(ticket.category.name)),
                        stringResource(stateLabel(ticket.state)), ResultFormat.formatDateTime(ticket.receivedAt), deadlineLabel(ticket)).joinToString("\n"))
                }
            }
        }
    }
}

@Composable
internal fun TicketDetail(repo: SupportRepository, id: UUID, navigator: AppNavigator) {
    var revision by remember { mutableIntStateOf(0) }
    key(id, revision) {
        SupportLoad(load = {
            val ticket = repo.ticket(id)
            val messages = mutableListOf<PublicMessage>()
            var cursor: String? = null
            do {
                val page = repo.messages(id, cursor)
                messages.addAll(page.items)
                cursor = page.nextCursor
            } while (cursor != null)
            ticket to messages.sortedBy { it.receivedAt }
        }) { (ticket, messages), reload ->
            val scroll = rememberScrollState()
            Column(Modifier.verticalScroll(scroll).keepFocusedFieldAboveKeyboard(scroll).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SupportAction(R.string.support_back) { navigator.back() }
                if (revision > 0) Notice(stringResource(R.string.support_sent))
                Text(id.toString(), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(stateLabel(ticket.state)))
                Text(deadlineLabel(ticket))
                ticket.relatedTicketId?.let { related ->
                    TextButton({ navigator.openSupport(AppRoute.SupportTicket(related)) }) { Text(stringResource(R.string.support_related) + ": " + related) }
                }
                messages.forEach { message ->
                    Text(stringResource(if (message.author == PublicMessage.Author.LEARNER) R.string.support_you else R.string.support_team) + " · " + ResultFormat.formatDateTime(message.receivedAt))
                    Text(message.text)
                    message.files.forEach { file -> SupportFileView(repo, file) }
                    HorizontalDivider()
                }
                SupportAction(R.string.common_retry, click = reload)
                if (ticket.state == TicketView.State.RESOLVED) {
                    SupportAction(R.string.support_related) {
                        navigator.openSupport(AppRoute.SupportForm(ticket.category.name, ticket.source?.id, id))
                    }
                } else {
                    SupportEditor(repo, AppRoute.SupportForm(), id, navigator, afterReply = { revision++ })
                }
            }
        }
    }
}

@Composable
private fun deadlineLabel(ticket: TicketView): String {
    val deadline = ResultFormat.formatDateTime(ticket.publicDeadlineAt) ?: return stringResource(R.string.support_deadline)
    return stringResource(R.string.support_deadline_at, deadline)
}

internal fun stateLabel(state: TicketView.State): Int = when (state) {
    TicketView.State.NEW -> R.string.support_state_new
    TicketView.State.IN_PROGRESS -> R.string.support_state_progress
    TicketView.State.RESOLVED -> R.string.support_state_resolved
}
internal fun categoryLabel(name: String): Int = when (name) {
    "ORDER" -> R.string.support_order
    "ATTEMPT" -> R.string.support_attempt
    "RESULT" -> R.string.support_result
    "AI" -> R.string.support_ai
    else -> R.string.support_other
}
