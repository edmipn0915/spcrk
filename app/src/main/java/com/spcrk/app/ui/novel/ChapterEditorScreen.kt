package com.spcrk.app.ui.novel

import android.app.Application
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChapterEditorScreen(
    bookId: Long,
    chapterId: Long,
    onBackClick: () -> Unit = {},
    viewModel: ChapterEditorViewModel = viewModel(
        factory = ChapterEditorViewModelFactory(
            LocalContext.current.applicationContext as Application,
            bookId,
            chapterId
        )
    )
) {
    val state by viewModel.uiState.collectAsState()
    val scope = rememberCoroutineScope()

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.insertImage(it) }
    }

    // 停止輸入 1.2 秒後自動存稿（離開前也會再存一次）
    LaunchedEffect(state.text, state.title) {
        if (state.loading) return@LaunchedEffect
        delay(1200)
        viewModel.save()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text("編輯章節") },
                navigationIcon = {
                    IconButton(onClick = {
                        scope.launch {
                            viewModel.save()
                            onBackClick()
                        }
                    }) { Icon(Icons.Default.ArrowBack, contentDescription = "返回並儲存") }
                },
                actions = {
                    IconButton(onClick = viewModel::undo, enabled = state.canUndo) {
                        Icon(Icons.Default.Undo, contentDescription = "復原")
                    }
                    IconButton(onClick = viewModel::redo, enabled = state.canRedo) {
                        Icon(Icons.Default.Redo, contentDescription = "重做")
                    }
                    IconButton(onClick = { imagePicker.launch("image/*") }) {
                        Icon(Icons.Default.Image, contentDescription = "插入圖片")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        bottomBar = {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("${state.charCount} 字", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewModel.changeFontSize(-1) }) { Text("A-") }
                    Text("${state.fontSp}", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { viewModel.changeFontSize(1) }) { Text("A+") }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            OutlinedTextField(
                value = state.title,
                onValueChange = viewModel::onTitleChange,
                label = { Text("章節標題") },
                singleLine = true,
                enabled = !state.loading,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = state.text,
                onValueChange = viewModel::onTextChange,
                enabled = !state.loading,
                placeholder = { Text("開始寫作…") },
                textStyle = LocalTextStyle.current.copy(
                    fontSize = state.fontSp.sp,
                    lineHeight = (state.fontSp * 1.6f).sp
                ),
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        }
    }
}
