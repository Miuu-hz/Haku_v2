package com.bbpillow.haku.platform.script

import android.content.Context
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.IsolateTerminatedException
import androidx.javascriptengine.JavaScriptException
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import androidx.javascriptengine.MemoryLimitExceededException
import androidx.javascriptengine.SandboxDeadException
import androidx.javascriptengine.SandboxUnsupportedException
import com.bbpillow.haku.action.ScriptLimits
import com.bbpillow.haku.action.ScriptResultParser
import com.bbpillow.haku.action.ScriptRunInput
import com.bbpillow.haku.action.ScriptRunOutput
import com.bbpillow.haku.action.ScriptRunner
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.CancellationException as JavaCancellationException
import java.util.concurrent.ExecutionException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * P4.3 sandboxed JavaScript runner using Android `androidx.javascriptengine` ([JavaScriptSandbox]).
 * Runs each invocation in a fresh out-of-process V8 isolate with no DOM, no network, no files,
 * and a hard 16 MB heap limit when supported, closing the isolate and sandbox in `finally`.
 */
class JsSandboxRunner(private val context: Context) : ScriptRunner {
  /** Off the caller's thread: connecting, creating and closing the isolate are blocking binder calls. */
  override suspend fun run(input: ScriptRunInput): ScriptRunOutput = withContext(Dispatchers.Default) { evaluate(input) }

  private suspend fun evaluate(input: ScriptRunInput): ScriptRunOutput {
    ScriptResultParser.validateInput(input)?.let { return ScriptRunOutput.Error(it) }
    if (!JavaScriptSandbox.isSupported()) {
      return ScriptRunOutput.Error(UNSUPPORTED_MESSAGE)
    }

    val timeoutMs = input.timeoutMs.coerceIn(MIN_TIMEOUT_MS, ScriptLimits.MAX_TIMEOUT_MS)
    val appContext = context.applicationContext ?: context
    var sandbox: JavaScriptSandbox? = null
    var isolate: JavaScriptIsolate? = null

    return try {
      withTimeoutOrNull(timeoutMs) {
        val connected = JavaScriptSandbox.createConnectedInstanceAsync(appContext).await()
        sandbox = connected
        if (!connected.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION)) {
          return@withTimeoutOrNull ScriptRunOutput.Error(UNSUPPORTED_MESSAGE)
        }
        val params = IsolateStartupParameters()
        if (connected.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
          params.maxHeapSizeBytes = MAX_HEAP_SIZE_BYTES
        }
        val iso = connected.createIsolate(params)
        isolate = iso
        val raw = iso.evaluateJavaScriptAsync(buildWrapper(input.script, input.argsJson)).await()
        ScriptResultParser.parseJsonEnvelope(raw)
      } ?: ScriptRunOutput.Error(TIMEOUT_MESSAGE)
    } catch (e: CancellationException) {
      throw e
    } catch (_: SandboxUnsupportedException) {
      ScriptRunOutput.Error(UNSUPPORTED_MESSAGE)
    } catch (_: MemoryLimitExceededException) {
      ScriptRunOutput.Error(HEAP_MESSAGE)
    } catch (_: SandboxDeadException) {
      ScriptRunOutput.Error(CRASH_MESSAGE)
    } catch (_: IsolateTerminatedException) {
      ScriptRunOutput.Error(TERMINATED_MESSAGE)
    } catch (e: JavaScriptException) {
      val msg = if (e.message?.contains("SyntaxError", ignoreCase = true) == true) {
        SYNTAX_MESSAGE
      } else {
        RUNTIME_MESSAGE
      }
      ScriptRunOutput.Error(msg)
    } catch (_: Exception) {
      ScriptRunOutput.Error(FAILED_MESSAGE)
    } finally {
      withContext(NonCancellable) {
        runCatching { isolate?.close() }
        runCatching { sandbox?.close() }
      }
    }
  }

  private fun buildWrapper(script: String, argsJson: String): String {
    val quotedArgs = JSONObject.quote(argsJson.ifBlank { "{}" })
    return """
      (function(){
        "use strict";
        const args = JSON.parse($quotedArgs);
        const main = function(args){
      $script
        };
        const r = main(args);
        return typeof r === "string" ? JSON.stringify({type:"text",text:r}) : JSON.stringify(r);
      })()
    """.trimIndent()
  }

  private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel(true) }
    addListener(
      {
        try {
          if (cont.isActive) cont.resume(get())
        } catch (e: ExecutionException) {
          if (cont.isActive) cont.resumeWithException(e.cause ?: e)
        } catch (e: JavaCancellationException) {
          if (cont.isActive) cont.cancel(e)
        } catch (e: Throwable) {
          if (cont.isActive) cont.resumeWithException(e)
        }
      },
      Runnable::run,
    )
  }

  companion object {
    private const val MIN_TIMEOUT_MS = 500L
    private const val MAX_HEAP_SIZE_BYTES = 16L * 1024L * 1024L
    private const val UNSUPPORTED_MESSAGE = "เครื่องนี้ยังรันสคริปต์ไม่ได้"
    private const val TIMEOUT_MESSAGE = "สคริปต์ทำงานหมดเวลา"
    private const val HEAP_MESSAGE = "สคริปต์ใช้หน่วยความจำเกินกำหนด"
    private const val CRASH_MESSAGE = "ตัวรันสคริปต์หยุดทำงาน"
    private const val TERMINATED_MESSAGE = "สคริปต์ถูกหยุดการทำงาน"
    private const val SYNTAX_MESSAGE = "โค้ดสคริปต์ไม่ถูกต้อง"
    private const val RUNTIME_MESSAGE = "สคริปต์ทำงานผิดพลาด"
    private const val FAILED_MESSAGE = "รันสคริปต์ไม่สำเร็จ"
  }
}
