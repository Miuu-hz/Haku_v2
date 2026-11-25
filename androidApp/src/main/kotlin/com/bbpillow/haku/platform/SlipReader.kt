package com.bbpillow.haku.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import com.bbpillow.haku.AppGraph
import com.bbpillow.haku.expense.SlipText
import com.bbpillow.haku.thinking.GenerateEvent
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.LocalModelClient
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** P4.7: a shared picture of a slip → its amount, read on the phone. The picture is never stored and never leaves. */
object SlipReader {
  /** The shared picture, shrunk to [MAX_SIDE]; null when it is not a picture that can be read. */
  suspend fun load(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    runCatching {
      val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = maxOf(info.size.width, info.size.height)
        require(longest <= MAX_SOURCE_SIDE) { "picture too large" }
        if (longest > MAX_SIDE) {
          val k = MAX_SIDE.toFloat() / longest
          decoder.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
        }
      }
      ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }.getOrNull()
  }

  /** Satang. Null = no model, it could not read the picture, or it found no amount. [onAnswer] sees the raw answer (debug only). */
  suspend fun read(graph: AppGraph, jpeg: ByteArray, onAnswer: (String) -> Unit = {}): Long? = try {
    readOrThrow(graph, jpeg, onAnswer)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    Log.e("HakuModel", "slip not read: ${e::class.simpleName}") // a model file without a vision encoder, or no memory for it
    null
  }

  private suspend fun readOrThrow(graph: AppGraph, jpeg: ByteArray, onAnswer: (String) -> Unit): Long? {
    val config = graph.modelConfig() ?: return null
    graph.warmth.stop() // the chat's engine goes first: two do not fit
    withTimeoutOrNull(WAIT_MS) { while (!SharedEngines.noneOpen()) delay(200) } ?: return null
    val model = LiteRtLocalModel()
    return try {
      val client = LocalModelClient(model)
      withTimeoutOrNull(WAIT_MS) { client.load(config.copy(vision = true, speculativeDecoding = false, maxTokens = maxOf(config.maxTokens, MIN_TOKENS))) } ?: return null
      val out = withTimeoutOrNull(READ_MS) {
        client.generate(GenerateInput(SlipText.PROMPT, image = jpeg)).filterIsInstance<GenerateEvent.Finished>().first().output.text
      } ?: return null
      onAnswer(out)
      SlipText.parse(out)
    } finally {
      withContext(NonCancellable) { runCatching { model.unload() } }
    }
  }

  private const val MAX_SIDE = 1024
  private const val MAX_SOURCE_SIDE = 12_000
  private const val MIN_TOKENS = 2048
  private const val WAIT_MS = 20_000L
  private const val READ_MS = 90_000L
}
