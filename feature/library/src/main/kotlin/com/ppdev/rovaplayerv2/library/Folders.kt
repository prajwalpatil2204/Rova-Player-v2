package com.ppdev.rovaplayerv2.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.MusicFolder
import com.ppdev.rovaplayerv2.domain.count

@Composable
fun FoldersScreen(state: BrowseState, actions: BrowseActions, rescan: () -> Unit, forget: (MusicFolder) -> Unit) {
    var removing by remember { mutableStateOf<MusicFolder?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            BackBar(actions.back) {
                IconAction(RovaIcons.Refresh, "Rescan library", enabled = state.scanCount == null, onClick = rescan)
            }
            Column(Modifier.padding(horizontal = gutter, vertical = 16.dp)) {
                ScreenTitle("Music folders", count(state.folders.size, "folder"))
                Hint("Rova reads audio and matching .lrc lyrics only in folders you choose, including their subfolders.")
                if (state.scanCount != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Hint("Scanning · ${count(state.scanCount, "song")}")
                }
            }
        }
        items(state.folders, key = { it.uri }) { folder ->
            Row(Modifier.padding(start = gutter, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    MenuRow(folder.name, count(state.music.tracks.count { it.folderUri == folder.uri }, "song"), RovaIcons.Folder) {
                        actions.folder(folder)
                    }
                }
                IconAction(RovaIcons.Close, "Remove ${folder.name}", size = 18.dp) { removing = folder }
            }
            HorizontalDivider(Modifier.padding(horizontal = gutter))
        }
        item {
            PillButton("Add folder", RovaIcons.Add, Modifier.padding(gutter), onClick = actions.chooseFolder)
        }
    }
    removing?.let { folder ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Remove ${folder.name}?") },
            text = { Text("Rova will stop reading this folder. No music files will be deleted.") },
            confirmButton = { TextButton(onClick = { removing = null; forget(folder) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } })
    }
}
