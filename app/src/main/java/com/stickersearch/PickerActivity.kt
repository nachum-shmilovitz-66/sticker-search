package com.stickersearch

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.stickersearch.ui.StickerTheme
import com.stickersearch.ui.StickerTile
import com.stickersearch.ui.rememberUriThumb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Pick stickers from WhatsApp's sticker folder and link them into the library (nothing is
 * copied). "New" shows only stickers received or used since the last sync that aren't in the
 * library yet; adding from it, or "Mark as seen", counts as a sync.
 */
class PickerActivity : ComponentActivity() {
    private enum class Filter { NEW, USED_AGAIN, ALL }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        AppTheme.of(base).applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val startNew = intent.getBooleanExtra(EXTRA_NEW_ONLY, false)
        setContent { StickerTheme { PickerScreen(startNew) } }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun PickerScreen(startNew: Boolean) {
        var tree by remember { mutableStateOf(WhatsAppFolder.tree(this)) }
        var entries by remember { mutableStateOf<List<WhatsAppFolder.Entry>?>(null) }
        var linked by remember { mutableStateOf(StickerStore.linkedSources(this)) }
        var filter by remember { mutableStateOf(if (startNew) Filter.NEW else Filter.USED_AGAIN) }
        var selected by remember { mutableStateOf(setOf<String>()) }
        val lastSync = remember { WhatsAppFolder.lastSync(this) }
        val favourites = remember {
            File(filesDir, "favourites.txt").takeIf { it.isFile }?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        }
        val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) { WhatsAppFolder.saveTree(this, uri); tree = uri }
        }

        LaunchedEffect(tree) {
            val t = tree ?: return@LaunchedEffect
            entries = withContext(Dispatchers.IO) { runCatching { WhatsAppFolder.list(this@PickerActivity, t) }.getOrNull() ?: emptyList() }
            linked = StickerStore.haveKeys(this@PickerActivity, entries.orEmpty()) // copied ones count as added too
        }

        val all = entries.orEmpty()
        val newOnes = remember(entries, linked) { WhatsAppFolder.newSince(this, all, linked) }
        val reused = remember(entries) { all.filter { it.reused } }
        val shown = when (filter) { Filter.NEW -> newOnes; Filter.USED_AGAIN -> reused; Filter.ALL -> all }
        val addable = shown.count { it.key !in linked }

        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    title = {
                        Column {
                            Text(if (filter == Filter.NEW) "Sync with WhatsApp" else "Add from WhatsApp")
                            Text(
                                if (selected.isEmpty()) "Most recently used first" else "${selected.size} selected",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        if (filter == Filter.NEW && newOnes.isNotEmpty()) {
                            TextButton(onClick = { WhatsAppFolder.markSynced(this@PickerActivity); finish() }) { Text("Mark as seen") }
                        }
                    },
                )
            },
            bottomBar = {
                if (entries != null && tree != null) BottomAppBar {
                    TextButton(enabled = addable > 0, onClick = {
                        selected = selected + shown.map { it.key }.filter { it !in linked }
                    }) { Text("Select all ($addable)") }
                    Spacer(Modifier.weight(1f))
                    Button(enabled = selected.isNotEmpty(), onClick = {
                        // Oldest first, so the most recently used sticker becomes the newest library entry.
                        val order = all.asReversed().map { it.key }.filter { it in selected }
                        val n = StickerStore.addLinked(this@PickerActivity, order)
                        WhatsAppFolder.markSynced(this@PickerActivity)
                        Toast.makeText(this@PickerActivity, "Added $n stickers", Toast.LENGTH_SHORT).show()
                        linked = StickerStore.haveKeys(this@PickerActivity, all)
                        selected = emptySet()
                        finish()
                    }, modifier = Modifier.padding(end = 8.dp)) { Text(if (selected.isEmpty()) "Add" else "Add ${selected.size}") }
                }
            },
        ) { inner ->
            Box(Modifier.fillMaxSize().padding(inner)) {
                when {
                    tree == null -> FolderPrompt { chooseFolder.launch(Uri.parse(WhatsAppFolder.INITIAL)) }
                    entries == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(62.dp),
                        contentPadding = PaddingValues(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                val opts = listOf(Filter.NEW to "New ${newOnes.size}", Filter.USED_AGAIN to "Used ${reused.size}", Filter.ALL to "All ${all.size}")
                                opts.forEachIndexed { i, (f, label) ->
                                    SegmentedButton(
                                        selected = filter == f,
                                        onClick = { filter = f },
                                        shape = SegmentedButtonDefaults.itemShape(i, opts.size),
                                    ) { Text(label, maxLines = 1) }
                                }
                            }
                        }
                        if (favourites.isNotEmpty() && filter != Filter.NEW) {
                            item(span = { GridItemSpan(maxLineSpan) }) { Column {
                                val favKeys = remember(entries, linked) { all.filter { it.name in favourites && it.key !in linked }.map { it.key } }
                                AssistChip(
                                    onClick = { selected = selected + favKeys; filter = Filter.ALL },
                                    enabled = favKeys.isNotEmpty(),
                                    label = { Text(if (favKeys.isEmpty()) "All your favourites are added" else "Select my favourites (${favKeys.size})") },
                                    leadingIcon = { Icon(Icons.Filled.Star, null, Modifier.size(18.dp)) },
                                )
                                val missing = remember(entries) { favourites.size - all.count { it.name in favourites } }
                                if (missing > 0) Text(
                                    "$missing of your favourites aren't in WhatsApp's sticker folder, so they can't be added yet. " +
                                        "Try sending one to yourself in WhatsApp (\"Message yourself\"), then come back and sync.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            } }
                        }
                        if (shown.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                if (filter == Filter.NEW) UpToDate(lastSync) else Text("No stickers here", Modifier.padding(32.dp))
                            }
                        }
                        items(shown, key = { it.key }) { e ->
                            val isLinked = e.key in linked
                            StickerTile(
                                bitmap = rememberUriThumb(e.uri),
                                selected = e.key in selected,
                                dimmed = isLinked,
                                modifier = Modifier.clip(MaterialTheme.shapes.medium).clickable(enabled = !isLinked) {
                                    selected = if (e.key in selected) selected - e.key else selected + e.key
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun FolderPrompt(onChoose: () -> Unit) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Filled.Refresh, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Text("Connect WhatsApp's stickers", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp))
            Text(
                "Choose the \"WhatsApp Stickers\" folder and tap \"Use this folder\". Sticker Search only reads it, and remembers it.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            Button(onClick = onChoose) { Text("Choose folder") }
        }
    }

    @Composable
    private fun UpToDate(lastSync: Long) {
        Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.CheckCircle, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Text("You're up to date", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            Text(
                "No new WhatsApp stickers since " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(lastSync)),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }

    companion object {
        const val EXTRA_NEW_ONLY = "new_only"
    }
}
