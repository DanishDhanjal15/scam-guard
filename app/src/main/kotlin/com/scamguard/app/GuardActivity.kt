package com.scamguard.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.scamguard.core.Assessment
import com.scamguard.core.EventType
import com.scamguard.core.GuardEvent
import kotlinx.coroutines.delay

/** The pause that appears in front of a payment app. It delays; it cannot and does not block. */
class GuardActivity : ComponentActivity() {
    companion object {
        fun intent(c: Context, pkg: String, a: Assessment): Intent = Intent(c, GuardActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("pkg", pkg)
            .putExtra("why", ArrayList(c.localized().let { l -> a.signals.map { l.explain(it) } }))
    }

    private var settled = false

    override fun attachBaseContext(base: Context) = super.attachBaseContext(base.localized())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // A scammer watching a shared screen sees a blank area here, not this warning.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        val pkg = intent.getStringExtra("pkg").orEmpty()
        val why = intent.getStringArrayListExtra("why").orEmpty()
        if (b == null) log(EventType.GUARD_SHOWN, pkg)
        setContent { GuardTheme { Screen(why, pkg) } }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i) }

    private fun log(t: EventType, pkg: String) = Store.add(GuardEvent(t, System.currentTimeMillis(), pkg))

    private fun leave(pkg: String) {
        settled = true; log(EventType.GUARD_LEFT, pkg)
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finishAndRemoveTask()
    }

    private fun dial(number: String) {
        runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))) }
    }

    override fun onStart() { super.onStart(); GuardState.guardVisible = true; GuardOverlay.hide() }

    override fun onStop() {
        super.onStop()
        GuardState.guardVisible = false
        if (!isChangingConfigurations) Voice.stop()
        if (!isChangingConfigurations && !settled) finishAndRemoveTask()
    }

    @Composable private fun Screen(why: List<String>, pkg: String) {
        var secret by rememberSaveable { mutableStateOf<Boolean?>(null) }
        // Being told to keep it secret is the strongest sign, so that answer doubles the pause.
        val wait = if (Store.fastTest) 5 else if (secret == true) 120 else 60
        var left by rememberSaveable(secret) { mutableIntStateOf(wait) }
        LaunchedEffect(secret) { if (secret != null) while (left > 0) { delay(1000); left-- } }
        BackHandler { leave(pkg) }
        var unsure by rememberSaveable { mutableStateOf(GuardState.live.value.unsure) }
        if (unsure) {
            AskFirst(yes = {
                settled = true; GuardState.watcher?.answered(true); GuardState.pass(pkg); finishAndRemoveTask()
            }, no = { GuardState.watcher?.answered(false); unsure = false })
            return
        }
        LaunchedEffect(Unit) { Voice.warn(this@GuardActivity, R.string.voice_stop) }
        val light = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF7A120D))
        val outline = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
        val line = androidx.compose.foundation.BorderStroke(1.5.dp, Color.White)
        val full = Modifier.fillMaxWidth().heightIn(min = 60.dp)
        Surface(color = Color(0xFF9C1C16), contentColor = Color.White, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.g_stop), style = MaterialTheme.typography.headlineLarge)
                Text(stringResource(R.string.g_fact), style = MaterialTheme.typography.headlineSmall)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.g_why), style = MaterialTheme.typography.titleMedium)
                    why.forEach { Text("•  $it", style = MaterialTheme.typography.bodyLarge) }
                }
                if (Store.codeWord.isNotEmpty()) Text(stringResource(R.string.g_code), style = MaterialTheme.typography.bodyLarge)
                if (secret == null) {
                    Text(stringResource(R.string.g_question), style = MaterialTheme.typography.titleMedium)
                    Button({ secret = true; log(EventType.GUARD_SAID_SECRET, pkg) }, full, colors = light) { Text(stringResource(R.string.yes)) }
                    Button({ secret = false }, full, colors = light) { Text(stringResource(R.string.no)) }
                } else {
                    if (secret == true) Text(stringResource(R.string.g_secret), style = MaterialTheme.typography.titleMedium)
                    Store.contacts.forEach { t ->
                        Button({ dial(t.phone) }, full, colors = light) { Text(stringResource(R.string.g_call, t.name)) }
                    }
                    Button({ dial("1930") }, full, colors = light) { Text(stringResource(R.string.call_1930)) }
                    OutlinedButton({ leave(pkg) }, full, colors = outline, border = line) { Text(stringResource(R.string.g_leave)) }
                    TextButton({
                        settled = true; GuardState.pass(pkg); log(EventType.GUARD_CONTINUED, pkg); finishAndRemoveTask()
                    }, full, enabled = left == 0, colors = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color(0xFFF3C9C6))) {
                        Text(if (left > 0) stringResource(R.string.g_wait, left) else stringResource(R.string.g_continue))
                    }
                }
            }
        }
    }

    /** Lite cannot see who is on an internet call, so it asks calmly before raising any alarm. */
    @Composable private fun AskFirst(yes: () -> Unit, no: () -> Unit) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text(stringResource(R.string.q_title), style = MaterialTheme.typography.headlineLarge)
                Text(stringResource(R.string.q_text), style = MaterialTheme.typography.bodyLarge)
                Button(no, Modifier.fillMaxWidth().heightIn(min = 60.dp)) { Text(stringResource(R.string.q_no)) }
                OutlinedButton(yes, Modifier.fillMaxWidth().heightIn(min = 60.dp)) { Text(stringResource(R.string.q_yes)) }
            }
        }
    }
}
