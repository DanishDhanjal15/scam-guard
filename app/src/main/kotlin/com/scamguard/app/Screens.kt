package com.scamguard.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.scamguard.core.EventType
import com.scamguard.core.Level
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private tailrec fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

@Composable fun Page(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)

@Composable fun Title(id: Int) = Text(stringResource(id), style = MaterialTheme.typography.headlineSmall)

@Composable fun Panel(color: Color = MaterialTheme.colorScheme.surfaceContainerLow, content: @Composable ColumnScope.() -> Unit) =
    Surface(color = color, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }

@Composable fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

val tall = Modifier.fillMaxWidth().heightIn(min = 56.dp)

/** Re-reads permission state every second while visible, because it is changed in system screens. */
@Composable private fun missing(): List<Access> {
    val ctx = LocalContext.current
    return produceState(Access.used.filter { !it.granted(ctx) }) {
        while (true) { delay(1000); value = Access.used.filter { !it.granted(ctx) } }
    }.value
}

@Composable private fun AccessRow(a: Access, on: Boolean) {
    val ctx = LocalContext.current
    fun openSettings() { runCatching { ctx.startActivity(a.settings(ctx)) }.onFailure { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // Refused for good: Android shows no dialog any more, so go to the settings page.
        if (!ok && ctx.activity()?.shouldShowRequestPermissionRationale(a.runtime!!) == false) openSettings()
    }
    // Android answers a role request only when it is started for a result.
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(a.title), style = MaterialTheme.typography.titleMedium)
            Note(stringResource(a.why))
        }
        if (on) Text(stringResource(R.string.s_on), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        else FilledTonalButton({
            if (a == Access.CALL_SCREEN && android.os.Build.VERSION.SDK_INT >= 29)
                role.launch(ctx.getSystemService(android.app.role.RoleManager::class.java).createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING))
            else if (a.runtime != null && (a != Access.ALERTS || TIRAMISU)) ask.launch(a.runtime) else openSettings()
        }) { Text(stringResource(R.string.h_turn_on)) }
    }
}

@Composable fun HomeScreen(openFamily: () -> Unit, open: (Sub) -> Unit) {
    val ctx = LocalContext.current
    val version by Store.version.collectAsState()
    val live by GuardState.live.collectAsState()
    val clock by produceState(0) { while (true) { delay(5000); value++ } }
    val a = remember(version, live, clock) { GuardState.assess() }
    val missing = missing()
    val scope = rememberCoroutineScope()
    val working = Store.monitoring && missing.none { it.essential } && live.connected
    Page {
        // Never show a green "safe" card while the app cannot actually see anything.
        val blind = !working && a.level == Level.SAFE
        Panel(if (blind) MaterialTheme.colorScheme.surfaceVariant else a.level.color()) {
            CompositionLocalProvider(LocalContentColor provides if (blind) MaterialTheme.colorScheme.onSurface else Color.White) {
                Text(stringResource(if (blind) R.string.h_off else a.level.title()), style = MaterialTheme.typography.headlineLarge)
                Text(stringResource(if (blind) R.string.h_off_d else a.level.advice()), style = MaterialTheme.typography.bodyLarge)
                a.signals.forEach { Text("•  ${ctx.explain(it)}", style = MaterialTheme.typography.bodyLarge) }
            }
        }
        live.call?.let { c ->
            Panel {
                Text(stringResource(R.string.h_on_call, live.caller.ifBlank { stringResource(R.string.h_stranger) }), style = MaterialTheme.typography.titleMedium)
                if (c.unknown && c.key.isNotEmpty() && c.key !in Store.trustedCallers)
                    OutlinedButton({ Store.trustedCallers += c.key }) { Text(stringResource(R.string.h_known)) }
            }
        }
        if (missing.isNotEmpty()) Panel {
            Text(stringResource(R.string.h_setup), style = MaterialTheme.typography.titleMedium)
            Note(stringResource(R.string.h_setup_d))
            missing.forEach { AccessRow(it, false) }
            if (!BuildConfig.LITE && TIRAMISU && missing.any { it.essential }) {
                Note(stringResource(R.string.h_restricted))
                TextButton({ ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }) {
                    Text(stringResource(R.string.h_app_info))
                }
            }
        }
        if (remember(version) { Store.hiddenSeen }) Panel {
            Text(stringResource(R.string.h_hidden), style = MaterialTheme.typography.titleMedium)
            Note(stringResource(R.string.h_hidden_d))
        }
        val ready = remember(version) { Store.contacts.isNotEmpty() }
        Button({ if (ready) scope.launch(Dispatchers.IO) { FamilyAlert.silentSos(ctx.applicationContext) } else openFamily() }, tall) {
            Text(stringResource(if (ready) R.string.h_sos else R.string.h_sos_none))
        }
        if (ready) Note(stringResource(R.string.h_sos_d))
        OutlinedButton({ ctx.dial("1930") }, tall) { Text(stringResource(R.string.call_1930)) }
        OutlinedButton({ open(Sub.RECOVERY) }, tall) { Text(stringResource(R.string.h_help)) }
        Panel {
            Text(stringResource(R.string.h_learn), style = MaterialTheme.typography.titleMedium)
            Note(stringResource(R.string.h_learn_d))
            FilledTonalButton({ open(Sub.DRILL) }, tall) { Text(stringResource(R.string.d_title)) }
            FilledTonalButton({ open(Sub.LEARN) }, tall) { Text(stringResource(R.string.l_title)) }
            FilledTonalButton({ open(Sub.CODE) }, tall) { Text(stringResource(R.string.w_title)) }
        }
    }
}

fun Context.dial(n: String) { runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n, null))) } }

@Composable fun TimelineScreen() {
    val ctx = LocalContext.current
    val version by Store.version.collectAsState()
    val events = remember(version) { Store.events(System.currentTimeMillis() - 90L * 86_400_000) }
    val trusted = remember(version) { Store.trustedCallers }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<Int?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) scope.launch {
            status = withContext(Dispatchers.IO) { runCatching { Evidence.write(ctx.applicationContext, uri) } }
                .fold({ R.string.tl_saved }, { R.string.tl_save_failed })
        }
    }
    val fmt = remember(Store.lang) { SimpleDateFormat("d MMM, HH:mm", Locale.forLanguageTag(Store.lang)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Title(R.string.tab_timeline) }
        if (events.isEmpty()) item { Note(stringResource(R.string.tl_empty)) }
        else item {
            Button({ save.launch("scam-guard-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.pdf") }, tall) { Text(stringResource(R.string.tl_pdf)) }
            status?.let { Note(stringResource(it)) }
        }
        items(events, key = { it.id }) { e ->
            Column {
                Text(fmt.format(Date(e.time)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(ctx.describe(e), style = MaterialTheme.typography.bodyLarge)
                if (e.type == EventType.CALL_ENDED && e.unknownCaller && e.subject.isNotEmpty() && e.subject !in trusted)
                    TextButton({ Store.trustedCallers += e.subject }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.h_known)) }
                HorizontalDivider(Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable fun FamilyScreen() {
    val ctx = LocalContext.current
    val version by Store.version.collectAsState()
    val contacts = remember(version) { Store.contacts }
    val missing = missing()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@rememberLauncherForActivityResult
        // The picker gives access to the one chosen number only; no contacts permission is needed.
        ctx.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use {
            if (it.moveToFirst()) {
                val t = Trusted(it.getString(0) ?: it.getString(1), it.getString(1))
                if (Store.contacts.size < 3 && Store.contacts.none { c -> c.phone == t.phone }) Store.contacts += t
            }
        }
    }
    Page {
        Title(R.string.f_title)
        Note(stringResource(R.string.f_intro))
        contacts.forEach { t ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(t.name, style = MaterialTheme.typography.titleMedium); Note(t.phone) }
                    TextButton({ Store.contacts -= t }) { Text(stringResource(R.string.f_remove)) }
                }
            }
        }
        if (contacts.size < 3) Button({
            runCatching { pick.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }
        }, tall) { Text(stringResource(R.string.f_add)) }
        if (contacts.isNotEmpty() && Access.SMS in missing) Panel {
            Text(stringResource(R.string.f_sms_need), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            AccessRow(Access.SMS, false)
        }
        var name by remember { mutableStateOf(Store.ownerName) }
        OutlinedTextField(name, { name = it.take(40); Store.ownerName = name.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.f_name)) })
        Toggle(R.string.f_auto, R.string.f_auto_d, remember(version) { Store.autoAlert }) { Store.autoAlert = it }
        Note(stringResource(R.string.f_tile))
    }
}

@Composable private fun Toggle(title: Int, text: Int?, on: Boolean, set: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            if (text != null) Note(stringResource(text))
        }
        Switch(on, set)
    }

@Composable fun LanguagePicker() {
    val act = LocalContext.current.activity()
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf("en" to "English", "hi" to "हिन्दी").forEach { (code, label) ->
            FilterChip(Store.lang == code, { if (Store.lang != code) { Store.lang = code; act?.let { Notify.createChannels(it); it.recreate() } } },
                { Text(label, style = MaterialTheme.typography.labelLarge) })
        }
    }
}

@Composable fun SettingsScreen() {
    val ctx = LocalContext.current
    val version by Store.version.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    val missing = missing()
    Page {
        Title(R.string.tab_settings)
        Toggle(R.string.s_watch, R.string.s_watch_d, remember(version) { Store.monitoring }) { Store.monitoring = it }
        Toggle(R.string.s_voice, R.string.s_voice_d, remember(version) { Store.voice }) { Store.voice = it; if (!it) Voice.stop() }
        var silent by remember { mutableStateOf(false) }
        OutlinedButton({ Voice.speak(ctx, ctx.getString(R.string.voice_stop), alarm = true) { silent = !it } }, tall) { Text(stringResource(R.string.s_voice_try)) }
        if (silent) Note(stringResource(R.string.voice_missing))
        Text(stringResource(R.string.s_lang), style = MaterialTheme.typography.titleMedium)
        LanguagePicker()
        Panel {
            Text(stringResource(R.string.s_perms), style = MaterialTheme.typography.titleMedium)
            Access.used.forEach { AccessRow(it, it !in missing) }
        }
        val known = remember(version) { Store.trustedCallers }
        if (known.isNotEmpty()) Panel {
            Text(stringResource(R.string.s_known), style = MaterialTheme.typography.titleMedium)
            known.forEach { k ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(k, Modifier.weight(1f)); TextButton({ Store.trustedCallers -= k }) { Text(stringResource(R.string.f_remove)) }
                }
            }
        }
        Panel {
            Text(stringResource(R.string.s_limits), style = MaterialTheme.typography.titleMedium)
            Note(stringResource(R.string.s_limits_d))
        }
        if (BuildConfig.DEBUG) Toggle(R.string.s_fast, null, remember(version) { Store.fastTest }) { Store.fastTest = it }
        TextButton({ confirm = true }) { Text(stringResource(R.string.s_clear), color = MaterialTheme.colorScheme.error) }
    }
    if (confirm) AlertDialog({ confirm = false },
        confirmButton = { TextButton({ Store.clearEvents(); confirm = false }) { Text(stringResource(R.string.s_delete)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.s_cancel)) } },
        text = { Text(stringResource(R.string.s_clear_q)) })
}

@Composable fun RecoveryScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val version by Store.version.collectAsState()
    val done = remember(version) { Store.recoveryDone }
    Page {
        TextButton(back, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.back)) }
        Title(R.string.rc_title)
        Text(stringResource(R.string.rc_blame), style = MaterialTheme.typography.titleMedium)
        Note(stringResource(R.string.rc_intro))
        Button({ ctx.dial("1930") }, tall) { Text(stringResource(R.string.call_1930)) }
        OutlinedButton({ runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://cybercrime.gov.in"))) } }, tall) { Text(stringResource(R.string.rc_site)) }
        listOf(R.string.rc_1, R.string.rc_2, R.string.rc_3, R.string.rc_4, R.string.rc_5, R.string.rc_6, R.string.rc_7, R.string.rc_8).forEachIndexed { i, s ->
            val k = "${i + 1}"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(k in done, { if (it) Store.recoveryDone += k else Store.recoveryDone -= k })
                Text(stringResource(s), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
