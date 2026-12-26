package com.stickersearch

import android.content.Context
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
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import com.stickersearch.ui.SettingsGear
import com.stickersearch.ui.ChangedNotice
import com.stickersearch.ui.UpdateNotice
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
    /** How many stickers the question before describing is about (0: no question), and whether it is about all of them. */
    private var askDescribe by mutableStateOf(0)
    private var askAll = false
    /** The stickers the question before finding characters is about, or null; [findAgain]: the AI found nothing for them before. */
    private var askFind by mutableStateOf<List<Sticker>?>(null)
    private var findAgain = false
    /** A newer version to show a card for, or null. */
    private var update by mutableStateOf<String?>(null)
    /** Shows the green dot; unlike the card, Later doesn't hide it. */
    private var newVersion by mutableStateOf(false)
    /** Opened anew, not turned or restored: the next look for a new version doesn't wait. */
    private var freshStart = false
    /** What changed since the version that ran before, shown once after an update. */
    private var changed by mutableStateOf<WhatChanged.News?>(null)
    /** The look this screen was made with; Settings may have changed it since. */
    private lateinit var look: AppTheme
    private fun refreshUpdate() { update = Updates.forCard(this); newVersion = Updates.available(this) != null }

    /** An Android setting the app needs that isn't on, and where to fix it. */
    private class Problem(val title: String, val detail: String, val action: String, val fix: () -> Unit)
    private val worker = Executors.newSingleThreadExecutor()

    private enum class Filter { ALL, UNTAGGED, DESCRIBED, MOST_USED }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        AppTheme.of(base).applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        freshStart = savedInstanceState == null
        // Before the look for updates below saves anything. Turning the phone keeps the card until OK.
        changed = if (savedInstanceState == null) WhatChanged.atStart(this)
            else WhatChanged.again(savedInstanceState.getString(SINCE), savedInstanceState.getStringArrayList(CHANGED).orEmpty())
        look = AppTheme.of(this)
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SINCE, changed?.since)
        outState.putStringArrayList(CHANGED, ArrayList(changed?.versions.orEmpty().map { it.number }))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onStart() {
        super.onStart()
        // Describe all runs on without the screen; follow its progress while the app is shown.
        work = DescribeJob.work ?: work?.takeIf { it.title == COPYING }
        DescribeJob.listener = { w, msg -> work = w; version++; if (msg != null) message = msg }
        DescribeJob.unseenMessage?.let { message = it; DescribeJob.unseenMessage = null }
    }

    override fun onStop() {
        DescribeJob.listener = null
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (look != AppTheme.of(this)) { recreate(); return }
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
     * Asks the chosen AI (Gemini, Claude or OpenAI) to describe the stickers without a description or,
     * with [all], every sticker it hasn't described yet, in the background ([DescribeJob], which
     * keeps going when the app is closed). Its text is stored in
     * its own field beside the description (never replacing it) so they can be compared; a sticker
     * without a description gets it as its description too. Stopping and starting again carries on.
     */
    private fun describe(all: Boolean, confirmed: Boolean = false) {
        if (work != null || DescribeJob.work != null) return
        val p = Describer.provider(this)
        if (!Describer.ready(this)) {
            message = "Add your ${p.label} API key in Settings first"
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        val todo = Describer.todo(StickerStore.all(this), p, all)
        if (todo.isEmpty()) { message = if (all) "${p.label} has described every sticker" else "Every sticker has a description"; return }
        // It costs money, or takes more than the stickers without a description: ask first.
        if ((all || p != Describer.Provider.GEMINI) && !confirmed) { askAll = all; askDescribe = todo.size; return }
        askNotifications()
        DescribeJob.start(this, p, todo)
    }

    /** So the progress notification shows (Android 13+); the AI's work goes on either way. */
    private fun askNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    /** Asks before finding the characters and series of the stickers without a name; the names wait for a review. */
    private fun findCharacters() {
        if (work != null || DescribeJob.work != null) return
        if (!Describer.ready(this)) {
            message = "Add your ${Describer.provider(this).label} API key in Settings first"
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        val new = Suggestions.todo(this)
        findAgain = new.isEmpty()
        val todo = new.ifEmpty { Suggestions.todo(this, again = true) }
        if (todo.isEmpty()) message = "Every sticker has a name or a suggestion to review" else askFind = todo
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
        work = Work(COPYING, 0, todo.size)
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
                if (n % 10 == 0 || n == todo.size) { val d = n; runOnUiThread { work = Work(COPYING, d, todo.size); version++ } }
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

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
        // Stickers picked to get a name; null when not picking. Searching again keeps the ones picked before.
        var picked by remember { mutableStateOf<Set<String>?>(null) }
        var naming by remember { mutableStateOf(false) }
        val snackbar = remember { SnackbarHostState() }
        val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) import(uris)
        }

        val all = remember(v) { StickerStore.all(this) }
        val untagged = all.count { it.description.isBlank() }
        val linkedCount = all.count { it.linked }
        val ai = remember(v) { Describer.provider(this) }
        val noGemini = all.count { it.textBy(ai).isBlank() }
        val unnamed = all.count { it.labels.isEmpty() }
        val toReview = remember(v) { Suggestions.all(this).size }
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

        fun open(s: Sticker) { picked = picked?.let { if (s.id in it) it - s.id else it + s.id } ?: run { editing = s; null } }
        fun hold(s: Sticker) { picked = picked.orEmpty() + s.id }
        BackHandler(picked != null) { picked = null }

        LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); message = null } }

        val scroll = TopAppBarDefaults.pinnedScrollBehavior()
        Scaffold(
            modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
            topBar = {
                picked?.let { ids ->
                    TopAppBar(
                        title = { Text(if (ids.isEmpty()) "Tap stickers" else "${ids.size} selected") },
                        navigationIcon = { IconButton(onClick = { picked = null }) { Icon(Icons.Filled.Clear, "Stop selecting") } },
                        actions = {
                            TextButton(onClick = { picked = ids + shown.map { it.id } }, enabled = shown.any { it.id !in ids }) { Text(if (shown.isEmpty()) "Select all" else "Select all ${shown.size}") }
                        },
                        scrollBehavior = scroll,
                    )
                } ?: TopAppBar(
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
                        SettingsGear(newVersion) { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (linkedCount > 0) DropdownMenuItem(text = { Text("Copy all into the app") }, onClick = { menu = false; confirmCopy = true })
                                if (noGemini > 0) DropdownMenuItem(text = { Text("Describe all with ${ai.label} ($noGemini)") }, onClick = { menu = false; describe(all = true) })
                                if (unnamed > 0) DropdownMenuItem(text = { Text("Find characters and series") }, onClick = { menu = false; findCharacters() })
                                if (all.isNotEmpty()) DropdownMenuItem(text = { Text("Name several stickers") }, onClick = { menu = false; picked = emptySet() })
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
                                DropdownMenuItem(text = { Text("How to use") }, onClick = { menu = false; showHelp = true })
                                DropdownMenuItem(text = { Text("About") }, onClick = { menu = false; showAbout = true })
                            }
                        }
                    },
                    scrollBehavior = scroll,
                )
            },
            floatingActionButton = {
                if (picked != null) {
                    if (picked!!.isNotEmpty()) ExtendedFloatingActionButton(
                        onClick = { naming = true },
                        icon = { Icon(Icons.Filled.Create, null) },
                        text = { Text("Add name") },
                    )
                } else ExtendedFloatingActionButton(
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
                        UpdateNotice(u, Updates.installed(this@MainActivity), onUpdate = ::startUpdate, onLater = { Updates.later(this@MainActivity, u); update = null })
                    }
                }
                // Not while something else asks or works; then it waits for its turn or the next start.
                changed?.takeIf { work == null && pendingShare == null }?.let { news ->
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        LaunchedEffect(Unit) { WhatChanged.shown(this@MainActivity) }
                        ChangedNotice(news) { changed = null }
                    }
                }
                for (p in problems) {
                    item(span = { GridItemSpan(maxLineSpan) }) { ProblemCard(p) }
                }
                work?.let { w ->
                    item(span = { GridItemSpan(maxLineSpan) }) { WorkCard(w) { stopWork.set(true); DescribeJob.stop.set(true) } }
                }
                if (toReview > 0) {
                    item(span = { GridItemSpan(maxLineSpan) }) { ReviewCard(toReview) { startActivity(Intent(this@MainActivity, ReviewActivity::class.java)) } }
                }
                if (work == null && linkedCount > 0 && !hideCopy) {
                    item(span = { GridItemSpan(maxLineSpan) }) { CopyCard(linkedCount, onCopy = { confirmCopy = true }, onLater = { hideCopy = true }) }
                }
                // Only while some sticker has no description at all; adding another AI's text to compare is in the ⋮ menu.
                if (work == null && untagged > 0) {
                    item(span = { GridItemSpan(maxLineSpan) }) { DescribeCard(untagged, ai.label) { describe(all = false) } }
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
                        DescriptionRow(s, picked?.contains(s.id) == true, Modifier.animateItem(), onHold = { hold(s) }) { open(s) }
                    }
                } else items(shown, key = { it.id }) { s ->
                    StickerTile(
                        bitmap = rememberStickerThumb(s),
                        dot = s.description.isBlank(),
                        selected = picked?.contains(s.id) == true,
                        modifier = Modifier.animateItem().clip(MaterialTheme.shapes.medium)
                            .combinedClickable(onLongClickLabel = "Select", onLongClick = { hold(s) }) { open(s) },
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
        if (naming) picked?.let { ids ->
            NameDialog(
                stickers = all.filter { it.id in ids },
                used = Labels.count(all).map { it.first },
                onDismiss = { naming = false },
                onRemove = { name ->
                    val n = StickerStore.removeLabel(this, ids, name)
                    version++; message = "Took \"$name\" off $n sticker${if (n == 1) "" else "s"}"
                },
                onAdd = { names ->
                    val n = StickerStore.addLabels(this, ids, names)
                    naming = false; picked = null; version++
                    message = if (n == 0) "They already had that name" else "Named $n sticker${if (n == 1) "" else "s"}: ${names.joinToString(", ")}"
                },
            )
        }
        editing?.let { s ->
            EditSheet(
                s = s,
                onDismiss = { editing = null },
                onSave = { text, names, next ->
                    StickerStore.setDescription(this, s.id, text)
                    StickerStore.setLabels(this, s.id, names)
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
                title = { Text("Describe $askDescribe sticker${if (askDescribe == 1) "" else "s"} with ${ai.label}?") },
                text = {
                    Text(
                        (if (askAll) "These are all the stickers ${ai.label} hasn't described yet, also those that already have a description. " +
                            "Your descriptions and names stay; ${ai.label}'s text is added beside them.\n\n" else "") +
                        (if (ai == Describer.Provider.GEMINI) "A free key costs nothing, but Google limits how many stickers it describes in a day. "
                        else if (m != null) "Model: ${m.name}. Estimated cost: ${ClaudeDescriber.money(m.cost(askDescribe))}, charged to your ${ai.label} API account. "
                        else "Model: $id. ") + "You can stop at any time; starting again carries on from there. Change the model in Settings."
                    )
                },
                confirmButton = { TextButton(onClick = { askDescribe = 0; describe(askAll, confirmed = true) }) { Text("Describe") } },
                dismissButton = {
                    Row {
                        TextButton(onClick = { askDescribe = 0; startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }) { Text("Settings") }
                        TextButton(onClick = { askDescribe = 0 }) { Text("Cancel") }
                    }
                },
            )
        }
        askFind?.let { todo ->
            val ai = Describer.provider(this)
            val id = Describer.chosenModel(this, ai)
            val m = Describer.priceOf(ai, id)
            AlertDialog(
                onDismissRequest = { askFind = null },
                title = { Text("Find characters in ${todo.size} sticker${if (todo.size == 1) "" else "s"}?") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (findAgain) Text("${ai.label} looked at these before and found no name. More names on other stickers, or a stronger model, can help.")
                        Text(
                            "${ai.label} looks for the series and the character in stickers without a name. You review the names before anything is added. " +
                                "Real people are named only if the name is printed on the sticker."
                        )
                        Text("Sent to ${ai.label}: these stickers, the names you already gave, and a few words from the descriptions of stickers that have them.")
                        Text(
                            "Model: ${m?.name ?: id}. " +
                                (if (ai == Describer.Provider.GEMINI) "A free key costs nothing, but Google limits the requests in a day; this takes ${Recognizer.sheets(todo.size)}."
                                else if (m != null) "Estimated cost: ${ClaudeDescriber.money(Recognizer.cost(m, todo.size))}, charged to your ${ai.label} API account." else "")
                        )
                        if (Recognizer.isSmall(id)) Text("This is a small model and will miss many. A stronger one, chosen in Settings, finds more.")
                    }
                },
                confirmButton = { TextButton(onClick = { askFind = null; askNotifications(); DescribeJob.find(this, ai, todo) }) { Text("Find") } },
                dismissButton = {
                    Row {
                        TextButton(onClick = { askFind = null; startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }) { Text("Settings") }
                        TextButton(onClick = { askFind = null }) { Text("Cancel") }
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

    /** Opens Settings, where Updates is at the top, and starts the download there. */
    private fun startUpdate() = startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.UPDATE_NOW, true))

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
    private fun ReviewCard(count: Int, onReview: () -> Unit) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
            )
        ) {
            Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Info, null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text("Names for $count sticker${if (count == 1) "" else "s"}", style = MaterialTheme.typography.titleSmall)
                    Text("Characters and series the AI found", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = onReview) { Text("Review") }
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
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun DescriptionRow(s: Sticker, selected: Boolean, modifier: Modifier, onHold: () -> Unit, onClick: () -> Unit) {
        Row(
            modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).combinedClickable(onLongClickLabel = "Select", onLongClick = onHold, onClick = onClick).heightIn(min = 72.dp).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StickerTile(bitmap = rememberStickerThumb(s, 160), selected = selected, modifier = Modifier.size(64.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Reads version: the sticker object stays the same when its texts change.
                val names = remember(version) { s.labels.joinToString(", ") }
                if (names.isNotEmpty()) Text(names, style = MaterialTheme.typography.titleSmall)
                if (s.description.isBlank()) {
                    Text("No description · tap to add", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                } else {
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
    private fun EditSheet(s: Sticker, onDismiss: () -> Unit, onSave: (String, String, Boolean) -> Unit, onRemove: () -> Unit) {
        var text by remember(s.id) { mutableStateOf(s.description) }
        var names by remember(s.id) { mutableStateOf(s.labels.joinToString(", ")) }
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
                OutlinedTextField(
                    value = names,
                    onValueChange = { names = it },
                    label = { Text("Names") },
                    supportingText = { Text("A character or a series, with commas between them") },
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
                    OutlinedButton(onClick = { onSave(text, names, true) }) { Text("Save & next") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { onSave(text, names, false) }) { Text("Save") }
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

    /** Adds one or more names to the picked [stickers]; [used] are the names given before, to tap instead of typing. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun NameDialog(
        stickers: List<Sticker>, used: List<String>, onDismiss: () -> Unit, onRemove: (String) -> Unit, onAdd: (List<String>) -> Unit,
    ) {
        var text by remember { mutableStateOf("") }
        var tapped by remember { mutableStateOf(emptyList<String>()) }
        val names = Labels.merge(tapped, Labels.parse(text))
        val on = Labels.count(stickers)
        val offered = used.filter { u -> on.none { (name, n) -> n == stickers.size && Labels.same(name, u) } }.take(20)
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Name ${stickers.size} sticker${if (stickers.size == 1) "" else "s"}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("Name") },
                        supportingText = { Text("A character or a series, with commas between them. Descriptions stay as they are.") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (offered.isNotEmpty()) {
                        Text("Used before", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (u in offered) FilterChip(u in tapped, { tapped = if (u in tapped) tapped - u else tapped + u }, { Text(u) })
                        }
                    }
                    if (on.isNotEmpty()) {
                        Text("On these stickers · tap to take off", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((name, n) in on) FilterChip(false, { onRemove(name) }, { Text("$name · $n") },
                                trailingIcon = { Icon(Icons.Filled.Clear, "Take off", Modifier.size(16.dp)) })
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { onAdd(names) }, enabled = names.isNotEmpty()) { Text("Add") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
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
                    Text("To find a character or a series by name: in this app, hold a sticker, tap the others and tap Add name. Or let the AI suggest names: ⋮, Find characters and series.")
                    Text("To go back, tap the keyboard icon at the top left of Sticker Search, or hold its space bar.")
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
                        TextButton(onClick = { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }) { Text("Version $v is available") }
                    }
                    Text("by Shmilovitz", style = MaterialTheme.typography.titleMedium)
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(
                        "Search your WhatsApp stickers by your own words, in Hebrew and English, from a keyboard in any chat.",
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        "Your stickers and descriptions stay on this phone. The internet is used only to describe stickers and find their characters with your own AI key, to send feedback you write, and to check GitHub for a new version when you open the app and once a day (you can turn that off in Settings).",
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
        private const val COPYING = "Copying into the app"
        private const val CHANGED = "changed"
        private const val SINCE = "since"
        const val REPO_URL = "https://github.com/nachum-shmilovitz-66/sticker-search"
    }
}
