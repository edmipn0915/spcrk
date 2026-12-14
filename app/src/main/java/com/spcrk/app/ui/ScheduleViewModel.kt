package com.spcrk.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.spcrk.app.AppContainer
import com.spcrk.app.data.ScheduledTask
import com.spcrk.app.domain.schedule.CronSchedule
import com.spcrk.app.getAppContainer
import com.spcrk.app.worker.SchedulePlanner
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ScheduleUiState(
    val tasks: List<ScheduledTask> = emptyList(),
    val isLoading: Boolean = true,
    val showDialog: Boolean = false,
    val editingTask: ScheduledTask? = null
)

enum class SchedulePreset {
    EVERY_MINUTE, EVERY_5_MINUTES, EVERY_15_MINUTES, EVERY_HOUR, EVERY_DAILY, CUSTOM
}

/**
 * 排程任務：建立/編輯時用 [CronSchedule] 算出下一個執行時間，交給 [SchedulePlanner]
 * 掛一次性 WorkManager 工作；執行細節在 `ScheduledTaskWorker`。
 */
class ScheduleViewModel(application: Application) : AndroidViewModel(application) {
    private val container: AppContainer = getAppContainer(application)
    private val repository = container.repository
    private val _uiState = MutableStateFlow(ScheduleUiState())
    val uiState: StateFlow<ScheduleUiState> = _uiState.asStateFlow()

    init {
        loadTasks()
    }

    private fun loadTasks() {
        viewModelScope.launch {
            repository.getAllScheduledTasks().collect { tasks ->
                _uiState.value = ScheduleUiState(tasks = tasks, isLoading = false)
            }
        }
    }

    fun showCreateDialog() {
        _uiState.value = _uiState.value.copy(showDialog = true, editingTask = null)
    }

    fun showEditDialog(task: ScheduledTask) {
        _uiState.value = _uiState.value.copy(showDialog = true, editingTask = task)
    }

    fun dismissDialog() {
        _uiState.value = _uiState.value.copy(showDialog = false, editingTask = null)
    }

    fun createTask(name: String, cronExpression: String, action: String, actionParams: String) {
        viewModelScope.launch {
            val task = ScheduledTask(
                name = name,
                cronExpression = cronExpression,
                action = action,
                actionParams = actionParams,
                isEnabled = true,
                nextRun = nextRunFor(cronExpression)
            )
            val taskId = repository.addScheduledTask(task)
            val saved = task.copy(id = taskId)
            SchedulePlanner.schedule(getApplication(), saved)
            _uiState.value = _uiState.value.copy(showDialog = false, editingTask = null)
        }
    }

    fun updateTask(task: ScheduledTask) {
        viewModelScope.launch {
            val updated = task.copy(
                nextRun = if (task.isEnabled) nextRunFor(task.cronExpression) else task.nextRun
            )
            repository.updateScheduledTask(updated)
            SchedulePlanner.schedule(getApplication(), updated)
        }
    }

    fun toggleTaskEnabled(task: ScheduledTask) {
        viewModelScope.launch {
            val updated = if (!task.isEnabled) {
                task.copy(isEnabled = true, nextRun = nextRunFor(task.cronExpression))
            } else {
                task.copy(isEnabled = false)
            }
            repository.updateScheduledTask(updated)
            if (updated.isEnabled) {
                SchedulePlanner.schedule(getApplication(), updated)
            } else {
                SchedulePlanner.cancel(getApplication(), updated.id)
            }
        }
    }

    fun deleteTask(task: ScheduledTask) {
        viewModelScope.launch {
            SchedulePlanner.cancel(getApplication(), task.id)
            repository.deleteScheduledTask(task)
        }
    }

    /** 立刻執行一次（不受 nextRun 限制），結果由 Worker 寫回 lastRun。 */
    fun runNow(task: ScheduledTask) {
        SchedulePlanner.runNow(getApplication(), task)
    }

    fun presetToCronExpression(preset: SchedulePreset): String {
        return when (preset) {
            SchedulePreset.EVERY_MINUTE -> "* * * * *"
            SchedulePreset.EVERY_5_MINUTES -> "*/5 * * * *"
            SchedulePreset.EVERY_15_MINUTES -> "*/15 * * * *"
            SchedulePreset.EVERY_HOUR -> "0 * * * *"
            SchedulePreset.EVERY_DAILY -> "0 9 * * *"
            SchedulePreset.CUSTOM -> "0 9 * * *"
        }
    }

    fun getNextRunTime(task: ScheduledTask): String {
        if (!task.isEnabled) return "已禁用"
        if (task.nextRun <= 0) return "未設定"

        val diff = task.nextRun - System.currentTimeMillis()
        if (diff <= 0) return "即將執行"

        val hours = TimeUnit.MILLISECONDS.toHours(diff)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(diff) % 60

        return when {
            hours > 24 -> "${hours / 24}天${hours % 24}小時後"
            hours > 0 -> "${hours}小時${minutes}分鐘後"
            minutes > 0 -> "${minutes}分鐘後"
            else -> "即將執行"
        }
    }

    private fun nextRunFor(cronExpression: String): Long =
        CronSchedule.nextRunEpochMillis(cronExpression, System.currentTimeMillis()) ?: 0L
}
