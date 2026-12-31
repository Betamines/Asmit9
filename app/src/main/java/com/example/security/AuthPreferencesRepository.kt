package com.example.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.asmitDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "asmit_security_prefs"
)

data class SecuritySettings(
    val isPatternConfigured: Boolean = false,
    val biometricEnabled: Boolean = true,
    // Stopping an active recording is immediate by default (no password prompt to stop).
    val requirePatternToStopRecording: Boolean = false,
    val allowDeviceCredentialFallback: Boolean = true,
    val triggerOnDevicePinFallback: Boolean = false,
    val enableFrontCamera: Boolean = true,
    val enableRearCamera: Boolean = true,
    val enableScreenRecord: Boolean = true,
    val enableAudioRecord: Boolean = true,
    val autoStopOnPhoneLock: Boolean = true,
    val cameraCycleSeconds: Int = 10,
    val segmentLimitMb: Int = DEFAULT_SEGMENT_LIMIT_MB,
    val recordAudioWithVideo: Boolean = true,
    val thermalGuardEnabled: Boolean = true,
    val failedAttempts: Int = 0,
    val lockoutUntilEpochMs: Long = 0L,
    val vivoBatteryOptimizedReviewed: Boolean = false,
    val vivoAutostartReviewed: Boolean = false
) {
    companion object {
        const val DEFAULT_SEGMENT_LIMIT_MB = 1024 // 1 GB default segment limit
    }
}

class AuthPreferencesRepository(private val context: Context) {

    private object Keys {
        val PATTERN_HASH = stringPreferencesKey("pattern_hash_enc")
        val PATTERN_SALT = stringPreferencesKey("pattern_salt_enc")
        val RECOVERY_HASH = stringPreferencesKey("recovery_hash_enc")
        val RECOVERY_SALT = stringPreferencesKey("recovery_salt_enc")
        val BIOMETRIC_ENABLED = booleanPreferencesKey("biometric_enabled")
        val REQUIRE_PATTERN_TO_STOP = booleanPreferencesKey("require_pattern_to_stop")
        val ALLOW_DEVICE_CREDENTIAL = booleanPreferencesKey("allow_device_credential")
        val TRIGGER_ON_DEVICE_PIN = booleanPreferencesKey("trigger_on_device_pin")
        val ENABLE_FRONT_CAMERA = booleanPreferencesKey("enable_front_camera")
        val ENABLE_REAR_CAMERA = booleanPreferencesKey("enable_rear_camera")
        val ENABLE_SCREEN_RECORD = booleanPreferencesKey("enable_screen_record")
        val ENABLE_AUDIO_RECORD = booleanPreferencesKey("enable_audio_record")
        val AUTO_STOP_ON_PHONE_LOCK = booleanPreferencesKey("auto_stop_on_phone_lock")
        val CAMERA_CYCLE_SECONDS = intPreferencesKey("camera_cycle_seconds")
        val SEGMENT_LIMIT_MB = intPreferencesKey("segment_limit_mb")
        val RECORD_AUDIO_WITH_VIDEO = booleanPreferencesKey("record_audio_with_video")
        val THERMAL_GUARD = booleanPreferencesKey("thermal_guard_enabled")
        val FAILED_ATTEMPTS = intPreferencesKey("failed_attempts")
        val LOCKOUT_UNTIL = longPreferencesKey("lockout_until_ms")
        val VIVO_BATTERY_REVIEWED = booleanPreferencesKey("vivo_battery_reviewed")
        val VIVO_AUTOSTART_REVIEWED = booleanPreferencesKey("vivo_autostart_reviewed")
    }

    val settingsFlow: Flow<SecuritySettings> = context.asmitDataStore.data.map { prefs ->
        SecuritySettings(
            isPatternConfigured = !prefs[Keys.PATTERN_HASH].isNullOrBlank() &&
                !prefs[Keys.PATTERN_SALT].isNullOrBlank(),
            biometricEnabled = prefs[Keys.BIOMETRIC_ENABLED] ?: true,
            requirePatternToStopRecording = prefs[Keys.REQUIRE_PATTERN_TO_STOP] ?: false,
            allowDeviceCredentialFallback = prefs[Keys.ALLOW_DEVICE_CREDENTIAL] ?: true,
            triggerOnDevicePinFallback = prefs[Keys.TRIGGER_ON_DEVICE_PIN] ?: false,
            enableFrontCamera = prefs[Keys.ENABLE_FRONT_CAMERA] ?: true,
            enableRearCamera = prefs[Keys.ENABLE_REAR_CAMERA] ?: true,
            enableScreenRecord = prefs[Keys.ENABLE_SCREEN_RECORD] ?: true,
            enableAudioRecord = prefs[Keys.ENABLE_AUDIO_RECORD] ?: true,
            autoStopOnPhoneLock = prefs[Keys.AUTO_STOP_ON_PHONE_LOCK] ?: true,
            cameraCycleSeconds = prefs[Keys.CAMERA_CYCLE_SECONDS] ?: 10,
            segmentLimitMb = prefs[Keys.SEGMENT_LIMIT_MB] ?: SecuritySettings.DEFAULT_SEGMENT_LIMIT_MB,
            recordAudioWithVideo = prefs[Keys.RECORD_AUDIO_WITH_VIDEO] ?: true,
            thermalGuardEnabled = prefs[Keys.THERMAL_GUARD] ?: true,
            failedAttempts = prefs[Keys.FAILED_ATTEMPTS] ?: 0,
            lockoutUntilEpochMs = prefs[Keys.LOCKOUT_UNTIL] ?: 0L,
            vivoBatteryOptimizedReviewed = prefs[Keys.VIVO_BATTERY_REVIEWED] ?: false,
            vivoAutostartReviewed = prefs[Keys.VIVO_AUTOSTART_REVIEWED] ?: false
        )
    }

    suspend fun setPatternAndGenerateRecovery(patternNodes: List<Int>): String {
        val patternSecret = patternNodes.joinToString("-")
        val patternSalt = CryptoManager.generateSalt()
        val patternHash = CryptoManager.hashSecret(patternSecret, patternSalt)

        val recoveryCode = CryptoManager.generateRecoveryCode()
        val recoverySalt = CryptoManager.generateSalt()
        val recoveryHash = CryptoManager.hashSecret(
            CryptoManager.normalizeRecoveryCode(recoveryCode),
            recoverySalt
        )

        context.asmitDataStore.edit { prefs ->
            prefs[Keys.PATTERN_SALT] = CryptoManager.encryptForStorage(patternSalt)
            prefs[Keys.PATTERN_HASH] = CryptoManager.encryptForStorage(patternHash)
            prefs[Keys.RECOVERY_SALT] = CryptoManager.encryptForStorage(recoverySalt)
            prefs[Keys.RECOVERY_HASH] = CryptoManager.encryptForStorage(recoveryHash)
            prefs[Keys.FAILED_ATTEMPTS] = 0
            prefs[Keys.LOCKOUT_UNTIL] = 0L
        }
        return recoveryCode
    }

    suspend fun regenerateRecoveryCode(): String {
        val recoveryCode = CryptoManager.generateRecoveryCode()
        val recoverySalt = CryptoManager.generateSalt()
        val recoveryHash = CryptoManager.hashSecret(
            CryptoManager.normalizeRecoveryCode(recoveryCode),
            recoverySalt
        )
        context.asmitDataStore.edit { prefs ->
            prefs[Keys.RECOVERY_SALT] = CryptoManager.encryptForStorage(recoverySalt)
            prefs[Keys.RECOVERY_HASH] = CryptoManager.encryptForStorage(recoveryHash)
        }
        return recoveryCode
    }

    suspend fun verifyPattern(patternNodes: List<Int>): Boolean {
        val prefs = context.asmitDataStore.data.first()
        val now = System.currentTimeMillis()
        val lockoutUntil = prefs[Keys.LOCKOUT_UNTIL] ?: 0L
        if (now < lockoutUntil) return false

        val storedSalt = prefs[Keys.PATTERN_SALT] ?: return false
        val storedHash = prefs[Keys.PATTERN_HASH] ?: return false
        val salt = CryptoManager.decryptFromStorage(storedSalt) ?: return false
        val expected = CryptoManager.decryptFromStorage(storedHash) ?: return false

        val matched = CryptoManager.verifySecret(patternNodes.joinToString("-"), salt, expected)
        context.asmitDataStore.edit { mutable ->
            if (matched) {
                mutable[Keys.FAILED_ATTEMPTS] = 0
                mutable[Keys.LOCKOUT_UNTIL] = 0L
            } else {
                val nextAttempts = (mutable[Keys.FAILED_ATTEMPTS] ?: 0) + 1
                mutable[Keys.FAILED_ATTEMPTS] = nextAttempts
                if (nextAttempts >= 5) {
                    mutable[Keys.LOCKOUT_UNTIL] = now + 30_000L
                }
            }
        }
        return matched
    }

    suspend fun verifyRecoveryCode(input: String): Boolean {
        val prefs = context.asmitDataStore.data.first()
        val storedSalt = prefs[Keys.RECOVERY_SALT] ?: return false
        val storedHash = prefs[Keys.RECOVERY_HASH] ?: return false
        val salt = CryptoManager.decryptFromStorage(storedSalt) ?: return false
        val expected = CryptoManager.decryptFromStorage(storedHash) ?: return false
        return CryptoManager.verifySecret(
            CryptoManager.normalizeRecoveryCode(input),
            salt,
            expected
        )
    }

    suspend fun resetFailedAttempts() {
        context.asmitDataStore.edit {
            it[Keys.FAILED_ATTEMPTS] = 0
            it[Keys.LOCKOUT_UNTIL] = 0L
        }
    }

    suspend fun updateBiometricEnabled(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.BIOMETRIC_ENABLED] = enabled }
    }

    suspend fun updateRequirePatternToStop(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.REQUIRE_PATTERN_TO_STOP] = enabled }
    }

    suspend fun updateAllowDeviceCredential(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.ALLOW_DEVICE_CREDENTIAL] = enabled }
    }

    suspend fun updateTriggerOnDevicePinFallback(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.TRIGGER_ON_DEVICE_PIN] = enabled }
    }

    suspend fun updateEnableFrontCamera(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.ENABLE_FRONT_CAMERA] = enabled }
    }

    suspend fun updateEnableRearCamera(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.ENABLE_REAR_CAMERA] = enabled }
    }

    suspend fun updateEnableScreenRecord(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.ENABLE_SCREEN_RECORD] = enabled }
    }

    suspend fun updateEnableAudioRecord(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.ENABLE_AUDIO_RECORD] = enabled }
    }

    suspend fun updateAutoStopOnPhoneLock(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.AUTO_STOP_ON_PHONE_LOCK] = enabled }
    }

    suspend fun updateCameraCycleSeconds(seconds: Int) {
        context.asmitDataStore.edit { it[Keys.CAMERA_CYCLE_SECONDS] = seconds.coerceIn(15, 600) }
    }

    suspend fun updateSegmentLimitMb(limitMb: Int) {
        val clamped = limitMb.coerceIn(50, 4096)
        context.asmitDataStore.edit { it[Keys.SEGMENT_LIMIT_MB] = clamped }
    }

    suspend fun updateRecordAudioWithVideo(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.RECORD_AUDIO_WITH_VIDEO] = enabled }
    }

    suspend fun updateThermalGuard(enabled: Boolean) {
        context.asmitDataStore.edit { it[Keys.THERMAL_GUARD] = enabled }
    }

    suspend fun markVivoBatteryReviewed(reviewed: Boolean) {
        context.asmitDataStore.edit { it[Keys.VIVO_BATTERY_REVIEWED] = reviewed }
    }

    suspend fun markVivoAutostartReviewed(reviewed: Boolean) {
        context.asmitDataStore.edit { it[Keys.VIVO_AUTOSTART_REVIEWED] = reviewed }
    }
}
