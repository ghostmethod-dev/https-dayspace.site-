package dev.apkcontainer.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.apkcontainer.app.ui.WorkProfileScreen
import dev.apkcontainer.app.ui.WorkProfileViewModel
import dev.apkcontainer.app.workprofile.WorkProfileManager
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.apkcontainer.app.ui.AboutScreen
import dev.apkcontainer.app.ui.ApkContainerTheme
import dev.apkcontainer.app.ui.AppsScreen
import dev.apkcontainer.app.ui.AppsViewModel
import dev.apkcontainer.app.ui.BuildDetailScreen
import dev.apkcontainer.app.ui.BuildScreen
import dev.apkcontainer.app.ui.BuildsScreen
import dev.apkcontainer.app.ui.BuildsViewModel
import dev.apkcontainer.app.ui.LogsScreen
import dev.apkcontainer.app.ui.PackageScreen
import dev.apkcontainer.app.ui.PackageViewModel
import dev.apkcontainer.app.ui.Palette

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ApkContainerTheme { Root(this) } }
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)
private val tabs = listOf(
    Tab("apps", "Apps", Icons.Outlined.Apps),
    Tab("builds", "Builds", Icons.Outlined.Inventory2),
    Tab("profile", "Profile", Icons.Outlined.Work),
    Tab("logs", "Logs", Icons.Outlined.Terminal),
    Tab("about", "Limits", Icons.Outlined.Info),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Root(activity: MainActivity) {
    val graph = activity.graph
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val isTab = tabs.any { it.route == route }
    val appsVm: AppsViewModel = viewModel(activity, factory = viewModelFactory { initializer { AppsViewModel(graph) } })
    val buildsVm: BuildsViewModel = viewModel(activity, factory = viewModelFactory { initializer { BuildsViewModel(graph) } })
    val workManager = remember { WorkProfileManager(activity) }
    val workVm: WorkProfileViewModel = viewModel(activity, factory = viewModelFactory {
        initializer { WorkProfileViewModel(graph, workManager) { p -> runCatching { activity.packageManager.getApplicationLabel(activity.packageManager.getApplicationInfo(p, 0)).toString() }.getOrDefault(p) } }
    })
    @Composable fun packageVm(pkg: String): PackageViewModel =
        viewModel(activity, key = "pkg:$pkg", factory = viewModelFactory { initializer { PackageViewModel(activity.application, graph, pkg) } })

    val title = when {
        route == "apps" -> "APK Virtual Container"
        route == "builds" -> "Generated APKs"
        route == "logs" -> "Activity log"
        route == "profile" -> "Work profile"
        route == "about" -> "Runtime limits"
        route?.startsWith("package") == true -> "Configure host"
        route?.startsWith("build/") == true -> "Packaging"
        route?.startsWith("result") == true -> "Host APK"
        else -> ""
    }

    Scaffold(
        containerColor = Palette.Bg,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(title) },
                navigationIcon = { if (!isTab) IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Palette.Bg),
            )
        },
        bottomBar = {
            if (isTab) NavigationBar(containerColor = Palette.Surface) {
                tabs.forEach { t ->
                    NavigationBarItem(
                        selected = route == t.route,
                        onClick = {
                            nav.navigate(t.route) { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true }
                        },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            nav, startDestination = "apps",
            enterTransition = { fadeIn() + slideInHorizontally { it / 8 } },
            exitTransition = { fadeOut() },
            popEnterTransition = { fadeIn() },
            popExitTransition = { fadeOut() + slideOutHorizontally { it / 8 } },
        ) {
            composable("apps") { AppsScreen(appsVm, padding) { nav.navigate("package/$it") } }
            composable("builds") { BuildsScreen(buildsVm, padding) { nav.navigate("result/$it") } }
            composable("logs") { LogsScreen(padding) }
            composable("profile") { WorkProfileScreen(workVm, workManager, padding) }
            composable("about") { AboutScreen(padding) }
            composable("package/{pkg}") { e ->
                val pkg = e.arguments?.getString("pkg")!!
                PackageScreen(packageVm(pkg), padding, onBuild = { nav.navigate("build/$pkg") }, onRunIsolated = {
                    workVm.pendingRun.value = pkg
                    nav.navigate("profile") { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true }
                })
            }
            composable("build/{pkg}") { e ->
                val pkg = e.arguments?.getString("pkg")!!
                val vm = packageVm(pkg)
                BuildScreen(vm, padding, onOpenResult = { id ->
                    vm.resetBuild()
                    nav.navigate("result/$id") { popUpTo("apps") }
                }, onBack = { nav.popBackStack() })
            }
            composable("result/{id}") { e ->
                BuildDetailScreen(buildsVm, e.arguments?.getString("id")!!, padding) { nav.popBackStack() }
            }
        }
    }
}
