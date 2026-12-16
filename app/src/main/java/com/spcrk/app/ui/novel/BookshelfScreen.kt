package com.spcrk.app.ui.novel

import android.app.Application
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.spcrk.app.data.Book
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookshelfScreen(
    onBackClick: () -> Unit = {},
    onOpenBook: (Long) -> Unit = {},
    viewModel: BookshelfViewModel = viewModel(
        factory = BookshelfViewModelFactory(LocalContext.current.applicationContext as Application)
    )
) {
    val state by viewModel.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<Book?>(null) }
    var pendingCover by remember { mutableStateOf<String?>(null) }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { scope.launch { pendingCover = viewModel.importCover(it) } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text("小說") },
                navigationIcon = {
                    IconButton(onClick = onBackClick) { Icon(Icons.Default.ArrowBack, contentDescription = "返回") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                pendingCover = null
                draft = Book(title = "")
            }) { Icon(Icons.Default.Add, contentDescription = "新增書籍") }
        }
    ) { padding ->
        if (state.books.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(if (state.loading) "載入中…" else "還沒有書，按右下角新增一本")
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.books, key = { it.id }) { book ->
                    Card(onClick = { onOpenBook(book.id) }, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("📖", style = MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                if (book.author.isNotBlank()) {
                                    Text(book.author, style = MaterialTheme.typography.bodySmall)
                                }
                                if (book.description.isNotBlank()) {
                                    Text(
                                        book.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            IconButton(onClick = { viewModel.deleteBook(book) }) {
                                Icon(Icons.Default.Delete, contentDescription = "刪除書籍")
                            }
                        }
                    }
                }
            }
        }
    }

    draft?.let { book ->
        BookEditDialog(
            initial = book,
            hasCover = pendingCover != null || book.coverPath != null,
            onPickCover = { coverPicker.launch("image/*") },
            onDismiss = {
                draft = null
                pendingCover = null
            },
            onSave = { updated ->
                viewModel.saveBook(updated.copy(coverPath = pendingCover ?: book.coverPath))
                draft = null
                pendingCover = null
            }
        )
    }
}

@Composable
private fun BookEditDialog(
    initial: Book,
    hasCover: Boolean,
    onPickCover: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (Book) -> Unit
) {
    var title by remember(initial.id) { mutableStateOf(initial.title) }
    var author by remember(initial.id) { mutableStateOf(initial.author) }
    var description by remember(initial.id) { mutableStateOf(initial.description) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "新增書籍" else "編輯書籍") },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("書名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    label = { Text("作者（選填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("簡介（選填）") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onPickCover) {
                    Text(if (hasCover) "已選擇封面（點擊更換）" else "選擇封面圖（選填）")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (title.isNotBlank()) {
                    onSave(initial.copy(title = title.trim(), author = author.trim(), description = description.trim()))
                }
            }) { Text("儲存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
