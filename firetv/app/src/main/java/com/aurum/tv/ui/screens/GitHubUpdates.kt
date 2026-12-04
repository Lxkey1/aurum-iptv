package com.aurum.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.aurum.tv.ui.AurumIcons
import com.aurum.tv.ui.GitHubUpdateState
import com.aurum.tv.ui.components.TvButton
import com.aurum.tv.ui.theme.Aurum

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GitHubUpdateActions(updates: GitHubUpdateState, dismiss: (() -> Unit)? = null) {
    val ui by updates.ui.collectAsState()
    val context = LocalContext.current
    val initialFocus = remember { FocusRequester() }
    if (dismiss != null) LaunchedEffect(Unit) { initialFocus.requestFocus() }

    Text(
        ui.status, color = Aurum.Text3, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    )
    Spacer(Modifier.height(12.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TvButton("Check for app updates", icon = AurumIcons.Refresh, modifier = Modifier.focusRequester(initialFocus)) {
            updates.check()
        }
        ui.release?.let { release ->
            TvButton("Install ${release.version}", primary = true) {
                updates.install { context.startActivity(it) }
            }
        }
        if (dismiss != null) TvButton("Close", onClick = dismiss)
    }
}

@Composable
fun GitHubUpdateDialog(updates: GitHubUpdateState) {
    val dismiss = { updates.showDialog(false) }
    Dialog(onDismissRequest = dismiss) {
        Column(Modifier.widthIn(max = 650.dp).background(Aurum.Raised, RoundedCornerShape(20.dp)).padding(30.dp)) {
            Text("GitHub updates", color = Aurum.Text, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(12.dp))
            GitHubUpdateActions(updates, dismiss)
        }
    }
}
