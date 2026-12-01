package com.warehouse.rfid.edge

import android.content.Context

/**
 * The logged-in operator on this handheld. The token is an opaque app_sessions token issued by the
 * `app_login` RPC (only its hash is stored server-side); every write RPC resolves the acting user
 * from it, so items.registered_by / activities.user_id always name the real operator.
 */
object AuthSession {
    private const val PREFS_NAME = "auth_session"
    private const val KEY_TOKEN = "token"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_USERNAME = "username"
    private const val KEY_FULL_NAME = "full_name"
    private const val KEY_ROLE = "role"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun token(context: Context): String? = prefs(context).getString(KEY_TOKEN, null)

    fun user(context: Context): AppUser? {
        val p = prefs(context)
        val id = p.getString(KEY_USER_ID, null) ?: return null
        return AppUser(
            id = id,
            username = p.getString(KEY_USERNAME, null).orEmpty(),
            fullName = p.getString(KEY_FULL_NAME, null).orEmpty(),
            role = p.getString(KEY_ROLE, null).orEmpty(),
        )
    }

    fun isLoggedIn(context: Context): Boolean = token(context) != null && user(context) != null

    fun save(context: Context, token: String, user: AppUser) {
        prefs(context).edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_USER_ID, user.id)
            .putString(KEY_USERNAME, user.username)
            .putString(KEY_FULL_NAME, user.fullName)
            .putString(KEY_ROLE, user.role)
            .apply()
    }

    /** Refreshes the cached profile (e.g. role changed on the web) without touching the token. */
    fun updateUser(context: Context, user: AppUser) {
        prefs(context).edit()
            .putString(KEY_USER_ID, user.id)
            .putString(KEY_USERNAME, user.username)
            .putString(KEY_FULL_NAME, user.fullName)
            .putString(KEY_ROLE, user.role)
            .apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
