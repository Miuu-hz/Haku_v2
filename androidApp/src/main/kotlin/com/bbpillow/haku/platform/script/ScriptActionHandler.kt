package com.bbpillow.haku.platform.script

import android.util.Log
import com.bbpillow.haku.action.ActionHandler
import com.bbpillow.haku.action.ActionResultOutput
import com.bbpillow.haku.action.PermissionLevel
import com.bbpillow.haku.action.ScriptRunInput
import com.bbpillow.haku.action.ScriptRunOutput
import com.bbpillow.haku.action.ScriptRunner
import kotlin.coroutines.cancellation.CancellationException
import org.json.JSONObject

/**
 * [ActionHandler] for `script.run`. Always [PermissionLevel.CONFIRM] so the user approves before any
 * script runs on their arguments.
 */
class ScriptActionHandler(
  private val runner: ScriptRunner,
  private val resolveScript: suspend (String) -> String?,
) : ActionHandler {
  override val action: String = ScriptRunOutput.ACTION
  override val level: PermissionLevel = PermissionLevel.CONFIRM

  override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
    val scriptName = arguments[ScriptRunOutput.KEY_SCRIPT]
      ?.trim()
      ?.takeIf { it.isNotEmpty() }
      ?: return ActionResultOutput(ok = false, message = MISSING_SCRIPT_MESSAGE)

    val script = try {
      resolveScript(scriptName)?.takeIf { it.isNotBlank() }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "script lookup failed: ${e.javaClass.simpleName}")
      return ActionResultOutput(ok = false, message = FAILED_MESSAGE)
    } ?: return ActionResultOutput(ok = false, message = SCRIPT_NOT_FOUND_MESSAGE)

    val userArgs = arguments - ScriptRunOutput.KEY_SCRIPT
    val argsJson = JSONObject(userArgs).toString()

    return try {
      val result = runner.run(ScriptRunInput(script = script, argsJson = argsJson))
      ActionResultOutput(ok = result !is ScriptRunOutput.Error, message = result.encode())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "script run failed: ${e.javaClass.simpleName}")
      ActionResultOutput(ok = false, message = FAILED_MESSAGE)
    }
  }

  companion object {
    private const val TAG = "HakuScript"
    const val ACTION = ScriptRunOutput.ACTION
    const val KEY_SCRIPT = ScriptRunOutput.KEY_SCRIPT

    const val MISSING_SCRIPT_MESSAGE = "ไม่ได้ระบุชื่อสคริปต์"
    const val SCRIPT_NOT_FOUND_MESSAGE = "ไม่พบสคริปต์ที่ระบุ"
    const val FAILED_MESSAGE = "รันสคริปต์ไม่สำเร็จ"
  }
}
