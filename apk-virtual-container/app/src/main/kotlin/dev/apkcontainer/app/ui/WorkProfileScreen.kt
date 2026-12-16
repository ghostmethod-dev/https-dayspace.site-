package dev.apkcontainer.app.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Launch
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.apkcontainer.app.AppGraph
import dev.apkcontainer.app.workprofile.ProfileContract
import dev.apkcontainer.app.workprofile.WorkProfileManager
import dev.apkcontainer.app.workprofile.WorkProfileManager.State
import kotlinx.coroutines.flow.MutableStateFlow

data class ProfileApp(val packageName: String, val label: String, val frozen: Boolean)

class WorkProfileViewModel(private val graph: AppGraph, private val manager: WorkProfileManager, private val labelOf: (String) -> String) : ViewModel() {
    val state = MutableStateFlow(State.NOT_SET_UP)
    val apps = MutableStateFlow<List<ProfileApp>?>(null)
    val message = MutableStateFlow<Pair<Boolean, String>?>(null)
    /** Package to clone then launch, requested from the app detail screen. */
    val pendingRun = MutableStateFlow<String?>(null)
    private var inFlight: Pair<String, String?>? = null
    private val queue = ArrayDeque<Pair<String, String?>>()

    fun refreshState() { state.value = manager.state() }

    fun request(action: String, pkg: String? = null) { queue.addLast(action to pkg) }

    /** Returns the next intent to send, if nothing is in flight. */
    fun nextIntent(): Intent? {
        if (inFlight != null) return null
        while (queue.isNotEmpty()) {
            val (a, p) = queue.removeFirst()
            val i = manager.bridgeIntent(a, p)
            if (i != null) { inFlight = a to p; return i }
            report(false, "Work profile is not reachable. Is it set up and are work apps turned on?")
            queue.clear()
        }
        return null
    }

    fun onResult(r: ActivityResult) {
        val (action, pkg) = inFlight ?: return
        inFlight = null
        val data = r.data
        val ok = r.resultCode == Activity.RESULT_OK && data?.getBooleanExtra(ProfileContract.EXTRA_OK, false) == true
        if (action == ProfileContract.ACTION_LIST && ok) {
            val pk = data!!.getStringArrayListExtra(ProfileContract.EXTRA_PACKAGES).orEmpty()
            val fr = data.getStringArrayListExtra(ProfileContract.EXTRA_FROZEN).orEmpty().toSet()
            apps.value = pk.map { ProfileApp(it, labelOf(it), it in fr) }.sortedBy { it.label.lowercase() }
            return
        }
        val msg = data?.getStringExtra(ProfileContract.EXTRA_MESSAGE) ?: if (ok) "Done" else "No answer from the work profile"
        report(ok, msg)
        if (!ok) { queue.clear(); return }
        if (action == ProfileContract.ACTION_CLONE && pkg != null && pendingRun.value == pkg) {
            pendingRun.value = null
            request(ProfileContract.ACTION_LAUNCH, pkg)
        }
        if (action != ProfileContract.ACTION_LAUNCH) request(ProfileContract.ACTION_LIST)
    }

    private fun report(ok: Boolean, m: String) {
        message.value = ok to m
        if (ok) graph.log.ok("work-profile", m) else graph.log.warn("work-profile", m)
    }

    fun onProvisioningResult(r: ActivityResult) {
        if (r.resultCode == Activity.RESULT_OK) graph.log.ok("work-profile", "Work profile created")
        else graph.log.warn("work-profile", "Work profile setup was cancelled or refused by the system (result ${r.resultCode})")
        manager.diagnostics().forEach { graph.log.info("work-profile", it) }
        refreshState()
    }
}

@Composable
fun WorkProfileScreen(vm: WorkProfileViewModel, manager: WorkProfileManager, contentPadding: PaddingValues) {
    val state by vm.state.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val msg by vm.message.collectAsStateWithLifecycle()
    val pending by vm.pendingRun.collectAsStateWithLifecycle()

    lateinit var send: () -> Unit
    val bridge = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.onResult(it); send() }
    send = { vm.nextIntent()?.let { runCatching { bridge.launch(it) }.onFailure { e -> vm.onResult(ActivityResult(Activity.RESULT_CANCELED, null)); vm.message.value = false to "${e.message}" } } }
    val provision = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.onProvisioningResult(it) }

    LifecycleResumeEffect(Unit) { vm.refreshState(); onPauseOrDispose { } }
    LaunchedEffect(state, pending) {
        if (state == State.READY) {
            pending?.let { vm.request(ProfileContract.ACTION_CLONE, it) }
            if (pending == null) vm.request(ProfileContract.ACTION_LIST)
            send()
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, contentPadding.calculateTopPadding() + 8.dp, 16.dp, contentPadding.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard("Isolated work profile") {
                Text(
                    "Runs a separate, isolated copy of an installed app in an Android work profile that this app manages. " +
                        "The copy has its own data and accounts; the original app is not touched. Copies appear in your launcher " +
                        "with a briefcase badge and can also be started, frozen or removed from here.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted,
                )
                val (label, color) = when (state) {
                    State.READY -> "Ready" to Palette.Ok
                    State.PAUSED -> "Work apps are paused" to Palette.Warn
                    State.NOT_SET_UP -> "Not set up" to Palette.Blue
                    State.NOT_ALLOWED -> "Not allowed on this device" to Palette.Bad
                    State.UNSUPPORTED -> "Not supported on this device" to Palette.Bad
                    State.INSIDE_PROFILE -> "This is the work-profile copy" to Palette.Accent
                }
                Pill(label, color)
                when (state) {
                    State.NOT_SET_UP -> Button({ provision.launch(manager.provisioningIntent()) }, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) {
                        Text("Set up work profile")
                    }
                    State.NOT_ALLOWED -> {
                        Text(
                            if (manager.otherProfileCount() > 0)
                                "Android reports ${manager.otherProfileCount()} other profile(s) on this phone. Android allows only one work profile. " +
                                    "Check Settings → Accounts and backup / Security for an existing Work profile (company app, Microsoft Intune, Shelter, Island) and remove it if you don't need it. " +
                                    "On Samsung, Secure Folder and Dual Messenger can also count as profiles."
                            else "Android's pre-check refused, but on some phones the system setup still works or explains the real reason.",
                            style = MaterialTheme.typography.bodySmall, color = Palette.Muted,
                        )
                        OutlinedButton({
                            runCatching { provision.launch(manager.provisioningIntent()) }
                                .onFailure { vm.message.value = false to "System setup could not start: ${it.message}" }
                        }, Modifier.fillMaxWidth()) { Text("Try setup anyway") }
                    }
                    State.PAUSED -> Text("Turn on work apps in the quick settings or launcher, then come back.", style = MaterialTheme.typography.bodySmall)
                    State.INSIDE_PROFILE -> Text("Manage copies from the personal-profile version of this app.", style = MaterialTheme.typography.bodySmall)
                    else -> {}
                }
                if (state != State.READY) {
                    Text("DIAGNOSTICS", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                    manager.diagnostics().forEach { Text(it, style = Mono) }
                }
            }
        }
        msg?.let { (ok, m) -> item { SectionCard { Text(m, color = if (ok) Palette.Ok else Palette.Bad, style = MaterialTheme.typography.bodySmall) } } }
        if (state == State.READY) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("COPIES IN THE WORK PROFILE", style = MaterialTheme.typography.labelSmall, color = Palette.Muted, modifier = Modifier.weight(1f))
                    IconButton({ vm.request(ProfileContract.ACTION_LIST); send() }) { Icon(Icons.Outlined.Refresh, "Refresh") }
                }
            }
            val list = apps
            if (list != null && list.isEmpty()) item {
                Text("No copies yet. Open an app in the Apps tab and tap \"Run isolated copy\".", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
            }
            items(list.orEmpty(), key = { it.packageName }) { a ->
                Card(
                    shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().animateItem(),
                    colors = CardDefaults.cardColors(containerColor = Palette.Surface), border = BorderStroke(1.dp, Palette.Stroke),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(a.packageName, 42.dp)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(a.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(a.packageName, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1)
                            }
                            if (a.frozen) Pill("frozen", Palette.Blue)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ vm.request(ProfileContract.ACTION_LAUNCH, a.packageName); send() }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                                Icon(Icons.AutoMirrored.Outlined.Launch, null); Text("  Open")
                            }
                            OutlinedButton({
                                vm.request(if (a.frozen) ProfileContract.ACTION_UNFREEZE else ProfileContract.ACTION_FREEZE, a.packageName); send()
                            }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                                Icon(if (a.frozen) Icons.Outlined.WbSunny else Icons.Outlined.AcUnit, null); Text(if (a.frozen) "  Unfreeze" else "  Freeze")
                            }
                            IconButton({ vm.request(ProfileContract.ACTION_REMOVE, a.packageName); send() }) { Icon(Icons.Outlined.Delete, "Remove copy", tint = Palette.Bad) }
                        }
                    }
                }
            }
        }
    }
}
