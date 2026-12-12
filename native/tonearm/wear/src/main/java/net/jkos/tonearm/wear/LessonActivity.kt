package net.jkos.tonearm.wear

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.material3.MaterialTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jkos.tonearm.lessons.Lesson
import net.jkos.tonearm.lessons.Wire

/**
 * The lesson app: a home screen with each course and what is waiting, and the lesson itself.
 * A lesson runs entirely on the watch ([Lesson]); answers are saved after every card, so
 * leaving part way loses nothing, and go to the phone when it is in reach.
 */
class LessonActivity : ComponentActivity() {
    private var screen by mutableStateOf<Screen>(Screen.Home)
    private var lesson: Lesson? = null
    private var micGranted by mutableStateOf(false)
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { micGranted = it }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        Nudger.clear(this)
        setContent {
            MaterialTheme {
                when (val s = screen) {
                    Screen.Home -> HomeScreen(
                        courses = homeRows(),
                        onStart = ::start,
                        onRefresh = { lifecycleScope.launch { PhoneLink.requestSync(this@LessonActivity) } },
                    )
                    is Screen.Card -> CardScreen(
                        lesson = s.lesson,
                        index = s.index,
                        micGranted = micGranted,
                        askMic = { askMic.launch(Manifest.permission.RECORD_AUDIO) },
                        onAnswer = ::answered,
                    )
                    is Screen.Done -> DoneScreen(s.correct, s.total, onHome = { screen = Screen.Home })
                }
            }
        }
        if (intent?.getBooleanExtra(EXTRA_START, false) == true) homeRows().firstOrNull { it.work > 0 }?.let { start(it.course) }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) { PhoneLink.flush(this@LessonActivity) }
    }

    private fun homeRows(): List<HomeRow> {
        val store = Store.of(this)
        val now = System.currentTimeMillis()
        return store.courses().mapNotNull { c ->
            val pack = store.pack(c) ?: return@mapNotNull null
            val counts = net.jkos.tonearm.lessons.Sessions.build(now, pack.sessionFacets(store.states(c)), pack.itemRequires, Wire.WATCH_KINDS, 1, 0).counts
            HomeRow(c, pack.title, counts.due + counts.learning, counts.available)
        }.map { it.copy(work = it.due + minOf(it.available, (store.settings().newPerDay - store.newToday()).coerceAtLeast(0))) }
    }

    private fun start(course: String) {
        val store = Store.of(this)
        val pack = store.pack(course) ?: return
        val s = store.settings()
        val newLeft = (s.newPerDay - store.newToday()).coerceAtLeast(0)
        val l = Lesson(pack, store.states(course), System.currentTimeMillis(), Wire.WATCH_KINDS, s.lessonSize, newLeft, device = "watch")
        lesson = l
        screen = if (l.done) Screen.Done(0, 0) else Screen.Card(l, 0)
    }

    private fun answered(grade: Int?, score: Double?, correct: Boolean?, response: Map<String, Any?>?, ms: Long?) {
        val l = lesson ?: return
        l.answer(System.currentTimeMillis(), grade, score, correct, response, ms)
        val review = l.reviews.last()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                Store.of(this@LessonActivity).addPending(listOf(review))
                PhoneLink.flush(this@LessonActivity)
            }
        }
        screen = if (l.done) {
            lifecycleScope.launch(Dispatchers.IO) {
                Nudger.reschedule(this@LessonActivity)
                DueComplicationService.refresh(this@LessonActivity)
                LessonTileService.refresh(this@LessonActivity)
            }
            Screen.Done(l.correctCount, l.cards.size)
        } else Screen.Card(l, l.position)
    }


    companion object { const val EXTRA_START = "start" }
}

sealed interface Screen {
    data object Home : Screen
    data class Card(val lesson: Lesson, val index: Int) : Screen
    data class Done(val correct: Int, val total: Int) : Screen
}

data class HomeRow(val course: String, val title: String, val due: Int, val available: Int, val work: Int = 0)
