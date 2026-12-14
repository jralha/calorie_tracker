package app.calorielog.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavOptionsBuilder
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.calorielog.AppContainer
import app.calorielog.ui.analytics.AnalyticsScreen
import app.calorielog.ui.analytics.AnalyticsViewModel
import app.calorielog.ui.common.Tab
import app.calorielog.ui.common.TabBar
import app.calorielog.chat.ConversationStore
import app.calorielog.ui.chat.ChatScreen
import app.calorielog.ui.chat.ChatViewModel
import app.calorielog.ui.chat.VoiceControls
import app.calorielog.ui.chat.VoiceViewModel
import app.calorielog.ui.chat.rememberMicStart
import app.calorielog.ui.recurring.RecurringScreen
import app.calorielog.ui.recurring.RecurringViewModel
import app.calorielog.ui.references.ReferencesScreen
import app.calorielog.ui.references.ReferencesViewModel
import app.calorielog.settings.AppLanguageSwitcher
import app.calorielog.sheets.AuthStep
import app.calorielog.ui.settings.SettingsScreen
import app.calorielog.ui.settings.SettingsViewModel
import app.calorielog.ui.settings.UpdateSection
import app.calorielog.update.openInstaller
import app.calorielog.ui.start.StartScreen
import app.calorielog.ui.start.StartViewModel
import kotlinx.coroutines.launch

object Routes {
    const val START = "start"
    const val RECURRING = "recurring"
    const val SETTINGS = "settings"
    const val ANALYTICS = "analytics"
    const val CHAT = "chat/{id}"
    const val REFERENCES = "references/{conversationId}"
    const val GENERAL = "general"

    fun chat(id: String) = "chat/$id"

    /** References for one conversation, or only the general ones when [conversationId] is null. */
    fun references(conversationId: String?) = "references/${conversationId ?: GENERAL}"
}

@Composable
fun AppNavHost(container: AppContainer) {
    val navController = rememberNavController()

    // A second tap that arrives while the first navigation is still under way is ignored, and a
    // screen is never stacked on top of itself. Two copies of a conversation must not be open at once.
    fun go(route: String, options: NavOptionsBuilder.() -> Unit = {}) {
        val current = navController.currentBackStackEntry
        if (current != null && !current.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        navController.navigate(route) {
            launchSingleTop = true
            options()
        }
    }

    NavHost(navController = navController, startDestination = Routes.START) {
        composable(Routes.START) {
            val viewModel: StartViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        StartViewModel(
                            container.logRepository, container.conversations, container.settings, container.keyVault, container.clock,
                        )
                    }
                },
            )
            val state by viewModel.state.collectAsStateWithLifecycle()
            LifecycleResumeEffect(Unit) {
                viewModel.onShown()
                onPauseOrDispose { }
            }
            StartScreen(
                state = state,
                onOneOff = { go(Routes.chat(viewModel.startOneOff())) },
                onRecurring = { go(Routes.RECURRING) },
                onContinue = { go(Routes.chat(viewModel.continueLast())) },
                onGeneralReferences = { go(Routes.references(null)) },
                onOpenConversation = { id -> go(Routes.chat(id)) },
                onSettings = { go(Routes.SETTINGS) },
                bottomBar = {
                    TabBar(Tab.LOG, onLog = {}, onAnalytics = { go(Routes.ANALYTICS) { popUpTo(Routes.START) } })
                },
            )
        }
        composable(Routes.CHAT) { entry ->
            val id = entry.arguments?.getString("id") ?: ConversationStore.TEMPORARY_ID
            val viewModel: ChatViewModel = viewModel(
                key = "chat-$id",
                factory = viewModelFactory {
                    initializer {
                        ChatViewModel(
                            id, container.agentSession, container.cardWriter, container.logRepository, container.conversations,
                            container.references, container.settings, container.keyVault, container.clock,
                        )
                    }
                },
            )
            val state by viewModel.state.collectAsStateWithLifecycle()
            LifecycleResumeEffect(Unit) {
                viewModel.onShown()
                onPauseOrDispose { }
            }
            val voiceViewModel: VoiceViewModel = viewModel(
                key = "voice-$id",
                factory = viewModelFactory {
                    initializer {
                        VoiceViewModel(container.voiceRecorder(), container.gemini, container.settings, container.keyVault, container.clock)
                    }
                },
            )
            val voiceState by voiceViewModel.state.collectAsStateWithLifecycle()
            val startVoice = rememberMicStart(onStart = voiceViewModel::start, onRefused = voiceViewModel::permissionRefused)
            // Leaving for another screen or app ends the recording; turning the phone does not.
            val activity = LocalActivity.current
            LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
                if (activity?.isChangingConfigurations != true) voiceViewModel.onLeaving()
            }
            ChatScreen(
                voice = VoiceControls(
                    state = voiceState,
                    onStart = startVoice,
                    onStop = voiceViewModel::stop,
                    onCancel = voiceViewModel::cancel,
                    onRetry = voiceViewModel::retry,
                    onTranscriptUsed = voiceViewModel::transcriptUsed,
                ),
                state = state,
                loadImage = { name -> runCatching { container.conversations.imageBytes(state.conversationId, name) }.getOrNull() },
                onAttach = viewModel::attach,
                onRemoveAttached = viewModel::removeAttached,
                onSend = { text -> viewModel.send(text) },
                onRetrySend = viewModel::retrySend,
                onEditRow = viewModel::editRow,
                onRemoveRow = viewModel::removeRow,
                onLogToday = viewModel::logToday,
                onLogOn = viewModel::logOn,
                onRetryLog = viewModel::logIt,
                onDismiss = viewModel::dismiss,
                onDelete = viewModel::delete,
                onKeep = { name ->
                    viewModel.keep(name)?.let { keptId ->
                        go(Routes.chat(keptId)) { popUpTo(Routes.START) }
                    }
                },
                onBack = { navController.popBackStack(Routes.START, inclusive = false) },
                onReferences = { go(Routes.references(state.conversationId)) },
                onSettings = { go(Routes.SETTINGS) },
            )
        }
        composable(Routes.ANALYTICS) {
            val viewModel: AnalyticsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        AnalyticsViewModel(container.logRepository, container.settings, container.keyVault, container.analyticsChoices)
                    }
                },
            )
            val state by viewModel.state.collectAsStateWithLifecycle()
            LifecycleResumeEffect(Unit) {
                viewModel.onShown()
                onPauseOrDispose { }
            }
            AnalyticsScreen(
                state = state,
                onMetric = viewModel::choose,
                onSpan = viewModel::choose,
                onRetry = viewModel::retry,
                onSettings = { go(Routes.SETTINGS) },
                bottomBar = {
                    TabBar(Tab.ANALYTICS, onLog = { navController.popBackStack(Routes.START, inclusive = false) }, onAnalytics = {})
                },
            )
        }
        composable(Routes.RECURRING) {
            val viewModel: RecurringViewModel = viewModel(
                factory = viewModelFactory { initializer { RecurringViewModel(container.conversations, container.clock) } },
            )
            val items by viewModel.items.collectAsStateWithLifecycle()
            LifecycleResumeEffect(Unit) {
                viewModel.refresh()
                onPauseOrDispose { }
            }
            RecurringScreen(
                items = items,
                onOpen = { id -> go(Routes.chat(id)) },
                onCreate = { name -> viewModel.create(name)?.let { id -> go(Routes.chat(id)) } },
                onRename = { id, name -> viewModel.rename(id, name) },
                onDelete = viewModel::delete,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.REFERENCES) { entry ->
            val conversationId = entry.arguments?.getString("conversationId")?.takeIf { it != Routes.GENERAL }
            val viewModel: ReferencesViewModel = viewModel(
                key = "references-${conversationId ?: Routes.GENERAL}",
                factory = viewModelFactory {
                    initializer { ReferencesViewModel(conversationId, container.references, container.conversations, container.clock) }
                },
            )
            val state by viewModel.state.collectAsStateWithLifecycle()
            ReferencesScreen(
                state = state,
                conversationScope = viewModel.conversationScope,
                onAddText = viewModel::addText,
                onImagesPicked = viewModel::onImagesPicked,
                onPdfPicked = viewModel::onPdfPicked,
                onConfirmPending = viewModel::confirmPending,
                onCancelPending = viewModel::cancelPending,
                onRename = viewModel::rename,
                onReplaceText = viewModel::replaceText,
                onRemove = viewModel::remove,
                onDismissProblem = viewModel::dismissProblem,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.SETTINGS) {
            val viewModel: SettingsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        SettingsViewModel(
                            container.settings, container.keyVault, container.gemini, container.webLookup, container.sheets,
                            container.logRepository, AppLanguageSwitcher::apply,
                        )
                    }
                },
            )
            val state by viewModel.state.collectAsStateWithLifecycle()
            val scope = rememberCoroutineScope()
            val update by container.updater.state.collectAsStateWithLifecycle()
            val context = LocalContext.current
            // Google's consent screen comes back through this launcher.
            val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
                if (container.googleAuth.finish(result.data)) viewModel.onGoogleAuthorized(true) else viewModel.onGoogleSignInFailed()
            }
            SettingsScreen(
                state = state,
                onSaveKey = viewModel::saveKey,
                onChooseModel = viewModel::chooseModel,
                onCheckLookup = viewModel::checkLookupAgain,
                onSignIn = {
                    scope.launch {
                        when (val step = container.googleAuth.begin()) {
                            AuthStep.Authorized -> viewModel.onGoogleAuthorized(true)
                            is AuthStep.NeedsConsent ->
                                runCatching { consent.launch(IntentSenderRequest.Builder(step.intent.intentSender).build()) }
                                    .onFailure { viewModel.onGoogleSignInFailed() }
                            AuthStep.Failed -> viewModel.onGoogleSignInFailed()
                        }
                    }
                },
                onSignOut = {
                    scope.launch {
                        container.googleAuth.signOut()
                        viewModel.onGoogleAuthorized(false)
                    }
                },
                onSaveSheetLink = viewModel::saveSheetLink,
                onChooseLanguage = viewModel::chooseLanguage,
                onBack = { navController.popBackStack() },
                updateSection = {
                    UpdateSection(
                        installedVersion = container.updater.installedVersion,
                        state = update,
                        onUpdate = container.updater::update,
                        onRequestInstall = container.updater::requestInstall,
                        onInstall = { file ->
                            container.updater.installRequestHandled()
                            openInstaller(context, file)
                        },
                    )
                },
            )
        }
    }
}
