package com.bbpillow.haku.platform.script

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bbpillow.haku.action.ScriptLimits
import com.bbpillow.haku.action.ScriptResultParser
import com.bbpillow.haku.action.ScriptRunInput
import com.bbpillow.haku.action.ScriptRunOutput
import com.bbpillow.haku.action.ScriptRunner
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * P4.3 sandboxed JavaScript runner over a hidden Android [WebView].
 * Disables files, cookies, storage, and all network/navigation paths, passes user code only via
 * `evaluateJavascript` (never pasted into HTML), and destroys the WebView in `finally`.
 */
class WebViewScriptRunner(private val context: Context) : ScriptRunner {
  override suspend fun run(input: ScriptRunInput): ScriptRunOutput {
    ScriptResultParser.validateInput(input)?.let { return ScriptRunOutput.Error(it) }
    val timeoutMs = input.timeoutMs.coerceIn(MIN_TIMEOUT_MS, ScriptLimits.MAX_TIMEOUT_MS)
    val deferred = CompletableDeferred<ScriptRunOutput>()
    val appContext = context.applicationContext ?: context
    var webView: WebView? = null

    return try {
      withTimeoutOrNull(timeoutMs) {
        withContext(Dispatchers.Main) {
          val wv = createLockedWebView(appContext, deferred, input)
          webView = wv
          wv.loadDataWithBaseURL("about:blank", HARNESS_HTML, "text/html", "utf-8", null)
        }
        deferred.await()
      } ?: ScriptRunOutput.Error(TIMEOUT_MESSAGE)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      ScriptRunOutput.Error(INIT_FAILED_MESSAGE)
    } finally {
      withContext(NonCancellable + Dispatchers.Main) {
        webView?.let { wv ->
          runCatching { wv.stopLoading() }
          runCatching { wv.removeJavascriptInterface(BRIDGE_NAME) }
          runCatching { wv.destroy() }
        }
      }
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  private fun createLockedWebView(
    appContext: Context,
    deferred: CompletableDeferred<ScriptRunOutput>,
    input: ScriptRunInput,
  ): WebView {
    val wv = WebView(appContext)
    wv.settings.apply {
      javaScriptEnabled = true
      allowFileAccess = false
      allowContentAccess = false
      domStorageEnabled = false
      databaseEnabled = false
      blockNetworkLoads = true
      blockNetworkImage = true
      setGeolocationEnabled(false)
      setSupportMultipleWindows(false)
      javaScriptCanOpenWindowsAutomatically = false
      cacheMode = WebSettings.LOAD_NO_CACHE
    }
    CookieManager.getInstance().apply {
      setAcceptCookie(false)
      setAcceptThirdPartyCookies(wv, false)
    }

    val bridge = HakuBridge(deferred)
    wv.addJavascriptInterface(bridge, BRIDGE_NAME)

    val evaluated = AtomicBoolean(false)
    wv.webViewClient = object : WebViewClient() {
      override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse =
        WebResourceResponse(
          "text/plain",
          "utf-8",
          403,
          "Forbidden",
          emptyMap(),
          ByteArrayInputStream(ByteArray(0)),
        )

      override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

      override fun onPageFinished(view: WebView?, url: String?) {
        if (view == null || deferred.isCompleted) return
        if (!evaluated.compareAndSet(false, true)) return
        // Harden the window/navigator environment and parse args before evaluating untrusted script text.
        view.evaluateJavascript(buildHardeningAndArgsJs(input.argsJson), null)
        view.evaluateJavascript(buildUserScriptWrapper(input.script)) { evalResult ->
          if (evalResult == "null") {
            deferred.complete(ScriptRunOutput.Error(SYNTAX_ERROR_MESSAGE))
          }
        }
      }

      override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        deferred.complete(ScriptRunOutput.Error(OOM_MESSAGE))
        return true
      }
    }
    return wv
  }

  private fun buildHardeningAndArgsJs(argsJson: String): String {
    val quotedArgs = JSONObject.quote(argsJson)
    return """
      (function() {
        var drop = function(obj, prop) {
          try {
            if (!obj) return;
            try { delete obj[prop]; } catch (_) {}
            try { Object.defineProperty(obj, prop, { value: undefined, configurable: false, writable: false }); } catch (_) {}
          } catch (_) {}
        };
        [
          'RTCPeerConnection', 'webkitRTCPeerConnection', 'WebSocket', 'EventSource',
          'XMLHttpRequest', 'fetch', 'Worker', 'SharedWorker', 'WebAssembly',
          'indexedDB', 'localStorage', 'sessionStorage'
        ].forEach(function(k) { drop(window, k); });
        if (typeof navigator !== 'undefined') {
          drop(navigator, 'sendBeacon');
          drop(navigator, 'serviceWorker');
          if (typeof Navigator !== 'undefined' && Navigator.prototype) {
            drop(Navigator.prototype, 'sendBeacon');
            drop(Navigator.prototype, 'serviceWorker');
          }
        }
        try {
          var rawArgs = $quotedArgs;
          window.__hakuArgs = rawArgs && rawArgs.trim() ? JSON.parse(rawArgs) : {};
        } catch (e) {
          $BRIDGE_NAME.finish(JSON.stringify({ type: 'error', message: 'ข้อมูลอินพุต JSON ไม่ถูกต้อง' }));
        }
      })();
    """.trimIndent()
  }

  private fun buildUserScriptWrapper(script: String): String = """
    (function() {
      var args = window.__hakuArgs;
      delete window.__hakuArgs;
      try {
        var __p = (async function(args) {
    $script
        })(args);
        __p.then(
          function(__res) {
            if (__res !== undefined && __res !== null) {
              var __json = (typeof __res === 'string')
                ? JSON.stringify({ type: 'text', text: __res })
                : JSON.stringify(__res);
              $BRIDGE_NAME.finish(__json);
            }
          },
          function(e) {
            $BRIDGE_NAME.finish(JSON.stringify({ type: 'error', message: String(e && e.message ? e.message : e) }));
          }
        );
      } catch (e) {
        $BRIDGE_NAME.finish(JSON.stringify({ type: 'error', message: String(e && e.message ? e.message : e) }));
      }
      return 1;
    })();
  """.trimIndent()

  /** One-shot bridge exposed to the sandboxed page; checks envelope size before parsing. */
  private class HakuBridge(
    private val deferred: CompletableDeferred<ScriptRunOutput>,
  ) {
    private val called = AtomicBoolean(false)

    @JavascriptInterface
    fun finish(json: String?) {
      if (!called.compareAndSet(false, true)) return
      val output = when {
        json == null -> ScriptRunOutput.Error("สคริปต์ไม่ส่งผลลัพธ์กลับมา")
        json.length > ScriptResultParser.MAX_RAW_ENVELOPE_CHARS ->
          ScriptRunOutput.Error("ผลลัพธ์จากสคริปต์มีขนาดเกินกำหนด")
        else -> ScriptResultParser.parseJsonEnvelope(json)
      }
      deferred.complete(output)
    }
  }

  companion object {
    private const val BRIDGE_NAME = "HakuBridge"
    private const val MIN_TIMEOUT_MS = 500L
    private const val TIMEOUT_MESSAGE = "สคริปต์ทำงานหมดเวลา"
    private const val INIT_FAILED_MESSAGE = "ไม่สามารถเปิดตัวรันสคริปต์ได้"
    private const val SYNTAX_ERROR_MESSAGE = "โค้ดสคริปต์ไม่ถูกต้อง"
    private const val OOM_MESSAGE = "สคริปต์ใช้หน่วยความจำเกินกำหนด"

    private const val HARNESS_HTML =
      "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
        "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'; img-src data:;\">" +
        "</head><body></body></html>"
  }
}
