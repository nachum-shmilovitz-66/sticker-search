package com.stickersearch.ui

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.stickersearch.Feedback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a feedback send stands; drives the status area under the form. */
sealed interface FeedbackPhase {
    data object Editing : FeedbackPhase
    data class Packing(val started: Long) : FeedbackPhase
    data class Uploading(val started: Long, val bytes: Long) : FeedbackPhase
    data object Sent : FeedbackPhase
    /** [report] is set when the zip exists, so the mail app can still send it. */
    data class Failed(val reason: String, val report: Feedback.Report?) : FeedbackPhase
}

private val Green = Color(0xFF2E7D32)
private val Amber = Color(0xFFB26A00)

/**
 * ⋮ → Send feedback. [screenshot] is the app screen, taken before this dialog opened.
 * [onSent] runs after the dialog closed itself following a successful send.
 */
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
            val report = try {
                withContext(Dispatchers.IO) { Feedback.pack(ctx, version, category, text, screenshot.takeIf { withShot }, contact, impact) }
            } catch (e: Throwable) {   // Throwable: a big screenshot can run the phone out of memory
                if (e is kotlinx.coroutines.CancellationException) throw e
                phase = FeedbackPhase.Failed("Couldn't pack the report: ${e.message ?: e.javaClass.simpleName}", null); return@launch
            }
            phase = FeedbackPhase.Uploading(started, report.zip.length())
            try {
                withContext(Dispatchers.IO) { Feedback.send(report) }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                phase = FeedbackPhase.Failed(e.message ?: e.javaClass.simpleName, report); return@launch
            }
            report.zip.delete()   // the service has it now; don't keep the message and screenshot around
            phase = FeedbackPhase.Sent
            delay(1600)
            onDismiss(); onSent()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !busy, dismissOnClickOutside = !busy),
        title = { Text("Send feedback") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Goes straight to the developer. No account needed.", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Feedback.CATEGORIES.forEach { c ->
                        FilterChip(selected = category == c, onClick = { category = c }, enabled = !busy, label = { Text(c) })
                    }
                }
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(20_000) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).testTag("feedback-message"),
                    placeholder = { Text("What happened, or what would you like?") },
                )
                Text("How bad is it? (optional)", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("feedback-impact")) {
                    Feedback.IMPACTS.forEach { (label, value) ->
                        // A second tap on the chosen one clears it.
                        FilterChip(selected = impact == value, onClick = { impact = if (impact == value) "" else value },
                            enabled = !busy, label = { Text(label) })
                    }
                }
                OutlinedTextField(
                    value = contact, onValueChange = { contact = it.take(100) }, enabled = !busy, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("feedback-contact"),
                    label = { Text("Your name or email (optional)") },
                    supportingText = { Text("Lets the developer know who sent this and reply. Remembered for next time.") },
                )
                if (screenshot != null) Row(
                    Modifier.fillMaxWidth().clickable(enabled = !busy) { withShot = !withShot },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = withShot, onCheckedChange = { withShot = it }, enabled = !busy)
                    Text("Attach a screenshot of the app")
                }
                Text("App version, Android version, phone name and model, and sticker count are included.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FeedbackStatus(phase, now)
            }
        },
        confirmButton = {
            when (val p = phase) {
                is FeedbackPhase.Failed -> if (p.report != null) TextButton(onClick = {
                    try { ctx.startActivity(Feedback.mailIntent(ctx, p.report)); onDismiss() }
                    catch (_: ActivityNotFoundException) { phase = p.copy(reason = p.reason + " No mail app was found either.", report = null) }
                }) { Text("Email") } else TextButton(onClick = ::send, enabled = text.isNotBlank()) { Text("Try again") }
                else -> TextButton(onClick = ::send, enabled = !busy && text.isNotBlank()) { Text(if (busy) "Sending…" else "Send") }
            }
        },
        dismissButton = {
            Row {
                if (phase is FeedbackPhase.Failed && (phase as FeedbackPhase.Failed).report != null)
                    TextButton(onClick = ::send) { Text("Try again") }
                TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") }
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
        is FeedbackPhase.Failed -> Text(
            if (phase.report != null) "Couldn't send it directly (${phase.reason}). Tap Email to send the report from your mail app; it's attached. Nothing you typed is lost."
            else phase.reason,
            color = if (phase.report != null) Amber else MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("feedback-status"),
        )
    }
}
