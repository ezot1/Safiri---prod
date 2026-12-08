package com.example.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.models.NotificationDeliveryChannel
import com.example.ui.theme.AppThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.safiriDataStore: DataStore<Preferences> by preferencesDataStore(name = "safiri_preferences")

data class SchoolProfileConfig(
    val schoolName: String = "",
    val location: String = "",
    val contactEmail: String = ""
)

data class SafiriPreferencesSnapshot(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val parentTenMin: Boolean = true,
    val parentChildBoarded: Boolean = true,
    val parentDelayWarning: Boolean = true,
    val parentTripCompleted: Boolean = false,
    val adminEmergency: Boolean = true,
    val adminGeofence: Boolean = false,
    val adminDailySummary: Boolean = true,
    val schoolProfile: SchoolProfileConfig = SchoolProfileConfig(),
    val notificationChannel: NotificationDeliveryChannel = NotificationDeliveryChannel.PUSH
)

class SafiriPreferencesStore(context: Context) {

    private val dataStore = context.applicationContext.safiriDataStore

    val preferencesFlow: Flow<SafiriPreferencesSnapshot> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val modeName = prefs[KEY_THEME_MODE] ?: AppThemeMode.DARK.name
            val themeMode = runCatching { AppThemeMode.valueOf(modeName) }.getOrDefault(AppThemeMode.DARK)
            val channelName = prefs[KEY_NOTIFICATION_CHANNEL] ?: NotificationDeliveryChannel.PUSH.name
            val notificationChannel = runCatching {
                NotificationDeliveryChannel.valueOf(channelName)
            }.getOrDefault(NotificationDeliveryChannel.PUSH)
            SafiriPreferencesSnapshot(
                themeMode = themeMode,
                parentTenMin = prefs[KEY_PARENT_TEN_MIN] ?: true,
                parentChildBoarded = prefs[KEY_PARENT_CHILD_BOARDED] ?: true,
                parentDelayWarning = prefs[KEY_PARENT_DELAY_WARNING] ?: true,
                parentTripCompleted = prefs[KEY_PARENT_TRIP_COMPLETED] ?: false,
                adminEmergency = prefs[KEY_ADMIN_EMERGENCY] ?: true,
                adminGeofence = prefs[KEY_ADMIN_GEOFENCE] ?: false,
                adminDailySummary = prefs[KEY_ADMIN_DAILY_SUMMARY] ?: true,
                schoolProfile = SchoolProfileConfig(
                    schoolName = prefs[KEY_SCHOOL_NAME].orEmpty(),
                    location = prefs[KEY_SCHOOL_LOCATION].orEmpty(),
                    contactEmail = prefs[KEY_SCHOOL_EMAIL].orEmpty()
                ),
                notificationChannel = notificationChannel
            )
        }

    suspend fun saveThemeMode(mode: AppThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    suspend fun saveParentToggles(
        tenMin: Boolean,
        childBoarded: Boolean,
        delayWarning: Boolean,
        tripCompleted: Boolean
    ) {
        dataStore.edit { prefs ->
            prefs[KEY_PARENT_TEN_MIN] = tenMin
            prefs[KEY_PARENT_CHILD_BOARDED] = childBoarded
            prefs[KEY_PARENT_DELAY_WARNING] = delayWarning
            prefs[KEY_PARENT_TRIP_COMPLETED] = tripCompleted
        }
    }

    suspend fun saveAdminToggles(
        emergency: Boolean,
        geofence: Boolean,
        dailySummary: Boolean
    ) {
        dataStore.edit { prefs ->
            prefs[KEY_ADMIN_EMERGENCY] = emergency
            prefs[KEY_ADMIN_GEOFENCE] = geofence
            prefs[KEY_ADMIN_DAILY_SUMMARY] = dailySummary
        }
    }

    suspend fun saveSchoolProfile(schoolName: String, location: String, contactEmail: String) {
        dataStore.edit { prefs ->
            prefs[KEY_SCHOOL_NAME] = schoolName.trim()
            prefs[KEY_SCHOOL_LOCATION] = location.trim()
            prefs[KEY_SCHOOL_EMAIL] = contactEmail.trim()
        }
    }

    suspend fun saveNotificationChannel(channel: NotificationDeliveryChannel) {
        dataStore.edit { prefs ->
            prefs[KEY_NOTIFICATION_CHANNEL] = channel.name
        }
    }

    suspend fun clearAll() {
        dataStore.edit { prefs ->
            prefs.clear()
        }
    }

    private companion object {
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_PARENT_TEN_MIN = booleanPreferencesKey("parent_ten_min")
        val KEY_PARENT_CHILD_BOARDED = booleanPreferencesKey("parent_child_boarded")
        val KEY_PARENT_DELAY_WARNING = booleanPreferencesKey("parent_delay_warning")
        val KEY_PARENT_TRIP_COMPLETED = booleanPreferencesKey("parent_trip_completed")
        val KEY_ADMIN_EMERGENCY = booleanPreferencesKey("admin_emergency")
        val KEY_ADMIN_GEOFENCE = booleanPreferencesKey("admin_geofence")
        val KEY_ADMIN_DAILY_SUMMARY = booleanPreferencesKey("admin_daily_summary")
        val KEY_SCHOOL_NAME = stringPreferencesKey("school_name")
        val KEY_SCHOOL_LOCATION = stringPreferencesKey("school_location")
        val KEY_SCHOOL_EMAIL = stringPreferencesKey("school_email")
        val KEY_NOTIFICATION_CHANNEL = stringPreferencesKey("notification_channel")
    }
}
