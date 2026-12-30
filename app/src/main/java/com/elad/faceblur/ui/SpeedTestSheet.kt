package com.elad.faceblur.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.t
import com.elad.faceblur.subs.AudioDecoder
import com.elad.faceblur.subs.ModelManager
import com.elad.faceblur.subs.SpeechVariant
import com.elad.faceblur.subs.SpeedReport
import com.elad.faceblur.subs.SpeedRow
import com.elad.faceblur.subs.SpeedRunner
import com.elad.faceblur.subs.SpeedVariant
import com.elad.faceblur.subs.SubtitleJobs
import com.elad.faceblur.subs.WhisperNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The speed test (docs/specs/long-video.md, section 7, phase 0): a hidden developer sheet, opened by tapping the version line in the settings
 * seven times. The user picks a video; the first 60 s of its sound run through the speech models on the device, variant after variant,
 * and a short report (numbers and the phone's description only: no video name, no words) can be read, copied or shared.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpeedTestSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val models = remember { ModelManager(ctx) }
    val installed = remember { SpeechVariant.entries.filter { it.engine == com.elad.faceblur.subs.EngineKind.WHISPER && models.isReady(it) } }
    val chosen = remember { mutableStateListOf<SpeechVariant>().also { it.addAll(installed.take(1)) } }
    var quick by remember { mutableStateOf(true) }
    var video by remember { mutableStateOf<android.net.Uri?>(null) }
    var running by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var report by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) video = uri }

    ModalBottomSheet(onDismissRequest = { job?.cancel(); onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.XL)
                .padding(bottom = Space.XL)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(Space.M),
        ) {
            Text(t("בדיקת מהירות"), style = AppType.Title)
            Text(t("מריץ דקה מהקול של סרטון על המודלים שבמכשיר ומודד. בדוח רק מספרים ותיאור המכשיר: בלי שם הסרטון ובלי מילים."), style = AppType.Caption)
            if (installed.isEmpty()) {
                Text(t("אין מודל תמלול במכשיר. מורידים אחד במסך המודלים."), style = AppType.Body)
            } else {
                Text(t("מודלים"), style = AppType.Heading)
                for (v in installed) {
                    FilterChip(
                        selected = v in chosen,
                        onClick = { if (v in chosen) chosen.remove(v) else chosen.add(v) },
                        label = { Text(ltr(v.fileName)) },
                        enabled = !running,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                    FilterChip(selected = quick, onClick = { quick = true }, label = { Text(t("מהיר")) }, enabled = !running)
                    FilterChip(selected = !quick, onClick = { quick = false }, label = { Text(t("מלא")) }, enabled = !running)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                    TextButton(onClick = { picker.launch(arrayOf("video/*", "audio/*")) }, enabled = !running) {
                        Text(if (video == null) t("בחירת סרטון") else t("סרטון נבחר"))
                    }
                    if (!running) {
                        Button(onClick = {
                            val uri = video ?: return@Button
                            running = true; report = ""; status = t("מפענח את הקול")
                            val rows = ArrayList<SpeedRow>()
                            job = scope.launch {
                                var header: List<Pair<String, String>> = emptyList()
                                try {
                                    withContext(Dispatchers.Default) {
                                        val me = coroutineContext[Job]!!
                                        val pcm = AudioDecoder.decode(ctx, uri, { me.isActive }, AudioDecoder.RATE, 60.0) {}
                                        if (pcm == null || pcm.isEmpty()) { status = t("אי אפשר לקרוא קול מהסרטון"); return@withContext }
                                        val cpus = Runtime.getRuntime().availableProcessors()
                                        val normal = minOf(6, maxOf(2, cpus - 2))
                                        val files = chosen.map { models.file(it) }
                                        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
                                        header = SpeedRunner.header(ctx, files, SpeedRunner.thermal(ctx), version)
                                        for ((i, v) in chosen.toList().withIndex()) {
                                            status = t("מריץ") + " " + (i + 1) + "/" + chosen.size + " " + v.fileName
                                            SpeedRunner.run(models.file(v), pcm, v.model.language, SpeedVariant.list(cpus, normal, quick, if (SubtitleJobs.current?.running == true) emptyList() else WhisperNative.cpuVariants().toList(), SpeedVariant.coreGroups(SpeedRunner.coreFreqs()), WhisperNative.defaultCpuVariant()), { me.isActive }) { row ->
                                                rows += row
                                                report = SpeedReport.format(header, rows)
                                            }
                                        }
                                        status = t("הסתיים")
                                    }
                                } finally {
                                    if (header.isNotEmpty()) report = SpeedReport.format(header, rows)
                                    running = false
                                }
                            }
                        }, enabled = video != null && chosen.isNotEmpty()) { Text(t("התחלה")) }
                    } else {
                        Button(onClick = { job?.cancel(); status = t("נעצר") }) { Text(t("עצירה")) }
                    }
                }
            }
            if (status.isNotEmpty()) Text(status, style = AppType.Caption)
            if (report.isNotEmpty()) {
                SelectionContainer { Text(report, style = AppType.Caption, modifier = Modifier.padding(vertical = 4.dp)) }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                    TextButton(onClick = {
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("ONIT speed test", report))
                        Toast.makeText(ctx, t("הועתק"), Toast.LENGTH_SHORT).show()
                    }) { Text(t("העתקה")) }
                    TextButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, report) }
                        ctx.startActivity(Intent.createChooser(send, null))
                    }) { Text(t("שיתוף")) }
                }
            }
        }
    }
}
