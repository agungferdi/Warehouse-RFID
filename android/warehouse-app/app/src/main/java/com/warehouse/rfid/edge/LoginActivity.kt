package com.warehouse.rfid.edge

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.warehouse.rfid.edge.ui.screens.LoginScreen
import com.warehouse.rfid.edge.ui.theme.WarehouseAppTheme
import kotlinx.coroutines.launch

class LoginActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_MESSAGE = "extra_message"
        private const val PREFS_NAME = "login_prefs"
        private const val KEY_LAST_USERNAME = "last_username"

        /** Clears the stored session and opens login as a fresh task (nothing to go "back" to). */
        fun signOut(context: Context, message: String? = null) {
            AuthSession.clear(context)
            val intent = Intent(context, LoginActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (message != null) intent.putExtra(EXTRA_MESSAGE, message)
            context.startActivity(intent)
        }
    }

    private val repository = SupabaseRepository()
    private var isLoading by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (AuthSession.isLoggedIn(this)) {
            openHome()
            return
        }
        errorMessage = intent.getStringExtra(EXTRA_MESSAGE)
        val lastUsername = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_LAST_USERNAME, "").orEmpty()

        setContent {
            WarehouseAppTheme {
                LoginScreen(
                    isLoading = isLoading,
                    errorMessage = errorMessage,
                    initialUsername = lastUsername,
                    onLogin = ::login,
                )
            }
        }
    }

    private fun login(username: String, password: String) {
        if (isLoading) return
        isLoading = true
        errorMessage = null
        lifecycleScope.launch {
            when (val result = repository.login(username, password, device = "${Build.MANUFACTURER} ${Build.MODEL}")) {
                is ApiResult.Success -> {
                    val (token, user) = result.value
                    AuthSession.save(this@LoginActivity, token, user)
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_LAST_USERNAME, user.username).apply()
                    openHome()
                }
                is ApiResult.Failure -> {
                    errorMessage = result.message
                    isLoading = false
                }
            }
        }
    }

    private fun openHome() {
        startActivity(Intent(this, HomeActivity::class.java))
        finish()
    }
}
