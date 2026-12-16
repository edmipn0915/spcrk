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
    val editingTask: ScheduledTask? = null,
    val error: String? = null
)

enum class SchedulePreset {
    EVERY_MINUTE, EVERY_5_MINUTES, EVERY_15_MINUTES, EVERY_HOUR, EVERY_DAILY, CUSTOM
}

/**
 * 排程任務：建立/編輯時用 [CronSchedule] 算出下一個執行時間，交給 [SchedulePlanner]
 * 掛一次性 WorkManager 工作；執行細節在 `ScheduledTaskWorker`。
 *
 * 無效或永不成立的 cron（例如 2 月 31 日）不會被寫入資料庫、也不會掛到 WorkManager；
 * 錯誤訊息放在 [ScheduleUiState.error] 讓畫面顯示。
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
                // 保留對話框/錯誤狀態：資料庫變動不應把使用者正在看的內容清掉
                _uiState.value = _uiState.value.copy(tasks = tasks, isLoading = false)
            }
        }
    }

    fun showCreateDialog() {
        _uiState.value = _uiState.value.copy(showDialog = true, editingTask = null, error = null)
    }

    fun showEditDialog(task: ScheduledTask) {
        _uiState.value = _uiState.value.copy(showDialog = true, editingTask = task, error = null)
    }

    fun dismissDialog() {
        _uiState.value = _uiState.value.copy(showDialog = false, editingTask = null, error = null)
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    fun createTask(name: String, cronExpression: String, action: String, actionParams: String) {
        val cron = cronExpression.trim()
        // 無效 cron：不進 DB、不掛 WorkManager，只在畫面上顯示錯誤
        if (!CronSchedule.isValid(cron)) {
            _uiState.value = _uiState.value.copy(error = INVALID_CRON_MESSAGE)
            return
        }
        viewModelScope.launch {
            val next = nextRunFor(cron)
            if (next == null) {
                // 語法合法但永遠不會發生（例如 2 月 31 日）
                _uiState.value = _uiState.value.copy(error = INVALID_CRON_MESSAGE)
                return@launch
            }
            val task = ScheduledTask(
                name = name.trim(),
                cronExpression = cron,
                action = action,
                actionParams = actionParams,
                isEnabled = true,
                nextRun = next
            )
            val taskId = repository.addScheduledTask(task)
            val saved = task.copy(id = taskId)
            SchedulePlanner.schedule(getApplication(), saved)
            _uiState.value = _uiState.value.copy(showDialog = false, editingTask = null, error = null)
        }
    }

    fun updateTask(task: ScheduledTask) {
        val cron = task.cronExpression.trim()
        if (!CronSchedule.isValid(cron)) {
            _uiState.value = _uiState.value.copy(error = INVALID_CRON_MESSAGE)
            return
        }
        viewModelScope.launch {
            val next = if (task.isEnabled) nextRunFor(cron) else task.nextRun
            if (task.isEnabled && next == null) {
                _uiState.value = _uiState.value.copy(error = INVALID_CRON_MESSAGE)
                return@launch
            }
            val updated = task.copy(
                name = task.name.trim(),
                cronExpression = cron,
                nextRun = next ?: task.nextRun
            )
            repository.updateScheduledTask(updated)
            SchedulePlanner.schedule(getApplication(), updated)
            _uiState.value = _uiState.value.copy(showDialog = false, editingTask = null, error = null)
        }
    }

    fun toggleTaskEnabled(task: ScheduledTask) {
        viewModelScope.launch {
            if (!task.isEnabled) {
                val cron = task.cronExpression.trim()
                val next = if (CronSchedule.isValid(cron)) nextRunFor(cron) else null
                if (next == null) {
                    _uiState.value = _uiState.value.copy(error = INVALID_CRON_MESSAGE)
                    return@launch
                }
                val updated = task.copy(isEnabled = true, cronExpression = cron, nextRun = next)
                repository.updateScheduledTask(updated)
                SchedulePlanner.schedule(getApplication(), updated)
            } else {
                val updated = task.copy(isEnabled = false)
                repository.updateScheduledTask(updated)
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

    /** 下一個執行時間；cron 無效或永不成立時回傳 null。 */
    private fun nextRunFor(cronExpression: String): Long? =
        CronSchedule.nextRunEpochMillis(cronExpression, System.currentTimeMillis())

    companion object {
        const val INVALID_CRON_MESSAGE =
            "Cron 表達式無效：請輸入 5 欄位（分 時 日 月 週），例如 0 9 * * 1-5"
    }
}
