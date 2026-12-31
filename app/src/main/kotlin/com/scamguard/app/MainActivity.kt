package com.scamguard.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow

/** Something another app shared into this one to be checked. */
data class Shared(val text: String? = null, val image: Uri? = null)

class MainActivity : ComponentActivity() {
    val shared = MutableStateFlow<Shared?>(null)

    override fun attachBaseContext(base: Context) = super.attachBaseContext(base.localized())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        if (b == null) read(intent)
        setContent { GuardTheme { Surface(color = MaterialTheme.colorScheme.background) { Root(shared) } } }
    }

    override fun onResume() { super.onResume(); if (Store.introDone) startMonitor(this) }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); read(intent) }

    private fun read(i: Intent) {
        if (i.action != Intent.ACTION_SEND) return
        val image = IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
        shared.value = if (image != null && i.type?.startsWith("image/") == true) Shared(image = image)
        else Shared(text = i.getStringExtra(Intent.EXTRA_TEXT))
    }
}

private enum class Tab(val label: Int) { HOME(R.string.tab_home), TIMELINE(R.string.tab_timeline), CHECK(R.string.tab_check), FAMILY(R.string.tab_family), SETTINGS(R.string.tab_settings) }

/** Pages opened from Home, above the tabs. */
enum class Sub { RECOVERY, DRILL, LEARN, CODE }

@Composable private fun Root(shared: MutableStateFlow<Shared?>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var intro by remember { mutableStateOf(!Store.introDone) }
    if (intro) { Intro { Store.introDone = true; intro = false; startMonitor(ctx) }; return }
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var sub by rememberSaveable { mutableStateOf<Sub?>(null) }
    val incoming by shared.collectAsState()
    LaunchedEffect(incoming) { if (incoming != null) { tab = Tab.CHECK; sub = null } }
    BackHandler(sub != null || tab != Tab.HOME) { if (sub != null) sub = null else tab = Tab.HOME }
    Scaffold(bottomBar = {
        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Tab.entries.forEach { t ->
                NavigationBarItem(selected = tab == t, onClick = { tab = t; sub = null },
                    icon = {
                        Icon(when (t) {
                            Tab.HOME -> Icons.Filled.Home; Tab.TIMELINE -> Icons.AutoMirrored.Filled.List; Tab.CHECK -> Icons.Filled.Search
                            Tab.FAMILY -> Icons.Filled.Person; Tab.SETTINGS -> Icons.Filled.Settings
                        }, null)
                    },
                    label = { Text(stringResource(t.label), style = MaterialTheme.typography.labelMedium, maxLines = 1) })
            }
        }
    }) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize()) {
            when (sub) {
                Sub.RECOVERY -> RecoveryScreen { sub = null }
                Sub.DRILL -> DrillScreen { sub = null }
                Sub.LEARN -> LearnScreen({ sub = null }) { sub = Sub.DRILL }
                Sub.CODE -> CodeWordScreen { sub = null }
                null -> when (tab) {
                Tab.HOME -> HomeScreen(openFamily = { tab = Tab.FAMILY }, open = { sub = it })
                Tab.TIMELINE -> TimelineScreen()
                Tab.CHECK -> CheckScreen(incoming) { shared.value = null }
                Tab.FAMILY -> FamilyScreen()
                Tab.SETTINGS -> SettingsScreen()
                }
            }
        }
    }
}

@Composable private fun Intro(done: () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        LanguagePicker()
        Text(stringResource(R.string.i_title), style = MaterialTheme.typography.headlineLarge)
        listOf(R.string.i_1, R.string.i_2, R.string.i_3, R.string.i_4).forEach {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(it), style = MaterialTheme.typography.bodyLarge)
            }
        }
        Text(stringResource(R.string.s_limits_d), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.i_consent), style = MaterialTheme.typography.titleMedium)
        Button(done, Modifier.fillMaxWidth().heightIn(min = 58.dp)) { Text(stringResource(R.string.i_go)) }
    }
}

val TIRAMISU = Build.VERSION.SDK_INT >= 33
