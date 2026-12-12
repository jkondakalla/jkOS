package net.jkos.tonearm.wear

import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jkos.tonearm.lessons.PackExercise
import net.jkos.tonearm.lessons.Strokes
import net.jkos.tonearm.lessons.Tones
import org.json.JSONObject

/**
 * Draw the character on an empty grid. Each stroke is checked as it lands ([Strokes.checkStroke]),
 * in the size and place the learner's earlier strokes set: a good one
 * stays, a wrong one shakes the wrist and fades, and after two misses on the same stroke the
 * model stroke is shown. When the last stroke lands the whole drawing is graded once
 * ([Strokes.grade]); hints lower the score, so a hinted character is a "hard" at best.
 */
@Composable
fun InkCard(ex: PackExercise, model: List<List<Strokes.Pt>>, key: Int, onAnswer: OnAnswer) {
    val haptics = LocalHapticFeedback.current
    val kept = remember(key) { mutableStateListOf<List<Strokes.Pt>>() }
    var current by remember(key) { mutableStateOf<List<Strokes.Pt>>(emptyList()) }
    var misses by remember(key) { mutableStateOf(0) }
    var hints by remember(key) { mutableStateOf(0) }
    var result by remember(key) { mutableStateOf<Strokes.Result?>(null) }
    val target = (ex.answer as? JSONObject)?.optString("target").orEmpty()

    result?.let { r ->
        val score = (r.score - 0.15 * hints).coerceIn(0.0, 1.0)
        Verdict(r.passed && hints == 0, if (r.passed) null else target) {
            onAnswer(null, score, null, mapOf("strokes" to kept.size, "hints" to hints, "score" to r.score), null)
        }
        return
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(ex.prompt.optString("text"), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 18.dp, start = 24.dp, end = 24.dp))
        Box(Modifier.fillMaxWidth(0.72f).aspectRatio(1f)) {
            Canvas(
                Modifier.fillMaxSize().pointerInput(key) {
                    detectDragGestures(
                        onDragStart = { o -> current = listOf(Strokes.Pt(o.x / size.width.toDouble(), o.y / size.height.toDouble())) },
                        onDrag = { change, _ -> val p = change.position; current = current + Strokes.Pt(p.x / size.width.toDouble(), p.y / size.height.toDouble()) },
                        onDragEnd = {
                            val stroke = current
                            current = emptyList()
                            if (stroke.size < 2) return@detectDragGestures
                            val check = Strokes.checkStroke(model, kept.size, stroke, kept.toList())
                            if (check.score >= Strokes.PASS) {
                                kept += stroke
                                misses = 0
                                if (kept.size == model.size) result = Strokes.grade(model, kept.toList())
                            } else {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                misses += 1
                                if (misses == 2) hints += 1
                            }
                        },
                    )
                },
            ) {
                fun path(s: List<Strokes.Pt>) = Path().apply {
                    s.firstOrNull()?.let { moveTo((it.x * size.width).toFloat(), (it.y * size.height).toFloat()) }
                    s.drop(1).forEach { lineTo((it.x * size.width).toFloat(), (it.y * size.height).toFloat()) }
                }
                val style = Stroke(width = size.minDimension / 14, cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawRect(Color(0x22FFFFFF))
                drawLine(Color(0x22FFFFFF), Offset(size.width / 2, 0f), Offset(size.width / 2, size.height))
                drawLine(Color(0x22FFFFFF), Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
                if (misses >= 2 && kept.size < model.size) drawPath(path(Strokes.hint(model, kept.size, kept.toList())), Color(0x66FFD54F), style = style)
                kept.forEach { drawPath(path(it), Color.White, style = style) }
                if (current.size > 1) drawPath(path(current), Color(0xFF80DEEA), style = style)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${kept.size}/${model.size}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * Say the word. The watch's speech recogniser, set to Mandarin, hears it; the answer is right
 * when what it heard contains the target characters. The recogniser may need the phone or the
 * network; when it can't run, the card offers to grade yourself instead.
 */
@Composable
fun SpeechCard(ex: PackExercise, key: Int, onAnswer: OnAnswer) {
    val context = LocalContext.current
    val a = ex.answer as? JSONObject
    val target = a?.optString("target").orEmpty()
    var heard by remember(key) { mutableStateOf<String?>(null) }
    var listening by remember(key) { mutableStateOf(false) }
    var failed by remember(key) { mutableStateOf(false) }
    val available = remember { SpeechRecognizer.isRecognitionAvailable(context) }

    if (!available || failed) { FlashFallback(ex, key, onAnswer); return }
    heard?.let { h ->
        val ok = h.filterNot { it.isWhitespace() }.contains(target)
        val detail = listOfNotNull(if (ok) null else "Heard: $h", noteOf(a)).joinToString("\n").ifEmpty { null }
        Verdict(ok, detail) { onAnswer(null, null, ok, mapOf("heard" to h), null) }
        return
    }
    val recognizer = remember(key) { SpeechRecognizer.createSpeechRecognizer(context) }
    DisposableEffect(key) { onDispose { recognizer.destroy() } }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(ex.prompt.optString("text"), textAlign = TextAlign.Center)
        Button(onClick = {
            listening = true
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    listening = false
                    heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull { it.contains(target) }
                        ?: results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                }
                override fun onError(error: Int) {
                    listening = false
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) heard = "" else failed = true
                }
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5))
        }, modifier = Modifier.padding(top = 10.dp), enabled = !listening) { Text(if (listening) "Listening…" else "Speak") }
    }
}

/**
 * Say the syllable with its tone. Records 1.6 seconds at 16 kHz and grades the pitch contour on
 * the watch ([Tones.grade]); nothing leaves the watch but the score and the tone it heard. The
 * middle of the learner's voice ([Tones.Voice]) is learned from these recordings and kept on the
 * watch as two numbers; the recordings themselves are not kept.
 */
@Composable
fun ToneCard(ex: PackExercise, key: Int, onAnswer: OnAnswer) {
    val context = LocalContext.current
    val a = ex.answer as? JSONObject
    val tone = a?.optInt("tone", 0) ?: 0
    val scope = rememberCoroutineScope()
    var recording by remember(key) { mutableStateOf(false) }
    var result by remember(key) { mutableStateOf<Tones.Result?>(null) }
    var failed by remember(key) { mutableStateOf(false) }
    if (tone !in 1..5 || failed) { FlashFallback(ex, key, onAnswer); return }
    result?.let { r ->
        val names = listOf("", "first (high, level)", "second (rising)", "third (dipping)", "fourth (falling)", "neutral")
        val ok = r.score >= 0.6
        Verdict(ok, if (ok) null else if (r.heard == 0) "I didn't hear a voice" else "That sounded like the ${names[r.heard]} tone") {
            onAnswer(null, r.score, null, mapOf("heard" to r.heard, "score" to r.score), null)
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(ex.prompt.optString("text"), textAlign = TextAlign.Center)
        Button(onClick = {
            recording = true
            scope.launch {
                val pcm = withContext(Dispatchers.IO) { record(1.6, 16_000) }
                recording = false
                if (pcm == null) failed = true else {
                    val voice = loadVoice(context)
                    val r = withContext(Dispatchers.Default) { Tones.grade(pcm, 16_000, tone, voice) }
                    saveVoice(context, voice.after(r, tone))
                    result = r
                }
            }
        }, enabled = !recording, modifier = Modifier.padding(top = 10.dp)) { Text(if (recording) "Listening…" else "Say it") }
    }
}

private fun loadVoice(context: android.content.Context): Tones.Voice {
    val p = context.getSharedPreferences("lessons-voice", android.content.Context.MODE_PRIVATE)
    return Tones.Voice(p.getFloat("middleHz", 0f).toDouble(), p.getInt("recordings", 0))
}

private fun saveVoice(context: android.content.Context, v: Tones.Voice) {
    context.getSharedPreferences("lessons-voice", android.content.Context.MODE_PRIVATE).edit()
        .putFloat("middleHz", v.middleHz.toFloat()).putInt("recordings", v.recordings).apply()
}

/** Mono float PCM from the mic, or null when it can't be opened. RECORD_AUDIO is checked by the caller. */
@android.annotation.SuppressLint("MissingPermission")
private fun record(seconds: Double, rate: Int): FloatArray? {
    val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
    if (min <= 0) return null
    val total = (seconds * rate).toInt()
    val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(min, total * 4))
    if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return null }
    val out = FloatArray(total)
    return try {
        rec.startRecording()
        var got = 0
        while (got < total) {
            val n = rec.read(out, got, total - got, AudioRecord.READ_BLOCKING)
            if (n <= 0) break
            got += n
        }
        if (got < rate / 4) null else out.copyOf(got)
    } finally {
        rec.stop(); rec.release()
    }
}
