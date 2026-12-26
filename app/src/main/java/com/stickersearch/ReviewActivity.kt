package com.stickersearch

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.stickersearch.ui.StickerTheme
import com.stickersearch.ui.StickerTile
import com.stickersearch.ui.rememberStickerThumb

/** The names the AI suggested: change them, take out wrong stickers, then add or skip each group. */
class ReviewActivity : ComponentActivity() {
    private var version by mutableIntStateOf(0)
    private var message by mutableStateOf<String?>(null)

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        AppTheme.of(base).applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { StickerTheme { Screen() } }
    }

    /** Suggestions can arrive while the AI is still looking. */
    override fun onResume() { super.onResume(); version++ }

    private fun add(g: Suggestions.Group, names: List<String>, off: Set<String>): Int {
        val ids = g.items.mapTo(HashSet()) { it.id }
        val n = StickerStore.addLabels(this, ids - off, names)
        Suggestions.done(this, ids)
        version++
        return n
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen() {
        val v = version
        val groups = remember(v) { Suggestions.groups(this) }
        val sure = groups.filter { it.sure }
        var askAll by rememberSaveable { mutableStateOf(false) }
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); message = null } }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Names to review") },
                    navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    actions = { if (sure.size > 1) TextButton(onClick = { askAll = true }) { Text("Add all sure") } },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { inner ->
            LazyColumn(
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = inner.calculateTopPadding() + 4.dp, bottom = inner.calculateBottomPadding() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().imePadding(),
            ) {
                item {
                    Text(
                        if (groups.isEmpty()) "Nothing to review. Find characters and series is in the ⋮ menu of the first screen."
                        else "Suggested by AI, so check them. Tap a sticker that doesn't belong. Nothing is added until you tap Add.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                }
                items(groups, key = { it.key }) { g -> GroupCard(g, Modifier.animateItem()) }
            }
        }
        if (askAll) {
            val n = sure.sumOf { it.items.size }
            AlertDialog(
                onDismissRequest = { askAll = false },
                title = { Text("Add names to $n stickers?") },
                text = { Text("These are the ${sure.size} groups the AI was sure about, with its names as they are. It can still be wrong. You can take a name off later: edit the sticker, or select several and tap Add name.") },
                confirmButton = {
                    TextButton(onClick = {
                        askAll = false
                        val done = sure.sumOf { add(it, it.names, emptySet()) }
                        message = "Named $done stickers"
                    }) { Text("Add") }
                },
                dismissButton = { TextButton(onClick = { askAll = false }) { Text("Cancel") } },
            )
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun GroupCard(g: Suggestions.Group, modifier: Modifier) {
        var text by rememberSaveable(g.key) { mutableStateOf(g.names.joinToString(", ")) }
        var off by rememberSaveable(g.key) { mutableStateOf(emptyList<String>()) }
        var open by rememberSaveable(g.key) { mutableStateOf(false) }
        val names = Labels.parse(text)
        val left = g.items.count { it.id !in off }
        Card(
            modifier,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (i in if (open) g.items else g.items.take(FIRST)) {
                        val s = remember(i.id) { StickerStore.get(this@ReviewActivity, i.id) } ?: continue
                        val out = i.id in off
                        StickerTile(
                            bitmap = rememberStickerThumb(s),
                            dimmed = out,
                            modifier = Modifier.size(72.dp).semantics {
                                contentDescription = s.description.ifBlank { "Sticker" }
                                stateDescription = if (out) "Taken out" else "In this group"
                            }.clickable(role = Role.Checkbox) { off = if (out) off - i.id else off + i.id },
                        )
                    }
                }
                if (!open && g.items.size > FIRST) TextButton(onClick = { open = true }) { Text("Show all ${g.items.size}") }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Names, with commas between them") },
                    modifier = Modifier.fillMaxWidth(),
                )
                val why = g.items.firstOrNull { it.why.isNotEmpty() }?.why.orEmpty()
                Text(
                    (if (g.sure) "The AI is sure" else "The AI isn't sure") + if (why.isEmpty()) "." else ": $why",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        Suggestions.done(this@ReviewActivity, g.items.mapTo(HashSet()) { it.id })
                        version++
                    }) { Text("Skip") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        val n = add(g, names, off.toSet())
                        message = "Named $n sticker${if (n == 1) "" else "s"}: ${names.joinToString(", ")}"
                    }, enabled = names.isNotEmpty() && left > 0) { Text("Add to $left") }
                }
            }
        }
    }

    private companion object { const val FIRST = 12 }
}
