package com.stickersearch.ui

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.stickersearch.Feedback
import com.stickersearch.Outbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a feedback send stands; drives the status area under the form. */
sealed interface FeedbackPhase {
    data object Editing : FeedbackPhase
    data class Packing(val started: Long) : FeedbackPhase
    data class Uploading(val started: Long, val bytes: Long) : FeedbackPhase
    data object Sent : FeedbackPhase
    /** Kept in the [Outbox]. [reached]: a server answered, so being offline isn't the reason. */
    data class Saved(val id: String, val reached: Boolean) : FeedbackPhase
    /** [report] is set when the zip exists, so the mail app can still send it. */
    data class Failed(val reason: String, val report: Feedback.Report?, val canRetry: Boolean = true) : FeedbackPhase
}

private val Green = Color(0xFF2E7D32)
private val Amber = Color(0xFFB26A00)

/**
 * ⋮ → Send feedback. [screenshot] is the app screen, taken before this dialog opened.
 * [onSent] runs after the dialog closed itself following a successful send.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeedbackDialog(version: String, screenshot: Bitmap?, onDismiss: () -> Unit, onSent: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf(Feedback.savedContact(ctx)) }
    var category by remember { mutableStateOf(Feedback.CATEGORIES.first()) }
    var impact by remember { mutableStateOf("") }   // "How bad is it?": optional, not remembered
    var withShot by remember { mutableStateOf(false) }
    var phase by remember { mutableStateOf<FeedbackPhase>(FeedbackPhase.Editing) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val busy = phase is FeedbackPhase.Packing || phase is FeedbackPhase.Uploading || phase == FeedbackPhase.Sent
    val locked = busy || phase is FeedbackPhase.Saved
    // Reports kept from earlier, and the one just saved.
    var kept by remember { mutableStateOf(emptyList<Outbox.Item>()) }
    var sendingKept by remember { mutableStateOf<String?>(null) }
    val mailed = remember { mutableStateListOf<String>() }
    var keptNote by remember { mutableStateOf<String?>(null) }
    suspend fun reload() { kept = withContext(Dispatchers.IO) { Outbox.items(ctx) } }
    LaunchedEffect(Unit) { reload() }
    fun close() {
        val expired = kept.filter { it.state == Outbox.State.EXPIRED }.map { it.id }
        if (expired.isNotEmpty()) Thread { Outbox.removeExpired(ctx.applicationContext, expired) }.start()
        onDismiss()
    }
    // What was last packed and from which form, so Try again on an unchanged form sends the same report (same id).
    var packed by remember { mutableStateOf<Pair<List<Any>, Feedback.Report>?>(null) }

    // The seconds-so-far line: ticks once a second while packing or uploading.
    LaunchedEffect(phase) {
        while (phase is FeedbackPhase.Packing || phase is FeedbackPhase.Uploading) {
            now = SystemClock.elapsedRealtime(); delay(1000)
        }
    }

    fun send() {
        val started = SystemClock.elapsedRealtime()
        now = started
        phase = FeedbackPhase.Packing(started)
        Feedback.saveContact(ctx, contact)   // remembered for next time; an empty field forgets it
        scope.launch {
            val form = listOf<Any>(text, contact, category, impact, withShot)
            val report = packed?.takeIf { it.first == form && it.second.zip.exists() }?.second ?: try {
                withContext(Dispatchers.IO) { Feedback.pack(ctx, version, category, text, screenshot.takeIf { withShot }, contact, impact) }
            } catch (e: Throwable) {   // Throwable: a big screenshot can run the phone out of memory
                if (e is kotlinx.coroutines.CancellationException) throw e
                phase = FeedbackPhase.Failed("Couldn't pack the report: ${e.message ?: e.javaClass.simpleName}", null); return@launch
            }
            packed = form to report
            phase = FeedbackPhase.Uploading(started, report.zip.length())
            val outcome = try {
                // NonCancellable: turning the phone closes this dialog, but the report is still sent or kept.
                withContext(NonCancellable + Dispatchers.IO) { Outbox.sendOrKeep(ctx.applicationContext, report) }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                phase = FeedbackPhase.Failed(e.message ?: e.javaClass.simpleName, report); return@launch
            }
            when (outcome) {
                is Outbox.Outcome.Kept -> { reload(); phase = FeedbackPhase.Saved(outcome.id, outcome.reached) }
                is Outbox.Outcome.Failed -> phase = FeedbackPhase.Failed(outcome.reason, report, outcome.canRetry)
                else -> { phase = FeedbackPhase.Sent; delay(1600); close(); onSent() }
            }
        }
    }

    fun sendKept(id: String) {
        sendingKept = id; keptNote = null
        scope.launch {
            val outcome = withContext(NonCancellable + Dispatchers.IO) { Outbox.sendNow(ctx.applicationContext, id) }
            keptNote = when (outcome) {
                Outbox.Outcome.Sent -> Feedback.SENT
                is Outbox.Outcome.Kept -> "It couldn't be sent now. It's still saved."
                is Outbox.Outcome.Failed -> outcome.reason
                Outbox.Outcome.Gone -> null
            }
            reload(); sendingKept = null
        }
    }

    fun mailKept(id: String) {
        scope.launch {
            val report = withContext(Dispatchers.IO) { runCatching { Outbox.forMail(ctx, id) }.getOrNull() }
            if (report == null) { reload(); return@launch }
            try { ctx.startActivity(Feedback.mailIntent(ctx, report)); if (id !in mailed) mailed += id }
            catch (_: ActivityNotFoundException) { keptNote = "No mail app was found." }
        }
    }

    fun deleteKept(id: String) {
        scope.launch { withContext(Dispatchers.IO) { Outbox.remove(ctx.applicationContext, id) }; mailed -= id; reload() }
    }

    @Composable
    fun Kept(item: Outbox.Item) = KeptReport(
        item, sending = sendingKept == item.id, enabled = sendingKept == null && !busy, mailed = item.id in mailed,
        onSend = { sendKept(item.id) }, onMail = { mailKept(item.id) }, onDelete = { deleteKept(item.id) }, onKeep = { mailed -= item.id },
    )

    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        properties = DialogProperties(dismissOnBackPress = !busy, dismissOnClickOutside = !busy),
        title = { Text("Send feedback") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val savedId = (phase as? FeedbackPhase.Saved)?.id
                val earlier = kept.filter { it.id != savedId }
                if (earlier.isNotEmpty() || keptNote != null) {
                    Column(Modifier.testTag("feedback-waiting"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (earlier.isNotEmpty()) Text("Not sent yet", style = MaterialTheme.typography.labelLarge)
                        earlier.forEach { Kept(it) }
                        keptNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        HorizontalDivider()
                    }
                }
                Text("Goes straight to the developer. No account needed.", style = MaterialTheme.typography.bodyMedium)
                // FlowRow: a choice that does not fit moves to the next line instead of breaking its label.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Feedback.CATEGORIES.forEach { c ->
                        FilterChip(selected = category == c, onClick = { category = c }, enabled = !locked, label = { Text(c, maxLines = 1, softWrap = false) })
                    }
                }
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(20_000) }, enabled = !locked,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).testTag("feedback-message"),
                    placeholder = { Text("What happened, or what would you like?") },
                )
                Text("How bad is it? (optional)", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("feedback-impact")) {
                    Feedback.IMPACTS.forEach { (label, value) ->
                        // A second tap on the chosen one clears it.
                        FilterChip(selected = impact == value, onClick = { impact = if (impact == value) "" else value },
                            enabled = !locked, label = { Text(label, maxLines = 1, softWrap = false) })
                    }
                }
                OutlinedTextField(
                    value = contact, onValueChange = { contact = it.take(100) }, enabled = !locked, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("feedback-contact"),
                    label = { Text("Your name or email (optional)") },
                    supportingText = { Text("Lets the developer know who sent this and reply. Remembered for next time.") },
                )
                if (screenshot != null) Row(
                    Modifier.fillMaxWidth().clickable(enabled = !locked) { withShot = !withShot },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = withShot, onCheckedChange = { withShot = it }, enabled = !locked)
                    Text("Attach a screenshot of the app")
                }
                Text("App version, Android version, phone name and model, and sticker count are included.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FeedbackStatus(phase, now)
                kept.firstOrNull { it.id == savedId }?.let { Kept(it) }
            }
        },
        confirmButton = {
            when (val p = phase) {
                is FeedbackPhase.Saved -> TextButton(onClick = ::close) { Text("Close") }
                is FeedbackPhase.Failed -> if (p.report != null) TextButton(onClick = {
                    try { ctx.startActivity(Feedback.mailIntent(ctx, p.report)); close() }
                    catch (_: ActivityNotFoundException) { phase = p.copy(reason = p.reason + " No mail app was found either.", report = null) }
                }) { Text("Email") } else TextButton(onClick = ::send, enabled = text.isNotBlank()) { Text("Try again") }
                else -> TextButton(onClick = ::send, enabled = !busy && text.isNotBlank()) { Text(if (busy) "Sending…" else "Send") }
            }
        },
        dismissButton = {
            if (phase !is FeedbackPhase.Saved) Row {
                if ((phase as? FeedbackPhase.Failed)?.let { it.report != null && it.canRetry } == true)
                    TextButton(onClick = ::send) { Text("Try again") }
                TextButton(onClick = ::close, enabled = !busy) { Text("Cancel") }
            }
        },
    )
}

/** The status area: hidden until Send, then a title line, a bar and a detail line. */
@Composable
private fun FeedbackStatus(phase: FeedbackPhase, now: Long) {
    when (phase) {
        FeedbackPhase.Editing -> {}
        is FeedbackPhase.Packing -> Column(Modifier.testTag("feedback-status"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Feedback.stepText(1, 2, Feedback.PACKING), fontWeight = FontWeight.SemiBold)
            LinearProgressIndicator(progress = { 0.5f }, modifier = Modifier.fillMaxWidth())
            Text(Feedback.elapsedText((now - phase.started) / 1000, uploading = false), style = MaterialTheme.typography.bodySmall)
        }
        is FeedbackPhase.Uploading -> Column(Modifier.testTag("feedback-status"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Feedback.stepText(2, 2, Feedback.uploadingText(phase.bytes)), fontWeight = FontWeight.SemiBold)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())   // the POST reports no progress
            Text(Feedback.elapsedText((now - phase.started) / 1000, uploading = true), style = MaterialTheme.typography.bodySmall)
        }
        FeedbackPhase.Sent -> Column(Modifier.testTag("feedback-status"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Feedback.SENT, fontWeight = FontWeight.SemiBold, color = Green)
            LinearProgressIndicator(progress = { 1f }, modifier = Modifier.fillMaxWidth(), color = Green)
            Text(Feedback.SENT_DETAIL, style = MaterialTheme.typography.bodySmall)
        }
        is FeedbackPhase.Saved -> Text(if (phase.reached) Outbox.SAVED_BUSY else Outbox.SAVED,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("feedback-status"))
        is FeedbackPhase.Failed -> Text(
            if (phase.report != null) "Couldn't send it directly (${phase.reason}). Tap Email to send the report from your mail app; it's attached. Nothing you typed is lost."
            else phase.reason,
            color = if (phase.report != null) Amber else MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("feedback-status"),
        )
    }
}

/** A report in the outbox: its first words, when it was written, where it stands, and what can be done with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeptReport(
    item: Outbox.Item, sending: Boolean, enabled: Boolean, mailed: Boolean,
    onSend: () -> Unit, onMail: () -> Unit, onDelete: () -> Unit, onKeep: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(item.firstWords, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("Written ${item.written}. ${if (sending) "Sending…" else item.reason}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (sending) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (mailed) {
            // Opening the mail app isn't sending: only the user knows if it went out.
            Text("Did you send the email?", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            FlowRow {
                TextButton(onClick = onDelete, enabled = enabled) { Text("Yes, delete this one") }
                TextButton(onClick = onKeep, enabled = enabled) { Text("No, keep it") }
            }
        } else FlowRow {
            if (item.state == Outbox.State.WAITING || item.state == Outbox.State.STOPPED)
                TextButton(onClick = onSend, enabled = enabled) { Text("Send now") }
            TextButton(onClick = onMail, enabled = enabled) { Text("Send by email instead") }
            TextButton(onClick = onDelete, enabled = enabled) { Text("Delete") }
        }
    }
}
