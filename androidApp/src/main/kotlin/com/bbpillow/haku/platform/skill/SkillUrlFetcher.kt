package com.bbpillow.haku.platform.skill

import android.util.Log
import com.bbpillow.haku.network.ConnectionPurpose
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.skill.SkillImportValidator
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Fetches a `SKILL.md` document over `https://` with redirects disabled, a 64 KB cap, and a 15 s timeout.
 * Every attempt is recorded via [onConnection] (E3 connection log).
 */
class SkillUrlFetcher(
  private val onConnection: suspend (ConnectionRecord) -> Unit = {},
) {
  private val httpClient = HttpClient(Android) {
    followRedirects = false
    engine {
      connectTimeout = TIMEOUT_MS
      socketTimeout = TIMEOUT_MS
    }
  }

  suspend fun fetch(url: String, nowUtcMs: Long): String {
    val cleanUrl = SkillImportValidator.validateUrl(url)
    var bytesIn: Long? = null
    var result = FAILED
    return try {
      withTimeout(TIMEOUT_MS.toLong()) {
        val response = httpClient.get(cleanUrl)
        val status = response.status.value
        if (SkillImportValidator.isRedirectStatus(status)) {
          result = "$FAILED (HTTP $status)"
          throw IOException("ไม่อนุญาตให้เปลี่ยนเส้นทาง (HTTP $status)")
        }
        if (status !in 200..299) {
          result = "$FAILED (HTTP $status)"
          throw IOException("ดาวน์โหลดไม่สำเร็จ (HTTP $status)")
        }
        response.contentLength()?.let { len ->
          if (len > MAX_BYTES) {
            result = "$FAILED (ไฟล์ใหญ่เกิน)"
            throw IOException("ไฟล์ใหญ่เกิน 64 KB")
          }
        }
        val channel = response.bodyAsChannel()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (true) {
          val n = channel.readAvailable(buf, 0, buf.size)
          if (n <= 0) break
          if (out.size() + n > MAX_BYTES) {
            result = "$FAILED (ไฟล์ใหญ่เกิน)"
            throw IOException("ไฟล์ใหญ่เกิน 64 KB")
          }
          out.write(buf, 0, n)
        }
        val bytes = out.toByteArray()
        bytesIn = bytes.size.toLong()
        result = OK
        bytes.decodeToString()
      }
    } catch (e: TimeoutCancellationException) {
      result = "$FAILED (หมดเวลา)"
      throw IOException("ดาวน์โหลดหมดเวลา (เกิน 15 วินาที)", e)
    } catch (e: CancellationException) {
      result = "หยุดไว้"
      throw e
    } catch (e: IOException) {
      if (result == FAILED) result = "$FAILED (${e.javaClass.simpleName})"
      throw e
    } catch (e: Exception) {
      if (result == FAILED) result = "$FAILED (${e.javaClass.simpleName})"
      throw IOException("ดาวน์โหลดทักษะไม่สำเร็จ (${e.javaClass.simpleName})", e)
    } finally {
      withContext(NonCancellable) {
        log(nowUtcMs, cleanUrl, bytesIn, result)
      }
    }
  }

  private suspend fun log(atMs: Long, url: String, bytesIn: Long?, result: String) {
    try {
      onConnection(ConnectionRecord.of(atMs, url, ConnectionPurpose.SKILL_IMPORT, bytesIn, null, result))
    } catch (e: Exception) {
      Log.w(TAG, "connection log write failed: ${e.javaClass.simpleName}")
    }
  }

  companion object {
    private const val TAG = "HakuSkillFetch"
    private const val OK = "สำเร็จ"
    private const val FAILED = "ไม่สำเร็จ"
    const val TIMEOUT_MS = 15_000
    const val MAX_BYTES = 64 * 1024
  }
}
