package dev.apkcontainer.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.apkcontainer.app.BuildConfig
import dev.apkcontainer.app.graph
import dev.apkcontainer.format.Sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AboutScreen(contentPadding: PaddingValues) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var fp by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard("What works") {
            Para("• Lists installed apps and extracts base + split APKs read-only, verified with SHA-256.")
            Para("• Builds a new, independently signed host APK (own package name, name and icon) that embeds the selected files unmodified.")
            Para("• The host verifies the embedded files again on launch, parses them, loads their resources and code into an isolated DexClassLoader, and can render the app's own layouts with the app's own View classes.")
        }
        SectionCard("What does not work, and why") {
            Para("Running an arbitrary app fully inside another app is not possible with public Android APIs:")
            Para("• Activities, services, receivers and providers must be declared in the manifest of the package that runs them. The system (ActivityManager) refuses components it does not know.")
            Para("• Projects such as VirtualApp, VirtualXposed or BlackBox redirect these calls with hooks into ActivityThread, Instrumentation and system-service binders. Those are non-SDK interfaces that Android has restricted since 9; using them means bypassing platform protections, which this app deliberately does not do. Most such projects are also unmaintained or GPL/commercially licensed.")
            Para("• Frameworks that use only public APIs (e.g. Tencent Shadow) require the hosted app to be compiled against them, so they cannot run already-installed third-party apps.")
            Para("• Code in the host runs under the host's package name, UID and signature: signature checks, Play Integrity, Google sign-in/FCM and per-package server registrations fail.")
            Para("Each embedded app gets a per-app compatibility report listing the concrete blockers.")
            Para("To actually run a separate copy, use the Profile tab: Android's official work profile runs an isolated copy of the app with its own data, outside this app's window.")
        }
        SectionCard("Signing key") {
            Para("Host APKs are signed with a key generated on this device. Its password is sealed with the Android Keystore.")
            fp?.let { Text(Sha256.colonize(it), style = Mono, color = Palette.Accent) }
            OutlinedButton({ scope.launch { fp = withContext(Dispatchers.IO) { ctx.graph.signing.identity().certificateSha256 } } }) { Text("Show certificate fingerprint") }
        }
        Text("APK Virtual Container ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
    }
}

@Composable
private fun Para(t: String) = Text(t, style = MaterialTheme.typography.bodySmall)
