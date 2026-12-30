package com.liliumapps.tesselpass.ui.navigation

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.ui.screens.backup.ImportExportScreen
import com.liliumapps.tesselpass.ui.screens.check.CheckScreen
import com.liliumapps.tesselpass.ui.screens.folders.FoldersScreen
import com.liliumapps.tesselpass.ui.screens.home.HomeScreen
import com.liliumapps.tesselpass.ui.screens.item.AttachmentViewerScreen
import com.liliumapps.tesselpass.ui.screens.item.ItemDetailScreen
import com.liliumapps.tesselpass.ui.screens.item.ItemEditScreen
import com.liliumapps.tesselpass.ui.screens.settings.ChangeMasterScreen
import com.liliumapps.tesselpass.ui.screens.settings.CreditsScreen
import com.liliumapps.tesselpass.ui.screens.settings.SettingsScreen
import com.liliumapps.tesselpass.ui.screens.setup.HowItWorksScreen
import com.liliumapps.tesselpass.ui.screens.templates.TemplatesScreen
import com.liliumapps.tesselpass.ui.screens.trash.TrashScreen

private val FORMS = setOf(Routes.ADD_ITEM, Routes.ADD_FROM_TEMPLATE, Routes.EDIT_ITEM, Routes.CHANGE_MASTER)

/** The navigation graph of an unlocked vault, scoped to [viewModelStoreOwner] so lock clears every ViewModel. */
@Composable
fun TesselPassNavHost(
    viewModelStoreOwner: ViewModelStoreOwner,
    onLockNow: () -> Unit,
    shortcutAction: kotlinx.coroutines.flow.StateFlow<com.liliumapps.tesselpass.util.ShortcutAction?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    onShortcutConsumed: () -> Unit = {},
) {
    CompositionLocalProvider(LocalViewModelStoreOwner provides viewModelStoreOwner) {
        val nav = rememberNavController()
        val back: () -> Unit = { nav.popBackStack() }
        // Launcher shortcuts are carried out by the home screen, so go back to it first. A form
        // is left the way Back leaves it, which asks before throwing away what was typed.
        val pendingShortcut by shortcutAction.collectAsStateWithLifecycle()
        val route = nav.currentBackStackEntryAsState().value?.destination?.route
        val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
        LaunchedEffect(pendingShortcut, route) {
            if (pendingShortcut == null || route == null || route == Routes.HOME) return@LaunchedEffect
            if (route in FORMS) backDispatcher?.onBackPressed() else nav.popBackStack(Routes.HOME, inclusive = false)
        }
        NavHost(
            navController = nav,
            startDestination = Routes.HOME,
            enterTransition = { slideInHorizontally(tween(260)) { it / 4 } + fadeIn(tween(260)) },
            exitTransition = { fadeOut(tween(160)) },
            popEnterTransition = { fadeIn(tween(200)) },
            popExitTransition = { slideOutHorizontally(tween(260)) { it / 4 } + fadeOut(tween(200)) },
        ) {
        composable(Routes.HOME) {
            HomeScreen(
                onItem = { nav.navigate(Routes.itemDetail(it)) },
                onAdd = { type, folder -> nav.navigate(Routes.addItem(type?.name, folder)) },
                onSettings = { nav.navigate(Routes.SETTINGS) },
                onLockNow = onLockNow,
                onAddFromTemplate = { template, folder -> nav.navigate(Routes.addFromTemplate(template, folder)) },
                onManageTemplates = { nav.navigate(Routes.TEMPLATES) },
                onImportExport = { nav.navigate(Routes.IMPORT_EXPORT) },
                shortcutAction = shortcutAction,
                onShortcutConsumed = onShortcutConsumed,
            )
        }
        composable(Routes.ITEM_DETAIL, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("id") ?: return@composable
            ItemDetailScreen(
                itemId = id,
                onBack = back,
                onEdit = { nav.navigate(Routes.editItem(id)) },
                onOpenAttachment = { name -> nav.navigate(Routes.attachment(id, name)) },
                onOpenItem = { newId -> nav.navigate(Routes.itemDetail(newId)) },
            )
        }
        composable(
            Routes.ADD_ITEM,
            arguments = listOf(
                navArgument("type") { type = NavType.StringType; defaultValue = "" },
                navArgument("folder") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            ItemEditScreen(
                itemId = null,
                presetType = entry.arguments?.getString("type")?.takeIf { it.isNotEmpty() }?.let(ItemType::fromName),
                presetFolder = entry.arguments?.getString("folder")?.takeIf { it.isNotEmpty() },
                onClose = back,
            )
        }
        composable(
            Routes.ADD_FROM_TEMPLATE,
            arguments = listOf(
                navArgument("template") { type = NavType.StringType },
                navArgument("folder") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            ItemEditScreen(
                itemId = null,
                presetType = null,
                presetFolder = entry.arguments?.getString("folder")?.takeIf { it.isNotEmpty() },
                onClose = back,
                presetTemplate = entry.arguments?.getString("template"),
            )
        }
        composable(Routes.EDIT_ITEM, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
            ItemEditScreen(itemId = entry.arguments?.getString("id"), presetType = null, presetFolder = null, onClose = back)
        }
        composable(
            Routes.ATTACHMENT,
            arguments = listOf(navArgument("id") { type = NavType.StringType }, navArgument("name") { type = NavType.StringType }),
        ) { entry ->
            AttachmentViewerScreen(
                itemId = entry.arguments?.getString("id").orEmpty(),
                name = entry.arguments?.getString("name").orEmpty(),
                onBack = back,
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = back,
                onChangeMaster = { nav.navigate(Routes.CHANGE_MASTER) },
                onFolders = { nav.navigate(Routes.FOLDERS) },
                onTrash = { nav.navigate(Routes.TRASH) },
                onImportExport = { nav.navigate(Routes.IMPORT_EXPORT) },
                onCredits = { nav.navigate(Routes.CREDITS) },
                onCheck = { nav.navigate(Routes.CHECK) },
                onLockNow = onLockNow,
                onTemplates = { nav.navigate(Routes.TEMPLATES) },
                onHowItWorks = { nav.navigate(Routes.HOW_IT_WORKS) },
            )
        }
        composable(Routes.CHECK) { CheckScreen(onItem = { nav.navigate(Routes.itemDetail(it)) }, onBack = back) }
        composable(Routes.CHANGE_MASTER) { ChangeMasterScreen(onBack = back) }
        composable(Routes.FOLDERS) { FoldersScreen(onBack = back) }
        composable(Routes.TRASH) { TrashScreen(onBack = back) }
        composable(Routes.IMPORT_EXPORT) { ImportExportScreen(onBack = back) }
        composable(Routes.CREDITS) { CreditsScreen(onBack = back) }
        composable(Routes.TEMPLATES) { TemplatesScreen(onBack = back) }
        composable(Routes.HOW_IT_WORKS) { HowItWorksScreen(onBack = back) }
        }
    }
}
