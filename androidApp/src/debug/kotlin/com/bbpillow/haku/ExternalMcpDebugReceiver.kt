package com.bbpillow.haku

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.network.external.ExternalAccess
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalProjectRecord
import com.bbpillow.haku.platform.network.ExternalMcpHttpServer
import com.bbpillow.haku.platform.notify.ExternalConsentNotifier
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File

/** Debug-side holder of the one running server (never in main sources). */
object ExternalMcpDebug {
  val server = ExternalMcpHttpServer()
  const val CONNECTION_ID = "claude-code-debug"
}

/**
 * X1: lets Claude Code call Haku's external memory tools (list_projects, search, read_item, propose_note) over adb.
 * Logcat tag `HakuMcpServer`. Actions, prefix `com.bbpillow.haku.debug.`:
 * `EXT_SETUP [--es project test] [--es categories you,topics] [--es access READ|READ_PROPOSE]` share a project with connection `claude-code-debug`
 * `EXT_START [--ei port 8765]` start the loopback server (again = restart with a NEW token); logs the token and the commands
 * `EXT_STOP`
 * `EXT_PENDING` list consent requests (id, tool, summary)
 * `EXT_ALLOW [--es id <requestId>] [--ez once true] [--el ms 3600000]` allow the newest pending request (or `id`)
 * `EXT_DENY [--es id <requestId>]`
 * `EXT_LOG` last 20 access-log rows
 * `EXT_REVOKE` revoke the connection
 * `EXT_IMPORT [--es category haku-notebook]` write every line `{"text": "..."}` of every .jsonl file in `filesDir/ext-import` as a CORE fact (USER_TYPED, indexed)
 * `EXT_UNIMPORT [--es category haku-notebook]` delete that whole category (and its index rows). Both refuse a bad slug or a default user category.
 *
 * Sequence (one terminal each side):
 * ```
 * adb shell am broadcast -a com.bbpillow.haku.debug.EXT_SETUP -n com.bbpillow.haku/.ExternalMcpDebugReceiver
 * adb shell am broadcast -a com.bbpillow.haku.debug.EXT_START -n com.bbpillow.haku/.ExternalMcpDebugReceiver
 * adb logcat -d -s HakuMcpServer          # read the token
 * adb forward tcp:8765 tcp:8765
 * claude mcp add --transport http haku http://127.0.0.1:8765/mcp --header "Authorization: Bearer <token>"
 * # first search says NEEDS_CONSENT, then:
 * adb shell am broadcast -a com.bbpillow.haku.debug.EXT_PENDING -n com.bbpillow.haku/.ExternalMcpDebugReceiver
 * adb shell am broadcast -a com.bbpillow.haku.debug.EXT_ALLOW -n com.bbpillow.haku/.ExternalMcpDebugReceiver
 * ```
 * Test data (`adb push` cannot work: the app cannot see files the shell creates):
 * ```
 * adb shell run-as com.bbpillow.haku sh -c 'mkdir -p files/ext-import && cat > files/ext-import/notebook.jsonl' < notebook.jsonl
 * adb shell am broadcast -a com.bbpillow.haku.debug.EXT_IMPORT -n com.bbpillow.haku/.ExternalMcpDebugReceiver
 * adb shell am broadcast -a com.bbpillow.haku.debug.EXT_SETUP --es project notebook --es categories haku-notebook -n com.bbpillow.haku/.ExternalMcpDebugReceiver
 * # when done: EXT_UNIMPORT
 * ```
 * The token lives in memory only and is printed to logcat once per start: debug builds only.
 */
class ExternalMcpDebugReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val graph = (context.applicationContext as HakuApplication).graph
    DebugJob.start(context) {
      try {
        val id = ExternalMcpDebug.CONNECTION_ID
        when (intent.action) {
          ACTION_SETUP -> {
            val project = intent.getStringExtra("project")?.takeIf { it.isNotBlank() } ?: "test"
            val categories = intent.getStringExtra("categories")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
              ?: CoreCategories.defaults.keys
            val access = intent.getStringExtra("access")?.let { ExternalAccess.valueOf(it.trim().uppercase()) } ?: ExternalAccess.READ
            val now = System.currentTimeMillis()
            graph.io {
              externalMemory.putProject(ExternalProjectRecord(project, project, categories, access, now))
              externalMemory.putConnection(ExternalConnectionRecord(id, "Claude Code (debug)", setOf(project), now))
            }
            Log.i(TAG, "project=$project categories=$categories access=$access shared with $id")
          }
          ACTION_START -> {
            val (token, port) = ExternalMcpDebug.server.start(intent.getIntExtra("port", 8765), BuildConfig.VERSION_NAME) { tool, args ->
              runBlocking { graph.io { externalGateway.call(id, tool, args) } }
            }
            Log.i(TAG, "token=$token")
            Log.i(TAG, "adb forward tcp:$port tcp:$port")
            Log.i(TAG, "claude mcp add --transport http haku http://127.0.0.1:$port/mcp --header \"Authorization: Bearer $token\"")
          }
          ACTION_STOP -> {
            ExternalMcpDebug.server.stop()
            Log.i(TAG, "stopped")
          }
          ACTION_PENDING -> {
            val list = graph.io { externalMemory.consentRequests() }
            if (list.isEmpty()) Log.i(TAG, "no pending consent requests")
            for (r in list) Log.i(TAG, "pending id=${r.id} tool=${r.tool} summary=${r.summary}")
          }
          ACTION_ALLOW -> {
            val rid = pendingId(graph, intent.getStringExtra("id"))
            if (rid == null) Log.w(TAG, "no pending request") else {
              val once = intent.getBooleanExtra("once", false)
              val ms = intent.getLongExtra("ms", 3_600_000L)
              val answered = graph.io { externalGateway.allow(rid, once, ms) }
              if (answered) ExternalConsentNotifier.cancel(context, rid)
              Log.i(TAG, "allowed $rid once=$once ms=$ms answered=$answered")
            }
          }
          ACTION_DENY -> {
            val rid = pendingId(graph, intent.getStringExtra("id"))
            if (rid == null) Log.w(TAG, "no pending request") else {
              val answered = graph.io { externalGateway.deny(rid) }
              if (answered) ExternalConsentNotifier.cancel(context, rid)
              Log.i(TAG, "denied $rid answered=$answered")
            }
          }
          ACTION_LOG -> {
            val rows = graph.io { externalMemory.log(20) }
            if (rows.isEmpty()) Log.i(TAG, "access log is empty")
            for (r in rows) Log.i(TAG, "log at=${r.atEpochMs} conn=${r.connectionId} project=${r.projectId} tool=${r.tool} outcome=${r.outcome} chars=${r.charsSent}")
          }
          ACTION_REVOKE -> {
            graph.io { externalMemory.revokeConnection(id) }
            Log.i(TAG, "revoked $id")
          }
          ACTION_IMPORT -> importable(intent)?.let { category ->
            val files = File(context.filesDir, "ext-import").listFiles { f -> f.extension == "jsonl" }.orEmpty().sortedBy { it.name }
            var imported = 0
            var skipped = 0
            for (file in files) for (line in file.readLines()) {
              val text = runCatching { JSONObject(line).optString("text").trim() }.getOrNull()
              if (text.isNullOrEmpty()) { skipped++; continue }
              graph.io { memory.writeCoreFact(CoreFactInput(category, text, Provenance.USER_TYPED, System.currentTimeMillis())) }
              imported++
            }
            Log.i(TAG, "imported=$imported skipped=$skipped category=$category")
          }
          ACTION_UNIMPORT -> importable(intent)?.let { category ->
            Log.i(TAG, "unimported category=$category deleted=${graph.io { memory.deleteCategory(category) }}")
          }
        }
      } catch (t: Throwable) {
        Log.e(TAG, "${intent.action} failed", t)
      }
    }
  }

  /** The category extra, or null (logged) if it is not a safe slug or is one of the user's own default categories. */
  private fun importable(intent: Intent): String? {
    val category = intent.getStringExtra("category")?.trim() ?: "haku-notebook"
    if (!SLUG.matches(category) || category in CoreCategories.defaults.keys) {
      Log.w(TAG, "${intent.action} refused: category '$category' is not a safe test category")
      return null
    }
    return category
  }

  private suspend fun pendingId(graph: AppGraph, given: String?): String? =
    given ?: graph.io { externalMemory.consentRequests().maxByOrNull { it.atEpochMs }?.id }

  private companion object {
    const val TAG = "HakuMcpServer"
    const val P = "com.bbpillow.haku.debug."
    const val ACTION_SETUP = P + "EXT_SETUP"
    const val ACTION_START = P + "EXT_START"
    const val ACTION_STOP = P + "EXT_STOP"
    const val ACTION_PENDING = P + "EXT_PENDING"
    const val ACTION_ALLOW = P + "EXT_ALLOW"
    const val ACTION_DENY = P + "EXT_DENY"
    const val ACTION_LOG = P + "EXT_LOG"
    const val ACTION_REVOKE = P + "EXT_REVOKE"
    const val ACTION_IMPORT = P + "EXT_IMPORT"
    const val ACTION_UNIMPORT = P + "EXT_UNIMPORT"
    val SLUG = Regex("[a-z0-9][a-z0-9-]{0,39}") // same rule as MemoryStore.slugRule
  }
}
