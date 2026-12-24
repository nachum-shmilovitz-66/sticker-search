package com.stickersearch

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.saveable.rememberSaveable
import com.stickersearch.ui.GreenDot
import com.stickersearch.ui.StickerTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Keyboard settings, the online describer, library files, and diagnostics. */
class SettingsActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var message by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { StickerTheme { Screen() } }
    }

    /** Runs file work off the main thread and reports the outcome in a snackbar. */
    private fun run(work: () -> String) {
        worker.execute {
            // Throwable: a hostile backup file may run the phone out of memory; report it, don't crash.
            val msg = try { work() } catch (e: Throwable) { "Failed: ${e.message ?: e.javaClass.simpleName}" }
            runOnUiThread { message = msg }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen() {
        val prefs = remember { KeyboardPrefs(this) }
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); message = null } }
        var pendingDescriptions by remember { mutableStateOf<Map<String, String>?>(null) }
        var confirmClear by remember { mutableStateOf(false) }
        val stamp = remember { SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date()) }

        val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            run { contentResolver.openOutputStream(uri)!!.use { "Backed up ${Backup.write(this, it)} stickers" } }
        }
        val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            run {
                val r = contentResolver.openInputStream(uri)!!.use { Backup.restore(this, it) }
                buildString {
                    append("Restored: ${r.added} added, ${r.merged} already there")
                    if (r.missing > 0) append(", ${r.missing} not in WhatsApp's folder")
                }
            }
        }
        val exportTodo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            run { contentResolver.openOutputStream(uri)!!.use { "Exported ${Backup.writeUndescribed(this, it)} stickers without a description" } }
        }
        val exportDesc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            run { contentResolver.openOutputStream(uri)!!.use { "Exported ${Backup.writeDescriptions(this, it)} descriptions" } }
        }
        val exportGemini = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            run { contentResolver.openOutputStream(uri)!!.use { "Exported ${Backup.writeDescriptions(this, it, Describer.Provider.GEMINI)} Gemini descriptions" } }
        }
        val exportClaude = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            run { contentResolver.openOutputStream(uri)!!.use { "Exported ${Backup.writeDescriptions(this, it, Describer.Provider.CLAUDE)} Claude descriptions" } }
        }
        val exportOpenAi = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            run { contentResolver.openOutputStream(uri)!!.use { "Exported ${Backup.writeDescriptions(this, it, Describer.Provider.OPENAI)} OpenAI descriptions" } }
        }
        val importDesc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            worker.execute {
                val map = runCatching { contentResolver.openInputStream(uri)!!.use { Backup.readDescriptions(it) } }
                runOnUiThread {
                    map.onSuccess { pendingDescriptions = it }.onFailure { message = "Not a descriptions file: ${it.message}" }
                }
            }
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    title = { Text("Settings") },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { inner ->
            Column(Modifier.padding(inner).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
                Section("Updates")
                UpdateSection()

                Divider()
                Section("Keyboard")
                var hebrew by remember { mutableStateOf(prefs.hebrew) }
                Choice("Start in", listOf("עברית", "English"), if (hebrew) 0 else 1) { hebrew = it == 0; prefs.hebrew = hebrew }
                var keyH by remember { mutableStateOf(prefs.keyHeight) }
                Choice("Key height", KeyboardPrefs.Size.entries.map { it.label }, keyH.ordinal) { keyH = KeyboardPrefs.Size.entries[it]; prefs.keyHeight = keyH }
                var stickerSize by remember { mutableStateOf(prefs.stickerSize) }
                Choice("Sticker size", KeyboardPrefs.Size.entries.map { it.label }, stickerSize.ordinal) { stickerSize = KeyboardPrefs.Size.entries[it]; prefs.stickerSize = stickerSize }
                var numberRow by remember { mutableStateOf(prefs.numberRow) }
                Toggle("Number row", "1–0 above the letters", numberRow) { numberRow = it; prefs.numberRow = it }
                var vibrate by remember { mutableStateOf(prefs.vibrate) }
                Toggle("Vibrate on key press", null, vibrate) { vibrate = it; prefs.vibrate = it }
                var sound by remember { mutableStateOf(prefs.sound) }
                Toggle("Sound on key press", null, sound) { sound = it; prefs.sound = it }

                Divider()
                Section("Describe with AI")
                var provider by remember { mutableStateOf(Describer.provider(this@SettingsActivity)) }
                Choice("Describe with", Describer.Provider.entries.map { it.label }, provider.ordinal) {
                    provider = Describer.Provider.entries[it]; Describer.setProvider(this@SettingsActivity, provider)
                }
                val ctx = this@SettingsActivity
                val intro = when (provider) {
                    Describer.Provider.GEMINI ->
                        "Google Gemini has a free tier: create a free API key at aistudio.google.com and paste it here. " +
                            "Free keys allow about 500 stickers a day with Flash-Lite. When you tap Describe, each sticker image " +
                            "is sent to Google; nothing else is sent, and nothing at all without a key."
                    Describer.Provider.CLAUDE ->
                        "Uses your own Claude API key from platform.claude.com (paid per use from your Console credits; " +
                            "a claude.ai subscription doesn't include it). When you tap Describe, each sticker image is sent to " +
                            "Anthropic; nothing else is sent, and nothing at all without a key."
                    Describer.Provider.OPENAI ->
                        "Uses your own OpenAI API key from platform.openai.com (paid per use from your API credits; " +
                            "a ChatGPT subscription doesn't include it). When you tap Describe, each sticker image is sent to " +
                            "OpenAI; nothing else is sent, and nothing at all without a key."
                }
                key(provider) {
                    Text(intro, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
                    KeyField("${provider.label} API key", Describer.key(ctx, provider)) {
                        when (provider) {
                            Describer.Provider.GEMINI -> Describer.setApiKey(ctx, it)
                            Describer.Provider.CLAUDE -> Describer.setClaudeKey(ctx, it)
                            Describer.Provider.OPENAI -> Describer.setOpenAiKey(ctx, it)
                        }
                    }
                    ModelList(provider)
                    if (provider != Describer.Provider.GEMINI) {
                        var par by remember { mutableStateOf(Describer.claudeParallel(ctx)) }
                        Choice("Stickers at once", Describer.PARALLEL_CHOICES.map { it.toString() }, Describer.PARALLEL_CHOICES.indexOf(par)) {
                            par = Describer.PARALLEL_CHOICES[it]; Describer.setClaudeParallel(ctx, par)
                        }
                        Hint(
                            "More is faster. New API accounts allow a limited number of requests a minute; if ${provider.label} asks " +
                                "to slow down, the app waits and carries on. The cost is the same either way. This setting is shared by Claude and OpenAI."
                        )
                    }
                    Hint(
                        "Estimates assume about ${ClaudeDescriber.TOKENS_IN} tokens in and ${ClaudeDescriber.TOKENS_OUT} out per sticker; " +
                            (if (provider == Describer.Provider.GEMINI) "free keys pay nothing, and models that think more can cost more. "
                            else "your account's usage page shows the real cost. ") +
                            (if (provider == Describer.Provider.OPENAI) "OpenAI's names and prices may have changed: type another model name if one is refused. " else "") +
                            "Try one sticker with Suggest first."
                    )
                    val (label, url) = when (provider) {
                        Describer.Provider.GEMINI -> "Get a free key" to "https://aistudio.google.com/apikey"
                        Describer.Provider.CLAUDE -> "Get a key" to "https://platform.claude.com/settings/keys"
                        Describer.Provider.OPENAI -> "Get a key" to "https://platform.openai.com/api-keys"
                    }
                    Row(Modifier.padding(horizontal = 8.dp)) {
                        TextButton(onClick = { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) { Text(label) }
                    }
                }

                Divider()
                Section("Library")
                Action("Back up", "Save your stickers and descriptions to one file") { backup.launch("sticker-search-$stamp.zip") }
                Action("Restore from backup", "Adds stickers from a backup; keeps what's already here") { restore.launch(arrayOf("application/zip", "application/octet-stream")) }
                Action("Export stickers without a description", "Their images and an empty descriptions.json, to describe on a computer") { exportTodo.launch("stickers-to-describe-$stamp.zip") }
                Action("Export descriptions", "All descriptions as a JSON file") { exportDesc.launch("descriptions-$stamp.json") }
                Action("Export Gemini's descriptions", "The texts Gemini wrote on this phone, same format, to compare") { exportGemini.launch("descriptions-gemini-$stamp.json") }
                Action("Export Claude's descriptions", "The texts Claude wrote on this phone, same format, to compare") { exportClaude.launch("descriptions-claude-phone-$stamp.json") }
                Action("Export OpenAI's descriptions", "The texts OpenAI wrote on this phone, same format, to compare") { exportOpenAi.launch("descriptions-openai-$stamp.json") }
                Action("Import descriptions", "From a descriptions JSON file, matched by file name") { importDesc.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                Action("Remove all stickers", "Start over with an empty library. WhatsApp's own files are never touched.") { confirmClear = true }

                Divider()
                Section("Diagnostics")
                Text(
                    "Last chat box: " + (prefs.lastTarget ?: "none yet"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        if (confirmClear) {
            val count = remember { StickerStore.all(this).size }
            val hasReady = remember { StickerStore.hasReadyDescriptions(this) }
            var forgetReady by remember { mutableStateOf(true) }
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text("Remove all $count stickers?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Your library is emptied: copied stickers are deleted and links are forgotten. Their descriptions and the AI texts go too. WhatsApp's stickers stay in WhatsApp, so you can add them again.")
                        Text("This can't be undone. To keep the descriptions, tap Cancel and use Export descriptions or Back up first.", fontWeight = FontWeight.SemiBold)
                        if (hasReady) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = forgetReady, onCheckedChange = { forgetReady = it })
                            Text("Also delete the computer's descriptions, so stickers added again start without any", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmClear = false
                            val n = StickerStore.clear(this, forgetReady)
                            Images.evictAll()
                            message = "Removed $n stickers. Add them again with Add stickers → Choose from WhatsApp."
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Remove all") }
                },
                dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
            )
        }

        pendingDescriptions?.let { map ->
            AlertDialog(
                onDismissRequest = { pendingDescriptions = null },
                title = { Text("Import ${map.size} descriptions") },
                text = { Text("Fill in only stickers without a description, or also replace descriptions you already have?") },
                confirmButton = {
                    TextButton(onClick = {
                        pendingDescriptions = null
                        run { "Replaced or added ${StickerStore.applyDescriptions(this, map, replace = true)} descriptions" }
                    }) { Text("Replace too") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        pendingDescriptions = null
                        run { "Added ${StickerStore.applyDescriptions(this, map, replace = false)} descriptions" }
                    }) { Text("Only empty") }
                },
            )
        }
    }

    /** The new version, its download and Android's install question; or when the last check was. */
    @Composable
    private fun UpdateSection() {
        val ctx = this
        var newer by remember { mutableStateOf(Updates.newer(ctx)) }
        var checked by remember { mutableStateOf(Updates.lastAnswer(ctx)) }
        var checking by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf<String?>(null) }
        var explain by remember { mutableStateOf(false) }
        // Set while the user is on Android's permission page; the download starts when they come back.
        var waiting by rememberSaveable { mutableStateOf(false) }
        var asked by rememberSaveable { mutableStateOf<String?>(null) }
        var resumed by remember { mutableStateOf(false) }
        // A download of a version that isn't the newest any more doesn't count.
        val state = UpdateDownload.state.let { if (it is UpdateDownload.State.Ready && it.release.version != newer?.version) UpdateDownload.State.Idle else it }

        fun download() {
            val r = newer ?: return
            if (UpdateDownload.canInstall(ctx)) UpdateDownload.start(ctx, r) else explain = true
        }
        LifecycleResumeEffect(Unit) {
            resumed = true
            newer = Updates.newer(ctx); checked = Updates.lastAnswer(ctx)
            newer?.let { Updates.markSeen(ctx, it.version) }
            if (waiting) { waiting = false; if (UpdateDownload.canInstall(ctx)) newer?.let { UpdateDownload.start(ctx, it) } }
            onPauseOrDispose { resumed = false }
        }
        // Android's question opens by itself once per download, and only while this screen is in front.
        LaunchedEffect(state, resumed) {
            if (state is UpdateDownload.State.Ready && resumed && asked != state.file.name) {
                asked = state.file.name
                UpdateDownload.install(ctx, state)
            }
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val r = newer
            if (r != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GreenDot()
                    Text("Version ${r.version} is available", style = MaterialTheme.typography.titleMedium)
                }
                if (r.notes.isNotEmpty()) Text(r.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (state) {
                    is UpdateDownload.State.Downloading -> {
                        LinearProgressIndicator(progress = { state.done.toFloat() / state.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${Feedback.sizeText(state.done)} of ${Feedback.sizeText(state.total)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { UpdateDownload.cancel() }) { Text("Cancel") }
                        }
                    }
                    is UpdateDownload.State.Ready -> {
                        Text("Downloaded and checked. Android asks before it installs.", style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { UpdateDownload.install(ctx, state) }) { Text("Install") }
                    }
                    is UpdateDownload.State.Failed -> {
                        Text(state.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = ::download) { Text("Try again") }
                        TextButton(onClick = {
                            try { startActivity(Updates.pageIntent(r.version)) }
                            catch (_: android.content.ActivityNotFoundException) { message = "No browser was found." }
                        }) { Text("Open the release page", style = MaterialTheme.typography.bodySmall) }
                    }
                    UpdateDownload.State.Idle -> Button(onClick = ::download) { Text("Download and install") }
                }
            } else {
                Text(if (checked == null) "Not checked yet" else "You have the newest version", style = MaterialTheme.typography.titleMedium)
                Text("Version ${Updates.installed(ctx)}" + (checked?.let { ". Last checked " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(it)) } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (state !is UpdateDownload.State.Downloading) TextButton(enabled = !checking, onClick = {
                checking = true; problem = null
                worker.execute {
                    val why = Updates.check(applicationContext, force = true)
                    runOnUiThread { checking = false; problem = why; newer = Updates.newer(ctx); checked = Updates.lastAnswer(ctx) }
                }
            }) { Text(if (checking) "Checking…" else "Check now") }
        }
        var on by remember { mutableStateOf(Updates.enabled(ctx)) }
        Toggle("Tell me about new versions", "Checks GitHub when you open the app and once a day. Nothing is downloaded until you ask.", on) {
            on = it; Updates.setEnabled(ctx, it)
            if (it && android.os.Build.VERSION.SDK_INT >= 33 && !Updates.mayNotify(ctx))
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        if (explain) AlertDialog(
            onDismissRequest = { explain = false },
            title = { Text("Let Sticker Search install its updates") },
            text = { Text("Android needs your permission once: turn on \"Allow from this source\" on the next screen, then come back here and the download starts.") },
            confirmButton = {
                TextButton(onClick = {
                    explain = false; waiting = true
                    if (!UpdateDownload.openInstallPermission(ctx)) { waiting = false; message = "Android's permission page couldn't be opened." }
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { explain = false }) { Text("Cancel") } },
        )
    }

    @Composable
    private fun Section(title: String) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp))
    }

    @Composable
    private fun Divider() = HorizontalDivider(Modifier.padding(top = 16.dp))

    @OptIn(ExperimentalMaterial3Api::class)
    /** A password-style field for an API key, saved as it is typed. */
    @Composable
    private fun KeyField(label: String, initial: String, onChange: (String) -> Unit) {
        var key by remember(label) { mutableStateOf(initial) }
        var showKey by remember(label) { mutableStateOf(false) }
        // While a key is readable, keep it out of screenshots, screen sharing and the Recents thumbnail.
        DisposableEffect(showKey) {
            val shown = showKey   // the value this effect started with; showKey itself has changed by onDispose
            if (shown) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { if (shown) window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
        }
        // Leaving the screen hides the key again.
        LifecycleResumeEffect(label) { onPauseOrDispose { showKey = false } }
        OutlinedTextField(
            value = key,
            onValueChange = { key = it.trim(); onChange(key) },
            label = { Text(label) },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            trailingIcon = { TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }

    /** Small grey note under a setting. */
    @Composable
    private fun Hint(text: String) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
    }

    /** The models [p] offers, with prices and estimates, plus a field for any other model name. */
    @Composable
    private fun ModelList(p: Describer.Provider) {
        val ctx = this
        var chosen by remember(p) { mutableStateOf(Describer.chosenModel(ctx, p)) }
        val todo = remember(p) { StickerStore.all(ctx).count { it.textBy(p).isBlank() } }
        Text(
            "${p.label} model · prices per million tokens (in / out), and an estimate for describing stickers",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
        )
        val pick = { id: String -> chosen = id; Describer.setChosenModel(ctx, p, id) }
        for (m in Describer.models(p)) {
            Row(
                Modifier.fillMaxWidth().clickable { pick(m.id) }.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = chosen == m.id, onClick = { pick(m.id) })
                Column(Modifier.weight(1f)) {
                    Text("${m.name} · ${m.note}", style = MaterialTheme.typography.bodyLarge)
                    val forAll = if (todo > 0) " · ${ClaudeDescriber.money(m.cost(todo))} for your $todo" else ""
                    Text(
                        "${ClaudeDescriber.price(m.inPerM)} / ${ClaudeDescriber.price(m.outPerM)} · ${ClaudeDescriber.money(m.cost(1000))} per 1,000 stickers$forAll",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        val custom = Describer.priceOf(p, chosen) == null
        OutlinedTextField(
            value = if (custom) chosen else "",
            onValueChange = { t -> val v = t.trim(); if (v.isEmpty()) pick(Describer.models(p).first().id) else pick(v) },
            label = { Text("Other model name") },
            supportingText = { Text(if (custom) "Using this model; its price isn't on the list" else "Type a model name to use one that isn't listed") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
    }

    @Composable
    private fun Choice(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                options.forEachIndexed { i, label ->
                    SegmentedButton(selected = i == selected, onClick = { onSelect(i) }, shape = SegmentedButtonDefaults.itemShape(i, options.size)) { Text(label) }
                }
            }
        }
    }

    @Composable
    private fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = subtitle?.let { { Text(it) } },
            trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable { onChange(!checked) },
        )
    }

    @Composable
    private fun Action(title: String, subtitle: String, onClick: () -> Unit) {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = { Text(subtitle) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable(onClick = onClick),
        )
    }
}
