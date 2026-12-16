package com.spcrk.app.ui.note

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * 筆記本：頁面可新增、**點擊編輯**、**刪除**（刪除前確認）。
 *
 * 內部仍以 `NotePager` 的標記格式儲存，刪除後頁碼會自動重新編排。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotebookScreen(
    onBackClick: () -> Unit = {},
    viewModel: NotebookViewModel = viewModel(
        factory = NotebookViewModelFactory(LocalContext.current.applicationContext as Application)
    )
) {
    val state by viewModel.uiState.collectAsState()
    var showEditor by remember { mutableStateOf(false) }
    var editingPage by remember { mutableStateOf<NotebookPage?>(null) }
    var pageText by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<NotebookPage?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text("筆記") },
                navigationIcon = {
                    IconButton(onClick = onBackClick) { Icon(Icons.Default.ArrowBack, contentDescription = "返回") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                editingPage = null
                pageText = ""
                showEditor = true
            }) { Icon(Icons.Default.Add, contentDescription = "新增一頁") }
        }
    ) { padding ->
        if (state.pages.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(if (state.loading) "載入中…" else "還沒有內容，按右下角新增第一頁")
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.pages, key = { it.index }) { page ->
                    Card(
                        onClick = {
                            editingPage = page
                            pageText = page.content
                            showEditor = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "第 ${page.index} 頁",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { pendingDelete = page }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "刪除第 ${page.index} 頁",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(page.content, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }

        state.error?.let { error ->
            Text(
                "錯誤：$error",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp)
            )
        }
    }

    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = {
                val page = editingPage
                Text(if (page == null) "新增一頁" else "編輯第 ${page.index} 頁")
            },
            text = {
                OutlinedTextField(
                    value = pageText,
                    onValueChange = { pageText = it },
                    placeholder = { Text("寫下這一頁…") },
                    minLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val page = editingPage
                    if (page == null) viewModel.appendPage(pageText) else viewModel.updatePage(page.index, pageText)
                    showEditor = false
                    editingPage = null
                    pageText = ""
                }, enabled = pageText.isNotBlank()) {
                    Text(if (editingPage == null) "新增" else "儲存")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showEditor = false
                    editingPage = null
                }) { Text("取消") }
            }
        )
    }

    pendingDelete?.let { page ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("刪除第 ${page.index} 頁？") },
            text = { Text("刪除後無法復原，後面的頁碼會自動重排。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePage(page.index)
                    pendingDelete = null
                }) { Text("刪除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } }
        )
    }
}
