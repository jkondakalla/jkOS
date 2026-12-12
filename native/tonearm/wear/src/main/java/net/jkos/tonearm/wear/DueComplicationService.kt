package net.jkos.tonearm.wear

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

/**
 * "12" (cards waiting) for a watch face slot, so Tonearm's face can show it. Tapping it opens
 * the lesson. It updates when a lesson ends or the phone sends new states, not on a timer.
 * Ranged: today's progress toward the cards that were waiting.
 */
class DueComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val store = Store.of(this)
        val work = store.work()
        val doneToday = store.todaysAnswers().size
        return build(request.complicationType, work, doneToday)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? = build(type, 12, 8)

    private fun build(type: ComplicationType, work: Int, doneToday: Int): ComplicationData? {
        val desc = PlainComplicationText.Builder(if (work == 0) "No lessons waiting" else "$work lesson cards waiting").build()
        val tap = PendingIntent.getActivity(this, 1, Intent(this, LessonActivity::class.java).putExtra(LessonActivity.EXTRA_START, work > 0), PendingIntent.FLAG_IMMUTABLE)
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(PlainComplicationText.Builder(if (work == 0) "✓" else work.toString()).build(), desc)
                .setTitle(PlainComplicationText.Builder("学").build())
                .setTapAction(tap).build()
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(doneToday.toFloat(), 0f, (doneToday + work).coerceAtLeast(1).toFloat(), desc)
                .setText(PlainComplicationText.Builder(work.toString()).build())
                .setTapAction(tap).build()
            else -> null
        }
    }

    companion object {
        fun refresh(context: Context) =
            ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, DueComplicationService::class.java)).requestUpdateAll()
    }
}
