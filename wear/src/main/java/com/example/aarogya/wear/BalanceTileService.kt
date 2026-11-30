package com.example.aarogya.wear

import androidx.concurrent.futures.SuspendToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture

/** Tile with today's deficit or surplus (and supplements ticked off). Tap opens the watch app. */
class BalanceTileService : TileService() {
    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        SuspendToFutureAdapter.launchFuture {
            val today = PhoneLink.load(this@BalanceTileService)
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RESOURCES)
                .setFreshnessIntervalMillis(30 * 60_000L) // backup; the phone's updates trigger refreshes
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout(today)))
                .build()
        }

    @Deprecated("Kept for older Wear OS versions")
    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        SuspendToFutureAdapter.launchFuture { ResourceBuilders.Resources.Builder().setVersion(RESOURCES).build() }

    private fun layout(t: Today?): LayoutElementBuilders.LayoutElement {
        val column = LayoutElementBuilders.Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        if (t == null) {
            column.addContent(text("Aarogya", 16f, WHITE, bold = true))
            column.addContent(text("Open the phone app to sync", 13f, MUTED))
        } else {
            column.addContent(text(t.label, 14f, MUTED))
            column.addContent(text(t.value, 40f, when (t.tone) { "DEFICIT" -> GREEN; "SURPLUS" -> ORANGE; else -> WHITE }, bold = true))
            column.addContent(text("kcal", 12f, MUTED))
            column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(6f)).build())
            column.addContent(text(t.detail, 12f, MUTED))
            if (t.sleep.isNotBlank()) column.addContent(text(t.sleep, 12f, MUTED))
            if (t.supplements.isNotEmpty()) {
                column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(4f)).build())
                column.addContent(text("Supplements ${t.supplements.count { it.taken }}/${t.supplements.size}", 12f, MUTED))
            }
        }
        val open = ModifiersBuilders.Clickable.Builder()
            .setId("open")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder().setAndroidActivity(
                    ActionBuilders.AndroidActivity.Builder().setPackageName(packageName).setClassName(WatchActivity::class.java.name).build()
                ).build()
            ).build()
        return LayoutElementBuilders.Box.Builder()
            .setWidth(expand()).setHeight(expand())
            .setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(open).build())
            .addContent(column.build())
            .build()
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = LayoutElementBuilders.Text.Builder()
        .setText(s)
        .setMaxLines(2)
        .setFontStyle(
            LayoutElementBuilders.FontStyle.Builder().setSize(sp(size)).setColor(argb(color))
                .setWeight(if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD else LayoutElementBuilders.FONT_WEIGHT_NORMAL).build()
        )
        .build()

    private companion object {
        const val RESOURCES = "1"
        const val WHITE = 0xFFFFFFFF.toInt()
        const val MUTED = 0xFFB0B4BC.toInt()
        const val GREEN = 0xFF7BD88F.toInt()
        const val ORANGE = 0xFFFFB06B.toInt()
    }
}
