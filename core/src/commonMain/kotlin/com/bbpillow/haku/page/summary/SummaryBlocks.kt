package com.bbpillow.haku.page.summary

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType

/** Pure helpers over the blocks of one page: who wrote a summary block, whether the user edited it, and accept/dismiss of a draft. */
object SummaryBlocks {
  const val CHIP_HAKU = "สรุปโดย Haku"
  const val CHIP_USER = "แก้โดยคุณ"
  const val CHIP_STALE = "เก่า"
  const val CHIP_PENDING = "รอสรุป"
  const val DRAFT_LABEL = "ร่างใหม่จาก Haku"

  /** The first HAKU_SUMMARY block of a page: a page has one summary (its own, or for a SUMMARY page the category's). */
  fun summaryBlock(blocks: List<BlockRecord>): BlockRecord? = blocks.firstOrNull { it.type == BlockType.HAKU_SUMMARY }

  /** True when the user changed the text the writer produced. A block without metadata was never written by Haku, so it counts. */
  fun isUserEdited(block: BlockRecord, meta: SummaryMeta? = SummaryMeta.decode(block.props)): Boolean =
    meta == null || block.text.trim() != meta.generatedText.trim()

  /** The draft this HAKU_PROPOSAL block carries for a summary, or null when it is a task proposal (or anything else). */
  fun draftOf(block: BlockRecord): SummaryDraftMeta? =
    if (block.type == BlockType.HAKU_PROPOSAL) SummaryDraftMeta.decode(block.props) else null

  fun isSummaryDraft(block: BlockRecord): Boolean = draftOf(block) != null

  /** Chips for a HAKU_SUMMARY block, in display order; empty for any other block. */
  fun chips(block: BlockRecord): List<String> {
    if (block.type != BlockType.HAKU_SUMMARY) return emptyList()
    val meta = SummaryMeta.decode(block.props) ?: return listOf(CHIP_USER)
    return buildList {
      when {
        isUserEdited(block, meta) -> add(CHIP_USER)
        meta.status == SummaryStatus.PENDING -> add(CHIP_PENDING)
        else -> add(CHIP_HAKU)
      }
      if (meta.status == SummaryStatus.STALE) add(CHIP_STALE)
    }
  }

  /** The user accepted the draft [proposalId]: its text replaces the summary's, which is Haku's again. Null when it is not a draft. */
  fun accept(blocks: List<BlockRecord>, proposalId: String, nowUtcMs: Long): List<BlockRecord>? {
    val proposal = blocks.firstOrNull { it.id == proposalId } ?: return null
    val draft = draftOf(proposal) ?: return null
    return blocks.mapNotNull { b ->
      when (b.id) {
        proposalId -> null
        draft.forBlockId -> {
          val meta = SummaryMeta(draft.scope, draft.writer, SummaryStatus.FRESH, proposal.text, draft.sources)
          b.copy(text = proposal.text, props = meta.encode(), updatedUtcMs = nowUtcMs)
        }
        else -> b
      }
    }
  }

  /** The user dismissed the draft: their text stays, and the summary counts as current for the sources the draft was made from. */
  fun dismiss(blocks: List<BlockRecord>, proposalId: String, nowUtcMs: Long): List<BlockRecord>? {
    val proposal = blocks.firstOrNull { it.id == proposalId } ?: return null
    val draft = draftOf(proposal) ?: return null
    return blocks.mapNotNull { b ->
      when (b.id) {
        proposalId -> null
        draft.forBlockId -> SummaryMeta.decode(b.props)
          ?.let { b.copy(props = it.copy(status = SummaryStatus.FRESH, sources = draft.sources).encode(), updatedUtcMs = nowUtcMs) }
          ?: b
        else -> b
      }
    }
  }
}
