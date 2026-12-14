package com.spcrk.app.ui.security

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.spcrk.app.domain.security.AppUsage
import com.spcrk.app.domain.security.PermissionUsage
import com.spcrk.app.security.SecurityInspector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SecurityUiState(
    val loading: Boolean = true,
    val usageAccessGranted: Boolean = false,
    val deviceAdminActive: Boolean = false,
    val usage: List<AppUsage> = emptyList(),
    val bootApps: List<String> = emptyList(),
    val permissions: List<PermissionUsage> = emptyList(),
    val network: List<AppUsage> = emptyList(),
    val error: String? = null
)

class SecurityMonitorViewModel(application: Application) : AndroidViewModel(application) {

    private val inspector = SecurityInspector(application)

    private val _uiState = MutableStateFlow(SecurityUiState())
    val uiState: StateFlow<SecurityUiState> = _uiState.asStateFlow()

    fun adminComponentName() = inspector.adminComponent()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val snapshot = withContext(Dispatchers.IO) { runCatching { inspector.snapshot() } }
            snapshot.onSuccess { value ->
                _uiState.update {
                    it.copy(
                        loading = false,
                        usageAccessGranted = value.usageAccessGranted,
                        deviceAdminActive = value.deviceAdminActive,
                        usage = value.usage,
                        bootApps = value.bootApps,
                        permissions = value.permissions,
                        network = value.network
                    )
                }
            }.onFailure { error ->
                _uiState.update { it.copy(loading = false, error = error.message) }
            }
        }
    }
}

class SecurityMonitorViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(SecurityMonitorViewModel::class.java)) {
            return SecurityMonitorViewModel(application) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
