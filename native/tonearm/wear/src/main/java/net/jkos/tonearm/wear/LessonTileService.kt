package net.jkos.tonearm.wear

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** A swipe-away tile: what is waiting, and one tap to start the lesson. */
class LessonTileService : TileService() {
    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val work = Store.of(this).work()
        val open = ModifiersBuilders.Clickable.Builder()
            .setId("start")
            .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder().setPackageName(packageName).setClassName(LessonActivity::class.java.name)
                    .addKeyToExtraMapping(LessonActivity.EXTRA_START, ActionBuilders.AndroidBooleanExtra.Builder().setValue(true).build())
                    .build(),
            ).build())
            .build()
        val column = LayoutElementBuilders.Column.Builder()
            .setWidth(DimensionBuilders.expand())
            .setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(open).build())
            .addContent(text(if (work == 0) "All caught up" else "$work cards waiting"))
            .addContent(text(if (work == 0) "Tap to practise" else "Tap to start a lesson"))
            .build()
        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES)
            .setFreshnessIntervalMillis(TimeUnit.MINUTES.toMillis(30))
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(
                LayoutElementBuilders.Box.Builder().setWidth(DimensionBuilders.expand()).setHeight(DimensionBuilders.expand())
                    .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER).addContent(column).build(),
            ))
            .build()
        return Done(tile)
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        Done(ResourceBuilders.Resources.Builder().setVersion(RESOURCES).build())

    private fun text(s: String) = LayoutElementBuilders.Text.Builder().setText(s).build()

    companion object {
        private const val RESOURCES = "1"
        fun refresh(context: Context) = getUpdater(context).requestUpdate(LessonTileService::class.java)
    }
}

/** An already-finished ListenableFuture, so the tile needs no Guava or coroutine bridge. */
private class Done<T>(private val value: T) : ListenableFuture<T> {
    override fun addListener(listener: Runnable, executor: Executor) = executor.execute(listener)
    override fun cancel(mayInterruptIfRunning: Boolean) = false
    override fun isCancelled() = false
    override fun isDone() = true
    override fun get(): T = value
    override fun get(timeout: Long, unit: TimeUnit): T = value
}
