package com.lucasrennok.cleaner.core.settings

import android.content.SharedPreferences
import androidx.core.content.edit
import com.lucasrennok.cleaner.core.files.RemovalMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val label: String) { DARK("Escuro"), LIGHT("Claro"), SYSTEM("Do sistema") }
enum class Accent(val label: String) { TEAL("Verde-água"), BLUE("Azul"), PURPLE("Roxo"), ORANGE("Laranja") }

data class AppSettings(
    val theme: ThemeMode = ThemeMode.DARK,
    val accent: Accent = Accent.TEAL,
    val removalMode: RemovalMode = RemovalMode.TRASH,
    val showHidden: Boolean = false,
    val vigiaEnabled: Boolean = false,
    val vigiaHours: Int = 12,
    val logRetentionDays: Int = 30,
    val vaultLockMinutes: Int = 2,
    val blockedApps: Set<String> = emptySet(),
    val trustedApps: Set<String> = emptySet()
)

class SettingsStore(private val preferences: SharedPreferences) {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    val current: AppSettings get() = _state.value

    @Synchronized
    fun update(change: (AppSettings) -> AppSettings) {
        val next = change(_state.value)
        preferences.edit {
            putString("theme", next.theme.name)
            putString("accent", next.accent.name)
            putString("removal", next.removalMode.name)
            putBoolean("hidden", next.showHidden)
            putBoolean("vigia", next.vigiaEnabled)
            putInt("vigia_hours", next.vigiaHours)
            putInt("log_days", next.logRetentionDays)
            putInt("vault_minutes", next.vaultLockMinutes)
            putStringSet("blocked", next.blockedApps)
            putStringSet("trusted", next.trustedApps)
        }
        _state.value = next
    }

    private fun read(): AppSettings {
        val default = AppSettings()
        return AppSettings(
            theme = enum("theme", default.theme),
            accent = enum("accent", default.accent),
            removalMode = enum("removal", default.removalMode),
            showHidden = preferences.getBoolean("hidden", default.showHidden),
            vigiaEnabled = preferences.getBoolean("vigia", default.vigiaEnabled),
            vigiaHours = preferences.getInt("vigia_hours", default.vigiaHours),
            logRetentionDays = preferences.getInt("log_days", default.logRetentionDays),
            vaultLockMinutes = preferences.getInt("vault_minutes", default.vaultLockMinutes),
            blockedApps = preferences.getStringSet("blocked", emptySet()).orEmpty().toSet(),
            trustedApps = preferences.getStringSet("trusted", emptySet()).orEmpty().toSet()
        )
    }

    private inline fun <reified T : Enum<T>> enum(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == preferences.getString(key, null) } ?: default
}
