package com.example.ui.navigation

import kotlinx.serialization.Serializable

sealed interface PdaRoute {
    @Serializable data object Home : PdaRoute
    @Serializable data object Assistant : PdaRoute
    @Serializable data object Planner : PdaRoute
    @Serializable data object Tasks : PdaRoute
    @Serializable data object More : PdaRoute

    // Secondary modules reachable from Home quick actions, chat overflow menu, and More hub
    @Serializable data object Goals : PdaRoute
    @Serializable data object Habits : PdaRoute
    @Serializable data object Notes : PdaRoute
    @Serializable data object Reminders : PdaRoute
    @Serializable data object Finance : PdaRoute
    @Serializable data object Learning : PdaRoute
    @Serializable data object Projects : PdaRoute
    @Serializable data class ProjectWorkspace(val projectId: Long) : PdaRoute
    @Serializable data object Memory : PdaRoute
    @Serializable data object Research : PdaRoute
    @Serializable data object AuditLog : PdaRoute
    @Serializable data object Integrations : PdaRoute
    @Serializable data object Settings : PdaRoute
    @Serializable data object ApiManagement : PdaRoute
    @Serializable data object PrivacyCenter : PdaRoute
    @Serializable data object Automations : PdaRoute
    @Serializable data object Library : PdaRoute
    @Serializable data object EditDashboard : PdaRoute
    @Serializable data object GlobalSearch : PdaRoute
    @Serializable data object HelpAbout : PdaRoute

    // New personal assistant workspaces
    @Serializable data object OfflineSystem : PdaRoute
    @Serializable data object OfflineMessageQueue : PdaRoute
    @Serializable data object FocusMode : PdaRoute
    @Serializable data object DynamicPages : PdaRoute
    @Serializable data class DynamicPageDetail(val pageId: Long) : PdaRoute
    @Serializable data object ControlledDev : PdaRoute
    @Serializable data object PhoneControl : PdaRoute
    @Serializable data object PermissionsCenter : PdaRoute
    @Serializable data object ToolManagement : PdaRoute
    @Serializable data object SecurityCenter : PdaRoute
    @Serializable data object ImageStudio : PdaRoute
    @Serializable data object ExamPlanner : PdaRoute
    @Serializable data object GoogleAccountsHub : PdaRoute
    @Serializable data class GmailWorkspace(val accountKey: String = "") : PdaRoute
    @Serializable data class DriveWorkspace(val accountKey: String = "") : PdaRoute
}
