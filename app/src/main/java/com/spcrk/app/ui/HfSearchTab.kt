package com.spcrk.app.ui

import android.app.Application
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.spcrk.app.ai.api.LocalModelInfo
import com.spcrk.app.ai.hf.HfGgufFile
import com.spcrk.app.ai.hf.HfRepoSummary
import com.spcrk.app.ai.hf.HfSort
import com.spcrk.app.ui.l10n.AppStrings
import com.spcrk.app.ui.l10n.appStrings

/**
 * HuggingFace Hub 搜尋頁。
 *
 * 下載狀態由外部（LocalModelViewModel）餵進來，這裡只管「找模型」。
 * 專屬模型預留位同時釘在這裡與「已下載」頁，讓它有固定的位置。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HfSearchTab(
    customSlot: LocalModelInfo?,
    downloadingIds: Set<String>,
    downloadProgress: Map<String, Float>,
    downloadEnabled: Boolean,
    supported: Boolean,
    isDownloaded: (String) -> Boolean,
    onImportCustom: () -> Unit,
    onLoadAndUse: (LocalModelInfo) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDownload: (
        modelId: String,
        url: String,
        fileName: String,
        displayName: String,
        repoId: String
    ) -> Unit,
    viewModel: HfSearchViewModel = viewModel(
        factory = HfSearchViewModelFactory(
            LocalContext.current.applicationContext as Application
        )
    )
) {
    val s = appStrings()
    val state by viewModel.uiState.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (customSlot != null) {
            item(key = "customSlot") {
                CustomSlotCard(
                    slot = customSlot,
                    supported = supported,
                    onImport = onImportCustom,
                    onLoadAndUse = onLoadAndUse
                )
            }
        }

        item(key = "searchBar") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::setQuery,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(s.hfSearchHint) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { viewModel.search() }),
                    trailingIcon = {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.setQuery("") }) {
                                Icon(Icons.Default.Clear, contentDescription = s.cancel)
                            }
                        }
                    }
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(onClick = { viewModel.search() }, enabled = !state.searching) {
                    Text(s.hfSearchAction)
                }
            }
        }

        item(key = "sortRow") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SortChip(s.hfSortDownloads, HfSort.DOWNLOADS, state.sort, viewModel::setSort)
                SortChip(s.hfSortLikes, HfSort.LIKES, state.sort, viewModel::setSort)
                SortChip(s.hfSortRecent, HfSort.LAST_MODIFIED, state.sort, viewModel::setSort)
                SortChip(s.hfSortRelevance, HfSort.RELEVANCE, state.sort, viewModel::setSort)
            }
        }

        state.errorCode?.let { code ->
            item(key = "error") {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = hfErrorText(s, code),
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        if (state.searching) {
            item(key = "searching") {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        if (!state.searching && state.hasSearched && state.repos.isEmpty() &&
            state.errorCode == null
        ) {
            item(key = "empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = s.hfNoResults,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        items(state.repos, key = { it.id }) { repo ->
            RepoCard(
                repo = repo,
                expanded = state.expandedRepoId == repo.id,
                files = if (state.expandedRepoId == repo.id) state.expandedFiles else null,
                filesLoading = state.filesLoadingFor == repo.id,
                downloadEnabled = downloadEnabled,
                downloadingIds = downloadingIds,
                downloadProgress = downloadProgress,
                isDownloaded = isDownloaded,
                onToggle = { viewModel.toggleRepo(repo.id) },
                onCancelDownload = onCancelDownload,
                onDownload = { file ->
                    val fileName = file.path.substringAfterLast('/')
                    val targetRepo = file.sourceRepoId ?: repo.id
                    onDownload(
                        fileName.removeSuffix(".gguf"),
                        viewModel.downloadUrl(targetRepo, file.path),
                        fileName,
                        if (file.sourceRepoId != null) fileName.removeSuffix(".gguf") else repo.name,
                        targetRepo
                    )
                }
            )
        }

        if (state.nextPageUrl != null) {
            item(key = "loadMore") {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(
                        onClick = { viewModel.loadMore() },
                        enabled = !state.loadingMore
                    ) {
                        Text(s.hfLoadMore)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SortChip(
    label: String,
    value: HfSort,
    selected: HfSort,
    onSelect: (HfSort) -> Unit
) {
    FilterChip(
        selected = selected == value,
        onClick = { onSelect(value) },
        label = { Text(label) }
    )
}

@Composable
private fun RepoCard(
    repo: HfRepoSummary,
    expanded: Boolean,
    files: List<HfGgufFile>?,
    filesLoading: Boolean,
    downloadEnabled: Boolean,
    downloadingIds: Set<String>,
    downloadProgress: Map<String, Float>,
    isDownloaded: (String) -> Boolean,
    onToggle: () -> Unit,
    onCancelDownload: (String) -> Unit,
    onDownload: (HfGgufFile) -> Unit
) {
    val s = appStrings()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = repo.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = repo.author.ifBlank { repo.id },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = formatCount(repo.downloads),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Icon(
                            imageVector = Icons.Outlined.FavoriteBorder,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = formatCount(repo.likes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (repo.gated) {
                            Spacer(modifier = Modifier.width(12.dp))
                            AssistChip(
                                onClick = {},
                                label = {
                                    Text(
                                        s.hfGatedBadge,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                }
                IconButton(onClick = onToggle) {
                    Icon(
                        imageVector = if (expanded) {
                            Icons.Outlined.KeyboardArrowUp
                        } else {
                            Icons.Outlined.KeyboardArrowDown
                        },
                        contentDescription = null
                    )
                }
            }

            if (!expanded) return@Column

            Spacer(modifier = Modifier.height(8.dp))
            when {
                filesLoading -> Text(
                    text = s.hfFilesLoading,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                files.isNullOrEmpty() -> Text(
                    text = s.hfNoGgufFiles,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> {
                    if (files.any { it.sourceRepoId != null }) {
                        Text(
                            text = s.hfLayerPackageHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    files.forEach { file ->
                        GgufFileRow(
                            file = file,
                            downloadEnabled = downloadEnabled,
                            downloadingIds = downloadingIds,
                            downloadProgress = downloadProgress,
                            isDownloaded = isDownloaded,
                            onCancelDownload = onCancelDownload,
                            onDownload = { onDownload(file) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GgufFileRow(
    file: HfGgufFile,
    downloadEnabled: Boolean,
    downloadingIds: Set<String>,
    downloadProgress: Map<String, Float>,
    isDownloaded: (String) -> Boolean,
    onCancelDownload: (String) -> Unit,
    onDownload: () -> Unit
) {
    val s = appStrings()
    val fileName = file.path.substringAfterLast('/')
    val modelId = fileName.removeSuffix(".gguf")
    val downloading = modelId in downloadingIds
    val downloaded = isDownloaded(fileName)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = fileName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sizeText(file.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        when {
            downloading -> {
                Text(
                    text = "${((downloadProgress[modelId] ?: 0f) * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium
                )
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(onClick = { onCancelDownload(modelId) }) {
                    Text(s.cancel)
                }
            }
            downloaded -> Text(
                text = s.downloaded,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            else -> TextButton(onClick = onDownload, enabled = downloadEnabled) {
                Text(s.download)
            }
        }
    }
}

/** 401/403 通常代表 repo 需要 token，訊息要直接告訴使用者去哪裡設定。 */
private fun hfErrorText(s: AppStrings, code: Int): String = when (code) {
    0 -> s.hfErrorNetwork
    401, 403 -> s.hfErrorAuth
    else -> s.hfErrorHttp.replace("%d", code.toString())
}

private fun formatCount(value: Long): String = when {
    value >= 1_000_000L -> String.format("%.1fM", value / 1_000_000.0)
    value >= 1_000L -> String.format("%.1fK", value / 1_000.0)
    else -> value.toString()
}

/** 大小未知（API 沒回 size）時不要謊報 0 MB。 */
private fun sizeText(bytes: Long): String = when {
    bytes <= 0L -> "—"
    bytes >= 1024L * 1024L * 1024L -> String.format("%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0)
    else -> String.format("%.0f MB", bytes / 1024.0 / 1024.0)
}
