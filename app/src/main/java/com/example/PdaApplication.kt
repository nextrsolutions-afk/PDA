package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.ContextCompat
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AiProvider
import com.example.core.ai.AiRouter
import com.example.core.ai.MultiAgentOrchestrator
import com.example.core.ai.PdaIntelligenceCore
import com.example.core.ai.RealSearchProvider
import com.example.core.ai.SearchProvider
import com.example.core.audit.SelfAuditRecoveryEngine
import com.example.core.automation.AutomationEngine
import com.example.core.automation.UniversalWorkflowEngine
import com.example.core.device.DeviceIntegrationManager
import com.example.core.device.PdaDeviceServiceBridge
import com.example.core.focus.FocusModeManager
import com.example.core.integrations.ExternalConnectorService
import com.example.core.memory.AdaptiveContextEngine
import com.example.core.messaging.OfflineMessageQueueManager
import com.example.core.notifications.ReminderNotificationHelper
import com.example.core.notifications.ReminderScheduler
import com.example.core.offline.OfflineCommandProcessor
import com.example.core.security.BiometricAppLockManager
import com.example.core.security.KeystoreCryptoManager
import com.example.core.voice.HelloPdaWakeService
import com.example.core.voice.VoiceController
import com.example.data.local.PdaDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.BackupRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.PdaOsRepository
import com.example.data.repository.ProductivityRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class PdaAppContainer(context: Context) {
    val appContext: Context = context.applicationContext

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
    val pdaOsRepository: PdaOsRepository by lazy {
        PdaOsRepository(database.pdaOsDao())
    }
    val backupRepository: BackupRepository by lazy {
        BackupRepository(database)
    }

    val biometricAppLockManager: BiometricAppLockManager by lazy {
        BiometricAppLockManager(appContext, preferencesRepository, pdaOsRepository)
    }

    val adaptiveContextEngine: AdaptiveContextEngine by lazy {
        AdaptiveContextEngine(aiAndMemoryRepository, pdaOsRepository, preferencesRepository)
    }

    val multiAgentOrchestrator: MultiAgentOrchestrator by lazy {
        MultiAgentOrchestrator(pdaOsRepository)
    }

    val pdaIntelligenceCore: PdaIntelligenceCore by lazy {
        PdaIntelligenceCore(
            preferencesRepo = preferencesRepository,
            osRepo = pdaOsRepository,
            contextEngine = adaptiveContextEngine,
            orchestrator = multiAgentOrchestrator,
            lockManager = biometricAppLockManager
        )
    }

    val focusModeManager: FocusModeManager by lazy {
        FocusModeManager(appContext, preferencesRepository)
    }

    val offlineMessageQueueManager: OfflineMessageQueueManager by lazy {
        OfflineMessageQueueManager(
            context = appContext,
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository,
            keystoreCrypto = keystoreCryptoManager
        )
    }

    val offlineCommandProcessor: OfflineCommandProcessor by lazy {
        OfflineCommandProcessor(
            productivityRepo = productivityRepository,
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository,
            queueManager = offlineMessageQueueManager,
            focusModeManager = focusModeManager
        )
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

    val workflowEngine: UniversalWorkflowEngine by lazy {
        UniversalWorkflowEngine(
            context = appContext,
            osRepo = pdaOsRepository,
            productivityRepo = productivityRepository,
            preferencesRepo = preferencesRepository,
            reminderScheduler = reminderScheduler,
            orchestrator = multiAgentOrchestrator
        )
    }

    val selfAuditRecoveryEngine: SelfAuditRecoveryEngine by lazy {
        SelfAuditRecoveryEngine(
            context = appContext,
            database = database,
            aiMemoryRepo = aiAndMemoryRepository,
            osRepo = pdaOsRepository,
            productivityRepo = productivityRepository,
            preferencesRepo = preferencesRepository,
            keystoreCrypto = keystoreCryptoManager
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
            preferencesRepo = preferencesRepository,
            queueManager = offlineMessageQueueManager,
            focusModeManager = focusModeManager,
            externalConnectorService = externalConnectorService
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
            container.aiAndMemoryRepository.ensureDefaultPermissionPolicies()
            container.biometricAppLockManager.initializeLockOnStartup()
            container.multiAgentOrchestrator.ensureDefaultProfiles()
            container.focusModeManager.recoverExpiredSessionOnStartup()
            container.offlineMessageQueueManager.recoverPendingAfterRestart(staleProcessingAgeMs = 60_000L)
            val prefs = container.preferencesRepository.preferencesFlow.first()
            if (prefs.helloPdaBackgroundEnabled &&
                ContextCompat.checkSelfPermission(this@PdaApplication, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            ) {
                runCatching { HelloPdaWakeService.start(this@PdaApplication) }
            }
        }
        appScope.launch {
            PdaDeviceServiceBridge.notificationEvents.collect { notification ->
                runCatching {
                    container.workflowEngine.onDeviceNotificationReceived(notification)
                }
            }
        }
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    appScope.launch {
                        container.offlineMessageQueueManager.onConnectivityRestored()
                    }
                }
            })
        }
        // App Check MUST be configured in MainActivity.onCreate() with launch Intent, never here.
    }
}
