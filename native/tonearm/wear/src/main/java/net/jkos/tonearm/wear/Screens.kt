package net.jkos.tonearm.wear

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.delay
import net.jkos.tonearm.lessons.Lesson
import net.jkos.tonearm.lessons.Mcq
import net.jkos.tonearm.lessons.PackExercise
import org.json.JSONArray
import org.json.JSONObject

/** One answer, as the card hands it back: a grade, or a score, or right/wrong, plus what was said. */
typealias OnAnswer = (grade: Int?, score: Double?, correct: Boolean?, response: Map<String, Any?>?, ms: Long?) -> Unit

@Composable
fun HomeScreen(courses: List<HomeRow>, onStart: (String) -> Unit, onRefresh: () -> Unit) {
    ScalingLazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Text("Lessons", style = MaterialTheme.typography.titleMedium) }
        if (courses.isEmpty()) {
            item { Text("Nothing yet. Enrol in a course in SylibOS, then open Tonearm on your phone.", textAlign = TextAlign.Center) }
        }
        for (c in courses) item {
            Button(onClick = { onStart(c.course) }, modifier = Modifier.fillMaxWidth()) {
                Column {
                    Text(c.title, maxLines = 1)
                    Text(if (c.work == 0) "All done for now" else "${c.due} due, ${c.work - c.due} new", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { Button(onClick = onRefresh) { Text("Sync with phone") } }
    }
}

@Composable
fun DoneScreen(correct: Int, total: Int, onHome: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (total == 0) "Nothing to review right now" else "$correct of $total right", textAlign = TextAlign.Center)
        Button(onClick = onHome, modifier = Modifier.padding(top = 12.dp)) { Text("Done") }
    }
}

@Composable
fun CardScreen(lesson: Lesson, index: Int, micGranted: Boolean, askMic: () -> Unit, onAnswer: OnAnswer) {
    val card = lesson.cards[index]
    val ex = lesson.exercise(card)
    val started = remember(index) { System.currentTimeMillis() }
    val timed: OnAnswer = { g, s, c, r, _ -> onAnswer(g, s, c, r, System.currentTimeMillis() - started) }
    Box(Modifier.fillMaxSize()) {
        when (ex.kind) {
            "mcq" -> McqCard(ex, index, timed)
            "flash" -> FlashCard(ex, index, timed)
            "ink" -> lesson.pack.strokesOf(card.facetId)?.let { InkCard(ex, it, index, timed) } ?: FlashFallback(ex, index, timed)
            "speech", "tone" -> if (micGranted) {
                if (ex.kind == "speech") SpeechCard(ex, index, timed) else ToneCard(ex, index, timed)
            } else MicAsk(askMic) { FlashFallback(ex, index, timed) }
            "order" -> OrderCard(ex, index, timed)
            "match" -> MatchCard(ex, index, timed)
            else -> FlashCard(ex, index, timed)
        }
        Text("${index + 1}/${lesson.cards.size}", Modifier.align(Alignment.TopCenter).padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
    }
}

/** Right or wrong, shown for a moment before the next card. */
@Composable
fun Verdict(ok: Boolean, detail: String?, then: () -> Unit) {
    // a bare "Right" can go quickly; anything to read (the answer, a note on how it is said) stays
    LaunchedEffect(Unit) { delay(if (ok && detail == null) 700 else 2200); then() }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (ok) "Right" else "Not quite", style = MaterialTheme.typography.titleMedium)
        if (detail != null) Text(detail, textAlign = TextAlign.Center)
    }
}

private fun JSONObject.text() = optString("text", "")

/** A pack may add `answer.note`, shown with the verdict: how a word is said (一样 is said
 *  yíyàng), or another thing worth knowing at the moment of answering. */
fun noteOf(answer: JSONObject?): String? = answer?.optString("note", "")?.takeIf { it.isNotEmpty() }
private fun JSONArray.strings() = (0 until length()).map { getString(it) }

@Composable
fun McqCard(ex: PackExercise, key: Int, onAnswer: OnAnswer) {
    val a = ex.answer as JSONObject
    val choices = a.getJSONArray("choices").strings()
    val correct = a.opt("correct").let { if (it is JSONArray) (0 until it.length()).map(it::getInt) else listOf((it as Number).toInt()) }
    var picked by remember(key) { mutableStateOf<Int?>(null) }
    val p = picked
    if (p != null) {
        val r = Mcq.grade(correct, listOf(p))
        val detail = listOfNotNull(if (r.correct) null else choices[correct.first()], noteOf(a)).joinToString("\n").ifEmpty { null }
        Verdict(r.correct, detail) { onAnswer(null, r.score, r.correct, mapOf("choice" to p), null) }
        return
    }
    ScalingLazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { Text(ex.prompt.text(), fontSize = if (ex.prompt.text().length <= 2) 40.sp else 16.sp, textAlign = TextAlign.Center) }
        choices.forEachIndexed { i, c -> item { Button(onClick = { picked = i }, modifier = Modifier.fillMaxWidth()) { Text(c, maxLines = 3) } } }
    }
}

/** See the front, think, flip, and say how it went: Again, Hard, Good, Easy (grades 1 to 4). */
@Composable
fun FlashCard(ex: PackExercise, key: Int, onAnswer: OnAnswer) {
    var flipped by remember(key) { mutableStateOf(false) }
    val back = (ex.answer as? JSONObject)?.optString("back").orEmpty()
    ScalingLazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { Text(ex.prompt.text(), textAlign = TextAlign.Center) }
        if (!flipped) item { Button(onClick = { flipped = true }) { Text("Show") } }
        else {
            item { Text(back, textAlign = TextAlign.Center) }
            item { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { onAnswer(1, null, null, null, null) }) { Text("Again") }
                Button(onClick = { onAnswer(3, null, null, null, null) }) { Text("Good") }
            } }
            item { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { onAnswer(2, null, null, null, null) }) { Text("Hard") }
                Button(onClick = { onAnswer(4, null, null, null, null) }) { Text("Easy") }
            } }
        }
    }
}

/**
 * A card the watch can't grade (no model strokes, or no mic) becomes a self-graded one, so a
 * lesson never stalls. The grade is the learner's own, sent as a device grade.
 */
/**
 * Speaking or tone, when the mic hasn't been allowed: ask once, or do this card by saying it
 * aloud and grading yourself, so a lesson never stalls on a permission.
 */
@Composable
fun MicAsk(askMic: () -> Unit, flashInstead: @Composable () -> Unit) {
    var selfGrade by remember { mutableStateOf(false) }
    if (selfGrade) { flashInstead(); return }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Speaking cards use the mic.", textAlign = TextAlign.Center)
        Button(onClick = askMic, modifier = Modifier.padding(top = 8.dp)) { Text("Allow mic") }
        Button(onClick = { selfGrade = true }, modifier = Modifier.padding(top = 4.dp)) { Text("Grade myself") }
    }
}

@Composable
fun FlashFallback(ex: PackExercise, key: Int, onAnswer: OnAnswer) {
    val a = ex.answer as? JSONObject
    val back = listOfNotNull(a?.optString("target")?.ifEmpty { null }, a?.optString("pinyin")?.ifEmpty { null }).joinToString("  ")
    val how = if (ex.kind == "ink") "Write it with a finger, then check" else "Say it aloud, then check"
    FlashCard(PackExercise(ex.id, "flash", ex.prompt, JSONObject().put("back", "$how: $back")), key, onAnswer)
}

/**
 * Tap the steps in the right order. The response is the steps' original indices in the order
 * tapped, as the server's `order` kind grades it (correct when every index is in its place).
 */
@Composable
fun OrderCard(ex: PackExercise, key: Int, onAnswer: OnAnswer) {
    val items = (ex.answer as JSONObject).getJSONArray("items").strings()
    val shuffled = remember(key) { items.indices.shuffled() }
    var chosen by remember(key) { mutableStateOf(listOf<Int>()) }
    if (chosen.size == items.size) {
        val inPlace = chosen.withIndex().count { (i, v) -> i == v }
        val ok = inPlace == items.size
        Verdict(ok, if (ok) null else items.joinToString(" → ")) {
            onAnswer(null, inPlace.toDouble() / items.size, ok, mapOf("order" to chosen), null)
        }
        return
    }
    ScalingLazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { Text(ex.prompt.text().ifEmpty { "Put these in order" }, textAlign = TextAlign.Center) }
        for (i in shuffled.filter { it !in chosen }) item { Button(onClick = { chosen = chosen + i }, modifier = Modifier.fillMaxWidth()) { Text(items[i], maxLines = 3) } }
        if (chosen.isNotEmpty()) item { Text(chosen.joinToString(" → ") { items[it] }, style = MaterialTheme.typography.bodySmall) }
    }
}

/**
 * Match pairs, one left-hand item at a time, picking its partner. The response is
 * [leftIndex, rightIndex] pairs, as the server's `match` kind grades it.
 */
@Composable
fun MatchCard(ex: PackExercise, key: Int, onAnswer: OnAnswer) {
    val pairs = (ex.answer as JSONObject).getJSONArray("pairs").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } } }
    val rights = remember(key) { pairs.indices.shuffled() }
    var made by remember(key) { mutableStateOf(listOf<Int>()) } // made[left] = chosen right index
    if (made.size == pairs.size) {
        val right = made.withIndex().count { (l, r) -> l == r }
        val ok = right == pairs.size
        Verdict(ok, null) { onAnswer(null, right.toDouble() / pairs.size, ok, mapOf("pairs" to made.mapIndexed { l, r -> listOf(l, r) }), null) }
        return
    }
    val left = made.size
    ScalingLazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { Text(pairs[left].first, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium) }
        for (r in rights.filter { it !in made }) item {
            Button(onClick = { made = made + r }, modifier = Modifier.fillMaxWidth()) { Text(pairs[r].second, maxLines = 3) }
        }
    }
}
