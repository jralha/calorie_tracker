package app.calorielog.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.calorielog.AppContainer
import app.calorielog.chat.ConversationStore
import app.calorielog.ui.chat.ChatScreen
import app.calorielog.ui.chat.ChatViewModel
import app.calorielog.ui.recurring.RecurringScreen
import app.calorielog.ui.recurring.RecurringViewModel
import app.calorielog.ui.references.ReferencesScreen
import app.calorielog.ui.references.ReferencesViewModel
import app.calorielog.settings.AppLanguageSwitcher
import app.calorielog.sheets.AuthStep
import app.calorielog.ui.settings.SettingsScreen
import app.calorielog.ui.settings.SettingsViewModel
import app.calorielog.ui.start.StartScreen
import app.calorielog.ui.start.StartViewModel
import kotlinx.coroutines.launch

object Routes {
    const val START = "start"
    const val RECURRING = "recurring"
    const val SETTINGS = "settings"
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
                onOneOff = { navController.navigate(Routes.chat(viewModel.startOneOff())) },
                onRecurring = { navController.navigate(Routes.RECURRING) },
                onContinue = { navController.navigate(Routes.chat(viewModel.continueLast())) },
                onGeneralReferences = { navController.navigate(Routes.references(null)) },
                onSettings = { navController.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.CHAT) { entry ->
            val id = entry.arguments?.getString("id") ?: ConversationStore.TEMPORARY_ID
            val viewModel: ChatViewModel = viewModel(
                key = "chat-$id",
                factory = viewModelFactory {
                    initializer {
                        ChatViewModel(
                            id, container.agentSession, container.sheetLogger, container.logRepository, container.conversations,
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
            ChatScreen(
                state = state,
                loadImage = { name -> runCatching { container.conversations.imageBytes(state.conversationId, name) }.getOrNull() },
                onSend = viewModel::send,
                onRetrySend = viewModel::retrySend,
                onEditRow = viewModel::editRow,
                onRemoveRow = viewModel::removeRow,
                onLogIt = viewModel::logIt,
                onKeep = { name ->
                    viewModel.keep(name)?.let { keptId ->
                        navController.navigate(Routes.chat(keptId)) { popUpTo(Routes.START) }
                    }
                },
                onBack = { navController.popBackStack(Routes.START, inclusive = false) },
                onReferences = { navController.navigate(Routes.references(state.conversationId)) },
                onSettings = { navController.navigate(Routes.SETTINGS) },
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
                onOpen = { id -> navController.navigate(Routes.chat(id)) },
                onCreate = { name -> viewModel.create(name)?.let { id -> navController.navigate(Routes.chat(id)) } },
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
                onAddImages = viewModel::addImages,
                onAddPdf = viewModel::addPdf,
                onRename = viewModel::rename,
                onReplaceText = viewModel::replaceText,
                onReplaceImages = viewModel::replaceImages,
                onReplacePdf = viewModel::replacePdf,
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
            )
        }
    }
}
