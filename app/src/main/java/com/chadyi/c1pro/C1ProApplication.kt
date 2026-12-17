package com.chadyi.c1pro

import android.app.Application
import com.chadyi.c1pro.audio.AudioPlayerManager
import com.chadyi.c1pro.data.db.AppDatabase
import com.chadyi.c1pro.data.settings.SettingsRepository
import com.chadyi.c1pro.hardware.c1pro.C1ProBleManager
import com.chadyi.c1pro.hardware.c1pro.C1ProWifiConnector
import com.chadyi.c1pro.hardware.c1pro.C1ProWifiServer
import com.chadyi.c1pro.hardware.c1pro.UsbImportManager
import com.chadyi.c1pro.hardware.core.ExternalAudioInputManager
import com.chadyi.c1pro.llm.LlmClient
import com.chadyi.c1pro.localmodel.LocalModelManager
import com.chadyi.c1pro.localmodel.LocalOfflineAsrEngine
import com.chadyi.c1pro.localmodel.LocalVoiceprintEngine
import com.chadyi.c1pro.service.PostRecordingPipeline
import com.chadyi.c1pro.service.RecordingSessionCoordinator

class C1ProApplication : Application() {
    lateinit var database: AppDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var bleManager: C1ProBleManager
        private set
    lateinit var wifiServer: C1ProWifiServer
        private set
    lateinit var wifiConnector: C1ProWifiConnector
        private set
    lateinit var externalAudioManager: ExternalAudioInputManager
        private set
    lateinit var usbImportManager: UsbImportManager
        private set
    lateinit var audioPlayer: AudioPlayerManager
        private set
    lateinit var llmClient: LlmClient
        private set
    lateinit var localModelManager: LocalModelManager
        private set
    lateinit var localVoiceprintEngine: LocalVoiceprintEngine
        private set
    lateinit var localOfflineAsrEngine: LocalOfflineAsrEngine
        private set
    lateinit var postRecordingPipeline: PostRecordingPipeline
        private set
    lateinit var sessionCoordinator: RecordingSessionCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        bleManager = C1ProBleManager(this)
        wifiServer = C1ProWifiServer()
        wifiConnector = C1ProWifiConnector(this)
        externalAudioManager = ExternalAudioInputManager(this)
        usbImportManager = UsbImportManager(this)
        audioPlayer = AudioPlayerManager()
        llmClient = LlmClient()
        localModelManager = LocalModelManager(this)
        localVoiceprintEngine = LocalVoiceprintEngine(localModelManager)
        localOfflineAsrEngine = LocalOfflineAsrEngine(localModelManager, localVoiceprintEngine)
        postRecordingPipeline = PostRecordingPipeline(
            db = database,
            settingsRepository = settingsRepository,
            localOfflineAsrEngine = localOfflineAsrEngine,
            llmClient = llmClient
        )
        sessionCoordinator = RecordingSessionCoordinator(
            context = this,
            db = database,
            settingsRepository = settingsRepository,
            bleManager = bleManager,
            externalAudioManager = externalAudioManager,
            localOfflineAsrEngine = localOfflineAsrEngine,
            localVoiceprintEngine = localVoiceprintEngine,
            postRecordingPipeline = postRecordingPipeline
        )
    }
}
