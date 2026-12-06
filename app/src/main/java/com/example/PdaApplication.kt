package com.example

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AiProvider
import com.example.core.ai.AiRouter
import com.example.core.ai.ImageStudioService
import com.example.core.ai.RealSearchProvider
import com.example.core.ai.SearchProvider
import com.example.core.ai.WorkspaceAgentToolExecutor
import com.example.core.automation.AutomationEngine
import com.example.core.device.DeviceIntegrationManager
import com.example.core.focus.FocusModeManager
import com.example.core.integrations.BackupSyncCoordinator
import com.example.core.integrations.ExternalConnectorService
import com.example.core.integrations.GmailWorkspaceClient
import com.example.core.integrations.GoogleDriveWorkspaceClient
import com.example.core.integrations.GoogleWorkspaceAuthManager
import com.example.core.messaging.OfflineMessageQueueManager
import com.example.core.notifications.ReminderNotificationHelper
import com.example.core.notifications.ReminderScheduler
import com.example.core.offline.LocalLlmManager
import com.example.core.offline.OfflineCommandProcessor
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.SecurityCenterManager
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
    val appContext: Context = context.applicationContext

    val database: PdaDatabase by lazy { PdaDatabase.getInstance(appContext) }
    val preferencesRepository: UserPreferencesRepository by lazy { UserPreferencesRepository(appContext) }
    val keystoreCryptoManager: KeystoreCryptoManager by lazy { KeystoreCryptoManager(appContext) }
    val securityCenterManager: SecurityCenterManager by lazy {
        SecurityCenterManager(appContext, keystoreCryptoManager)
    }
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

    val focusModeManager: FocusModeManager by lazy {
        FocusModeManager(appContext, preferencesRepository, aiAndMemoryRepository)
    }

    val localLlmManager: LocalLlmManager by lazy {
        LocalLlmManager(
            context = appContext,
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository,
            keystoreCrypto = keystoreCryptoManager
        )
    }

    val imageStudioService: ImageStudioService by lazy {
        ImageStudioService(
            context = appContext,
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository,
            keystoreCrypto = keystoreCryptoManager
        )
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
            focusModeManager = focusModeManager,
            securityCenterManager = securityCenterManager
        )
    }

    val searchProvider: SearchProvider by lazy {
        RealSearchProvider(keystoreCryptoManager)
    }
    val aiRouter: AiRouter by lazy {
        AiRouter(
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository,
            keystoreCrypto = keystoreCryptoManager,
            localInferenceGateway = localLlmManager,
            appContext = appContext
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

    val googleWorkspaceAuthManager: GoogleWorkspaceAuthManager by lazy {
        GoogleWorkspaceAuthManager(
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository,
            keystoreCrypto = keystoreCryptoManager,
            connectorService = externalConnectorService
        )
    }

    val gmailWorkspaceClient: GmailWorkspaceClient by lazy {
        GmailWorkspaceClient(
            context = appContext,
            authManager = googleWorkspaceAuthManager,
            connectorService = externalConnectorService,
            aiMemoryRepo = aiAndMemoryRepository
        )
    }

    val googleDriveWorkspaceClient: GoogleDriveWorkspaceClient by lazy {
        GoogleDriveWorkspaceClient(
            context = appContext,
            authManager = googleWorkspaceAuthManager,
            connectorService = externalConnectorService,
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository
        )
    }

    val backupSyncCoordinator: BackupSyncCoordinator by lazy {
        BackupSyncCoordinator(
            context = appContext,
            container = this
        )
    }

    val workspaceToolExecutor: WorkspaceAgentToolExecutor by lazy {
        WorkspaceAgentToolExecutor(
            authManager = googleWorkspaceAuthManager,
            gmailClient = gmailWorkspaceClient,
            driveClient = googleDriveWorkspaceClient,
            backupSyncCoordinator = backupSyncCoordinator,
            backupRepository = backupRepository,
            connectorService = externalConnectorService,
            aiMemoryRepo = aiAndMemoryRepository,
            preferencesRepo = preferencesRepository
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
            externalConnectorService = externalConnectorService,
            securityCenterManager = securityCenterManager,
            localLlmManager = localLlmManager,
            workspaceToolExecutor = workspaceToolExecutor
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
            container.aiAndMemoryRepository.repairUntouchedLegacyDefaults()
            container.aiAndMemoryRepository.ensureDefaultPermissionPolicies()
            container.googleWorkspaceAuthManager.migrateLegacyIntegrationsIfNeeded()
            container.focusModeManager.recoverExpiredSessionOnStartup()
            container.offlineMessageQueueManager.recoverPendingAfterRestart(staleProcessingAgeMs = 60_000L)
            // Opt-in voice listening MUST only be started manually by the user from UI.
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
