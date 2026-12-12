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
    private val worker = Executors.newSingleThreadExecutor()

    private enum class Filter { ALL, UNTAGGED, MOST_USED }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleShare(intent)
        setContent { StickerTheme { LibraryScreen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onResume() {
        super.onResume()
        StickerStore.applyReadyDescriptions(this)
        refreshKeyboardState()
        version++
        countNew()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshKeyboardState()
    }

    private fun refreshKeyboardState() {
        keyboardOn = getSystemService(InputMethodManager::class.java)
            .enabledInputMethodList.any { it.packageName == packageName }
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
        var editing by remember { mutableStateOf<Sticker?>(null) }
        var showAdd by remember { mutableStateOf(false) }
        var showHelp by remember { mutableStateOf(false) }
        var showAbout by remember { mutableStateOf(false) }
        var menu by remember { mutableStateOf(false) }
        val snackbar = remember { SnackbarHostState() }
        val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) import(uris)
        }

        val all = remember(v) { StickerStore.all(this) }
        val untagged = all.count { it.description.isBlank() }
        val shown = remember(v, query, filter) {
            val base = if (query.isBlank()) all else StickerStore.search(this, query)
            when (filter) {
                Filter.ALL -> if (query.isBlank()) base.sortedWith(compareBy<Sticker> { it.description.isNotBlank() }.thenByDescending { it.added }) else base
                Filter.UNTAGGED -> base.filter { it.description.isBlank() }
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
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("How to use") }, onClick = { menu = false; showHelp = true })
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
                if (!keyboardOn || all.isEmpty()) {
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
                            item { FilterChip(filter == Filter.MOST_USED, { filter = Filter.MOST_USED }, { Text("Most used") }) }
                        }
                    }
                }
                items(shown, key = { it.id }) { s ->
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
        if (showAbout) AboutDialog { showAbout = false }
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
            if (!done) FilledTonalButton(onClick = onClick) { Text(action) }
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
                SheetItem(Icons.Filled.Star, "Choose from WhatsApp", "All your WhatsApp stickers, most used first. Nothing is copied.", onWhatsApp)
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
                    Text("by Shmilovitz", style = MaterialTheme.typography.titleMedium)
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(
                        "Search your WhatsApp stickers by your own words, in Hebrew and English, from a keyboard in any chat.",
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        "No internet access. Your stickers and descriptions stay on this phone.",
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
        if (uris.isNotEmpty()) import(uris)
    }

    private fun import(uris: List<Uri>) {
        message = "Adding ${uris.size} images…"
        worker.execute {
            var added = 0; var dupes = 0; var failed = 0
            for (u in uris) {
                try {
                    val bytes = contentResolver.openInputStream(u)?.use { input ->
                        val b = input.readBytes()
                        if (b.size > MAX_IMPORT_BYTES) null else b
                    }
                    val c = bytes?.let { Images.toSticker(it) }
                    when {
                        c == null -> failed++
                        StickerStore.add(this, c.bytes, c.animated, c.ext) == null -> dupes++
                        else -> added++
                    }
                } catch (e: Exception) {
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
