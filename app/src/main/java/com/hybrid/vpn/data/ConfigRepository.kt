package com.hybrid.vpn.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesKey
import androidx.datastore.preferences.rxjava3.RxPreferenceDataStoreBuilder
import androidx.datastore.preferences.rxjava3.preferencesFlow
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Single
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonConfiguration
import kotlinx.serialization.json.ignoreUnknownKeys
import java.util.concurrent.Executors

/**
 * Repository for persisting application configuration using DataStore
 */
class ConfigRepository(private val context: Context) {

    private val json = Json(JsonConfiguration.Stable.copy(ignoreUnknownKeys = true))

    // DataStore for preferences
    private val dataStore = RxPreferenceDataStoreBuilder(context, "hybrid_vpn_prefs").build()

    // Keys
    private val KEY_APP_CONFIG = stringPreferencesKey("app_config")
    private val KEY_SERVICE_WAS_RUNNING = booleanPreferencesKey("service_was_running")
    private val KEY_LANGUAGE = stringPreferencesKey("language")
    private val KEY_LOGS_ENABLED = booleanPreferencesKey("logs_enabled")

    // In-memory cache for reactive UI
    private val _configFlow = MutableStateFlow<AppConfig>(AppConfig())
    val configFlow = _configFlow.asStateFlow()

    // Language flow
    val languageFlow: Flowable<String> = dataStore.preferencesFlow
        .map { it[KEY_LANGUAGE] ?: "system" }
        .distinctUntilChanged()

    // Logs enabled flow
    val logsEnabledFlow: Flowable<Boolean> = dataStore.preferencesFlow
        .map { it[KEY_LOGS_ENABLED] ?: true }
        .distinctUntilChanged()

    // Service was running flow
    val serviceWasRunningFlow: Flowable<Boolean> = dataStore.preferencesFlow
        .map { it[KEY_SERVICE_WAS_RUNNING] ?: false }
        .distinctUntilChanged()

    init {
        loadConfig()
    }

    /**
     * Load config from DataStore into memory
     */
    private fun loadConfig() {
        dataStore.preferencesFlow
            .firstOrError()
            .subscribe { prefs ->
                val configJson = prefs[KEY_APP_CONFIG] ?: ""
                val config = if (configJson.isNotBlank()) {
                    try {
                        json.decodeFromString<AppConfig>(configJson)
                    } catch (e: Exception) {
                        AppConfig()
                    }
                } else {
                    AppConfig()
                }
                _configFlow.value = config
            }
    }

    /**
     * Save entire app config
     */
    suspend fun saveConfig(config: AppConfig) {
        val configJson = json.encodeToString(config.copy(lastUpdated = System.currentTimeMillis()))
        dataStore.edit { it[KEY_APP_CONFIG] = configJson }.await()
        _configFlow.value = config
    }

    /**
     * Update Yggstack config
     */
    suspend fun updateYggstackConfig(config: YggstackConfig) {
        val current = _configFlow.value
        saveConfig(current.copy(yggstack = config))
    }

    /**
     * Update sing-box config
     */
    suspend fun updateSingBoxConfig(config: SingBoxConfig) {
        val current = _configFlow.value
        saveConfig(current.copy(singbox = config))
    }

    /**
     * Update SocksTun config
     */
    suspend fun updateSocksTunConfig(config: SocksTunConfig) {
        val current = _configFlow.value
        saveConfig(current.copy(sockstun = config))
    }

    /**
     * Update general settings
     */
    suspend fun updateGeneralSettings(settings: GeneralSettings) {
        val current = _configFlow.value
        saveConfig(current.copy(general = settings))
    }

    /**
     * Save service running state (for auto-restart after boot/kill)
     */
    suspend fun saveServiceWasRunning(running: Boolean) {
        dataStore.edit { it[KEY_SERVICE_WAS_RUNNING] = running }.await()
    }

    /**
     * Save language preference
     */
    suspend fun saveLanguage(language: String) {
        dataStore.edit { it[KEY_LANGUAGE] = language }.await()
    }

    /**
     * Save logs enabled preference
     */
    suspend fun saveLogsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_LOGS_ENABLED] = enabled }.await()
    }

    /**
     * Get current config synchronously (for services)
     */
    fun getCurrentConfig(): AppConfig = _configFlow.value

    companion object {
        /**
         * Normalize DNS server address (add port if missing)
         */
        fun normalizeDnsServer(server: String): String {
            return if (server.contains(":")) server else "$server:53"
        }
    }
}