package dev.shaaban.relay.ui.otp

import dev.shaaban.relay.ui.RelayTextField
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.shaaban.relay.otp.OtpController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class InstalledApp(val packageName: String, val name: String)

/** Picks the apps whose notifications are read. */
@Composable
internal fun OtpAppsPage(otp: OtpController) {
    val packageManager = LocalContext.current.packageManager
    val ownPackage = LocalContext.current.packageName
    var query by rememberSaveable { mutableStateOf("") }
    val apps by produceState<List<InstalledApp>?>(null) {
        value = withContext(Dispatchers.IO) { installedApps(packageManager, ownPackage) }
    }
    val selected = otp.settings.packages
    val shown = apps.orEmpty().filter { app ->
        app.name.contains(query, ignoreCase = true) || app.packageName.contains(query, ignoreCase = true)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        RelayTextField(query, { query = it }, label = "Search apps or package names", singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("${selected.size} selected · Only checked apps are monitored", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp))
        if (apps == null) Text("Loading installed apps…", Modifier.padding(16.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(shown, key = { it.packageName }) { app ->
                val checked = app.packageName in selected
                val toggle = { otp.save(otp.settings.copy(packages = if (checked) selected - app.packageName else selected + app.packageName)) }
                AppRow(app, checked, packageManager, toggle)
            }
            if (apps?.isEmpty() == true) item { Text("No installed apps found") }
        }
    }
}

@Composable
private fun AppRow(app: InstalledApp, checked: Boolean, packageManager: PackageManager, onToggle: () -> Unit) {
    val icon by produceState<ImageBitmap?>(null, app.packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching { packageManager.getApplicationIcon(app.packageName).toBitmap(40, 40).asImageBitmap() }.getOrNull()
        }
    }

    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { Image(it, null, Modifier.size(40.dp)) } ?: Spacer(Modifier.size(40.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(app.name, style = MaterialTheme.typography.bodyLarge)
            Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Checkbox(checked, { onToggle() })
    }
}

/** Apps with a launcher icon, the only ones visible without QUERY_ALL_PACKAGES (see the manifest's `<queries>`). */
private fun installedApps(packageManager: PackageManager, ownPackage: String): List<InstalledApp> =
    packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.ResolveInfoFlags.of(0))
        .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
        .filter { it.packageName != ownPackage }
        .distinctBy { it.packageName }
        .sortedBy { it.name.lowercase() }
