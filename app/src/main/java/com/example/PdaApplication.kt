package com.example

import android.app.Application
import android.content.Context
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AiProvider
import com.example.core.ai.AiRouter
import com.example.core.ai.RealSearchProvider
import com.example.core.ai.SearchProvider
import com.example.core.automation.AutomationEngine
import com.example.core.device.DeviceIntegrationManager
import com.example.core.integrations.ExternalConnectorService
import com.example.core.notifications.ReminderNotificationHelper
import com.example.core.notifications.ReminderScheduler
import com.example.core.security.KeystoreCryptoManager
import com.example.core.voice.VoiceController
import com.example.data.local.PdaDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.BackupRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PdaAppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: PdaDatabase by lazy { PdaDatabase.getInstance(appContext) }
    val preferencesRepository: UserPreferencesRepository by lazy { UserPreferencesRepository(appContext) }
    val keystoreCryptoManager: KeystoreCryptoManager by lazy { KeystoreCryptoManager(appContext) }
    val reminderScheduler: ReminderScheduler by lazy { ReminderScheduler(appContext) }
    val deviceManager: DeviceIntegrationManager by lazy { DeviceIntegrationManager(appContext) }
    val voiceController: VoiceController by lazy { VoiceController(appContext) }

    val productivityRepository: ProductivityRepository by lazy {
        ProductivityRepository(database.productivityDao())
    }
    val lifeModulesRepository: LifeModulesRepository by lazy {
        LifeModulesRepository(database.lifeModulesDao())
    }
    val aiAndMemoryRepository: AiAndMemoryRepository by lazy {
        AiAndMemoryRepository(database.aiAndMemoryDao())
    }
    val backupRepository: BackupRepository by lazy {
        BackupRepository(database)
    }

    val searchProvider: SearchProvider by lazy {
        RealSearchProvider(keystoreCryptoManager)
    }
    val aiRouter: AiRouter by lazy {
        AiRouter(
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository,
            keystoreCrypto = keystoreCryptoManager
        )
    }
    val aiProvider: AiProvider by lazy { aiRouter }

    val automationEngine: AutomationEngine by lazy {
        AutomationEngine(
            context = appContext,
            productivityRepo = productivityRepository,
            lifeModulesRepo = lifeModulesRepository,
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository,
            reminderScheduler = reminderScheduler,
            aiProvider = aiRouter
        )
    }

    val externalConnectorService: ExternalConnectorService by lazy {
        ExternalConnectorService(
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository,
            keystoreCrypto = keystoreCryptoManager
        )
    }

    val agentToolRegistry: AgentToolRegistry by lazy {
        AgentToolRegistry(
            productivityRepo = productivityRepository,
            lifeModulesRepo = lifeModulesRepository,
            aiMemoryRepo = aiAndMemoryRepository,
            searchProvider = searchProvider,
            deviceManager = deviceManager,
            reminderScheduler = reminderScheduler,
            preferencesRepo = preferencesRepository
        )
    }
}

class PdaApplication : Application() {
    lateinit var container: PdaAppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = PdaAppContainer(this)
        ReminderNotificationHelper.ensureChannel(this)
        appScope.launch {
            container.aiAndMemoryRepository.ensureDefaultAiProvider()
        }
        // App Check MUST be configured in MainActivity.onCreate() with launch Intent, never here.
    }
}
