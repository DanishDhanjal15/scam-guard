package com.scamguard.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.scamguard.core.Answer
import com.scamguard.core.CodeWord
import com.scamguard.core.Drill

/** Each step is a text array: what the caller says, the safe, risky and dangerous answers, and why. */
private enum class Scene(val title: Int, val steps: List<Int>) {
    ARREST(R.string.d_arrest, listOf(R.array.d_arrest_1, R.array.d_arrest_2, R.array.d_arrest_3, R.array.d_arrest_4)),
    KYC(R.string.d_kyc, listOf(R.array.d_kyc_1, R.array.d_kyc_2, R.array.d_kyc_3, R.array.d_kyc_4)),
    FAMILY(R.string.d_family, listOf(R.array.d_family_1, R.array.d_family_2, R.array.d_family_3, R.array.d_family_4)),
}

/** Each lesson: name, how it goes, the truth, what to do. */
private val LESSONS = listOf(R.array.l_arrest, R.array.l_kyc, R.array.l_courier, R.array.l_loan, R.array.l_job, R.array.l_family, R.array.l_refund)

@Composable private fun BackRow(back: () -> Unit) =
    TextButton(back, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.back)) }

/** Says why nothing is heard, instead of failing silently. */
@Composable private fun Listen(text: String) {
    val ctx = LocalContext.current
    var failed by remember(text) { mutableStateOf(false) }
    TextButton({ Voice.speak(ctx, text) { failed = !it } }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.listen)) }
    if (failed) Note(stringResource(R.string.voice_missing))
}

@Composable fun DrillScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val version by Store.version.collectAsState()
    var scene by rememberSaveable { mutableStateOf<Scene?>(null) }
    var answers by rememberSaveable { mutableStateOf(listOf<Int>()) }
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    var seed by rememberSaveable { mutableIntStateOf(0) }
    DisposableEffect(Unit) { onDispose { Voice.stop() } }
    fun begin(s: Scene?) { Voice.stop(); scene = s; answers = emptyList(); picked = null; seed = (System.nanoTime() % 100_000).toInt() }

    val s = scene
    if (s == null) {
        Page {
            BackRow(back)
            Title(R.string.d_title)
            Note(stringResource(R.string.d_intro))
            Scene.entries.forEach { e ->
                Panel {
                    Text(stringResource(e.title), style = MaterialTheme.typography.titleMedium)
                    remember(version) { Store.drillBest(e.name) }?.let { Note(stringResource(R.string.d_best, it)) }
                    Button({ begin(e) }, tall) { Text(stringResource(R.string.d_start)) }
                }
            }
        }
        return
    }
    androidx.activity.compose.BackHandler { begin(null) }
    if (answers.size == s.steps.size && picked == null) { Result(s, answers.map { Answer.entries[it] }, { begin(s) }, { begin(null) }); return }

    val step = if (picked == null) answers.size else answers.size - 1
    key(s, step) {
        val t = stringArrayResource(s.steps[step])
        val order = remember { listOf(0, 1, 2).shuffled(kotlin.random.Random(seed * 31 + step)) }
        LaunchedEffect(Unit) { if (picked == null) Voice.speak(ctx, t[0]) }
        Page {
            Text(stringResource(R.string.d_practice), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Note(stringResource(R.string.d_step, step + 1, s.steps.size))
            Panel(Color(0xFF1E2B27)) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Text(stringResource(R.string.d_caller), style = MaterialTheme.typography.labelMedium)
                    Text(t[0], style = MaterialTheme.typography.headlineSmall)
                }
            }
            val p = picked
            if (p == null) {
                Listen(t[0])
                Text(stringResource(R.string.d_ask), style = MaterialTheme.typography.titleMedium)
                order.forEach { i ->
                    OutlinedButton({ Voice.stop(); answers = answers + i; picked = i }, tall) { Text(t[i + 1], Modifier.fillMaxWidth()) }
                }
            } else {
                val a = Answer.entries[p]
                Text(stringResource(R.string.d_you, t[p + 1]), style = MaterialTheme.typography.bodyLarge)
                Panel(a.color()) {
                    CompositionLocalProvider(LocalContentColor provides Color.White) {
                        Text(stringResource(a.title()), style = MaterialTheme.typography.titleMedium)
                        if (a != Answer.SAFE) Text(stringResource(R.string.d_better, t[1]), style = MaterialTheme.typography.bodyLarge)
                        Text(t[4], style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Button({
                    if (answers.size == s.steps.size) Store.saveDrill(s.name, Drill.score(answers.map { Answer.entries[it] }))
                    picked = null
                }, tall) { Text(stringResource(if (answers.size == s.steps.size) R.string.d_result else R.string.d_next)) }
            }
            TextButton({ begin(null) }) { Text(stringResource(R.string.d_quit)) }
        }
    }
}

private fun Answer.color() = when (this) { Answer.SAFE -> Color(0xFF0B5D4E); Answer.RISKY -> Color(0xFF7A5200); Answer.DANGEROUS -> Color(0xFF9C1C16) }
private fun Answer.title() = when (this) { Answer.SAFE -> R.string.d_safe; Answer.RISKY -> R.string.d_risky; Answer.DANGEROUS -> R.string.d_danger }

@Composable private fun Result(s: Scene, answers: List<Answer>, again: () -> Unit, close: () -> Unit) {
    val score = Drill.score(answers)
    Page {
        Title(R.string.d_result)
        Panel(if (score == 100) Answer.SAFE.color() else if (score >= 60) Answer.RISKY.color() else Answer.DANGEROUS.color()) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                Text(stringResource(R.string.d_score, score), style = MaterialTheme.typography.headlineLarge)
                Text(stringResource(if (score == 100) R.string.d_r_good else if (score >= 60) R.string.d_r_mid else R.string.d_r_low), style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (answers.any { it != Answer.SAFE }) Text(stringResource(R.string.d_mistakes), style = MaterialTheme.typography.titleMedium)
        answers.forEachIndexed { i, a ->
            if (a != Answer.SAFE) Panel {
                val t = stringArrayResource(s.steps[i])
                Note("“${t[0]}”")
                Text(stringResource(R.string.d_better, t[1]), style = MaterialTheme.typography.bodyLarge)
            }
        }
        Button(again, tall) { Text(stringResource(R.string.d_again)) }
        OutlinedButton(close, tall) { Text(stringResource(R.string.d_other)) }
    }
}

@Composable fun LearnScreen(back: () -> Unit, practise: () -> Unit) {
    var open by rememberSaveable { mutableIntStateOf(-1) }
    DisposableEffect(Unit) { onDispose { Voice.stop() } }
    Page {
        BackRow(back)
        Title(R.string.l_title)
        Text(stringResource(R.string.l_rule), style = MaterialTheme.typography.titleMedium)
        LESSONS.forEachIndexed { i, id ->
            val t = stringArrayResource(id)
            Panel {
                Column(Modifier.fillMaxWidth().clickable { Voice.stop(); open = if (open == i) -1 else i }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t[0], style = MaterialTheme.typography.titleMedium)
                    if (open != i) Note(stringResource(R.string.l_open))
                }
                if (open == i) {
                    listOf(R.string.l_how, R.string.l_truth, R.string.l_do).forEachIndexed { k, head ->
                        Text(stringResource(head), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text(t[k + 1], style = MaterialTheme.typography.bodyLarge)
                    }
                    Listen(t.joinToString(". ") { it.trimEnd('.', '।') })
                }
            }
        }
        Button(practise, tall) { Text(stringResource(R.string.d_title)) }
        OutlinedButton({ open = -1; back() }, tall) { Text(stringResource(R.string.back)) }
    }
}

/** For the "I am your son, I am in trouble" call. The app cannot hear the call, so the person asks and types. */
@Composable fun CodeWordScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val version by Store.version.collectAsState()
    val saved = remember(version) { Store.codeWord }
    var edit by rememberSaveable { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var said by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    Page {
        BackRow(back)
        Title(R.string.w_title)
        Note(stringResource(R.string.w_intro))
        if (saved.isEmpty() || edit) Panel {
            Text(stringResource(R.string.w_set), style = MaterialTheme.typography.titleMedium)
            Note(stringResource(R.string.w_tip))
            OutlinedTextField(draft, { draft = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.w_word)) })
            Button({ Store.codeWord = draft.trim(); draft = ""; edit = false; result = null }, tall, enabled = CodeWord.usable(draft)) { Text(stringResource(R.string.w_save)) }
            if (edit) TextButton({ edit = false; draft = "" }) { Text(stringResource(R.string.s_cancel)) }
        } else {
            Panel {
                Text(stringResource(R.string.w_check), style = MaterialTheme.typography.titleMedium)
                Note(stringResource(R.string.w_check_d))
                OutlinedTextField(said, { said = it.take(40); result = null }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.w_said)) })
                Button({ result = CodeWord.matches(saved, said) }, tall, enabled = said.isNotBlank()) { Text(stringResource(R.string.c_go)) }
                result?.let {
                    Text(stringResource(if (it) R.string.w_ok else R.string.w_bad), style = MaterialTheme.typography.titleMedium,
                        color = if (it) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                }
            }
            val people = remember(version) { Store.contacts }
            if (people.isNotEmpty()) Text(stringResource(R.string.w_call), style = MaterialTheme.typography.titleMedium)
            people.forEach { t -> OutlinedButton({ ctx.dial(t.phone) }, tall) { Text(stringResource(R.string.g_call, t.name)) } }
            Panel {
                Text(stringResource(R.string.w_word), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(saved, {}, Modifier.fillMaxWidth(), readOnly = true, singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation())
                Row {
                    TextButton({ show = !show }) { Text(stringResource(if (show) R.string.w_hide else R.string.w_show)) }
                    TextButton({ edit = true; show = false }) { Text(stringResource(R.string.w_change)) }
                    TextButton({ Store.codeWord = ""; show = false }) { Text(stringResource(R.string.f_remove)) }
                }
            }
        }
    }
}
