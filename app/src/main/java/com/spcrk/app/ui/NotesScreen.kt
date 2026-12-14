package com.spcrk.app.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavController
import com.spcrk.app.ui.note.NotebookScreen

/**
 * 筆記入口（路由 `notes` 不變，內容改為「只能一直加一頁」的筆記本）。
 *
 * 舊的 `NoteListScreen` / `NoteEditScreen` 仍保留在專案中（`note_edit` 路由未移除），
 * 但正常流程不再進入；第一次開筆記本時會把舊的多筆筆記合併成一本。
 */
@Composable
fun NotesScreen(
    navController: NavController,
    onBackClick: () -> Unit
) {
    NotebookScreen(onBackClick = onBackClick)
}
