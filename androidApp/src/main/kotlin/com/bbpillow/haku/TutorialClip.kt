package com.bbpillow.haku

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.surface.theme.HakuColors

/**
 * Silent looping `assets/tutorial/<pageId>.mp4`. The plain panel behind the view shows through until a
 * frame is drawn, and stays when the clip is missing or broken. With animations off: first frame only.
 */
@Composable
internal fun TutorialClip(pageId: String, playing: Boolean, modifier: Modifier) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, _ -> resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  val run = playing && resumed && ValueAnimator.areAnimatorsEnabled()

  Box(modifier.background(HakuColors.SurfaceSubtle)) {
    key(pageId) {
      AndroidView(
        factory = { ClipView(it, "tutorial/$pageId.mp4") },
        modifier = Modifier.fillMaxSize(),
        onRelease = { it.releasePlayer() },
        update = { it.playing = run },
      )
    }
  }
}

/** One MediaPlayer per surface: made when the surface appears, released when it goes. */
private class ClipView(context: Context, private val asset: String) : TextureView(context), TextureView.SurfaceTextureListener {
  private var player: MediaPlayer? = null
  private var surface: Surface? = null
  private var prepared = false

  var playing = false
    set(value) {
      if (field == value) return
      field = value
      val ready = player?.takeIf { prepared } ?: return
      if (value) ready.start() else ready.pause()
    }

  init {
    isOpaque = false // transparent, not black, before the first frame
    surfaceTextureListener = this
  }

  override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
    releasePlayer()
    val next = MediaPlayer()
    player = next
    runCatching {
      context.assets.openFd(asset).use { next.setDataSource(it) }
      surface = Surface(texture).also { next.setSurface(it) }
      next.isLooping = true
      next.setVolume(0f, 0f)
      next.setOnErrorListener { _, _, _ -> releasePlayer(); true }
      next.setOnPreparedListener {
        prepared = true
        // seeking draws the first frame for a paused page
        if (playing) it.start() else it.seekTo(1L, MediaPlayer.SEEK_CLOSEST)
      }
      next.prepareAsync()
    }.onFailure { releasePlayer() }
  }

  fun releasePlayer() {
    prepared = false
    player?.release()
    player = null
    surface?.release()
    surface = null
  }

  override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
    releasePlayer()
    return true
  }

  override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

  override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}
