package com.scamguard.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.scamguard.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** Reads a QR code if there is one, otherwise the text. All on the phone. */
object PictureReader {
    suspend fun read(ctx: Context, uri: Uri): String? = withContext(Dispatchers.Default) {
        val bmp = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val big = maxOf(info.size.width, info.size.height)
                if (big > 2400) d.setTargetSize(maxOf(1, info.size.width * 2400 / big), maxOf(1, info.size.height * 2400 / big))
            }.copy(Bitmap.Config.ARGB_8888, false)
        }.getOrNull() ?: return@withContext null
        qr(bmp) ?: text(bmp)
    }

    private fun qr(b: Bitmap): String? = runCatching {
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(b.width, b.height, px))), hints).text
    }.getOrNull()

    private suspend fun text(b: Bitmap): String? = suspendCancellableCoroutine { c ->
        // This recogniser covers both Devanagari and Latin letters.
        val r = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        r.process(InputImage.fromBitmap(b, 0)).addOnCompleteListener { t ->
            r.close(); c.resume(if (t.isSuccessful) t.result.text.takeIf { it.isNotBlank() } else null)
        }
    }
}

@Composable fun CheckScreen(incoming: Shared?, consumed: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var unreadable by remember { mutableStateOf(false) }
    fun image(uri: Uri) {
        busy = true; unreadable = false; checked = null
        scope.launch { val t = PictureReader.read(ctx, uri); busy = false; if (t == null) unreadable = true else { input = t; checked = t } }
    }
    LaunchedEffect(incoming) {
        incoming ?: return@LaunchedEffect
        incoming.text?.let { input = it; checked = it }
        incoming.image?.let(::image)
        consumed()
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::image) }
    Page {
        Title(R.string.c_title)
        OutlinedTextField(input, { input = it; checked = null }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 8, label = { Text(stringResource(R.string.c_hint)) })
        Button({ checked = input; unreadable = false }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = input.isNotBlank()) { Text(stringResource(R.string.c_go)) }
        OutlinedButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.c_image)) }
        if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(24.dp)); Text(stringResource(R.string.c_reading))
        }
        if (unreadable) Text(stringResource(R.string.c_unreadable), color = MaterialTheme.colorScheme.error)
        checked?.let { Result(it) }
        AppList()
    }
}

@Composable private fun Verdictbox(v: Verdict, title: Int, lines: @Composable ColumnScope.() -> Unit) {
    val color = when (v) { Verdict.SCAM_SIGNS -> Level.EMERGENCY.color(); Verdict.CAUTION -> Level.WATCH.color(); else -> Level.SAFE.color() }
    Panel(color) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Text(stringResource(title), style = MaterialTheme.typography.headlineSmall); lines()
        }
    }
}

@Composable private fun Result(raw: String) {
    val upi = remember(raw) { UpiParser.parse(raw) }
    if (upi != null) {
        val bad = upi.flags.any { it == UpiFlag.NAME_IS_AUTHORITY || it == UpiFlag.NOTE_SUSPICIOUS }
        Verdictbox(if (bad) Verdict.SCAM_SIGNS else Verdict.CAUTION, R.string.u_title) {
            Text(stringResource(R.string.u_to, upi.payee.ifBlank { "?" }), style = MaterialTheme.typography.titleMedium)
            if (upi.name.isNotBlank()) Text(stringResource(R.string.u_name, upi.name))
            if (upi.amount.isNotBlank()) Text(stringResource(R.string.u_amt, upi.amount), style = MaterialTheme.typography.titleMedium)
            upi.flags.forEach { Text("•  " + stringResource(it.label())) }
            Text(stringResource(R.string.u_rule))
        }
        return
    }
    val r = remember(raw) { TextAnalyzer.analyze(raw) }
    Verdictbox(r.verdict, when (r.verdict) { Verdict.SCAM_SIGNS -> R.string.v_scam; Verdict.CAUTION -> R.string.v_caution; else -> R.string.v_none }) {
        Text(stringResource(if (r.verdict == Verdict.SCAM_SIGNS) R.string.v_scam_d else R.string.v_none_d))
        r.flags.forEach { Text("•  " + stringResource(it.label())) }
        r.links.filter { it.flags.isNotEmpty() }.forEach { l ->
            Text(l.host, style = MaterialTheme.typography.titleMedium)
            l.flags.forEach { Text("•  " + stringResource(it.label())) }
        }
    }
}

@Composable private fun AppList() {
    val ctx = LocalContext.current
    val version by Store.version.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    val apps by produceState<List<AppResult>?>(null, refresh) { value = withContext(Dispatchers.IO) { Apps.scanAll(ctx) } }
    val removed = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    var all by remember { mutableStateOf(false) }
    Text(stringResource(R.string.ap_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 12.dp))
    val list = apps
    if (list == null) { Note(stringResource(R.string.ap_scan)); return }
    val risky = list.filter { it.level != Level.SAFE }
    Note(if (risky.isEmpty()) stringResource(R.string.ap_clean, list.size) else stringResource(R.string.ap_risky, risky.size, list.size))
    val money = remember(version) { Store.extraMoneyApps }
    (if (all) list else risky).forEach { r ->
        val pkg = r.facts.pkg
        Panel {
            Text(r.facts.label, style = MaterialTheme.typography.titleMedium)
            if (r.level != Level.SAFE) Text(stringResource(if (r.level == Level.WATCH) R.string.v_caution else R.string.v_scam_app), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
            if (r.flags.isEmpty()) Note(stringResource(R.string.ap_nothing)) else r.flags.forEach { Note("•  " + stringResource(it.label())) }
            Row {
                TextButton({ ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }) { Text(stringResource(R.string.ap_open)) }
                TextButton({ removed.launch(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))) }) { Text(stringResource(R.string.ap_remove)) }
            }
            if (pkg !in AppRisk.moneyApps) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ap_guard), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(pkg in money, { if (it) Store.extraMoneyApps += pkg else Store.extraMoneyApps -= pkg })
            }
        }
    }
    TextButton({ all = !all }) { Text(stringResource(if (all) R.string.ap_less else R.string.ap_all)) }
}
