package com.warehouse.rfid.edge

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.warehouse.rfid.edge.ui.screens.HomeScreen
import com.warehouse.rfid.edge.ui.screens.HomeUiState
import com.warehouse.rfid.edge.ui.screens.RecordActivitySheet
import com.warehouse.rfid.edge.ui.theme.WarehouseAppTheme
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HomeActivity : ComponentActivity() {

    private val repository = SupabaseRepository()

    private var uiState by mutableStateOf<HomeUiState>(HomeUiState.Loading)
    private var currentUser by mutableStateOf<AppUser?>(null)
    private var showRecordActivitySheet by mutableStateOf(false)
    private var showLogoutConfirm by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        currentUser = AuthSession.user(this)
        if (!AuthSession.isLoggedIn(this)) {
            LoginActivity.signOut(this)
            finish()
            return
        }

        setContent {
            WarehouseAppTheme {
                HomeScreen(
                    uiState = uiState,
                    userLabel = currentUser?.let { "${it.fullName} · ${it.role}" },
                    canRegister = currentUser?.canRegister == true,
                    onRefresh = { refresh() },
                    onTagRegistration = { launchScan(ActivityType.INBOUND) },
                    onRecordActivity = { showRecordActivitySheet = true },
                    onFindProduct = { startActivity(Intent(this, FindProductActivity::class.java)) },
                    onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) },
                    onLogout = { showLogoutConfirm = true },
                )

                if (showRecordActivitySheet) {
                    RecordActivitySheet(
                        options = RECORD_ACTIVITY_TYPES,
                        onSelect = { type ->
                            showRecordActivitySheet = false
                            launchScan(type)
                        },
                        onDismiss = { showRecordActivitySheet = false },
                    )
                }

                if (showLogoutConfirm) {
                    AlertDialog(
                        onDismissRequest = { showLogoutConfirm = false },
                        title = { Text("Log out?") },
                        text = { Text("The next person to use this handheld will need to log in with their own account.") },
                        confirmButton = { TextButton(onClick = { logout() }) { Text("Log out") } },
                        dismissButton = { TextButton(onClick = { showLogoutConfirm = false }) { Text("Cancel") } },
                    )
                }
            }
        }

        verifySession()
    }

    // Refresh on every return to Home (not just first open) so newly registered tags show up.
    override fun onResume() {
        super.onResume()
        if (AuthSession.isLoggedIn(this)) refresh()
    }

    private fun refresh() {
        uiState = HomeUiState.Loading
        lifecycleScope.launch {
            uiState = when (val result = repository.fetchStats()) {
                is ApiResult.Success -> HomeUiState.Success(
                    stats = result.value,
                    updatedAt = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date()),
                )
                is ApiResult.Failure -> HomeUiState.Error(result.message)
            }
        }
    }

    /** Server-side check of the stored token: catches expiry, revocation, a deactivated user or a role change. */
    private fun verifySession() {
        val token = AuthSession.token(this) ?: return
        lifecycleScope.launch {
            when (val result = repository.me(token)) {
                is ApiResult.Success -> {
                    AuthSession.updateUser(this@HomeActivity, result.value)
                    currentUser = result.value
                }
                is ApiResult.Failure -> if (result.authRequired) {
                    LoginActivity.signOut(this@HomeActivity, result.message)
                }
                // Network failure: keep working with the cached session; write RPCs re-check it anyway.
            }
        }
    }

    private fun logout() {
        showLogoutConfirm = false
        val token = AuthSession.token(this)
        lifecycleScope.launch {
            if (token != null) repository.logout(token) // best effort; the local session is cleared regardless
            LoginActivity.signOut(this@HomeActivity)
        }
    }

    private fun launchScan(type: ActivityType) {
        val intent = Intent(this, ScanActivity::class.java)
        intent.putExtra(ScanActivity.EXTRA_ACTIVITY_TYPE, type.name)
        startActivity(intent)
    }
}
