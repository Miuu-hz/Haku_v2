package com.bbpillow.haku.thinking.context

import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.index.DictionarySegmenter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContentWordsTest {
  // Explicitly omit intent words ("สรุป", "ทั้งหมด", "ให้หน่อย", "ประเมิน", "ภาพรวม", "เท่าไร")
  // to prove intent stripping works even when the segmenter does not know them.
  private val words = setOf("บิล", "ค่าน้ำ", "เดือน", "งบ", "โฆษณา", "ราคา", "ภาษี")
  private val pipeline = TextPipeline(DictionarySegmenter(words))

  @Test fun `intent phrases are stripped before segmentation while fact words stay`() {
    val q1 = ContextAssembler.contentWords(pipeline, "สรุปบิลค่าน้ำเดือนที่แล้ว")
    assertTrue("บิล" in q1 && "ค่าน้ำ" in q1 && "เดือน" in q1, "$q1")
    assertTrue("สรุป" !in q1, "$q1")

    assertEquals(listOf("ค่าน้ำ"), ContextAssembler.contentWords(pipeline, "สรุปค่าน้ำทั้งหมด"))

    val q3 = ContextAssembler.contentWords(pipeline, "บิลค่าน้ำเดือนที่แล้วเท่าไร")
    assertTrue("บิล" in q3 && "ค่าน้ำ" in q3 && "เดือน" in q3, "$q3")
    assertTrue("เท่าไร" !in q3, "$q3")

    assertEquals(listOf("งบ", "โฆษณา"), ContextAssembler.contentWords(pipeline, "ประเมินงบโฆษณาให้หน่อย"))
  }

  @Test fun `pure-intent queries return empty list`() {
    assertEquals(emptyList(), ContextAssembler.contentWords(pipeline, "สรุปภาพรวมทั้งหมดให้หน่อย"))
    assertEquals(emptyList(), ContextAssembler.contentWords(pipeline, "ภาพรวมของทุกอย่างเป็นยังไง"))
    assertEquals(emptyList(), ContextAssembler.contentWords(pipeline, "สรุปทั้งหมด"))
  }

  @Test fun `an intent cue never cuts into a longer content word`() {
    val p = TextPipeline(DictionarySegmenter(words + setOf("ทีม", "ขาย")))
    val q = ContextAssembler.contentWords(p, "สรุปงานให้ทีมขาย")
    assertTrue("ทีม" in q && "ขาย" in q, "$q")
  }

  @Test fun `domain words are preserved`() {
    for (domainWord in listOf("ราคา", "เดือน", "บิล", "ค่าน้ำ", "ภาษี")) {
      assertEquals(listOf(domainWord), ContextAssembler.contentWords(pipeline, domainWord))
    }
  }

  @Test fun `เล่าเรียน is never sliced to เรียน with or without dictionary entry`() {
    val withDict = TextPipeline(DictionarySegmenter(words + "เล่าเรียน"))
    val qWith = ContextAssembler.contentWords(withDict, "เล่าเรียนที่ไหน")
    assertEquals(listOf("เล่าเรียน"), qWith)
    assertTrue("เรียน" !in qWith, "$qWith")

    val qWithout = ContextAssembler.contentWords(pipeline, "เล่าเรียนที่ไหน")
    assertTrue(qWithout.any { "เล่าเรียน" in it }, "$qWithout")
    assertTrue("เรียน" !in qWithout && qWithout.none { it.startsWith("เรียน") }, "$qWithout")
  }

  @Test fun `ประเมินผล is never sliced to ผล with or without dictionary entry`() {
    val withDict = TextPipeline(DictionarySegmenter(words + "ประเมินผล"))
    val qWith = ContextAssembler.contentWords(withDict, "ประเมินผลไตรมาสนี้")
    assertTrue("ประเมินผล" in qWith && "ผล" !in qWith, "$qWith")

    val qWithout = ContextAssembler.contentWords(pipeline, "ประเมินผลไตรมาสนี้")
    assertTrue(qWithout.any { "ประเมินผล" in it }, "$qWithout")
    assertTrue("ผล" !in qWithout && qWithout.none { it.startsWith("ผล") }, "$qWithout")
  }

  @Test fun `compound query drops intent cues while keeping protected words`() {
    val p = TextPipeline(DictionarySegmenter(words + setOf("ประเมินผล", "ทีม", "ขาย")))
    val q = ContextAssembler.contentWords(p, "สรุปประเมินผลทีมขายให้หน่อย")
    assertEquals(listOf("ประเมินผล", "ทีม", "ขาย"), q)
    assertTrue("สรุป" !in q && "ให้หน่อย" !in q, "$q")
  }
}
