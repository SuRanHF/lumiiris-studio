package com.bjd.iriscraft.core.network

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bjd.iriscraft.core.model.AppPreferencesModel
import com.bjd.iriscraft.core.model.CustomThemePalette
import com.bjd.iriscraft.core.model.EmptyHomeStyle
import com.bjd.iriscraft.core.model.ExportNamingConfig
import com.bjd.iriscraft.core.model.QuickBatchExportFormat
import com.bjd.iriscraft.core.model.QuickBatchExportPreset
import com.bjd.iriscraft.core.model.QuickBatchJobItem
import com.bjd.iriscraft.core.model.ThemeColorMode
import com.bjd.iriscraft.core.model.UiDesignStyle
import com.bjd.iriscraft.core.model.WorkspaceLayoutScheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.appDataStore by preferencesDataStore(name = "iriscraft_prefs")

class AppPreferencesStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val UI_STYLE = stringPreferencesKey("ui_style")
        val COLOR_MODE = stringPreferencesKey("color_mode")
        val WORKSPACE_LAYOUT_SCHEME = stringPreferencesKey("workspace_layout_scheme")
        val EMPTY_HOME_STYLE = stringPreferencesKey("empty_home_style")
        val CUSTOM_PALETTE_ENABLED = booleanPreferencesKey("custom_palette_enabled")
        val ACTIVE_CUSTOM_PALETTE_JSON = stringPreferencesKey("active_custom_palette_json")
        val IMPORT_ORIGINAL_SIZE_DEFAULT = booleanPreferencesKey("import_original_size_default")
        val EXPORT_NAMING_JSON = stringPreferencesKey("export_naming_json")
        val LAST_QUICK_BATCH_FORMAT = stringPreferencesKey("last_quick_batch_format")
        val LAST_QUICK_BATCH_JOBS_JSON = stringPreferencesKey("last_quick_batch_jobs_json")
        val SAVED_QUICK_BATCH_PRESETS_JSON = stringPreferencesKey("saved_quick_batch_presets_json")
        val SERVER_BASE_URL = stringPreferencesKey("server_base_url")
        val AUTO_UPDATE = booleanPreferencesKey("auto_check_update")
        val BACKGROUND_SYNC = booleanPreferencesKey("background_notice_sync")
        val LAST_NOTICE_VER = intPreferencesKey("last_notice_ver")
        val DISMISSED_NOTICES = stringSetPreferencesKey("dismissed_notices")
        val HAS_COMPLETED_ONBOARDING = booleanPreferencesKey("has_completed_onboarding")
    }

    val preferences: Flow<AppPreferencesModel> = context.appDataStore.data.map { prefs ->
        val styleName = prefs[Keys.UI_STYLE] ?: UiDesignStyle.CUPERTINO.name
        val colorName = prefs[Keys.COLOR_MODE] ?: ThemeColorMode.SYSTEM.name
        val schemeName = prefs[Keys.WORKSPACE_LAYOUT_SCHEME] ?: WorkspaceLayoutScheme.LIGHT_STUDIO.name
        val emptyHomeName = prefs[Keys.EMPTY_HOME_STYLE] ?: EmptyHomeStyle.WORKBENCH.name
        val qbFmtName = prefs[Keys.LAST_QUICK_BATCH_FORMAT] ?: QuickBatchExportFormat.PSD.name
        AppPreferencesModel(
            uiStyle = UiDesignStyle.entries.firstOrNull { it.name == styleName } ?: UiDesignStyle.CUPERTINO,
            colorMode = ThemeColorMode.entries.firstOrNull { it.name == colorName } ?: ThemeColorMode.SYSTEM,
            workspaceLayoutScheme = WorkspaceLayoutScheme.entries.firstOrNull { it.name == schemeName }
                ?: WorkspaceLayoutScheme.LIGHT_STUDIO,
            emptyHomeStyle = EmptyHomeStyle.entries.firstOrNull { it.name == emptyHomeName }
                ?: EmptyHomeStyle.WORKBENCH,
            customPaletteEnabled = prefs[Keys.CUSTOM_PALETTE_ENABLED] ?: false,
            activeCustomPalette = prefs[Keys.ACTIVE_CUSTOM_PALETTE_JSON]?.let { raw ->
                runCatching { json.decodeFromString<CustomThemePalette>(raw) }.getOrNull()
            },
            importOriginalSizeByDefault = prefs[Keys.IMPORT_ORIGINAL_SIZE_DEFAULT] ?: false,
            exportNaming = prefs[Keys.EXPORT_NAMING_JSON]?.let { raw ->
                runCatching { json.decodeFromString<ExportNamingConfig>(raw) }.getOrNull()
            } ?: ExportNamingConfig(),
            lastQuickBatchFormat = QuickBatchExportFormat.entries.firstOrNull { it.name == qbFmtName }
                ?: QuickBatchExportFormat.PSD,
            lastQuickBatchJobs = prefs[Keys.LAST_QUICK_BATCH_JOBS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<QuickBatchJobItem>>(raw) }.getOrNull()
            }.orEmpty(),
            savedQuickBatchPresets = prefs[Keys.SAVED_QUICK_BATCH_PRESETS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<QuickBatchExportPreset>>(raw) }.getOrNull()
            }.orEmpty(),
            serverBaseUrl = RemoteApiClient.migrateLegacyServerUrl(prefs[Keys.SERVER_BASE_URL]),
            autoCheckUpdateOnLaunch = prefs[Keys.AUTO_UPDATE] ?: true,
            enableBackgroundNoticeSync = prefs[Keys.BACKGROUND_SYNC] ?: true,
            lastSeenNoticeVersion = prefs[Keys.LAST_NOTICE_VER] ?: 0,
            dismissedNoticeIds = prefs[Keys.DISMISSED_NOTICES] ?: emptySet(),
            hasCompletedOnboarding = prefs[Keys.HAS_COMPLETED_ONBOARDING] ?: false
        )
    }

    suspend fun setUiStyle(style: UiDesignStyle) {
        context.appDataStore.edit { it[Keys.UI_STYLE] = style.name }
    }

    suspend fun setColorMode(mode: ThemeColorMode) {
        context.appDataStore.edit { it[Keys.COLOR_MODE] = mode.name }
    }

    suspend fun setWorkspaceLayoutScheme(scheme: WorkspaceLayoutScheme) {
        context.appDataStore.edit { it[Keys.WORKSPACE_LAYOUT_SCHEME] = scheme.name }
    }

    suspend fun setEmptyHomeStyle(style: EmptyHomeStyle) {
        context.appDataStore.edit { it[Keys.EMPTY_HOME_STYLE] = style.name }
    }

    suspend fun setCustomPalette(enabled: Boolean, palette: CustomThemePalette?) {
        context.appDataStore.edit { prefs ->
            prefs[Keys.CUSTOM_PALETTE_ENABLED] = enabled
            if (palette != null) {
                prefs[Keys.ACTIVE_CUSTOM_PALETTE_JSON] = json.encodeToString(palette)
            }
        }
    }

    suspend fun setImportOriginalSizeByDefault(enabled: Boolean) {
        context.appDataStore.edit { it[Keys.IMPORT_ORIGINAL_SIZE_DEFAULT] = enabled }
    }

    suspend fun setExportNaming(naming: ExportNamingConfig) {
        context.appDataStore.edit { it[Keys.EXPORT_NAMING_JSON] = json.encodeToString(naming) }
    }

    suspend fun setQuickBatchState(
        format: QuickBatchExportFormat,
        jobs: List<QuickBatchJobItem>,
        presets: List<QuickBatchExportPreset>? = null
    ) {
        context.appDataStore.edit { prefs ->
            prefs[Keys.LAST_QUICK_BATCH_FORMAT] = format.name
            prefs[Keys.LAST_QUICK_BATCH_JOBS_JSON] = json.encodeToString(jobs)
            if (presets != null) {
                prefs[Keys.SAVED_QUICK_BATCH_PRESETS_JSON] = json.encodeToString(presets)
            }
        }
    }

    suspend fun setServerBaseUrl(url: String) {
        context.appDataStore.edit { it[Keys.SERVER_BASE_URL] = url.trim().trimEnd('/') }
    }

    suspend fun setAutoCheckUpdate(enabled: Boolean) {
        context.appDataStore.edit { it[Keys.AUTO_UPDATE] = enabled }
    }

    suspend fun setBackgroundSync(enabled: Boolean) {
        context.appDataStore.edit { it[Keys.BACKGROUND_SYNC] = enabled }
    }

    suspend fun dismissNotice(noticeId: String) {
        context.appDataStore.edit { prefs ->
            val current = prefs[Keys.DISMISSED_NOTICES] ?: emptySet()
            prefs[Keys.DISMISSED_NOTICES] = current + noticeId
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.appDataStore.edit { it[Keys.HAS_COMPLETED_ONBOARDING] = completed }
    }
}
