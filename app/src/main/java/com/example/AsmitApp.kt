package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.example.data.AsmitDatabase
import com.example.data.AsmitRepository
import com.example.data.StorageManager
import com.example.media.MediaEditor
import com.example.security.AuthPreferencesRepository

class AppContainer(application: Application) {
    val database: AsmitDatabase by lazy { AsmitDatabase.getInstance(application) }
    val storageManager: StorageManager by lazy { StorageManager(application) }
    val repository: AsmitRepository by lazy {
        AsmitRepository(database.asmitDao(), storageManager)
    }
    val authPreferences: AuthPreferencesRepository by lazy {
        AuthPreferencesRepository(application)
    }
    val mediaEditor: MediaEditor by lazy {
        MediaEditor(application, storageManager)
    }
}

class AsmitApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return

            val recordingChannel = NotificationChannel(
                CHANNEL_RECORDING,
                getString(R.string.notif_channel_recording_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_recording_desc)
                setShowBadge(false)
            }

            val securityChannel = NotificationChannel(
                CHANNEL_SECURITY,
                getString(R.string.notif_channel_security_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(R.string.notif_channel_security_desc)
            }

            manager.createNotificationChannel(recordingChannel)
            manager.createNotificationChannel(securityChannel)
        }
    }

    companion object {
        const val CHANNEL_RECORDING = "asmit_recording_active"
        const val CHANNEL_SECURITY = "asmit_security_events"
    }
}
