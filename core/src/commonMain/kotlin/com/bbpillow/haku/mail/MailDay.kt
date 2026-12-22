package com.bbpillow.haku.mail

/** Grouping and brief-line summary helpers for one day's captured mail notifications. */
object MailDay {
  data class Group(val category: MailCategory, val mails: List<ImportantMailRecord>)

  private val WITHIN_GROUP_ORDER = compareByDescending<ImportantMailRecord> { it.urgent }
    .thenByDescending { it.capturedUtcMs }
    .thenByDescending { it.id }

  private val CATEGORY_ORDER: List<MailCategory> =
    MailCategory.entries.filter { it != MailCategory.NEWS } + MailCategory.NEWS

  fun groups(mails: List<ImportantMailRecord>): List<Group> {
    if (mails.isEmpty()) return emptyList()
    val byCategory = mails.groupBy { it.category }
    return CATEGORY_ORDER.mapNotNull { category ->
      val list = byCategory[category]?.sortedWith(WITHIN_GROUP_ORDER)
      if (list.isNullOrEmpty()) null else Group(category, list)
    }
  }

  fun briefLine(mails: List<ImportantMailRecord>): String? {
    val nonNews = mails.filter { it.category != MailCategory.NEWS }
    if (nonNews.isEmpty()) return null
    val replyCount = nonNews.count { it.category == MailCategory.REPLY }
    val workCount = nonNews.count { it.category == MailCategory.WORK }
    return buildList {
      add("เมลวันนี้ ${nonNews.size} ฉบับ")
      if (replyCount > 0) add("${MailCategory.REPLY.label} $replyCount")
      if (workCount > 0) add("${MailCategory.WORK.label} $workCount")
    }.joinToString(" · ")
  }
}
