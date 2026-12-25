package com.bbpillow.haku

import android.content.Context
import com.bbpillow.haku.network.external.A2aTaskRules

/** Chat sessionId to the last finished PC task of that chat, oldest first. Ids only, never text. */
internal object PcThreadList {
  const val MAX = 20

  fun add(list: List<Pair<Long, String>>, sessionId: Long, taskId: String): List<Pair<Long, String>> =
    (list.filter { it.first != sessionId } + (sessionId to taskId)).takeLast(MAX)

  fun forget(list: List<Pair<Long, String>>, taskId: String): List<Pair<Long, String>> = list.filter { it.second != taskId }

  fun encode(list: List<Pair<Long, String>>): String = list.joinToString(";") { "${it.first}:${it.second}" }

  /** Entries that are not a chat id and a task id are dropped. */
  fun decode(text: String?): List<Pair<Long, String>> = text.orEmpty().split(';').mapNotNull { entry ->
    val sessionId = entry.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
    val taskId = entry.substringAfter(':', "").takeIf(A2aTaskRules::isHex32) ?: return@mapNotNull null
    sessionId to taskId
  }
}

/** [PcThreadList] in SharedPreferences; used from the main and the DB thread. */
class PcChatThreads(context: Context) {
  private val prefs by lazy { context.getSharedPreferences("pc_chat_threads", Context.MODE_PRIVATE) }

  @Synchronized
  fun taskIdFor(sessionId: Long): String? = read().firstOrNull { it.first == sessionId }?.second

  @Synchronized
  fun remember(sessionId: Long, taskId: String) = write(PcThreadList.add(read(), sessionId, taskId))

  @Synchronized
  fun forgetTask(taskId: String) = write(PcThreadList.forget(read(), taskId))

  /** "เรื่องใหม่": the next `@pc` of that chat starts fresh. */
  @Synchronized
  fun forgetChat(sessionId: Long) = write(read().filter { it.first != sessionId })

  /** When "เรื่องใหม่" was last pressed in the main chat: turns before it never go back to the model, also after a restart. */
  var topicSinceMs: Long
    get() = prefs.getLong(TOPIC_SINCE, 0L)
    set(value) = prefs.edit().putLong(TOPIC_SINCE, value).apply()

  @Synchronized
  fun clear() = write(emptyList())

  private fun read() = PcThreadList.decode(prefs.getString(KEY, null))

  private fun write(list: List<Pair<Long, String>>) = prefs.edit().putString(KEY, PcThreadList.encode(list)).apply()

  private companion object {
    const val KEY = "threads"
    const val TOPIC_SINCE = "topic_since_ms"
  }
}
