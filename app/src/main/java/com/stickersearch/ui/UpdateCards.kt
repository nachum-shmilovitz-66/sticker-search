package com.stickersearch.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.stickersearch.R
import com.stickersearch.UpdateView
import com.stickersearch.WhatChanged

// The update screens all of the developer's Android apps share: same shapes, places and words, own accent colour.

private val ButtonShape = RoundedCornerShape(10.dp)
private val ButtonSize = Modifier.heightIn(min = 48.dp)

/** The gear that opens Settings, with the green dot at its top corner while a newer version is known. */
@Composable
fun SettingsGear(update: Boolean, onClick: () -> Unit) = Box {
    IconButton(onClick = onClick) {
        Icon(painterResource(R.drawable.ic_settings), if (update) "Settings, update available" else "Settings")
    }
    // Beside the button, not in it: the button is cut to a circle. The dot's middle is the gear's corner.
    if (update) GreenDot(Modifier.align(Alignment.TopEnd).offset(x = (-4).dp, y = 4.dp))
}

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Card(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(14.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ),
) { Column(Modifier.padding(16.dp), content = content) }

@Composable
private fun Heading(title: String, line: String?, arrow: Boolean) =
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (arrow) Icon(painterResource(R.drawable.ic_arrow_up), null, tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (line != null) Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

/** The notice at the top of the first screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateNotice(version: String, installed: String, onUpdate: () -> Unit, onLater: () -> Unit) = Panel {
    Heading("Version $version is available", "You have $installed", arrow = true)
    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onUpdate, ButtonSize, shape = ButtonShape) { Text("Update") }
        TextButton(onLater, ButtonSize, shape = ButtonShape) { Text("Later") }
    }
}

/** What changed since the version that ran before: once, after an update. A long list scrolls above OK. */
@Composable
fun ChangedNotice(news: WhatChanged.News, onOk: () -> Unit) = Panel {
    Heading(news.since?.let { "What changed since $it" } ?: "What changed in ${news.versions.first().number}", null, arrow = false)
    Column(
        Modifier.padding(top = 12.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (v in news.versions) {
            if (news.since != null) Text(v.number, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            for (l in v.lines) Text("• $l", style = MaterialTheme.typography.bodyMedium)
        }
    }
    Button(onOk, Modifier.padding(top = 12.dp).then(ButtonSize), shape = ButtonShape) { Text("OK") }
}

/** The Updates card in Settings, with the switch for looking by itself at the bottom. */
@Composable
fun UpdatePanel(
    view: UpdateView, onButton: (UpdateView.Button) -> Unit, onCancel: () -> Unit, onReleasePage: () -> Unit,
    automatic: Boolean, onAutomatic: (Boolean) -> Unit, modifier: Modifier = Modifier,
) = Panel(modifier) {
    Heading(view.title, view.line, view.arrow)
    if (view.notes.isNotEmpty()) Text(view.notes, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
    view.percent?.let { p ->
        LinearProgressIndicator(progress = { p / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$p%", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onCancel, ButtonSize, shape = ButtonShape) { Text("Cancel") }
        }
    }
    view.button?.let { b ->
        Box(Modifier.padding(top = 12.dp)) {
            if (b.filled) Button({ onButton(b) }, ButtonSize, shape = ButtonShape) { Text(b.label) }
            else OutlinedButton({ onButton(b) }, ButtonSize, shape = ButtonShape) { Text(b.label) }
        }
    }
    if (view.releasePage) TextButton(onReleasePage, ButtonSize, shape = ButtonShape) { Text("Open the release page") }
    HorizontalDivider(Modifier.padding(top = 16.dp, bottom = 4.dp))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(automatic, role = Role.Switch, onValueChange = onAutomatic),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Look for updates when the app opens", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = automatic, onCheckedChange = null)
    }
}
