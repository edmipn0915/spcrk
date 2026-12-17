package com.spcrk.app.ui.navigation

import android.app.Application
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.spcrk.app.ui.HomeScreen
import com.spcrk.app.ui.AiChatScreen
import com.spcrk.app.ui.KnowledgeScreen
import com.spcrk.app.ui.SettingsScreen
import com.spcrk.app.ui.HistoryScreen
import com.spcrk.app.ui.NotesScreen
import com.spcrk.app.ui.SearchScreen
import com.spcrk.app.ui.SearchSettingsScreen
import com.spcrk.app.ui.SkillManageScreen
import com.spcrk.app.ui.StatsScreen
import com.spcrk.app.ui.OcrScreen
import com.spcrk.app.ui.expiry.ExpiryScreen
import com.spcrk.app.ui.media.MediaToolsScreen
import com.spcrk.app.ui.convert.TextConvertScreen
import com.spcrk.app.ui.transfer.LanTransferScreen
import com.spcrk.app.ui.security.SecurityMonitorScreen
import com.spcrk.app.ui.novel.BookDetailScreen
import com.spcrk.app.ui.novel.BookshelfScreen
import com.spcrk.app.ui.novel.ChapterEditorScreen
import com.spcrk.app.ui.ScheduleScreen
import com.spcrk.app.ui.VideoDownloadScreen
import com.spcrk.app.ui.AboutSettingsScreen
import com.spcrk.app.ui.AppearanceSettingsScreen
import com.spcrk.app.ui.DataSettingsScreen
import com.spcrk.app.ui.DependenciesSettingsScreen
import com.spcrk.app.ui.FileProcessingSettingsScreen
import com.spcrk.app.ui.ModelSettingsScreen
import com.spcrk.app.ui.McpSettingsScreen
import com.spcrk.app.ui.LocalModelScreen
import com.spcrk.app.ui.NotificationSettingsScreen
import com.spcrk.app.ui.ProviderSettingsScreen
import com.spcrk.app.ui.ai.TranslateScreen
import com.spcrk.app.ui.ai.CodeAssistantScreen
import com.spcrk.app.ui.ai.ChatScreen
import com.spcrk.app.ui.theme.AnimationDistances
import com.spcrk.app.ui.theme.fissionEnter
import com.spcrk.app.ui.theme.fusionExit
import com.spcrk.app.ui.theme.glass

sealed class Screen(val route: String) {
    object Home : Screen("home")
    object AiChat : Screen("ai_chat")
    object Chat : Screen("chat") {
        const val ARG_CONV_ID = "convId"
        const val ROUTE_PATTERN = "chat?convId={convId}"

        /**
         * 建立前往指定對話的路由；id 為空時回傳基礎路由（維持聊天頁預設的新對話）。
         * 例：UUID → "chat?convId=<uuid>"（一般 id 原樣保留）。
         */
        fun routeFor(conversationId: String?): String {
            if (conversationId.isNullOrBlank()) return route
            return "$route?$ARG_CONV_ID=${encodeArg(conversationId)}"
        }

        /** 查詢參數用的最小 percent-encoding（保留 RFC 3986 unreserved 字元）。 */
        private fun encodeArg(value: String): String {
            val hex = "0123456789ABCDEF"
            val out = StringBuilder(value.length)
            for (byte in value.toByteArray(Charsets.UTF_8)) {
                val code = byte.toInt() and 0xFF
                val unreserved = (code in 0x30..0x39) || (code in 0x41..0x5A) ||
                    (code in 0x61..0x7A) || code == 0x2D || code == 0x2E ||
                    code == 0x5F || code == 0x7E
                if (unreserved) {
                    out.append(code.toChar())
                } else {
                    out.append('%')
                    out.append(hex[code shr 4])
                    out.append(hex[code and 0x0F])
                }
            }
            return out.toString()
        }
    }
    object Knowledge : Screen("knowledge")
    object Settings : Screen("settings")
    object History : Screen("history") {
        const val ARG_HISTORY_ID = "historyId"
        const val ROUTE_PATTERN = "history?historyId={historyId}"

        /** 建立前往指定歷史項目的路由；id 為 null 時回傳一般歷史頁路由。 */
        fun routeFor(historyId: Long?): String =
            if (historyId == null) route else "$route?$ARG_HISTORY_ID=$historyId"
    }
    object Notes : Screen("notes")
    object Search : Screen("search")
    object Ocr : Screen("ocr")
    object Expiry : Screen("expiry")
    object Novel : Screen("novel")
    object BookDetail : Screen("book_detail")
    object ChapterEdit : Screen("chapter_edit")
    object MediaTools : Screen("media_tools")
    object TextConvert : Screen("text_convert")
    object LanTransfer : Screen("lan_transfer")
    object SecurityMonitor : Screen("security_monitor")
    object SettingsMcp : Screen("settings/mcp")
    object SettingsSkills : Screen("settings/skills")
    object SettingsStats : Screen("settings/stats")
    object SettingsSchedules : Screen("settings/schedules")
    object SettingsAbout : Screen("settings/about")
    object SettingsAppearance : Screen("settings/appearance")
    object SettingsProviders : Screen("settings/providers")
    object SettingsModelConfig : Screen("settings/model-config")
    object SettingsData : Screen("settings/data")
    object SettingsDependencies : Screen("settings/dependencies")
    object SettingsFileProcessing : Screen("settings/file-processing")
    object SettingsNotifications : Screen("settings/notifications")
    object SettingsSearch : Screen("settings/search")
    object SettingsLocalModels : Screen("settings/local-models")
    object VideoDownload : Screen("video_download")
    object Translate : Screen("translate")
    object CodeAssistant : Screen("code_assistant")

    companion object {
        /**
         * 取 destination route 的基礎路由：去掉 optional query（例如
         * "chat?convId={convId}" → "chat"），讓帶參數的頂層頁仍能與 tab route 比對。
         */
        fun baseRouteOf(route: String?): String = route?.substringBefore('?').orEmpty()
    }
}

data class BottomNavTab(
    val screen: Screen,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

@Composable
fun bottomNavTabs(): List<BottomNavTab> {
    val s = com.spcrk.app.ui.l10n.appStrings()
    return listOf(
        BottomNavTab(Screen.Home, s.home, Icons.Default.Home),
        BottomNavTab(Screen.AiChat, s.aiChat, Icons.Default.Chat),
        BottomNavTab(Screen.Knowledge, s.knowledge, Icons.Default.MenuBook),
        BottomNavTab(Screen.Settings, s.settings, Icons.Default.Settings)
    )
}

@Composable
fun AppNavigation(
    initialExpiryItemId: Long? = null,
    onExpiryLinkConsumed: () -> Unit = {}
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    // 深連結（通知/桌面小工具）指向的保質期項目；載入後交給 ExpiryScreen 開啟明細
    var expiryFocusId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(initialExpiryItemId) {
        val target = initialExpiryItemId ?: return@LaunchedEffect
        expiryFocusId = target
        navController.navigate(Screen.Expiry.route) { launchSingleTop = true }
        onExpiryLinkConsumed()
    }

    val tabs = bottomNavTabs()
    // destination.route 對帶 query 的頁面是 route pattern（如 "chat?convId={convId}"），
    // 以基礎路由比對，確保像 Chat 這類頂層頁（若列為 tab）仍被視為 top-level。
    val topLevelRoutes = tabs.map { it.screen.route }.toSet()
    val currentBaseRoute = Screen.baseRouteOf(currentRoute)
    val showBottomBar = currentBaseRoute in topLevelRoutes

    // 最近一次二级页面点击的屏幕坐标，供 fissionEnter 计算“从点击原点向外炸开”方向
    var lastClickOffset by rememberSaveable(stateSaver = OffsetSaver) { mutableStateOf<Offset?>(null) }

    // 在 @Composable 作用域换算转场所需的像素值（转场 lambda 非 @Composable，不能读 CompositionLocal）
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val fissionSlidePx = with(density) { AnimationDistances.FISSION_SLIDE.toPx() }
    val fusionExitPx = with(density) { AnimationDistances.FUSION_SLIDE.toPx() }
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            if (showBottomBar) {
                // 懸浮液態玻璃膠囊：左右留邊距 + 全圓角(橢圓) + 底部留白，像 iOS 那樣浮在內容之上
                NavigationBar(
                    modifier = Modifier
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                        .glass(shape = RoundedCornerShape(999.dp)),
                    containerColor = Color.Transparent
                ) {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                            selected = currentBaseRoute == tab.screen.route,
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = Color.Transparent,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            onClick = {
                                navController.navigate(tab.screen.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Home.route,
            modifier = Modifier.padding(innerPadding),
            enterTransition = {
                val isTab = Screen.baseRouteOf(targetState.destination.route) in topLevelRoutes
                if (isTab) {
                    // Tab 切换：淡入淡出，避免对已选页面做“炸开”扰动
                    fadeIn(animationSpec = tween(220))
                } else {
                    // 二级页面：裂变入（点击原点炸开）
                    fissionEnter(
                        initialOffset = lastClickOffset,
                        slidePx = fissionSlidePx,
                        screenWidthPx = screenWidthPx,
                        screenHeightPx = screenHeightPx
                    )
                }
            },
            exitTransition = {
                val isTab = Screen.baseRouteOf(targetState.destination.route) in topLevelRoutes
                if (isTab) {
                    fadeOut(animationSpec = tween(180))
                } else {
                    // 二级页面：聚变出（收缩淡出）
                    fusionExit(exitPx = fusionExitPx)
                }
            },
            popEnterTransition = {
                val isTab = Screen.baseRouteOf(targetState.destination.route) in topLevelRoutes
                if (isTab) {
                    fadeIn(animationSpec = tween(220))
                } else {
                    // 返回二级页面时裂变入
                    fissionEnter(
                        initialOffset = lastClickOffset,
                        slidePx = fissionSlidePx,
                        screenWidthPx = screenWidthPx,
                        screenHeightPx = screenHeightPx
                    )
                }
            },
            popExitTransition = {
                val isTab = Screen.baseRouteOf(targetState.destination.route) in topLevelRoutes
                if (isTab) {
                    fadeOut(animationSpec = tween(180))
                } else {
                    fusionExit(exitPx = fusionExitPx)
                }
            }
        ) {
            composable(Screen.Home.route) {
                HomeScreen(
                    onNavigateToVideoDownload = { offset ->
                        lastClickOffset = offset
                        navController.navigate(Screen.VideoDownload.route)
                    },
                    onNavigateToHistory = { offset ->
                        lastClickOffset = offset
                        navController.navigate(Screen.History.route)
                    },
                    onNavigateToExpiry = { offset ->
                        lastClickOffset = offset
                        navController.navigate(Screen.Expiry.route)
                    },
                    onNavigateToNovel = { offset ->
                        lastClickOffset = offset
                        navController.navigate(Screen.Novel.route)
                    },
                    onNavigateToNotebook = { offset ->
                        lastClickOffset = offset
                        navController.navigate(Screen.Notes.route)
                    },
                    onNavigateToMediaTools = { offset ->
                        lastClickOffset = offset
                        navController.navigate(Screen.MediaTools.route)
                    },
                    onNavigateToTextConvert = { offset ->
                        lastClickOffset = offset
                        navController.navigate(Screen.TextConvert.route)
                    },
                    onNavigateToLanTransfer = { offset ->
                        lastClickOffset = offset
                        navController.navigate(Screen.LanTransfer.route)
                    },
                    onNavigateToSecurity = { offset ->
                        lastClickOffset = offset
                        navController.navigate(Screen.SecurityMonitor.route)
                    },
                    onNavigateToEncryptionBackup = { offset ->
                        lastClickOffset = offset
                        navController.navigate(Screen.SettingsData.route)
                    }
                )
            }
            composable(Screen.SecurityMonitor.route) {
                SecurityMonitorScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.LanTransfer.route) {
                LanTransferScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.TextConvert.route) {
                TextConvertScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.MediaTools.route) {
                MediaToolsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.Expiry.route) {
                ExpiryScreen(
                    onBackClick = { navController.popBackStack() },
                    focusItemId = expiryFocusId,
                    onFocusConsumed = { expiryFocusId = null }
                )
            }
            composable(Screen.Novel.route) {
                BookshelfScreen(
                    onBackClick = { navController.popBackStack() },
                    onOpenBook = { bookId -> navController.navigate("${Screen.BookDetail.route}/$bookId") }
                )
            }
            composable(
                route = "${Screen.BookDetail.route}/{bookId}",
                arguments = listOf(navArgument("bookId") { type = NavType.LongType })
            ) { entry ->
                val bookId = entry.arguments?.getLong("bookId") ?: 0L
                BookDetailScreen(
                    bookId = bookId,
                    onBackClick = { navController.popBackStack() },
                    onOpenChapter = { chapterId ->
                        navController.navigate("${Screen.ChapterEdit.route}/$bookId/$chapterId")
                    }
                )
            }
            composable(
                route = "${Screen.ChapterEdit.route}/{bookId}/{chapterId}",
                arguments = listOf(
                    navArgument("bookId") { type = NavType.LongType },
                    navArgument("chapterId") { type = NavType.LongType }
                )
            ) { entry ->
                val bookId = entry.arguments?.getLong("bookId") ?: 0L
                val chapterId = entry.arguments?.getLong("chapterId") ?: 0L
                ChapterEditorScreen(
                    bookId = bookId,
                    chapterId = chapterId,
                    onBackClick = { navController.popBackStack() }
                )
            }
            composable(Screen.AiChat.route) {
                AiChatScreen(navController = navController)
            }
            composable(Screen.Knowledge.route) {
                KnowledgeScreen(
                    navController = navController,
                    viewModel = androidx.lifecycle.viewmodel.compose.viewModel(
                        factory = com.spcrk.app.ui.KnowledgeViewModelFactory(LocalContext.current.applicationContext as Application)
                    )
                )
            }
            composable(Screen.Settings.route) {
                SettingsScreen(
                    navController = navController,
                    onBackClick = { navController.popBackStack() }
                )
            }
            composable(
                route = Screen.History.ROUTE_PATTERN,
                arguments = listOf(
                    navArgument(Screen.History.ARG_HISTORY_ID) {
                        type = NavType.LongType
                        defaultValue = -1L
                    }
                )
            ) { entry ->
                val historyId = entry.arguments
                    ?.getLong(Screen.History.ARG_HISTORY_ID)
                    ?.takeIf { it >= 0L }
                HistoryScreen(
                    onBackClick = { navController.popBackStack() },
                    highlightId = historyId
                )
            }
            composable(Screen.Notes.route) {
                NotesScreen(
                    navController = navController,
                    onBackClick = { navController.popBackStack() }
                )
            }
            composable(Screen.Search.route) {
                SearchScreen(
                    onBackClick = { navController.popBackStack() },
                    // 筆記已是單一筆記本：一律開啟筆記本，不再進入舊版單篇編輯器。
                    onNavigateToNote = { _ ->
                        navController.navigate(Screen.Notes.route)
                    },
                    onNavigateToChat = { convId ->
                        navController.navigate(Screen.Chat.routeFor(convId))
                    },
                    onNavigateToHistory = { historyId ->
                        navController.navigate(Screen.History.routeFor(historyId))
                    }
                )
            }
            composable(Screen.SettingsMcp.route) {
                McpSettingsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.Ocr.route) {
                OcrScreen(
                    onBackClick = { navController.popBackStack() }
                )
            }
            composable(Screen.SettingsSkills.route) {
                SkillManageScreen(
                    onBackClick = { navController.popBackStack() },
                    viewModel = androidx.lifecycle.viewmodel.compose.viewModel(
                        factory = com.spcrk.app.ui.SkillManageViewModelFactory(LocalContext.current.applicationContext as Application)
                    )
                )
            }
            composable(Screen.SettingsStats.route) {
                StatsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.SettingsSchedules.route) {
                ScheduleScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.SettingsAbout.route) {
                AboutSettingsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.SettingsAppearance.route) {
                AppearanceSettingsScreen(
                    onBackClick = { navController.popBackStack() }
                )
            }
            composable(Screen.SettingsProviders.route) {
                ProviderSettingsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.SettingsModelConfig.route) {
                ModelSettingsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.SettingsData.route) {
                DataSettingsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.SettingsDependencies.route) {
                DependenciesSettingsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.SettingsFileProcessing.route) {
                FileProcessingSettingsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.SettingsNotifications.route) {
                NotificationSettingsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.SettingsSearch.route) {
                SearchSettingsScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.SettingsLocalModels.route) {
                LocalModelScreen(
                    onBackClick = { navController.popBackStack() },
                    viewModel = androidx.lifecycle.viewmodel.compose.viewModel(
                        factory = com.spcrk.app.ui.LocalModelViewModelFactory(LocalContext.current.applicationContext as Application)
                    )
                )
            }
            composable(Screen.VideoDownload.route) {
                VideoDownloadScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.Translate.route) {
                TranslateScreen(onBackClick = { navController.popBackStack() })
            }
            composable(Screen.CodeAssistant.route) {
                CodeAssistantScreen(onBackClick = { navController.popBackStack() })
            }
            composable(
                route = Screen.Chat.ROUTE_PATTERN,
                arguments = listOf(
                    navArgument(Screen.Chat.ARG_CONV_ID) {
                        type = NavType.StringType
                        defaultValue = ""
                    }
                )
            ) { entry ->
                val conversationId = entry.arguments
                    ?.getString(Screen.Chat.ARG_CONV_ID)
                    ?.takeIf { it.isNotBlank() }
                ChatScreen(
                    onBackClick = { navController.popBackStack() },
                    conversationId = conversationId
                )
            }
        }
    }
}

/**
 * 让 [Offset] 可在 rememberSaveable 中跨配置变更保留。
 * 用 java.lang.Float 的位运算序列化，避免 Kotlin companion 扩展解析问题。
 */
private val OffsetSaver: Saver<Offset?, *> = Saver(
    save = { offset ->
        if (offset == null) {
            ""
        } else {
            val bits = java.lang.Float.floatToRawIntBits(offset.x) to
                java.lang.Float.floatToRawIntBits(offset.y)
            "${bits.first}_${bits.second}"
        }
    },
    restore = { str ->
        if ((str as? String).isNullOrEmpty()) {
            null
        } else {
            val parts = str.split("_")
            if (parts.size != 2) {
                null
            } else {
                val xBits = parts[0].toIntOrNull()
                val yBits = parts[1].toIntOrNull()
                if (xBits == null || yBits == null) {
                    null
                } else {
                    Offset(
                        java.lang.Float.intBitsToFloat(xBits),
                        java.lang.Float.intBitsToFloat(yBits)
                    )
                }
            }
        }
    }
)
