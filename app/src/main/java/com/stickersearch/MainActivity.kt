package com.stickersearch

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Create
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.stickersearch.ui.FeedbackDialog
import com.stickersearch.ui.GreenDot
import com.stickersearch.ui.UpdateDot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.stickersearch.ui.StickerPreview
import com.stickersearch.ui.StickerTheme
import com.stickersearch.ui.StickerTile
import com.stickersearch.ui.rememberStickerThumb
import java.util.concurrent.Executors

/** The library: keyboard setup, your stickers, descriptions, adding and syncing. */
class MainActivity : ComponentActivity() {
    private var version by mutableIntStateOf(0)          // bumped when the library changes
    private var keyboardOn by mutableStateOf(false)
    private var newInWhatsApp by mutableStateOf<Int?>(null)
    private var message by mutableStateOf<String?>(null)
    private var problems by mutableStateOf<List<Problem>>(emptyList())
    private var pendingShare by mutableStateOf<List<Uri>?>(null)
    /** A long job running in the background (describing or copying), shown as a progress card. */
    private var work by mutableStateOf<Work?>(null)
    private val stopWork = java.util.concurrent.atomic.AtomicBoolean(false)
    /** Stickers waiting for the user to confirm a paid Describe all (Claude or OpenAI); 0 when not asking. */
    private var askDescribe by mutableStateOf(0)
    /** A newer version to show a card for, or null. */
    private var update by mutableStateOf<String?>(null)
    /** Shows the green dot; unlike the card, Later doesn't hide it. */
    private var newVersion by mutableStateOf(false)
    /** Opened anew, not turned or restored: the next look for a new version doesn't wait. */
    private var freshStart = false
    private fun refreshUpdate() { update = Updates.forCard(this); newVersion = Updates.available(this) != null }

    /** An Android setting the app needs that isn't on, and where to fix it. */
    private class Problem(val title: String, val detail: String, val action: String, val fix: () -> Unit)
    private val worker = Executors.newSingleThreadExecutor()

    private enum class Filter { ALL, UNTAGGED, DESCRIBED, MOST_USED }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        freshStart = savedInstanceState == null
        Thread {
            Feedback.cleanup(this)   // report zips a mail app had its chance to read
            Outbox.settle(applicationContext)
            Updates.schedule(applicationContext)
            Updates.clearOldNotification(this)
            UpdateDownload.cleanup(this)
        }.start()
        handleShare(intent)
        setContent { StickerTheme { LibraryScreen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onStart() {
        super.onStart()
        // Describe all runs on without the screen; follow its progress while the app is shown.
        work = DescribeJob.work ?: work?.takeIf { !it.title.startsWith("Describing") }
        DescribeJob.listener = { w, msg -> work = w; version++; if (msg != null) message = msg }
        DescribeJob.unseenMessage?.let { message = it; DescribeJob.unseenMessage = null }
    }

    override fun onStop() {
        DescribeJob.listener = null
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        StickerStore.applyReadyDescriptions(this)
        refreshKeyboardState()
        version++
        countNew()
        refreshUpdate()
        val start = freshStart
        freshStart = false
        Thread {
            Updates.check(applicationContext, start = start)
            runOnUiThread { refreshUpdate() }
        }.start()
        // Once, and not on a first start: so a new version can be told when only the keyboard is used.
        if (android.os.Build.VERSION.SDK_INT >= 33 && StickerStore.all(this).isNotEmpty() && Updates.shouldAskPermission(this))
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    /**
     * What the app needs from Android, checked each time it comes to the front: the keyboard
     * turned on, the folder permission for linked stickers, and WhatsApp itself.
     */
    private fun checkSetup() {
        val list = mutableListOf<Problem>()
        if (!keyboardOn) list += Problem(
            "Keyboard is off", "Turn on Sticker Search in Android's keyboard settings.", "Turn on",
        ) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        if (StickerStore.all(this).any { it.linked } && WhatsAppFolder.tree(this) == null) list += Problem(
            "No access to WhatsApp's stickers", "Your stickers can't load. Choose the \"WhatsApp Stickers\" folder again.", "Choose",
        ) { openPicker(newOnly = false) }
        val wa = StickerKeyboardService.WHATSAPP_APPS.any { pkg ->
            runCatching { packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }
        if (!wa) list += Problem(
            "WhatsApp isn't installed", "The keyboard works only in WhatsApp.", "Get it",
        ) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.whatsapp"))) }
        problems = list
    }

    /**
     * Asks the chosen AI (Gemini, Claude or OpenAI) to describe every sticker it hasn't described yet,
     * in the background ([DescribeJob], which keeps going when the app is closed): stickers
     * without a description first. Its text is stored in
     * its own field beside the description (never replacing it) so they can be compared; a sticker
     * without a description gets it as its description too. Stopping and starting again carries on.
     */
    private fun describeAll(confirmed: Boolean = false) {
        if (work != null || DescribeJob.work != null) return
        val p = Describer.provider(this)
        if (!Describer.ready(this)) {
            message = "Add your ${p.label} API key in Settings first"
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        val todo = StickerStore.all(this).filter { it.textBy(p).isBlank() }.sortedBy { it.description.isNotBlank() }
        if (todo.isEmpty()) { message = "${p.label} has described every sticker"; return }
        if (p != Describer.Provider.GEMINI && !confirmed) { askDescribe = todo.size; return } // it costs money: ask first
        // So the progress notification shows (Android 13+); describing works either way.
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        DescribeJob.start(this, p, todo)
    }

    /**
     * Copies every linked sticker (a link to WhatsApp's folder) into the app's own storage, so
     * the library no longer depends on WhatsApp keeping its files. Descriptions are kept.
     */
    private fun copyAll() {
        if (work != null || DescribeJob.work != null) return
        val todo = StickerStore.all(this).filter { it.linked }
        if (todo.isEmpty()) return
        stopWork.set(false)
        work = Work("Copying into the app", 0, todo.size)
        val app = applicationContext
        worker.execute {
            var copied = 0; var failed = 0; var n = 0
            for (s in todo) {
                if (stopWork.get()) break
                val c = try {
                    app.contentResolver.openInputStream(Uri.parse(s.source))?.use { Backup.readLimited(it, MAX_IMPORT_BYTES.toLong()) }
                        ?.let { Images.toSticker(it) }
                } catch (e: Throwable) { null }
                if (c == null) failed++
                else if (StickerStore.copyLinked(app, s.id, c.bytes, c.animated, c.ext) != StickerStore.CopyResult.GONE) {
                    copied++; Images.evict(s.source)
                }
                n++
                if (n % 10 == 0 || n == todo.size) { val d = n; runOnUiThread { work = Work("Copying into the app", d, todo.size); version++ } }
            }
            val msg = "Copied $copied into the app" + if (failed > 0) " · $failed couldn't be read (gone from WhatsApp?)" else ""
            runOnUiThread { work = null; version++; message = msg }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshKeyboardState()
    }

    private fun refreshKeyboardState() {
        keyboardOn = getSystemService(InputMethodManager::class.java)
            .enabledInputMethodList.any { it.packageName == packageName }
        checkSetup()
    }

    /** How many WhatsApp stickers are new since the last sync (for the Sync card). */
    private fun countNew() {
        val app = applicationContext
        worker.execute {
            val n = try {
                WhatsAppFolder.tree(app)?.let { WhatsAppFolder.newSince(app, WhatsAppFolder.list(app, it)).size }
            } catch (e: Exception) { null }
            runOnUiThread { newInWhatsApp = n }
        }
    }

    private fun openPicker(newOnly: Boolean) =
        startActivity(Intent(this, PickerActivity::class.java).putExtra(PickerActivity.EXTRA_NEW_ONLY, newOnly))

    // ---- screen ----

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun LibraryScreen() {
        val v = version
        var query by remember { mutableStateOf("") }
        var filter by remember { mutableStateOf(Filter.ALL) }
        var listView by remember { mutableStateOf(false) }
        var editing by remember { mutableStateOf<Sticker?>(null) }
        var showAdd by remember { mutableStateOf(false) }
        var showHelp by remember { mutableStateOf(false) }
        var showAbout by remember { mutableStateOf(false) }
        var showFeedback by remember { mutableStateOf(false) }
        var feedbackShot by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
        var menu by remember { mutableStateOf(false) }
        val snackbar = remember { SnackbarHostState() }
        val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) import(uris)
        }

        val all = remember(v) { StickerStore.all(this) }
        val untagged = all.count { it.description.isBlank() }
        val linkedCount = all.count { it.linked }
        val ai = remember(v) { Describer.provider(this) }
        val noGemini = all.count { it.textBy(ai).isBlank() }
        var hideCopy by remember { mutableStateOf(false) }
        var confirmCopy by remember { mutableStateOf(false) }
        val shown = remember(v, query, filter) {
            val base = if (query.isBlank()) all else StickerStore.search(this, query)
            when (filter) {
                Filter.ALL -> if (query.isBlank()) base.sortedWith(compareBy<Sticker> { it.description.isNotBlank() }.thenByDescending { it.added }) else base
                Filter.UNTAGGED -> base.filter { it.description.isBlank() }
                Filter.DESCRIBED -> base.filter { it.description.isNotBlank() }
                Filter.MOST_USED -> base.filter { it.uses > 0 }.sortedByDescending { it.uses }
            }
        }

        LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); message = null } }

        val scroll = TopAppBarDefaults.pinnedScrollBehavior()
        Scaffold(
            modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("Sticker Search", fontWeight = FontWeight.SemiBold)
                            Text(
                                when {
                                    all.isEmpty() -> "No stickers yet"
                                    untagged > 0 -> "${all.size} stickers · $untagged need a description"
                                    else -> "${all.size} stickers"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { openPicker(newOnly = true) }) { Icon(Icons.Filled.Refresh, "Sync with WhatsApp") }
                        Box {
                            IconButton(onClick = { menu = true }) { UpdateDot(newVersion) { Icon(Icons.Filled.MoreVert, if (newVersion) "More, new version available" else "More") } }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (linkedCount > 0) DropdownMenuItem(text = { Text("Copy all into the app") }, onClick = { menu = false; confirmCopy = true })
                                if (noGemini > 0) DropdownMenuItem(text = { Text("Describe all with ${ai.label}") }, onClick = { menu = false; describeAll() })
                                DropdownMenuItem(text = { Text("How to use") }, onClick = { menu = false; showHelp = true })
                                DropdownMenuItem(text = { Text("Settings") }, trailingIcon = if (newVersion) ({ GreenDot(Modifier.semantics { contentDescription = "new version available" }) }) else null, onClick = { menu = false; startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) })
                                DropdownMenuItem(text = { Text("Send feedback") }, onClick = {
                                    menu = false
                                    // The screen as it is now, before the dialog covers it (the menu is its own window).
                                    // PixelCopy, not drawToBitmap: the stickers are GPU bitmaps a software canvas can't draw.
                                    val root = window.decorView
                                    val shot = runCatching { android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888) }.getOrNull()
                                    if (shot == null) { feedbackShot = null; showFeedback = true }
                                    else runCatching {
                                        android.view.PixelCopy.request(window, shot, { result ->
                                            feedbackShot = shot.takeIf { result == android.view.PixelCopy.SUCCESS }
                                            showFeedback = true
                                        }, android.os.Handler(mainLooper))
                                    }.onFailure { feedbackShot = null; showFeedback = true }
                                })
                                DropdownMenuItem(text = { Text("About") }, onClick = { menu = false; showAbout = true })
                            }
                        }
                    },
                    scrollBehavior = scroll,
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { showAdd = true },
                    icon = { Icon(Icons.Filled.Add, null) },
                    text = { Text("Add stickers") },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { inner ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(62.dp),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = inner.calculateTopPadding() + 4.dp, bottom = inner.calculateBottomPadding() + 96.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { SearchField(query) { query = it } }
                update?.let { u ->
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        LaunchedEffect(u) { Updates.markSeen(this@MainActivity, u) }
                        UpdateCard(u, onOpen = ::openUpdates, onLater = { Updates.later(this@MainActivity, u); update = null })
                    }
                }
                for (p in problems) {
                    item(span = { GridItemSpan(maxLineSpan) }) { ProblemCard(p) }
                }
                work?.let { w ->
                    item(span = { GridItemSpan(maxLineSpan) }) { WorkCard(w) { stopWork.set(true); DescribeJob.stop.set(true) } }
                }
                if (work == null && linkedCount > 0 && !hideCopy) {
                    item(span = { GridItemSpan(maxLineSpan) }) { CopyCard(linkedCount, onCopy = { confirmCopy = true }, onLater = { hideCopy = true }) }
                }
                // Only while some sticker has no description at all; adding another AI's text to compare is in the ⋮ menu.
                if (work == null && untagged > 0) {
                    item(span = { GridItemSpan(maxLineSpan) }) { DescribeCard(untagged, ai.label) { describeAll() } }
                }
                if (all.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SetupCard(keyboardOn, all.isNotEmpty(), onAdd = { showAdd = true }, onHelp = { showHelp = true }) }
                }
                val n = newInWhatsApp ?: 0
                if (n > 0 && all.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SyncCard(n) { openPicker(newOnly = true) } }
                }
                if (all.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item { FilterChip(filter == Filter.ALL, { filter = Filter.ALL }, { Text("All ${all.size}") }) }
                            item { FilterChip(filter == Filter.UNTAGGED, { filter = Filter.UNTAGGED }, { Text("Needs description $untagged") }) }
                            item { FilterChip(filter == Filter.DESCRIBED, { filter = Filter.DESCRIBED }, { Text("Described ${all.size - untagged}") }) }
                            item { FilterChip(filter == Filter.MOST_USED, { filter = Filter.MOST_USED }, { Text("Most used") }) }
                            item { FilterChip(listView, { listView = !listView }, { Text("Show descriptions") }) }
                        }
                    }
                }
                if (listView) {
                    items(shown, key = { it.id }, span = { GridItemSpan(maxLineSpan) }) { s ->
                        DescriptionRow(s, Modifier.animateItem()) { editing = s }
                    }
                } else items(shown, key = { it.id }) { s ->
                    StickerTile(
                        bitmap = rememberStickerThumb(s),
                        dot = s.description.isBlank(),
                        modifier = Modifier.animateItem().clip(MaterialTheme.shapes.medium).clickable { editing = s },
                    )
                }
                if (shown.isEmpty() && all.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            if (query.isNotBlank()) "No sticker matches \"$query\"" else "Nothing here",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        )
                    }
                }
            }
        }

        if (showAdd) AddSheet(
            newCount = newInWhatsApp,
            onDismiss = { showAdd = false },
            onWhatsApp = { showAdd = false; openPicker(newOnly = false) },
            onSync = { showAdd = false; openPicker(newOnly = true) },
            onGallery = { showAdd = false; pickImages.launch(arrayOf("image/*")) },
        )
        editing?.let { s ->
            EditSheet(
                s = s,
                onDismiss = { editing = null },
                onSave = { text, next ->
                    StickerStore.setDescription(this, s.id, text)
                    version++
                    editing = if (next) StickerStore.all(this)
                        .sortedByDescending { it.added }
                        .firstOrNull { it.id != s.id && it.description.isBlank() }
                        .also { if (it == null) message = "Every sticker has a description" }
                    else null
                },
                onRemove = {
                    StickerStore.delete(this, s.id); Images.evict(s.source.ifEmpty { s.file })
                    editing = null; version++; message = "Removed from Sticker Search. It's still in WhatsApp."
                },
            )
        }
        if (showHelp) HelpDialog { showHelp = false }
        if (showFeedback) FeedbackDialog(
            version = remember { runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?" },
            screenshot = feedbackShot,
            onDismiss = { showFeedback = false; feedbackShot = null },
            onSent = { message = "Feedback sent. Thank you." },
        )
        pendingShare?.let { uris ->
            AlertDialog(
                onDismissRequest = { pendingShare = null },
                title = { Text("Add ${uris.size} image${if (uris.size == 1) "" else "s"}?") },
                text = { Text("They'll become stickers in your library and show up in the keyboard.") },
                confirmButton = { TextButton(onClick = { pendingShare = null; import(uris) }) { Text("Add") } },
                dismissButton = { TextButton(onClick = { pendingShare = null }) { Text("Cancel") } },
            )
        }
        if (showAbout) AboutDialog { showAbout = false }
        if (askDescribe > 0) {
            val ai = Describer.provider(this)
            val id = Describer.chosenModel(this, ai)
            val m = Describer.priceOf(ai, id)
            AlertDialog(
                onDismissRequest = { askDescribe = 0 },
                title = { Text("Describe $askDescribe stickers with ${ai.label}?") },
                text = {
                    Text(
                        (if (m != null) "Model: ${m.name}. Estimated cost: ${ClaudeDescriber.money(m.cost(askDescribe))}, charged to your ${ai.label} API account. "
                        else "Model: $id. ") + "You can stop at any time; Describe carries on later. Change the model in Settings."
                    )
                },
                confirmButton = { TextButton(onClick = { askDescribe = 0; describeAll(confirmed = true) }) { Text("Describe") } },
                dismissButton = {
                    Row {
                        TextButton(onClick = { askDescribe = 0; startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }) { Text("Settings") }
                        TextButton(onClick = { askDescribe = 0 }) { Text("Cancel") }
                    }
                },
            )
        }
        if (confirmCopy) AlertDialog(
            onDismissRequest = { confirmCopy = false },
            title = { Text("Copy $linkedCount stickers into the app?") },
            text = { Text("Right now they're links to WhatsApp's sticker folder. Copies stay even if WhatsApp deletes its files, and backups include them. Descriptions are kept. Takes about ${(linkedCount * 30 + 1023) / 1024} MB.") },
            confirmButton = { TextButton(onClick = { confirmCopy = false; copyAll() }) { Text("Copy") } },
            dismissButton = { TextButton(onClick = { confirmCopy = false }) { Text("Cancel") } },
        )
    }

    @Composable
    private fun SearchField(value: String, onChange: (String) -> Unit) {
        TextField(
            value = value,
            onValueChange = onChange,
            placeholder = { Text("Search · חיפוש") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Clear, "Clear") } },
            singleLine = true,
            shape = MaterialTheme.shapes.extraLarge,
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        )
    }

    @Composable
    private fun ProblemCard(p: Problem) {
        val cs = MaterialTheme.colorScheme
        Card(colors = CardDefaults.cardColors(containerColor = cs.errorContainer, contentColor = cs.onErrorContainer)) {
            Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, null)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(p.title, style = MaterialTheme.typography.titleSmall)
                    Text(p.detail, style = MaterialTheme.typography.bodySmall)
                }
                FilledTonalButton(onClick = p.fix) { Text(p.action) }
            }
        }
    }

    /** Updates is at the top of Settings. */
    private fun openUpdates() = startActivity(Intent(this, SettingsActivity::class.java))

    @Composable
    private fun UpdateCard(v: String, onOpen: () -> Unit, onLater: () -> Unit) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Info, null)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text("Version $v is available", style = MaterialTheme.typography.titleSmall)
                    Text("You have ${Updates.installed(this@MainActivity)}. The app can download and install the new one.", style = MaterialTheme.typography.bodySmall)
                }
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = onOpen) { Text("Update") }
                    TextButton(onClick = onLater) { Text("Later") }
                }
            }
        }
    }

    @Composable
    private fun DescribeCard(untagged: Int, ai: String, onDescribe: () -> Unit) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
            )
        ) {
            Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Create, null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text("$untagged without a description", style = MaterialTheme.typography.titleSmall)
                    Text("Write them with $ai (your own key)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = onDescribe) { Text("Describe") }
            }
        }
    }

    @Composable
    private fun WorkCard(w: Work, onStop: () -> Unit) {
        val done = w.done; val total = w.total
        val frac = if (total == 0) 0f else done / total.toFloat()
        // Plain surface colours: readable in light and dark themes and with any wallpaper colours.
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
            )
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(w.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "$done of $total · ${(frac * 100).toInt()}%",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(onClick = onStop) { Text("Stop") }
                }
                LinearProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
        }
    }

    @Composable
    private fun CopyCard(count: Int, onCopy: () -> Unit, onLater: () -> Unit) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Star, null)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text("$count are links to WhatsApp's folder", style = MaterialTheme.typography.titleSmall)
                    Text("Copy them into the app so they stay even if WhatsApp deletes them", style = MaterialTheme.typography.bodySmall)
                }
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = onCopy) { Text("Copy all") }
                    TextButton(onClick = onLater) { Text("Not now") }
                }
            }
        }
    }

    /** List view: a sticker with its whole description (and Gemini's, if different), to read through and fix. */
    @Composable
    private fun DescriptionRow(s: Sticker, modifier: Modifier, onClick: () -> Unit) {
        Row(
            modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).heightIn(min = 72.dp).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StickerTile(bitmap = rememberStickerThumb(s, 160), modifier = Modifier.size(64.dp))
            Spacer(Modifier.width(12.dp))
            if (s.description.isBlank()) {
                Text("No description · tap to add", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            } else {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(s.description, style = MaterialTheme.typography.bodyMedium)
                    for (p in Describer.Provider.entries) {
                        val t = s.textBy(p)
                        if (t.isNotBlank() && t != s.description) {
                            Text("${p.label}: $t", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SetupCard(keyboardOn: Boolean, hasStickers: Boolean, onAdd: () -> Unit, onHelp: () -> Unit) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Get started", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Step(1, "Turn on the Sticker Search keyboard", keyboardOn, "Turn on") {
                    startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                }
                Step(2, "Add your stickers", hasStickers, "Add", onAdd)
                Step(3, "In a chat, switch to it", false, "How", onHelp)
            }
        }
    }

    @Composable
    private fun Step(n: Int, text: String, done: Boolean, action: String, onClick: () -> Unit) {
        val cs = MaterialTheme.colorScheme
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = if (done) cs.primary else cs.surface, modifier = Modifier.size(28.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    if (done) Icon(Icons.Filled.Check, null, tint = cs.onPrimary, modifier = Modifier.size(18.dp))
                    else Text("$n", style = MaterialTheme.typography.labelLarge)
                }
            }
            Text(text, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyLarge, color = cs.onPrimaryContainer)
            // Not the tonal colour: on this card's background it can be nearly the same.
            if (!done) FilledTonalButton(onClick = onClick, colors = ButtonDefaults.filledTonalButtonColors(containerColor = cs.surface, contentColor = cs.primary)) { Text(action) }
        }
    }

    @Composable
    private fun SyncCard(count: Int, onReview: () -> Unit) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Refresh, null)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text("$count new in WhatsApp", style = MaterialTheme.typography.titleSmall)
                    Text("Received or used since your last sync", style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onReview) { Text("Review") }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun AddSheet(newCount: Int?, onDismiss: () -> Unit, onWhatsApp: () -> Unit, onSync: () -> Unit, onGallery: () -> Unit) {
        ModalBottomSheet(onDismissRequest = onDismiss) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
                Text("Add stickers", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                SheetItem(Icons.Filled.Refresh, "Sync with WhatsApp",
                    if (newCount == null) "Only stickers that are new since your last sync" else "$newCount new since your last sync", onSync)
                SheetItem(Icons.Filled.Star, "Choose from WhatsApp", "All your WhatsApp stickers, most used first", onWhatsApp)
                SheetItem(Icons.Filled.Add, "From gallery or files", "Images are turned into 512×512 stickers", onGallery)
            }
        }
    }

    @Composable
    private fun SheetItem(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = { Text(subtitle) },
            leadingContent = { Icon(icon, null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp),
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun EditSheet(s: Sticker, onDismiss: () -> Unit, onSave: (String, Boolean) -> Unit, onRemove: () -> Unit) {
        var text by remember(s.id) { mutableStateOf(s.description) }
        var confirm by remember { mutableStateOf(false) }
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(
                Modifier.padding(horizontal = 24.dp).navigationBarsPadding().imePadding().padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StickerPreview(s, Modifier.fillMaxWidth().height(200.dp))
                if (s.uses > 0) Text("Sent ${s.uses} times from the keyboard", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterHorizontally))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Description") },
                    supportingText = { Text("Words you'd search for, in Hebrew and English") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                val ai = remember { Describer.provider(this@MainActivity) }
                var aiTexts by remember(s.id) { mutableStateOf(Describer.Provider.entries.associateWith { s.textBy(it) }) }
                for ((p, t) in aiTexts) if (t.isNotBlank() && t != text) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 4.dp)) {
                            Text("${p.label} (on this phone)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                            Text(t, style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { text = t }, modifier = Modifier.align(Alignment.End)) { Text("Use ${p.label}'s") }
                        }
                    }
                }
                var suggesting by remember(s.id) { mutableStateOf(false) }
                TextButton(
                    enabled = !suggesting,
                    onClick = {
                        if (!Describer.ready(this@MainActivity)) {
                            message = "Add your ${ai.label} API key in Settings first"; return@TextButton
                        }
                        suggesting = true
                        val app = applicationContext
                        worker.execute {
                            val r = runCatching {
                                val bmp = Images.decode(StickerStore.imageSource(app, s), 512) ?: error("Can't read the image")
                                Describer.describe(app, bmp).also { StickerStore.setAiDescription(app, s.id, it, fillEmpty = false, provider = ai) }
                            }
                            runOnUiThread {
                                suggesting = false
                                r.onSuccess { aiTexts = aiTexts + (ai to it); if (text.isBlank()) text = it }.onFailure { message = "${ai.label}: ${it.message}" }
                            }
                        }
                    },
                ) {
                    Icon(Icons.Filled.Create, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(if (suggesting) "Asking ${ai.label}…" else "Suggest with ${ai.label}")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { confirm = true }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                        Icon(Icons.Filled.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Remove")
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = { onSave(text, true) }) { Text("Save & next") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { onSave(text, false) }) { Text("Save") }
                }
            }
        }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Remove sticker?") },
            text = { Text("It's removed from Sticker Search only. It stays in WhatsApp.") },
            confirmButton = { TextButton(onClick = { confirm = false; onRemove() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }

    @Composable
    private fun HelpDialog(onDismiss: () -> Unit) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Using the keyboard") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("1. In WhatsApp, tap the message box.")
                    Text("2. Switch keyboards: tap the keyboard icon at the bottom right of the screen, or hold Gboard's space bar, and pick Sticker Search.")
                    Text("3. Type a word in Hebrew or English and tap a sticker to send it.")
                    Text("To go back, tap the keyboard icon at the top left of Sticker Search, or hold its space bar.")
                    Text("New in 0.6.3", fontWeight = FontWeight.SemiBold)
                    Text("• The app looks for a new version every time it starts, not only once a day.")
                    Text("New in 0.6.2", fontWeight = FontWeight.SemiBold)
                    Text("• A small version for trying the update from inside the app. Nothing else has changed.")
                    Text("New in 0.6.1", fontWeight = FontWeight.SemiBold)
                    Text("• Updates install from inside the app: Settings, Updates, Download and install. The app downloads and checks the new version, and Android asks you before it installs. The first time, Android also asks you to allow installs from Sticker Search.")
                    Text("• A green dot on the keyboard's gear and on the ⋮ menu shows that a new version is out. Check now looks for one at once.")
                    Text("• The buttons in Get started are easier to see in light mode.")
                    Text("New in 0.6.0", fontWeight = FontWeight.SemiBold)
                    Text("• Feedback that can't be sent is saved on the phone and sent by itself when you're online. Send feedback lists what's waiting, with Send now, Send by email instead and Delete. Up to 5 reports wait, for up to 14 days.")
                    Text("• When a new version is out, a card and a notification tell you and open its page on GitHub. The app checks once a day; turn it off in Settings under Tell me about new versions.")
                    Text("• The choices in Send feedback no longer break into several lines.")
                    Text("New in 0.5.1", fontWeight = FontWeight.SemiBold)
                    Text("• Send feedback uses the developer's new feedback service, so reports get through again. Reports are kept privately and deleted after 12 months. The largest report is now 12 MB; a bigger one goes through your mail app.")
                    Text("• Send feedback has an optional \"How bad is it?\" choice: Can't work, Annoying or Just an idea. Tap it again to clear it.")
                    Text("New in 0.5.0", fontWeight = FontWeight.SemiBold)
                    Text("• Send feedback has an optional \"Your name or email\" box, so the developer knows who sent it and can reply. It's remembered for next time; clear it to forget it. Reports also include the phone's name.")
                    Text("New in 0.4.1", fontWeight = FontWeight.SemiBold)
                    Text("• Security fixes: a shown API key can't be captured in screenshots or Recents, sent feedback files are deleted, and the keyboard clears its last search before leaving an app other than WhatsApp.")
                    Text("New in 0.4.0", fontWeight = FontWeight.SemiBold)
                    Text("• Send feedback: ⋮ → Send feedback goes straight to the developer, with a progress display while it sends. If it can't get through, your mail app sends it instead.")
                    Text("New in 0.3.7", fontWeight = FontWeight.SemiBold)
                    Text("• Security fixes: safer restore of backup files, stricter checks on images shared to the app, updated libraries.")
                    Text("New in 0.3.6", fontWeight = FontWeight.SemiBold)
                    Text("• The Describe card shows only while some stickers have no description. To add another AI's text beside yours, use ⋮ → Describe all.")
                    Text("New in 0.3.5", fontWeight = FontWeight.SemiBold)
                    Text("• Describe with OpenAI: ⋮ → Settings → Describe with → OpenAI, then paste your own OpenAI API key (platform.openai.com, paid per use).")
                    Text("• Gemini now has a model list with prices too, and each AI has a field for typing a model that isn't listed.")
                    Text("New in 0.3.4", fontWeight = FontWeight.SemiBold)
                    Text("• Describe all keeps going when you leave the app or the screen turns off; a notification shows the progress and has a Stop button.")
                    Text("• New filter: Described shows the stickers that have a description.")
                    Text("• Describe all with Claude works on several stickers at once (8 by default; 4 or 16 in Settings). A sticker Claude can't describe is skipped instead of stopping everything.")
                    Text("New in 0.3.3", fontWeight = FontWeight.SemiBold)
                    Text("• Settings: pick the Claude model from a list with prices. Describe all with Claude shows the estimated cost first.")
                    Text("New in 0.3.2", fontWeight = FontWeight.SemiBold)
                    Text("• Describe with Claude: ⋮ → Settings → Describe with → Claude, then paste your own Claude API key (platform.claude.com, paid per use).")
                    Text("• Each AI's text is kept separately beside yours: Show descriptions lists Gemini's and Claude's, to compare.")
                    Text("• Gemini now uses Flash-Lite by default: its free tier allows about 500 stickers a day.")
                    Text("• Copy all into the app (⋮ menu): your stickers stay even if WhatsApp deletes them.")
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } },
        )
    }

    @Composable
    private fun AboutDialog(onDismiss: () -> Unit) {
        val version = remember { runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "" }
        AlertDialog(
            onDismissRequest = onDismiss,
            icon = { Icon(Icons.Filled.Info, null) },
            title = { Text("Sticker Search") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Version $version", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    remember { Updates.available(this@MainActivity) }?.let { v ->
                        TextButton(onClick = ::openUpdates) { Text("Version $v is available") }
                    }
                    Text("by Shmilovitz", style = MaterialTheme.typography.titleMedium)
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(
                        "Search your WhatsApp stickers by your own words, in Hebrew and English, from a keyboard in any chat.",
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        "Your stickers and descriptions stay on this phone. The internet is used only to describe stickers with your own AI key, to send feedback you write, and to check GitHub for a new version when you open the app and once a day (you can turn that off in Settings).",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
            dismissButton = {
                TextButton(onClick = { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL))) }) { Text("GitHub") }
            },
        )
    }

    // ---- importing images from the gallery or a share ----

    @Suppress("DEPRECATION")
    private fun handleShare(intent: Intent?) {
        val uris = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> return
        }
        setIntent(Intent(this, MainActivity::class.java)) // don't import again on rotation
        // Only other apps' content:// URIs: never file:// paths, never this app's own provider
        // (also when written as "0@authority", which ContentResolver reads as the same provider).
        val safe = uris.filter { u ->
            val auth = u.authority?.substringAfterLast('@') ?: return@filter false
            u.scheme == "content" && !auth.startsWith(packageName) && auth != StickerStore.AUTHORITY &&
                packageManager.resolveContentProvider(auth, 0)?.packageName != packageName
        }
        if (safe.isNotEmpty()) pendingShare = safe // asks before adding (see LibraryScreen)
    }

    private fun import(uris: List<Uri>) {
        message = "Adding ${uris.size} images…"
        worker.execute {
            var added = 0; var dupes = 0; var failed = 0
            for (u in uris) {
                try {
                    val bytes = contentResolver.openInputStream(u)?.use { input ->
                        Backup.readLimited(input, MAX_IMPORT_BYTES.toLong())
                    }
                    val c = bytes?.let { Images.toSticker(it) }
                    when {
                        c == null -> failed++
                        StickerStore.add(this, c.bytes, c.animated, c.ext) == null -> dupes++
                        else -> added++
                    }
                } catch (e: Throwable) { // includes OutOfMemoryError from a hostile image
                    failed++
                }
            }
            runOnUiThread {
                val parts = mutableListOf("Added $added")
                if (dupes > 0) parts.add("$dupes already there")
                if (failed > 0) parts.add("$failed couldn't be read")
                message = parts.joinToString(" · ")
                version++
            }
        }
    }

    companion object {
        private const val MAX_IMPORT_BYTES = 8 * 1024 * 1024
        const val REPO_URL = "https://github.com/nachum-shmilovitz-66/sticker-search"
    }
}
