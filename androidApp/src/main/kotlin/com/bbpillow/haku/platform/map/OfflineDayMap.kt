package com.bbpillow.haku.platform.map

import android.app.Application
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap as AndroidBitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.timeline.MapFit
import com.bbpillow.haku.surface.timeline.TimelineMap
import com.bbpillow.haku.surface.timeline.TimelineMapPin
import com.bbpillow.haku.surface.timeline.TimelineMapState
import java.io.File
import kotlin.math.ceil
import org.mapsforge.core.graphics.Bitmap as MfBitmap
import org.mapsforge.core.graphics.Style
import org.mapsforge.core.model.LatLong
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.android.view.MapView
import org.mapsforge.map.layer.Layer
import org.mapsforge.map.layer.cache.InMemoryTileCache
import org.mapsforge.map.layer.cache.TileCache
import org.mapsforge.map.layer.overlay.Marker
import org.mapsforge.map.layer.overlay.Polyline
import org.mapsforge.map.layer.renderer.TileRendererLayer
import org.mapsforge.map.reader.MapFile
import org.mapsforge.map.rendertheme.ExternalRenderTheme
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes

private const val TILE_CACHE_SIZE = 32

private val StopColors = intArrayOf(
  0xFF1F1F1C.toInt(),
)

/**
 * Real offline map card under timeline stops (Android, Mapsforge 0.25.0).
 * Tile-free fallback is handled via [onUnavailable].
 */
@Composable
fun OfflineDayMap(
  map: TimelineMapState,
  mapFile: File,
  modifier: Modifier = Modifier,
  onUnavailable: () -> Unit = {},
) {
  val currentOnUnavailable by rememberUpdatedState(onUnavailable)

  if (!mapFile.exists() || !mapFile.canRead()) {
    LaunchedEffect(mapFile) { currentOnUnavailable() }
    return
  }

  val current = map.points.firstOrNull { it.since != null }
  val currentDesc = current?.let { " ตอนนี้อยู่ที่ ${it.label} ${it.since}" } ?: ""
  val description = "แผนที่ย่อ " + map.points.joinToString(" · ") { "${it.number} ${it.label}" } + currentDesc

  var mapViewRef by remember { mutableStateOf<MapView?>(null) }
  var tileCacheRef by remember { mutableStateOf<TileCache?>(null) }
  val darkTheme = isSystemInDarkTheme()

  DisposableEffect(mapFile.path) {
    onDispose {
      mapViewRef?.destroyAll()
      tileCacheRef?.destroy()
      AndroidGraphicFactory.clearResourceMemoryCache()
      mapViewRef = null
      tileCacheRef = null
    }
  }

  Box(
    modifier = modifier
      .fillMaxWidth()
      .aspectRatio(TimelineMap.ASPECT.toFloat())
      .clip(HakuRadius.Card)
      .background(HakuColors.Track)
      .semantics { contentDescription = description },
  ) {
    key(mapFile.path) {
      val overlayLayers = remember { mutableListOf<Layer>() }
      AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
          try {
            AndroidGraphicFactory.createInstance(ctx.applicationContext as Application)
          } catch (_: Exception) {}

          val mapView = MapView(ctx)
          mapView.isClickable = false
          mapView.mapScaleBar.isVisible = false
          try {
            mapView.mapZoomControls.isShowMapZoomControls = false
          } catch (_: Throwable) {}
          mapView.setOnTouchListener { _, _ -> true } // a card, not a map to explore; Google Maps is the pin
          applyDarkMapFilter(mapView, darkTheme)

          val mapDataStore = try {
            // Thai first. A name with only a foreign form comes back as "enName": show the name, not the language code.
            object : MapFile(mapFile, "th") {
              override fun extractLocalized(s: String?): String? = super.extractLocalized(s)?.substringAfter('')
            }
          } catch (_: Exception) {
            mapView.post { currentOnUnavailable() }
            return@AndroidView mapView
          }

          // memory only: rendered tiles show where the user has been, so none go to storage
          val cache = InMemoryTileCache(TILE_CACHE_SIZE)
          tileCacheRef = cache

          val layer = TileRendererLayer(
            cache,
            mapDataStore,
            mapView.model.mapViewPosition,
            AndroidGraphicFactory.INSTANCE,
          )

          val theme = try {
            val themeFile = File(ctx.cacheDir, "haku-card.xml")
            ctx.assets.open("map/haku-card.xml").use { input ->
              themeFile.outputStream().use { output -> input.copyTo(output) }
            }
            ExternalRenderTheme(themeFile)
          } catch (_: Exception) {
            MapsforgeThemes.DEFAULT
          }
          layer.setXmlRenderTheme(theme)
          mapView.layerManager.layers.add(layer)

          mapViewRef = mapView
          mapView
        },
        update = { mapView ->
          applyDarkMapFilter(mapView, darkTheme)
          updateMapContent(mapView, map, overlayLayers)
        },
      )
    }

    Text(
      text = "© OpenStreetMap contributors",
      style = MaterialTheme.typography.labelSmall,
      color = HakuColors.Ink,
      modifier = Modifier
        .align(Alignment.BottomEnd)
        .padding(6.dp)
        .clip(RoundedCornerShape(4.dp))
        .background(HakuColors.Surface.copy(alpha = 0.75f))
        .padding(horizontal = 4.dp, vertical = 2.dp),
    )
  }
}

private fun applyDarkMapFilter(mapView: MapView, dark: Boolean) {
  val wantedType = if (dark) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
  if (mapView.layerType == wantedType) return
  if (dark) {
    // Invert RGB and rotate hue 180 degrees (Rec.709 luminance weights) so water stays blue-ish and roads stay legible.
    val matrix = ColorMatrix(
      floatArrayOf(
        0.574f, -1.430f, -0.144f, 0f, 255f,
        -0.426f, -0.430f, -0.144f, 0f, 255f,
        -0.426f, -1.430f, 0.856f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f,
      ),
    )
    mapView.setLayerType(
      View.LAYER_TYPE_HARDWARE,
      AndroidPaint().apply { colorFilter = ColorMatrixColorFilter(matrix) },
    )
  } else {
    mapView.setLayerType(View.LAYER_TYPE_NONE, null)
  }
}

private fun updateMapContent(
  mapView: MapView,
  map: TimelineMapState,
  overlayLayers: MutableList<Layer>,
) {
  if (mapView.width <= 0 || mapView.height <= 0) {
    mapView.post { updateMapContent(mapView, map, overlayLayers) }
    return
  }

  overlayLayers.forEach { mapView.layerManager.layers.remove(it) }
  overlayLayers.clear()

  if (map.points.isEmpty()) {
    mapView.layerManager.redrawLayers()
    return
  }

  val density = mapView.resources.displayMetrics.density
  val points = map.points.map { it.lat to it.lon }
  val tileSize = mapView.model.displayModel.tileSize
  val paddingPx = (24 * density).toInt()

  val fit = MapFit.of(points, mapView.width, mapView.height, tileSize, paddingPx)
  if (fit != null) {
    mapView.setCenter(LatLong(fit.lat, fit.lon))
    mapView.setZoomLevel(fit.zoom.toByte())
  }

  if (map.points.size >= 2) {
    val linePaint = AndroidGraphicFactory.INSTANCE.createPaint().apply {
      color = 0xFF6B6B66.toInt()
      strokeWidth = 3f * density
      setStyle(Style.STROKE)
    }
    val polyline = Polyline(linePaint, AndroidGraphicFactory.INSTANCE)
    for (p in map.points) {
      polyline.latLongs.add(LatLong(p.lat, p.lon))
    }
    overlayLayers.add(polyline)
    mapView.layerManager.layers.add(polyline)
  }

  val pins = TimelineMap.pinsOf(map.points)
  for (pin in pins) {
    val markerBitmap = createMarkerBitmap(pin, density, mapView.resources)
    val marker = Marker(
      LatLong(pin.lat, pin.lon),
      markerBitmap,
      -markerBitmap.width / 2,
      -markerBitmap.height / 2,
    )
    overlayLayers.add(marker)
    mapView.layerManager.layers.add(marker)
  }

  mapView.layerManager.redrawLayers()
}

private fun createMarkerBitmap(pin: TimelineMapPin, density: Float, resources: Resources): MfBitmap {
  val r = 10f * density
  val textPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
    color = AndroidColor.WHITE
    textSize = 11f * density
    textAlign = AndroidPaint.Align.CENTER
    typeface = Typeface.DEFAULT_BOLD
  }
  val badge = pin.badge
  // a rounded rect this wide is a circle, so one number keeps its round marker
  val halfW = if (pin.numbers.size == 1) r else maxOf(r, textPaint.measureText(badge) / 2f + 6f * density)
  val margin = 7f * density
  val bitmap = AndroidBitmap.createBitmap(ceil((halfW + margin) * 2f).toInt(), ceil((r + margin) * 2f).toInt(), AndroidBitmap.Config.ARGB_8888)
  val canvas = AndroidCanvas(bitmap)
  val cx = bitmap.width / 2f
  val cy = bitmap.height / 2f
  val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG)
  fun pill(grow: Float) =
    canvas.drawRoundRect(cx - halfW - grow, cy - r - grow, cx + halfW + grow, cy + r + grow, r + grow, r + grow, paint)

  if (pin.since != null) {
    paint.style = AndroidPaint.Style.STROKE
    paint.color = 0xFF2E8B57.toInt()
    paint.strokeWidth = 2f * density
    pill(4.5f * density)
  }

  paint.style = AndroidPaint.Style.FILL
  paint.color = AndroidColor.WHITE
  pill(2f * density)

  paint.color = StopColors[(pin.numbers.first() - 1).mod(StopColors.size)]
  pill(0f)

  canvas.drawText(badge, cx, cy - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)

  return AndroidGraphicFactory.convertToBitmap(BitmapDrawable(resources, bitmap))
}

/** The one map file on this device, when every stop of the day lies inside it. Otherwise the card keeps its plain dots. */
object OfflineMaps {
  fun fileFor(context: Context, map: TimelineMapState): File? {
    val file = context.getExternalFilesDir("map")?.listFiles { f -> f.extension == "map" }?.firstOrNull() ?: return null
    val box = runCatching { MapFile(file).let { store -> store.boundingBox().also { store.close() } } }.getOrNull() ?: return null
    return file.takeIf { map.points.all { p -> box.contains(p.lat, p.lon) } }
  }
}
