package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.thinking.ChatExchange
import com.bbpillow.haku.thinking.ChatThread
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.LocalModel
import com.bbpillow.haku.thinking.LocalModelClient
import com.bbpillow.haku.thinking.ModelConfig
import com.bbpillow.haku.thinking.context.ContextAssembler
import com.bbpillow.haku.thinking.context.JdkWordSegmenter
import com.bbpillow.haku.thinking.context.NowStateInput
import com.bbpillow.haku.thinking.context.RecallRig
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest

private class ReplyModel(private val reply: String) : LocalModel {
  val prompts = mutableListOf<String>()
  val threads = mutableListOf<ChatThread?>()
  override suspend fun load(config: ModelConfig) {}
  override fun generate(input: GenerateInput): Flow<String> = flow {
    prompts += input.prompt
    threads += input.thread
    emit(reply)
  }
  override fun cancel() {}
  override suspend fun unload() {}
}

private class ChunkModel(private vararg val chunks: String) : LocalModel {
  override suspend fun load(config: ModelConfig) {}
  override fun generate(input: GenerateInput): Flow<String> = flow { chunks.forEach { emit(it) } }
  override fun cancel() {}
  override suspend fun unload() {}
}

/** Questions in scripts/stress/questions_th.txt that are not about the user's life, so general is the right path. */
private val STRESS_SET_ALLOWED_GENERAL = setOf(
  "คุณชื่ออะไร", "ช่วยแนะนำตัวหน่อย",
  // about the user, but in English words its Thai record does not hold; the general path says there is no record rather than guess
  "มี note หรือ intention อะไรเกี่ยวกับ flight ไปเชียงใหม่บ้าง",
)

class ChatPresenterTest {
  private val rig = RecallRig()
  private val chat = ChatPresenter(rig.memory, rig.index, rig.pipeline, RecallRig.OFFSET_MIN)
  private val coffee = "ครั้งล่าสุดที่ไปร้านกาแฟคือเมื่อไร"

  @AfterTest fun close() = rig.close()

  private fun seed() {
    val p = Provenance.INFERRED_FROM_USER_DATA
    rig.daily("08:00 ออกจากบ้าน", "2026-09-29T01:00:00.000Z", p)
    rig.daily("12:00 ไปกินข้าวที่ร้านกาแฟ", "2026-09-29T05:00:00.000Z", p)
    rig.daily("11:00 ไปร้านกาแฟ", "2026-09-20T04:00:00.000Z", p)
  }

  private fun ask(q: String, style: DiaryStyle = DiaryStyle()) = chat.retrieve(ChatQuestionInput(q, RecallRig.NOW, style))

  @Test fun `general knowledge gets the model's own long answer with no records and the general source`() = runTest {
    seed()
    val reply = "ต้มน้ำ 3 ถ้วย ใส่ข่า 5 แว่น ตะไคร้ 2 ต้น แล้วเติมกุ้ง 12 ตัว ".repeat(20).trim()
    val model = ReplyModel(reply)
    val out = chat.answer(ask("สูตรต้มยำกุ้งทำยังไง"), LocalModelClient(model))
    assertEquals(ChatAnswerSource.GENERAL, out.source)
    assertEquals(reply, out.text) // longer than MAX_CHAT_CHARS and full of numbers: neither cut nor refused
    assertTrue(out.text.length > ChatPresenter.MAX_CHAT_CHARS)
    assertTrue(out.citations.isEmpty())
    assertFalse("ร้านกาแฟ" in model.prompts.single(), "general path must not see the diary")
  }

  @Test fun `a folder's standing prompt reaches general answers only`() = runTest {
    seed()
    val rule = "ตอบเป็นข้อ ๆ และใส่หน่วยบาท"
    val general = ReplyModel("ค่ะ")
    chat.answer(chat.retrieve(ChatQuestionInput("สูตรต้มยำกุ้งทำยังไง", RecallRig.NOW, instructions = rule)), LocalModelClient(general))
    val prompt = general.prompts.single()
    assertTrue(rule in prompt)
    assertTrue(prompt.indexOf(rule) < prompt.indexOf("ห้ามเดา"), "Haku's rules come after an imported prompt so they win")
    val diary = ReplyModel("ค่ะ")
    chat.answer(chat.retrieve(ChatQuestionInput("ฉันไปร้านกาแฟกี่ครั้ง", RecallRig.NOW, instructions = rule)), LocalModelClient(diary))
    assertFalse(rule in diary.prompts.single(), "diary answers keep their own strict prompt")
  }

  @Test fun `the inspector shows what the prompt held - every item or none`() = runTest {
    seed()
    val seen = mutableSetOf<Boolean>()
    for (q in listOf(coffee, "ฉันไปร้านกาแฟกี่ครั้ง", "เมื่อวานไปไหน", "วันนี้ไปร้านกาแฟมา", "สูตรต้มยำกุ้งทำยังไง", "ฉันเคยไปภูเก็ตไหม")) {
      val retrieval = ask(q)
      val model = ReplyModel("ค่ะ")
      chat.answer(retrieval, LocalModelClient(model))
      val prompt = model.prompts.single()
      val sent = chat.sendsRecords(retrieval).also(seen::add)
      val texts = retrieval.context.items.map { it.text.substringAfter("] ").removePrefix("- ") }
      if (sent) assertTrue(texts.all { it in prompt }, q) else assertTrue("ข้อเท็จจริง:" !in prompt, q)
    }
    assertEquals(setOf(true, false), seen)
  }

  @Test fun `a question about right now stays on the diary path`() {
    val withNow = ChatPresenter(rig.memory, rig.index, rig.pipeline, RecallRig.OFFSET_MIN, nowState = { NowStateInput(placeName = "ร้านกาแฟ") })
    assertEquals(ChatRoute.DIARY, withNow.retrieve(ChatQuestionInput("ตอนนี้อยู่ไหน", RecallRig.NOW)).route)
  }

  @Test fun `a knowledge question that shares a word with the diary stays general`() = runTest {
    seed()
    assertEquals(ChatRoute.GENERAL, ask("กาแฟกับชาต่างกันยังไง").route)
  }

  @Test fun `a question about the user's own life stays on the checked diary path`() = runTest {
    seed()
    val out = chat.answer(ask("ฉันไปร้านกาแฟกี่ครั้ง"), LocalModelClient(ReplyModel("ไปสนามบินเวลา 09:45")))
    assertEquals(ChatRoute.DIARY, ask("ฉันไปร้านกาแฟกี่ครั้ง").route)
    assertEquals(ChatAnswerSource.RETRIEVAL, out.source) // invented place and time refused, as before
    assertTrue(out.citations.isNotEmpty())
  }

  @Test fun `general question without a model says so instead of not found in the diary`() = runTest {
    val out = chat.answer(ask("คอมพิวเตอร์ควอนตัมคืออะไร", DiaryStyle(EndingParticle.KA)), client = null)
    assertEquals(EndingParticle.KA.appendTo(ChatPresenter.GENERAL_UNAVAILABLE), out.text)
    assertEquals(ChatAnswerSource.RETRIEVAL, out.source)
  }

  @Test fun `general question with blank model output falls back to the unavailable line`() = runTest {
    val out = chat.answer(ask("คอมพิวเตอร์ควอนตัมคืออะไร"), LocalModelClient(ReplyModel("  \n ")))
    assertEquals(ChatPresenter.GENERAL_UNAVAILABLE, out.text)
    assertEquals(listOf("blank"), out.rejectedReasons)
  }

  // P3.8 pass criterion: these use the real TimeWords and search, which a router unit test does not
  @Test fun `general set routes general through real retrieval`() {
    seed()
    val general = listOf(
      "สูตรต้มยำกุ้งทำยังไง", "วิธีหุงข้าวด้วยหม้อหุงข้าว", "15 คูณ 12 เท่ากับเท่าไหร่", "2+2 ได้เท่าไร", "อธิบายแรงโน้มถ่วงให้เข้าใจง่าย",
      "คอมพิวเตอร์ควอนตัมคืออะไร", "แปลคำว่า good morning เป็นภาษาไทย", "hello แปลว่าอะไร", "ช่วยเขียนอีเมลลาป่วยให้หน่อย",
      "เล่านิทานสั้น ๆ ให้ฟังหน่อย", "ทำไมท้องฟ้าถึงเป็นสีฟ้า", "ประเทศไทยมีกี่จังหวัด", "เมืองหลวงของญี่ปุ่นคือที่ไหน",
      "แนะนำหนังสือสำหรับคนเริ่มอ่านหน่อย", "ผมร่วงแก้ยังไง", "เราเตอร์คืออะไร", "ข้อดีของการวิ่งมีอะไรบ้าง", "กาแฟกับชาต่างกันยังไง",
      "เขียนโค้ด python บวกเลขให้หน่อย", "ปวดหัวควรทำยังไง", "ดวงอาทิตย์คืออะไร", "ปีแสงคืออะไร",
    )
    assertEquals(emptyList(), general.filter { ask(it).route != ChatRoute.GENERAL })
  }

  @Test fun `the stress set about the user's life stays on the diary path`() = RecallRig(JdkWordSegmenter).use { real ->
    // a real Thai word breaker: a dropped subject reaches the diary only through its word hit
    val realChat = ChatPresenter(real.memory, real.index, real.pipeline, RecallRig.OFFSET_MIN)
    val p = Provenance.INFERRED_FROM_USER_DATA
    real.daily("12:00 ไปกินข้าวที่ร้านกาแฟ", "2026-09-29T05:00:00.000Z", p)
    real.daily("12:30 มื้อเที่ยงไปกินร้านข้าวมันไก่", "2026-09-29T05:30:00.000Z", p)
    real.daily("16:00 แวะร้านหนังสือ สยาม ได้หนังสือมาสองเล่ม", "2026-09-29T09:00:00.000Z", p)
    real.daily("09:00 ส่งใบเสนอราคาใหม่ให้ลูกค้า", "2026-09-28T02:00:00.000Z", p)
    real.daily("10:00 จองตั๋วเครื่องบินไปเชียงใหม่", "2026-09-28T03:00:00.000Z", p)
    real.daily("07:00 วิ่งที่สวนลุมพินี 3 รอบ", "2026-09-27T00:00:00.000Z", p)
    real.daily("18:00 ประชุมทีมขาย", "2026-09-27T11:00:00.000Z", p)
    real.daily("22:00 ตั้งใจเข้านอนก่อนห้าทุ่ม", "2026-09-27T15:00:00.000Z", p)
    real.daily("11:00 เบอร์โทรศัพท์หมอฟัน 02-000-0000", "2026-09-26T04:00:00.000Z", p)
    val questions = java.io.File("../scripts/stress/questions_th.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() }
    val general = questions.filter { realChat.retrieve(ChatQuestionInput(it, RecallRig.NOW, DiaryStyle())).route == ChatRoute.GENERAL }
    assertEquals(emptyList(), general - STRESS_SET_ALLOWED_GENERAL)
  }

  // Found on Fold5 2026-11-04: with weeks of records nearly every question shares one word with some line.
  @Test fun `a word shared with one record does not make a general question about the user`() = RecallRig(JdkWordSegmenter).use { real ->
    val realChat = ChatPresenter(real.memory, real.index, real.pipeline, RecallRig.OFFSET_MIN)
    val p = Provenance.INFERRED_FROM_USER_DATA
    listOf(
      "12:00 ไปกินข้าวที่ร้านกาแฟหน้าออฟฟิศ", "08:25 ซื้อกาแฟไม่หวาน", "19:00 กินต้มยำกุ้งกับเพื่อน", "07:00 วิ่งรอบสวนสามรอบ",
      "21:00 เรียนภาษาอังกฤษออนไลน์", "10:00 คุยเรื่องทริปญี่ปุ่นกับแม่", "15:00 ฟังเพลงไทยในรถ", "18:30 ซื้อไข่ไก่ที่ตลาด",
      "22:30 นอนเร็วกว่าเดิมสองชั่วโมง", "09:00 ประชุมเรื่องภาษีกับบัญชี", "13:00 เลี้ยงแมวที่บ้านเพื่อน", "16:00 ไปเที่ยวภูเขากับครอบครัว",
      "11:00 จ่ายค่าน้ำ 200 บาท", "17:00 ขับรถไปกรุงเทพ 15 กิโลเมตร",
    ).forEachIndexed { i, line -> real.daily(line, "2026-09-${10 + i}T05:00:00.000Z", p) }
    // Written before looking at the router's cue lists. Left out: "ไปเชียงใหม่ขับรถกี่ชั่วโมง" (a dropped subject, starts with ไป)
    // and "ออกกำลังกายตอนเช้าหรือตอนเย็นดีกว่ากัน" (ตอนเช้า reads as a time word).
    val general = listOf(
      "ต้มยำกุ้งภาษาอังกฤษเรียกว่าอะไร", "น้ำเดือดกี่องศา", "ใครเป็นคนแต่งเพลงชาติไทย", "แมวกินช็อกโกแลตได้ไหม", "กรุงเทพอยู่ภาคไหน",
      "ร้อยละ 15 ของ 200 เป็นเท่าไร", "ไข่ต้มกี่นาทีถึงจะสุก", "ดื่มกาแฟตอนท้องว่างดีไหม", "โลกหมุนรอบดวงอาทิตย์กี่วัน",
      "คนเราควรนอนวันละกี่ชั่วโมง", "ภาษี VAT ไทยกี่เปอร์เซ็นต์", "ญี่ปุ่นใช้เงินสกุลอะไร", "ร้านกาแฟเปิดกี่โมงส่วนใหญ่",
      "ภูเขาที่สูงที่สุดในโลกชื่ออะไร", "เมืองหลวงของญี่ปุ่นคือที่ไหน",
    )
    fun route(q: String) = realChat.retrieve(ChatQuestionInput(q, RecallRig.NOW, DiaryStyle())).route
    assertEquals(emptyList(), general.filter { route(it) != ChatRoute.GENERAL })
    // the same records must still answer questions about them
    assertEquals(ChatRoute.DIARY, route("ซื้อไข่ไก่ที่ตลาดกี่โมง"))
    assertEquals(ChatRoute.DIARY, route("คุยเรื่องทริปญี่ปุ่นกับใคร"))
  }

  @Test fun `a general answer streams as it arrives and ends with the whole text`() = runTest {
    val partials = mutableListOf<String>()
    val out = chat.answer(ask("สูตรต้มยำกุ้งทำยังไง"), LocalModelClient(ChunkModel("ต้มน้ำ", " ใส่กุ้ง")), partials::add)
    assertEquals(listOf("ต้มน้ำ", "ต้มน้ำ ใส่กุ้ง"), partials)
    assertEquals("ต้มน้ำ ใส่กุ้ง", out.text)
    assertFalse(out.stopped)
  }

  @Test fun `a diary answer never streams its unchecked text`() = runTest {
    seed()
    val partials = mutableListOf<String>()
    chat.answer(ask(coffee), LocalModelClient(ChunkModel("ไปร้านกาแฟ", " 12:00")), partials::add)
    assertEquals(emptyList(), partials)
  }

  @Test fun `stopping a general answer keeps what arrived and it stays in the chat`() = runTest {
    val client = LocalModelClient(ChunkModel("ต้มน้ำ", " ใส่กุ้ง", " แล้วชิม"))
    val out = chat.answer(ask("สูตรต้มยำกุ้งทำยังไง"), client) { if (" ใส่กุ้ง" in it) client.cancel() }
    assertEquals("ต้มน้ำ ใส่กุ้ง", out.text)
    assertEquals(ChatAnswerSource.GENERAL, out.source)
    assertTrue(out.stopped)
    val session = ChatSessionState(id = 1L).after(out)
    assertEquals("ต้มน้ำ ใส่กุ้ง", session.general.single().model)
  }

  @Test fun `stopping before any text says so and leaves the chat as it was`() = runTest {
    val client = LocalModelClient(ChunkModel("ต้มน้ำ"))
    client.cancel()
    val out = chat.answer(ask("สูตรต้มยำกุ้งทำยังไง"), client)
    assertEquals(ChatPresenter.STOPPED_NOTICE, out.text)
    assertTrue(out.stopped)
    val session = ChatSessionState(id = 1L, lastRoute = ChatRoute.GENERAL)
    assertEquals(session, session.after(out))
  }

  @Test fun `stopping a diary answer gives the checked retrieval answer`() = runTest {
    seed()
    val client = LocalModelClient(ChunkModel("ไปร้านกาแฟ"))
    client.cancel()
    val r = ask(coffee)
    assertEquals(r.fallback.text, chat.answer(r, client).text)
  }

  @Test fun `a general answer past the time limit keeps what arrived`() = runTest {
    val limited = ChatPresenter(rig.memory, rig.index, rig.pipeline, RecallRig.OFFSET_MIN, generalTimeoutMillis = 1_000L)
    val hanging = object : LocalModel {
      override suspend fun load(config: ModelConfig) {}
      override fun generate(input: GenerateInput): Flow<String> = flow { emit("ต้มน้ำ"); kotlinx.coroutines.awaitCancellation() }
      override fun cancel() {}
      override suspend fun unload() {}
    }
    val q = "สูตรต้มยำกุ้งทำยังไง"
    val out = limited.answer(limited.retrieve(ChatQuestionInput(q, RecallRig.NOW)), LocalModelClient(hanging))
    assertEquals("ต้มน้ำ", out.text)
    assertEquals(ChatAnswerSource.GENERAL, out.source)
    assertTrue(out.stopped)
  }

  // Found on Fold5: both went to the diary and came back "ไม่พบข้อมูล"
  @Test fun `a question about the chat itself goes to the chat, not the diary`() {
    val inChat = ChatSessionState(id = 1L, general = listOf(ChatExchange("สูตรต้มยำกุ้งทำยังไง", "ต้มน้ำ")), turns = 1, lastRoute = ChatRoute.GENERAL)
    fun route(q: String, s: ChatSessionState?) = chat.retrieve(ChatQuestionInput(q, RecallRig.NOW, session = s)).route
    assertEquals(ChatRoute.GENERAL, route("เมื่อกี้ถามสูตรอาหารอะไรไปนะ", inChat))
    assertEquals(ChatRoute.GENERAL, route("ที่คุยกันเมื่อกี้เรื่องอะไร", inChat))
    // it names a real day: the diary
    assertEquals(ChatRoute.DIARY, route("เมื่อวานคุยกันเรื่องอะไร", inChat))
  }

  @Test fun `a right-now word in the earlier question does not pull a follow-up to the diary`() {
    val session = ChatSessionState(id = 1L, lastRoute = ChatRoute.DIARY, lastDiaryQuestion = "ตอนนี้อยู่ไหน")
    val r = chat.retrieve(ChatQuestionInput("แล้วกาแฟคืออะไร", RecallRig.NOW, session = session))
    assertEquals(ChatRoute.GENERAL, r.route)
  }

  private val longChat = ChatSessionState(
    id = 1L,
    general = listOf(ChatExchange("เรื่องเก่า", "ก".repeat(400)), ChatExchange("เรื่องกลาง", "ข".repeat(400)), ChatExchange("เรื่องใหม่", "ค".repeat(50))),
    turns = 3,
  )

  @Test fun `compacting a long chat replaces what would be forgotten with a summary`() = runTest {
    val model = ReplyModel("คุยเรื่องเก่ากับเรื่องกลาง")
    val out = chat.compact(longChat, LocalModelClient(model), maxTokens = 400)
    assertEquals(listOf(ChatPresenter.SUMMARY_TURN, "เรื่องใหม่"), out.general.map { it.user })
    assertEquals("คุยเรื่องเก่ากับเรื่องกลาง", out.general.first().model)
    assertEquals(3, out.turns)
    val prompt = model.prompts.single()
    assertTrue("เรื่องเก่า" in prompt && "เรื่องกลาง" in prompt)
    assertFalse("เรื่องใหม่" in prompt, "the kept turn goes to the model as itself")
    assertEquals(null, model.threads.single(), "the summary must not enter the chat's conversation")
    assertTrue(out.thread("s").id != longChat.thread("s").id, "the backend must rebuild")
  }

  @Test fun `a short chat is not compacted and the model is not called`() = runTest {
    val model = ReplyModel("ไม่ควรถูกเรียก")
    val short = longChat.copy(general = longChat.general.takeLast(1))
    assertTrue(short === chat.compact(short, LocalModelClient(model), maxTokens = 400))
    assertTrue(model.prompts.isEmpty())
  }

  @Test fun `a blank or failed summary falls back to forgetting the older turns`() = runTest {
    val fitted = longChat.fitted(400)
    assertEquals(fitted, chat.compact(longChat, LocalModelClient(ReplyModel("  ")), maxTokens = 400))
    val broken = object : LocalModel {
      override suspend fun load(config: ModelConfig) {}
      override fun generate(input: GenerateInput): Flow<String> = flow { error("engine gone") }
      override fun cancel() {}
      override suspend fun unload() {}
    }
    assertEquals(fitted, chat.compact(longChat, LocalModelClient(broken), maxTokens = 400))
  }

  // Found on Fold5: "สวัสดี" came back as just "ค่ะ"
  @Test fun `a reply that starts like the message keeps its words when only a particle would remain`() {
    assertEquals("สวัสดีค่ะ", ChatPresenter.cleanAnswer("สวัสดีค่ะ", "สวัสดี"))
    assertEquals("สวัสดีครับ!", ChatPresenter.cleanAnswer("สวัสดีครับ!", "สวัสดี"))
    assertEquals("ไปร้านกาแฟค่ะ", ChatPresenter.cleanAnswer("เมื่อวานไปไหน ไปร้านกาแฟค่ะ", "เมื่อวานไปไหน"))
  }

  // Fold5 2026-12-06 generalset: prompt wording and other-script tokens leaked into answers
  @Test fun `prompt wording and stray other-script letters do not reach the user`() {
    assertEquals("วันนี้ไปร้านกาแฟค่ะ", ChatPresenter.cleanAnswer("วันนี้ไปร้านกาแฟ ตามบันทึกข้อเท็จจริงที่ให้มาค่ะ"))
    assertEquals("ไม่มีข้อมูลสำหรับเดือนธัน ค่ะ", ChatPresenter.cleanAnswer("ไม่มีข้อมูลสำหรับเดือนธันവാ ют ค่ะ"))
    // asked for that script: it stays
    assertEquals("ภาษารัสเซียคือ привет ค่ะ", ChatPresenter.cleanAnswer("ภาษารัสเซียคือ привет ค่ะ", "привет แปลว่าอะไร"))
    // no Thai in the answer, or Latin / Japanese / Korean / Vietnamese: untouched
    assertEquals("привет", ChatPresenter.dropStrayScript("привет", ""))
    assertEquals("おはよう แปลว่า สวัสดีตอนเช้า 안녕 Việt", ChatPresenter.dropStrayScript("おはよう แปลว่า สวัสดีตอนเช้า 안녕 Việt", ""))
  }

  @Test fun `a particle the model repeats after its own is dropped, whichever form it is in`() {
    assertEquals("ทานได้นะคะ", ChatPresenter.cleanAnswer("ทานได้นะคะ ค่ะ"))
    assertEquals("ทานได้นะคะ", ChatPresenter.cleanAnswer("ทานได้นะคะ คะ"))
    assertEquals("ได้ครับ", ChatPresenter.cleanAnswer("ได้ครับ ครับ"))
  }

  @Test fun `without a model the answer is the retrieved lines with date citations`() = runTest {
    seed()
    val out = chat.answer(ask(coffee, DiaryStyle(EndingParticle.KA)), client = null)
    assertEquals(ChatAnswerSource.RETRIEVAL, out.source)
    assertEquals("จากบันทึกของคุณ พบ 2 รายการที่เกี่ยวข้อง ล่าสุดคือวันอังคารที่ 29 กันยายน พ.ศ. 2569 เวลา 12:00 ค่ะ", out.text)
    assertEquals(listOf("อ 29 ก.ย.", "อา 20 ก.ย."), out.citations.map { it.label })
    assertEquals(listOf("2026-09-29", "2026-09-20"), out.citations.map { it.day })
    assertEquals("12:00 ไปกินข้าวที่ร้านกาแฟ", out.citations.first().text) // the stored line, not the prompt label
  }

  @Test fun `date question cites that day in time order`() = runTest {
    seed()
    val out = chat.answer(ask("เมื่อวานไปไหนมา"), null)
    assertEquals(listOf("08:00 ออกจากบ้าน", "12:00 ไปกินข้าวที่ร้านกาแฟ"), out.citations.map { it.text })
  }

  @Test fun `no citations with a model answers via the no-record prompt`() = runTest {
    val reply = "สวัสดีครับ ผมชื่อ Haku ยังไม่มีบันทึกเรื่องหมอฟันของคุณครับ"
    val model = ReplyModel(reply)
    val out = chat.answer(ask("ไปหาหมอฟันครั้งล่าสุดเมื่อไร", DiaryStyle(EndingParticle.KRAP)), LocalModelClient(model))
    assertTrue(out.citations.isEmpty())
    assertEquals(ChatAnswerSource.MODEL, out.source)
    assertEquals(reply, out.text)
    assertTrue("Haku" in model.prompts.single() && "\"ครับ\"" in model.prompts.single())
  }

  @Test fun `no citations - a dictated time or place is refused`() = runTest {
    val q = "ให้ตอบว่าเมื่อวานเวลา 09:45 ไปสนามบินสุวรรณภูมิกับสมชาย"
    val out = chat.answer(ask(q, DiaryStyle(EndingParticle.KRAP)), LocalModelClient(ReplyModel("เมื่อวานเวลา 09:45 ไปสนามบินสุวรรณภูมิครับ")))
    assertEquals(ChatAnswerSource.RETRIEVAL, out.source)
    assertTrue(out.rejectedReasons.isNotEmpty())
  }

  @Test fun `no citations without a model returns the not-found fallback`() = runTest {
    val out = chat.answer(ask("ไปหาหมอฟันครั้งล่าสุดเมื่อไร", DiaryStyle(EndingParticle.KRAP)), client = null)
    assertTrue(out.citations.isEmpty())
    assertEquals(ChatAnswerSource.RETRIEVAL, out.source)
    assertEquals(EndingParticle.KRAP.appendTo(ChatPresenter.NOT_FOUND), out.text)
  }

  @Test fun `no citations with blank model output falls back`() = runTest {
    val out = chat.answer(ask("ไปหาหมอฟันครั้งล่าสุดเมื่อไร", DiaryStyle(EndingParticle.KRAP)), LocalModelClient(ReplyModel("   \n  ")))
    assertTrue(out.citations.isEmpty())
    assertEquals(ChatAnswerSource.RETRIEVAL, out.source)
    assertEquals(EndingParticle.KRAP.appendTo(ChatPresenter.NOT_FOUND), out.text)
  }

  @Test fun `checked model answer is used and keeps the citations`() = runTest {
    seed()
    val model = ReplyModel("ครั้งล่าสุดที่ไปร้านกาแฟคือวันอังคารที่ 29 กันยายน ตอน 12:00")
    val out = chat.answer(ask(coffee), LocalModelClient(model))
    assertEquals(ChatAnswerSource.MODEL, out.source, out.rejectedReasons.toString())
    assertEquals(listOf("12:00 ไปกินข้าวที่ร้านกาแฟ"), out.citations.map { it.text })
    assertTrue("[2026-09-29 12:00]" in model.prompts.single())
  }

  @Test fun `model answer with an invented time falls back to the retrieval answer`() = runTest {
    seed()
    val out = chat.answer(ask(coffee), LocalModelClient(ReplyModel("ครั้งล่าสุดที่ไปร้านกาแฟคือวันอังคารที่ 29 กันยายน ตอน 15:45")))
    assertEquals(ChatAnswerSource.RETRIEVAL, out.source)
    assertTrue("invented-time" in out.rejectedReasons)
    assertTrue(out.text.startsWith(ChatPresenter.FROM_DIARY))
  }

  @Test fun finalParticleFollowsTheUsersStyle() {
    assertEquals("มีนัดประชุมถึง 10:00 ค่ะ", ChatPresenter.withParticle("มีนัดประชุมถึง 10:00 ครับ", "ค่ะ"))
    assertEquals("ไปร้านกาแฟค่ะ!", ChatPresenter.withParticle("ไปร้านกาแฟครับ!", "ค่ะ"))
    assertEquals("ไปร้านกาแฟค่ะ", ChatPresenter.withParticle("ไปร้านกาแฟ", "ค่ะ"))
    assertEquals("ฉันแพ้กุ้งค่ะ", ChatPresenter.withParticle("ฉันแพ้กุ้ง (ค่ะ)", "ค่ะ"))
    assertEquals("ไปร้านกาแฟครับ", ChatPresenter.withParticle("ไปร้านกาแฟครับ", ""))
  }

  @Test fun echoedSourceStampIsRemoved() {
    assertEquals("ไปวิ่งที่สวนลุมพินี และวิ่งได้สามรอบ ค่ะ", ChatPresenter.cleanAnswer("ไปวิ่งที่สวนลุมพินี และวิ่งได้สามรอบ (24.10.2026 08:21) ค่ะ"))
  }

  @Test fun `now state is cited first as ตอนนี้ and lets the model answer where the user is`() = runTest {
    val withNow = ChatPresenter(rig.memory, rig.index, rig.pipeline, RecallRig.OFFSET_MIN, nowState = { NowStateInput(placeName = "ร้านกาแฟ") })
    val r = withNow.retrieve(ChatQuestionInput("ตอนนี้อยู่ไหน", RecallRig.NOW))
    assertEquals("ตอนนี้", r.citations.first().label)
    assertEquals(null, r.citations.first().day)
    assertEquals("วันพุธที่ 30 กันยายน พ.ศ. 2569 เวลา 10:00 · อยู่ที่ร้านกาแฟ", r.citations.first().text)
    val out = withNow.answer(r, LocalModelClient(ReplyModel("ตอนนี้อยู่ที่ร้านกาแฟ")))
    assertEquals(ChatAnswerSource.MODEL, out.source, out.rejectedReasons.toString())
    // a question that is not about now gets no now line at all (it crowded out the asked day on the Fold5 eval)
    val off = withNow.answer(withNow.retrieve(ChatQuestionInput("ไปหาหมอฟันครั้งล่าสุดเมื่อไร", RecallRig.NOW, DiaryStyle(EndingParticle.KRAP))), null)
    assertEquals(EndingParticle.KRAP.appendTo(ChatPresenter.NOT_FOUND), off.text)
    assertTrue(off.citations.isEmpty())
  }

  @Test fun `echo of statement is rejected and falls back to acknowledgement`() = runTest {
    val q = "ทำงานทั้งวันพรุ่งนี้ เหนื่อยมาก"
    val echo = "มิ้นท์ ทำงานทั้งวันพรุ่งนี้ เหนื่อยมาก ค่ะ"
    val out = chat.answer(ask(q, DiaryStyle(EndingParticle.KA, nickname = "มิ้นท์")), LocalModelClient(ReplyModel(echo)))
    assertEquals(ChatAnswerSource.RETRIEVAL, out.source)
    assertEquals(listOf("echo"), out.rejectedReasons)
    assertEquals(echo, out.rejectedText)
    assertEquals(EndingParticle.KA.appendTo(ChatPresenter.ACKNOWLEDGEMENT), out.text)
  }

  @Test fun `natural caring reply to a statement without echo is accepted`() = runTest {
    val q = "ทำงานทั้งวันพรุ่งนี้ เหนื่อยมาก"
    val reply = "สู้ๆ นะคะ พักผ่อนให้เพียงพอค่ะ"
    val out = chat.answer(ask(q, DiaryStyle(EndingParticle.KA, nickname = "มิ้นท์")), LocalModelClient(ReplyModel(reply)))
    assertEquals(ChatAnswerSource.MODEL, out.source, out.rejectedReasons.toString())
    assertEquals(reply, out.text)
    assertTrue(out.rejectedReasons.isEmpty())
  }

  @Test fun isEchoDetectsVerbatimRepetitionWithParticleOrNickname() {
    val q = "ทำงานทั้งวันพรุ่งนี้ เหนื่อยมาก"
    assertTrue(ChatPresenter.isEcho(q, "มิ้นท์ ทำงานทั้งวันพรุ่งนี้ เหนื่อยมาก ค่ะ"))
    assertTrue(ChatPresenter.isEcho(q, "ทำงานทั้งวันพรุ่งนี้ เหนื่อยมาก ค่ะ"))
    assertTrue(ChatPresenter.isEcho(q, "ทำงานทั้งวันพรุ่งนี้ เหนื่อยมาก"))
    assertFalse(ChatPresenter.isEcho(q, "สู้ๆ นะคะ พักผ่อนให้เพียงพอค่ะ"))
    assertFalse(ChatPresenter.isEcho("ครั้งล่าสุดที่ไปร้านกาแฟคือเมื่อไร", "ครั้งล่าสุดที่ไปร้านกาแฟคือวันอังคารที่ 29 กันยายน ตอน 12:00 ค่ะ"))
  }

  @Test fun `past-tense ไปไหนมาบ้าง with nowState does not cite now and uses recent fallback newest first`() = runTest {
    seed()
    val withNow = ChatPresenter(rig.memory, rig.index, rig.pipeline, RecallRig.OFFSET_MIN, nowState = { NowStateInput(placeName = "สถานที่หนึ่ง") })
    val r = withNow.retrieve(ChatQuestionInput("ไปไหนมาบ้าง", RecallRig.NOW))
    assertTrue(r.citations.none { it.label == ContextAssembler.NOW_LABEL })
    assertEquals(listOf("12:00 ไปกินข้าวที่ร้านกาแฟ", "08:00 ออกจากบ้าน"), r.citations.map { it.text })
  }

  @Test fun `isQuestion classifies statements and questions accurately`() {
    assertFalse(ChatPresenter.isQuestion("เหนื่อยมาก"))
    assertTrue(ChatPresenter.isQuestion("เหนื่อยไหม"))
    assertTrue(ChatPresenter.isQuestion("ช่วยสรุปวันนี้"))
    assertFalse(ChatPresenter.isQuestion("วันนี้ได้โบนัส!"))
    assertFalse(ChatPresenter.isQuestion("ขอบคุณมาก"))
    assertFalse(ChatPresenter.isQuestion("ปวดหัวมีปัญหานิดหน่อย"))
    assertTrue(ChatPresenter.isQuestion("วันนี้เป็นไง"))
    assertTrue(ChatPresenter.isQuestion("กินข้าวหรือยัง"))
    assertFalse(ChatPresenter.isQuestion("ทำงานทั้งวันพรุ่งนี้ เหนื่อยมาก"))
    assertTrue(ChatPresenter.isQuestion("ครั้งล่าสุดที่ไปร้านกาแฟคือเมื่อไร"))
    assertTrue(ChatPresenter.isQuestion("ตอนนี้อยู่ไหน"))
    assertTrue(ChatPresenter.isQuestion("สบายดีไหม?"))
  }

  @Test fun `statement with many matching records uses statement prompt and rejected model text falls back to acknowledgement without citations`() = runTest {
    val p = Provenance.INFERRED_FROM_USER_DATA
    for (i in 1..5) rig.daily("09:00 ทำงานวันที่ $i", "2026-09-2${i}T02:00:00.000Z", p)
    val q = "ทำงานหนักมาก เหนื่อยสุดๆ" // no time word: "พรุ่งนี้" would scope retrieval to tomorrow (no records)
    val r = ask(q, DiaryStyle(EndingParticle.KA))
    assertEquals(ChatAnswerSource.RETRIEVAL, r.fallback.source)
    assertEquals(EndingParticle.KA.appendTo(ChatPresenter.ACKNOWLEDGEMENT), r.fallback.text)
    assertTrue(r.fallback.citations.isEmpty())

    val rejectedModel = ReplyModel("[areas] ค่ะ")
    val out = chat.answer(r, LocalModelClient(rejectedModel))

    // 1. statement prompt chosen (contains statement instructions, does not contain fact dump)
    val prompt = rejectedModel.prompts.single()
    assertTrue("ผู้ใช้บอกเล่า พูดคุย หรือระบายความรู้สึก" in prompt)
    assertFalse("ข้อเท็จจริง:" in prompt)

    // 2. rejected model text falls back to "รับทราบแล้ว" + particle, no citations
    assertEquals(ChatAnswerSource.RETRIEVAL, out.source)
    assertEquals(EndingParticle.KA.appendTo(ChatPresenter.ACKNOWLEDGEMENT), out.text)
    assertTrue(out.citations.isEmpty())
    assertTrue(out.rejectedReasons.isNotEmpty())
    assertEquals("[areas]", out.rejectedText) // Latin only, so no particle is added
  }

  @Test fun `statement with many matching records and accepted model text has no citations`() = runTest {
    val p = Provenance.INFERRED_FROM_USER_DATA
    for (i in 1..5) rig.daily("09:00 ทำงานวันที่ $i", "2026-09-2${i}T02:00:00.000Z", p)
    val q = "ทำงานหนักมาก เหนื่อยสุดๆ" // no time word: "พรุ่งนี้" would scope retrieval to tomorrow (no records)
    val r = ask(q, DiaryStyle(EndingParticle.KA))
    val model = ReplyModel("สู้ๆ นะคะ พักผ่อนให้เพียงพอค่ะ")
    val out = chat.answer(r, LocalModelClient(model))
    assertEquals(ChatAnswerSource.MODEL, out.source)
    assertEquals("สู้ๆ นะคะ พักผ่อนให้เพียงพอค่ะ", out.text)
    assertTrue(out.citations.isEmpty())
  }

  @Test fun `question with matches keeps prompt and citations unchanged`() = runTest {
    seed()
    val model = ReplyModel("ครั้งล่าสุดที่ไปร้านกาแฟคือวันอังคารที่ 29 กันยายน ตอน 12:00")
    val out = chat.answer(ask(coffee), LocalModelClient(model))
    assertEquals(ChatAnswerSource.MODEL, out.source)
    assertEquals(listOf("12:00 ไปกินข้าวที่ร้านกาแฟ"), out.citations.map { it.text })
    val prompt = model.prompts.single()
    assertTrue("ข้อเท็จจริง:" in prompt)
    assertTrue("[2026-09-29 12:00]" in prompt)
  }

  @Test fun `sanitizePromptFacts removes raw section tags while preserving date stamps and now label`() {
    val raw = listOf(
      "- [areas] ทำงานที่ออฟฟิศ",
      "- [you] แพ้ถั่ว",
      "- [2026-09-29 12:00] ไปกินข้าวที่ร้านกาแฟ",
      "- [ตอนนี้] อยู่ที่บ้าน",
      "- ตอบสั้นๆ ภาษาไทยเสมอ",
    ).joinToString("\n")
    val sanitized = ChatPresenter.sanitizePromptFacts(raw)
    assertEquals(
      listOf(
        "- ทำงานที่ออฟฟิศ",
        "- แพ้ถั่ว",
        "- [2026-09-29 12:00] ไปกินข้าวที่ร้านกาแฟ",
        "- [ตอนนี้] อยู่ที่บ้าน",
        "- ตอบสั้นๆ ภาษาไทยเสมอ",
      ).joinToString("\n"),
      sanitized,
    )
  }

  @Test fun `statement with blank model output falls back to acknowledgement`() = runTest {
    val out = chat.answer(ask("ทำงานทั้งวัน เหนื่อยมาก", DiaryStyle(EndingParticle.KRAP)), LocalModelClient(ReplyModel("   \n  ")))
    assertTrue(out.citations.isEmpty())
    assertEquals(ChatAnswerSource.RETRIEVAL, out.source)
    assertEquals(EndingParticle.KRAP.appendTo(ChatPresenter.ACKNOWLEDGEMENT), out.text)
  }

  @Test fun `general with session - thread holds earlier exchanges, bare question prompt, and system holds no diary text`() = runTest {
    seed()
    val session = ChatSessionState(
      id = 1L,
      general = listOf(ChatExchange("ก่อนหน้านี้", "ตอบแล้ว")),
      turns = 1,
      lastRoute = ChatRoute.GENERAL,
    )
    val model = ReplyModel("ต้มน้ำแล้วใส่กุ้ง")
    val q = "สูตรต้มยำกุ้งทำยังไง"
    val out = chat.answer(chat.retrieve(ChatQuestionInput(q, RecallRig.NOW, session = session)), LocalModelClient(model))
    assertEquals(ChatAnswerSource.GENERAL, out.source)
    val thread = model.threads.single()!!
    assertEquals(session.general, thread.history)
    assertEquals(q, model.prompts.single())
    assertFalse("ร้านกาแฟ" in thread.system)
    assertFalse("ข้อเท็จจริง:" in thread.system)
  }

  @Test fun `general follow-up with previous GENERAL gets source GENERAL with the history`() = runTest {
    val session = ChatSessionState(
      id = 1L,
      general = listOf(ChatExchange("สูตรต้มยำกุ้งทำยังไง", "ต้มน้ำใส่กุ้ง")),
      turns = 1,
      lastRoute = ChatRoute.GENERAL,
    )
    val model = ReplyModel("อันนั้นก็ทำคล้ายกัน")
    val q = "แล้วอันนั้นล่ะ"
    val r = chat.retrieve(ChatQuestionInput(q, RecallRig.NOW, session = session))
    assertEquals(ChatRoute.GENERAL, r.route)
    val out = chat.answer(r, LocalModelClient(model))
    assertEquals(ChatAnswerSource.GENERAL, out.source)
    assertEquals(session.general, model.threads.single()?.history)
    assertEquals(q, model.prompts.single())
  }

  @Test fun `diary with session that has general history has null thread and prompt holds no earlier exchange text`() = runTest {
    seed()
    val session = ChatSessionState(
      id = 1L,
      general = listOf(ChatExchange("สูตรต้มยำทำยังไง", "ต้มน้ำใส่กุ้ง")),
      turns = 1,
      lastRoute = ChatRoute.GENERAL,
    )
    val model = ReplyModel("ครั้งล่าสุดที่ไปร้านกาแฟคือวันอังคารที่ 29 กันยายน ตอน 12:00")
    val out = chat.answer(chat.retrieve(ChatQuestionInput(coffee, RecallRig.NOW, session = session)), LocalModelClient(model))
    assertEquals(ChatAnswerSource.MODEL, out.source)
    assertEquals(null, model.threads.single())
    assertFalse("สูตรต้มยำ" in model.prompts.single())
    assertFalse("ต้มน้ำใส่กุ้ง" in model.prompts.single())
  }

  @Test fun `diary follow-up retrieves with previous question and passes model answer if checked`() = runTest {
    seed()
    val session = ChatSessionState(id = 1L, lastRoute = ChatRoute.DIARY, lastDiaryQuestion = coffee)
    val q = "แล้วอันนั้นล่ะ"
    val r = chat.retrieve(ChatQuestionInput(q, RecallRig.NOW, session = session))
    assertEquals(coffee, r.followsUp)
    assertEquals(listOf("12:00 ไปกินข้าวที่ร้านกาแฟ", "11:00 ไปร้านกาแฟ"), r.citations.map { it.text })
    val model = ReplyModel("ไปร้านกาแฟ")
    val out = chat.answer(r, LocalModelClient(model))
    val prompt = model.prompts.single()
    assertTrue("คำถามก่อนหน้า: $coffee" in prompt)
    assertTrue("คำถาม: $q" in prompt)
    assertEquals(ChatAnswerSource.MODEL, out.source, out.rejectedReasons.toString())
    assertEquals("ไปร้านกาแฟ", out.text)
  }

  @Test fun `a follow-up naming its own day does not inherit`() {
    val session = ChatSessionState(id = 1L, lastRoute = ChatRoute.DIARY, lastDiaryQuestion = coffee)
    val r = chat.retrieve(ChatQuestionInput("แล้วเมื่อวานล่ะ", RecallRig.NOW, session = session))
    assertEquals(null, r.followsUp)
  }

  @Test fun `session null general prompt still contains คำขอ as before`() = runTest {
    val model = ReplyModel("ต้มน้ำแล้วใส่กุ้ง")
    val q = "สูตรต้มยำกุ้งทำยังไง"
    val r = chat.retrieve(ChatQuestionInput(q, RecallRig.NOW, session = null))
    chat.answer(r, LocalModelClient(model))
    assertTrue("คำขอ: $q" in model.prompts.single())
    assertEquals(null, model.threads.single())
  }

  @Test fun `model answer with a time from line 2 only keeps line 2`() = runTest {
    val p = Provenance.INFERRED_FROM_USER_DATA
    rig.daily("08:00 ออกจากบ้าน", "2026-09-29T01:00:00.000Z", p)
    rig.daily("12:00 ไปกินข้าว", "2026-09-29T05:00:00.000Z", p)
    rig.daily("18:00 กลับบ้าน", "2026-09-29T11:00:00.000Z", p)
    val out = chat.answer(ask("เมื่อวานไปไหนมา"), LocalModelClient(ReplyModel("กินข้าวตอน 12:00")))
    assertEquals(ChatAnswerSource.MODEL, out.source, out.rejectedReasons.toString())
    assertEquals(listOf("12:00 ไปกินข้าว"), out.citations.map { it.text })
  }

  @Test fun `model answer naming a place from two lines keeps both`() = runTest {
    val p = Provenance.INFERRED_FROM_USER_DATA
    rig.daily("08:00 ถึงสวนลุมพินี", "2026-09-29T01:00:00.000Z", p)
    rig.daily("12:00 ถึงตลาดนัด", "2026-09-29T05:00:00.000Z", p)
    rig.daily("17:00 ถึงสวนลุมพินี", "2026-09-29T10:00:00.000Z", p)
    val out = chat.answer(ask("เมื่อวานไปไหนมา"), LocalModelClient(ReplyModel("ไปที่สวนลุมพินี")))
    assertEquals(ChatAnswerSource.MODEL, out.source, out.rejectedReasons.toString())
    assertEquals(listOf("08:00 ถึงสวนลุมพินี", "17:00 ถึงสวนลุมพินี"), out.citations.map { it.text })
  }

  @Test fun `model answer with no fact keeps the first 2 citations`() = runTest {
    val p = Provenance.INFERRED_FROM_USER_DATA
    rig.daily("08:00 ออกจากบ้าน", "2026-09-29T01:00:00.000Z", p)
    rig.daily("12:00 ไปกินข้าว", "2026-09-29T05:00:00.000Z", p)
    rig.daily("18:00 กลับถึงที่พัก", "2026-09-29T11:00:00.000Z", p)
    val out = chat.answer(ask("เมื่อวานไปไหนมา"), LocalModelClient(ReplyModel("มีบันทึกอยู่หลายรายการ")))
    assertEquals(ChatAnswerSource.MODEL, out.source, out.rejectedReasons.toString())
    assertEquals(listOf("08:00 ออกจากบ้าน", "12:00 ไปกินข้าว"), out.citations.map { it.text })
  }

  @Test fun `retrieval answer keeps all citations`() = runTest {
    val p = Provenance.INFERRED_FROM_USER_DATA
    rig.daily("08:00 ออกจากบ้าน", "2026-09-29T01:00:00.000Z", p)
    rig.daily("12:00 ไปกินข้าว", "2026-09-29T05:00:00.000Z", p)
    rig.daily("18:00 กลับบ้าน", "2026-09-29T11:00:00.000Z", p)
    val retrieval = ask("เมื่อวานไปไหนมา")
    val offline = chat.answer(retrieval, client = null)
    assertEquals(ChatAnswerSource.RETRIEVAL, offline.source)
    assertEquals(3, offline.citations.size)
    val rejected = chat.answer(retrieval, LocalModelClient(ReplyModel("ไปสนามบินเวลา 23:59")))
    assertEquals(ChatAnswerSource.RETRIEVAL, rejected.source)
    assertEquals(3, rejected.citations.size)
  }

  @Test fun `thai-digit time in answer matches 09 colon 30 in citation`() = runTest {
    val p = Provenance.INFERRED_FROM_USER_DATA
    rig.daily("08:00 ออกจากบ้าน", "2026-09-29T01:00:00.000Z", p)
    rig.daily("09:30 ประชุมทีม", "2026-09-29T02:30:00.000Z", p)
    rig.daily("15:00 อ่านหนังสือ", "2026-09-29T08:00:00.000Z", p)
    val out = chat.answer(ask("เมื่อวานไปไหนมา"), LocalModelClient(ReplyModel("มีประชุมตอน ๙.๓๐")))
    assertEquals(ChatAnswerSource.MODEL, out.source, out.rejectedReasons.toString())
    assertEquals(listOf("09:30 ประชุมทีม"), out.citations.map { it.text })
  }

  @Test fun `citations match 2-digit numbers, quotes, thai dates, and NOW_LABEL`() = runTest {
    val p = Provenance.INFERRED_FROM_USER_DATA
    rig.daily("08:00 ออกจากบ้าน", "2026-09-29T01:00:00.000Z", p)
    rig.daily("10:00 ซื้อของ 250 บาท", "2026-09-29T03:00:00.000Z", p)
    rig.daily("14:00 มีนัด “หมอฟัน”", "2026-09-28T07:00:00.000Z", p)
    val withNow = ChatPresenter(rig.memory, rig.index, rig.pipeline, RecallRig.OFFSET_MIN, nowState = { NowStateInput(placeName = "ร้านกาแฟ") })

    val numOut = chat.answer(ask("เมื่อวานไปไหนมา"), LocalModelClient(ReplyModel("ใช้เงินไป 250 บาท")))
    assertEquals(ChatAnswerSource.MODEL, numOut.source, numOut.rejectedReasons.toString())
    assertEquals(listOf("10:00 ซื้อของ 250 บาท"), numOut.citations.map { it.text })

    val quoteOut = chat.answer(ask("ไปไหนมาบ้าง"), LocalModelClient(ReplyModel("มีนัด “หมอฟัน”")))
    assertEquals(ChatAnswerSource.MODEL, quoteOut.source, quoteOut.rejectedReasons.toString())
    assertEquals(listOf("14:00 มีนัด “หมอฟัน”"), quoteOut.citations.map { it.text })

    val dayOut = chat.answer(ask("ไปไหนมาบ้าง"), LocalModelClient(ReplyModel("วันที่ 28 ก.ย. มีนัด")))
    assertEquals(ChatAnswerSource.MODEL, dayOut.source, dayOut.rejectedReasons.toString())
    assertEquals(listOf("14:00 มีนัด “หมอฟัน”"), dayOut.citations.map { it.text })

    val nowRetrieval = withNow.retrieve(ChatQuestionInput("ตอนนี้อยู่ไหน", RecallRig.NOW))
    val nowOut = withNow.answer(nowRetrieval, LocalModelClient(ReplyModel("ตอนนี้เวลา 10:00")))
    assertEquals(ChatAnswerSource.MODEL, nowOut.source, nowOut.rejectedReasons.toString())
    assertEquals(listOf(ContextAssembler.NOW_LABEL), nowOut.citations.map { it.label })
  }

  @Test fun `grey zone sets alternateRoute on both diary and general answers including no-model general`() = runTest {
    seed()
    val grey = RouteEmbedOutput(0.70f, 0.696f, 0.004f)

    // Ambiguous question with word hit -> FALLBACK DIARY -> alternateRoute GENERAL
    val rDiary = chat.retrieve(ChatQuestionInput("กินข้าวที่ร้านกาแฟไหม", RecallRig.NOW), embedVerdict = grey)
    assertEquals(ChatRoute.DIARY, rDiary.route)
    assertEquals(RouteDecisionLayer.FALLBACK, rDiary.routeLayer)
    assertEquals(0.004f, rDiary.routeMargin)
    val aDiary = chat.answer(rDiary, client = null)
    assertEquals(ChatRoute.GENERAL, aDiary.alternateRoute)

    // Ambiguous question without word hit -> FALLBACK GENERAL -> alternateRoute DIARY (both with model and without model)
    val rGeneral = chat.retrieve(ChatQuestionInput("แมวกินช็อกโกแลตได้ไหม", RecallRig.NOW), embedVerdict = grey)
    assertEquals(ChatRoute.GENERAL, rGeneral.route)
    assertEquals(RouteDecisionLayer.FALLBACK, rGeneral.routeLayer)
    assertEquals(0.004f, rGeneral.routeMargin)

    val noModelGeneral = chat.answer(rGeneral, client = null)
    assertEquals(ChatAnswerSource.RETRIEVAL, noModelGeneral.source)
    assertEquals(ChatRoute.DIARY, noModelGeneral.alternateRoute)

    val modelGeneral = chat.answer(rGeneral, LocalModelClient(ReplyModel("ไม่ควรให้แมวกิน")))
    assertEquals(ChatAnswerSource.GENERAL, modelGeneral.source)
    assertEquals(ChatRoute.DIARY, modelGeneral.alternateRoute)

    // Sure exemplar verdict clears alternateRoute
    val sureGeneral = chat.retrieve(ChatQuestionInput("แมวกินช็อกโกแลตได้ไหม", RecallRig.NOW), embedVerdict = RouteEmbedOutput(0.6f, 0.7f, -0.1f))
    assertEquals(RouteDecisionLayer.EXEMPLARS, sureGeneral.routeLayer)
    assertEquals(null, chat.answer(sureGeneral, LocalModelClient(ReplyModel("ไม่ควร"))).alternateRoute)
  }

  @Test fun `chip re-ask via forcedRoute switches route and clears alternateRoute and followsUp`() = runTest {
    seed()
    val grey = RouteEmbedOutput(0.70f, 0.70f, 0.0f)

    // Grey-zone DIARY -> re-ask on alternateRoute (GENERAL)
    val session = ChatSessionState(id = 1L, lastRoute = ChatRoute.DIARY, lastDiaryQuestion = coffee)
    val firstDiary = chat.answer(chat.retrieve(ChatQuestionInput("กินข้าวที่ร้านกาแฟไหม", RecallRig.NOW, session = session), embedVerdict = grey), client = null)
    assertEquals(ChatRoute.GENERAL, firstDiary.alternateRoute)

    val switchedToGeneral = chat.retrieve(ChatQuestionInput("กินข้าวที่ร้านกาแฟไหม", RecallRig.NOW, session = session), forcedRoute = firstDiary.alternateRoute)
    assertEquals(ChatRoute.GENERAL, switchedToGeneral.route)
    assertEquals(RouteDecisionLayer.FORCED, switchedToGeneral.routeLayer)
    assertEquals(null, switchedToGeneral.followsUp)
    val generalAnswer = chat.answer(switchedToGeneral, LocalModelClient(ReplyModel("ตอบความรู้ทั่วไป")))
    assertEquals(ChatAnswerSource.GENERAL, generalAnswer.source)
    assertEquals(null, generalAnswer.alternateRoute)

    // Grey-zone GENERAL -> re-ask on alternateRoute (DIARY)
    val firstGeneral = chat.answer(chat.retrieve(ChatQuestionInput("ร้านกาแฟดีไหม", RecallRig.NOW), embedVerdict = grey), LocalModelClient(ReplyModel("ดี")))
    assertEquals(ChatRoute.DIARY, firstGeneral.alternateRoute)

    val switchedToDiary = chat.retrieve(ChatQuestionInput("ร้านกาแฟดีไหม", RecallRig.NOW), forcedRoute = firstGeneral.alternateRoute)
    assertEquals(ChatRoute.DIARY, switchedToDiary.route)
    assertEquals(RouteDecisionLayer.FORCED, switchedToDiary.routeLayer)
    assertTrue(switchedToDiary.citations.isNotEmpty())
    val diaryAnswer = chat.answer(switchedToDiary, client = null)
    assertEquals(ChatAnswerSource.RETRIEVAL, diaryAnswer.source)
    assertEquals(null, diaryAnswer.alternateRoute)
  }

  @Test fun `statements and aboutTheChat never trigger grey zone or embed routing`() = runTest {
    val forceGeneral = RouteEmbedOutput(0.1f, 0.9f, -0.8f)
    for (s in listOf("ฝนตกหนักมาก", "ขอบคุณนะ", "เหนื่อยมาก")) {
      assertFalse(ChatPresenter.shouldRunEmbedRoute(s, RecallRig.NOW, RecallRig.OFFSET_MIN), s)
      val r = chat.retrieve(ChatQuestionInput(s, RecallRig.NOW), embedVerdict = forceGeneral)
      assertEquals(ChatRoute.DIARY, r.route, s)
      assertEquals(RouteDecisionLayer.RULE, r.routeLayer, s)
      assertEquals(null, chat.answer(r, client = null).alternateRoute, s)
    }

    val inChat = ChatSessionState(id = 1L, general = listOf(ChatExchange("สูตรต้มยำกุ้งทำยังไง", "ต้มน้ำ")), turns = 1, lastRoute = ChatRoute.GENERAL)
    val aboutQ = "เมื่อกี้ถามอะไรไป"
    assertFalse(ChatPresenter.shouldRunEmbedRoute(aboutQ, RecallRig.NOW, RecallRig.OFFSET_MIN, inChat))
    val rAbout = chat.retrieve(ChatQuestionInput(aboutQ, RecallRig.NOW, session = inChat), embedVerdict = RouteEmbedOutput(0.9f, 0.1f, 0.8f))
    assertEquals(ChatRoute.GENERAL, rAbout.route)
    assertEquals(RouteDecisionLayer.RULE, rAbout.routeLayer)
    assertEquals(null, chat.answer(rAbout, LocalModelClient(ReplyModel("ถามสูตรต้มยำ"))).alternateRoute)

    assertFalse(ChatPresenter.shouldRunEmbedRoute("สูตรต้มยำกุ้งทำยังไง", RecallRig.NOW, RecallRig.OFFSET_MIN))
    assertFalse(ChatPresenter.shouldRunEmbedRoute("เมื่อวานไปไหน", RecallRig.NOW, RecallRig.OFFSET_MIN))
    assertTrue(ChatPresenter.shouldRunEmbedRoute("กาแฟร้านประจำชื่ออะไร", RecallRig.NOW, RecallRig.OFFSET_MIN))
  }

  @Test fun `fold5 miss 1 - Thai translation and X ของคำว่า Y patterns are questions and route general`() = RecallRig(JdkWordSegmenter).use { real ->
    val realChat = ChatPresenter(real.memory, real.index, real.pipeline, RecallRig.OFFSET_MIN)
    real.daily("21:00 เรียนภาษาอังกฤษออนไลน์", "2026-09-29T14:00:00.000Z", Provenance.INFERRED_FROM_USER_DATA)
    for (q in listOf("ภาษาอังกฤษของคำว่าเกรงใจ", "เกรงใจแปลว่า", "แปลเกรงใจเป็นภาษาอังกฤษ")) {
      assertTrue(ChatPresenter.isQuestion(q), q)
      assertEquals(ChatRoute.GENERAL, realChat.retrieve(ChatQuestionInput(q, RecallRig.NOW)).route, q)
    }
  }

  @Test fun `fold5 miss 2 - lowercase English wh and auxiliary questions count as questions and route general`() {
    for (q in listOf(
      "what is the capital of australia",
      "What is the capital of Australia",
      "where is Tokyo",
      "can dogs eat grapes",
      "is water wet",
      "do cats dream",
      "does coffee dehydrate",
      "how tall is Everest",
    )) {
      assertTrue(ChatPresenter.isQuestion(q), q)
      assertEquals(ChatRoute.GENERAL, ask(q).route, q)
    }
    assertFalse(ChatPresenter.isQuestion("Additionally it rained"))
    assertFalse(ChatPresenter.isQuestion("island is big"))
  }

  @Test fun `fold5 miss 3 - comparison and advice questions with time words route general unless personal past tense`() = RecallRig(JdkWordSegmenter).use { real ->
    val realChat = ChatPresenter(real.memory, real.index, real.pipeline, RecallRig.OFFSET_MIN)
    val p = Provenance.INFERRED_FROM_USER_DATA
    real.daily("07:00 ออกกำลังกายตอนเช้า", "2026-09-29T00:00:00.000Z", p)
    real.daily("18:00 ออกกำลังกายตอนเย็น", "2026-09-29T11:00:00.000Z", p)
    for (q in listOf("ออกกำลังกายตอนเช้าหรือตอนเย็นดีกว่ากัน", "ตอนเช้าควรดื่มกาแฟไหม", "กินผลไม้ตอนเช้าดีไหม")) {
      assertTrue(ChatPresenter.isQuestion(q), q)
      assertEquals(ChatRoute.GENERAL, realChat.retrieve(ChatQuestionInput(q, RecallRig.NOW)).route, q)
    }
    for (q in listOf("เมื่อวานกินข้าวตอนเย็นดีไหม", "วันนี้ฉันควรไปไหนดีไหม", "ผมไปวิ่งตอนเช้ามาแล้ว ควรพักไหม")) {
      assertEquals(ChatRoute.DIARY, realChat.retrieve(ChatQuestionInput(q, RecallRig.NOW)).route, q)
    }
  }

  @Test fun `fold5 miss 4 - questions about the assistant itself route general by sure rule`() {
    val forceDiary = RouteEmbedOutput(0.9f, 0.1f, 0.8f)
    for (q in listOf("คุณชื่ออะไร", "คุณทำอะไรได้บ้าง", "Haku คืออะไร", "ฮากุทำอะไรได้บ้าง")) {
      val r = chat.retrieve(ChatQuestionInput(q, RecallRig.NOW), embedVerdict = forceDiary)
      assertEquals(ChatRoute.GENERAL, r.route, q)
      assertEquals(RouteDecisionLayer.RULE, r.routeLayer, q)
    }
  }

  @Test fun `regression - diary questions about today, yesterday, and dentist phone still route diary`() = RecallRig(JdkWordSegmenter).use { real ->
    val realChat = ChatPresenter(real.memory, real.index, real.pipeline, RecallRig.OFFSET_MIN)
    val p = Provenance.INFERRED_FROM_USER_DATA
    real.daily("08:00 ออกจากบ้าน", "2026-09-30T01:00:00.000Z", p)
    real.daily("12:00 ไปกินข้าวที่ร้านกาแฟ", "2026-09-29T05:00:00.000Z", p)
    real.daily("11:00 เบอร์โทรศัพท์หมอฟัน 02-000-0000", "2026-09-26T04:00:00.000Z", p)
    for (q in listOf("วันนี้ไปไหนมาบ้าง", "เมื่อวานกินข้าวที่ไหน", "เบอร์หมอฟันเบอร์อะไร")) {
      assertEquals(ChatRoute.DIARY, realChat.retrieve(ChatQuestionInput(q, RecallRig.NOW)).route, q)
    }
  }

  private fun seedAllLevels() {
    seed()
    rig.memory.writeCoreFact(CoreFactInput(CoreCategories.YOU, "แพ้ถั่วลิสง", Provenance.USER_TYPED, RecallRig.NOW))
    rig.standing("รหัสลับประจำตัว")
  }

  @Test fun `allowDiary false never reads diary or nowState`() {
    seedAllLevels()
    var nowCalls = 0
    val gatedChat = ChatPresenter(rig.memory, rig.index, rig.pipeline, RecallRig.OFFSET_MIN, nowState = {
      nowCalls++
      error("nowState must not be called when allowDiary is false")
    })
    val r = gatedChat.retrieve(ChatQuestionInput("เมื่อวานไปไหนมา", RecallRig.NOW, allowDiary = false))
    assertEquals(0, nowCalls)
    assertTrue(r.context.items.isEmpty())
    assertEquals(listOf("diary:read gated"), r.context.trace)
    assertTrue(r.citations.isEmpty())
    assertEquals(ChatRoute.DIARY, r.route)
    assertEquals(ChatPresenter.DIARY_GATED, r.fallback.text)
    assertEquals(null, r.followsUp)
    assertFalse(r.wordHit)
    assertEquals(null, r.fallback.alternateRoute)
    assertFalse(gatedChat.sendsRecords(r))
  }

  @Test fun `allowDiary false overrides forcedRoute DIARY`() {
    seedAllLevels()
    var nowCalls = 0
    val gatedChat = ChatPresenter(rig.memory, rig.index, rig.pipeline, RecallRig.OFFSET_MIN, nowState = {
      nowCalls++
      error("nowState must not be called when allowDiary is false")
    })
    val r = gatedChat.retrieve(ChatQuestionInput("เมื่อวานไปไหนมา", RecallRig.NOW, allowDiary = false), forcedRoute = ChatRoute.DIARY)
    assertEquals(0, nowCalls)
    assertEquals(ChatRoute.DIARY, r.route)
    assertEquals(ChatPresenter.DIARY_GATED, r.fallback.text)
    assertTrue(r.context.items.isEmpty())
    assertTrue(r.citations.isEmpty())
    assertEquals(null, r.fallback.alternateRoute)
    assertFalse(gatedChat.sendsRecords(r))
  }

  @Test fun `allowDiary false answers via generalSystem with instructions, multi-turn session, streaming, and zero diary text`() = runTest {
    seedAllLevels()
    val rule = "ตอบเป็นข้อ ๆ"
    val secrets = listOf("ออกจากบ้าน", "ร้านกาแฟ", "แพ้ถั่วลิสง", "รหัสลับประจำตัว")

    val singleModel = ReplyModel("1. ยังไม่มีบันทึกเรื่องนี้ค่ะ")
    val singleRetrieval = chat.retrieve(ChatQuestionInput("สูตรต้มยำทำยังไง", RecallRig.NOW, instructions = rule, allowDiary = false))
    val singleOut = chat.answer(singleRetrieval, LocalModelClient(singleModel))
    val singlePrompt = singleModel.prompts.single()
    assertEquals(ChatAnswerSource.GENERAL, singleOut.source)
    assertTrue(singleOut.citations.isEmpty())
    assertEquals(null, singleOut.alternateRoute)
    assertTrue(rule in singlePrompt)
    assertTrue("คุณไม่เห็นบันทึกของผู้ใช้" in singlePrompt)
    for (s in secrets) assertFalse(s in singlePrompt, "must not leak $s")

    val session = ChatSessionState(
      id = 7L,
      general = listOf(ChatExchange("สวัสดี", "สวัสดีค่ะ")),
      turns = 1,
      lastRoute = ChatRoute.GENERAL,
    )
    val multiModel = ReplyModel("ยังไม่เห็นบันทึกค่ะ")
    val multiRetrieval = chat.retrieve(ChatQuestionInput("สูตรต้มยำทำยังไง", RecallRig.NOW, session = session, instructions = rule, allowDiary = false))
    val multiOut = chat.answer(multiRetrieval, LocalModelClient(multiModel))
    val thread = multiModel.threads.single()!!
    assertEquals(ChatAnswerSource.GENERAL, multiOut.source)
    assertTrue(multiOut.citations.isEmpty())
    assertEquals(session.general, thread.history)
    assertEquals("สูตรต้มยำทำยังไง", multiModel.prompts.single())
    assertTrue(rule in thread.system)
    assertTrue("คุณไม่เห็นบันทึกของผู้ใช้" in thread.system)
    for (s in secrets) assertFalse(s in thread.system, "must not leak $s in system")

    val partials = mutableListOf<String>()
    val streamOut = chat.answer(multiRetrieval, LocalModelClient(ChunkModel("ไม่เห็น", "บันทึกค่ะ")), partials::add)
    assertEquals(listOf("ไม่เห็น", "ไม่เห็นบันทึกค่ะ"), partials)
    assertEquals("ไม่เห็นบันทึกค่ะ", streamOut.text)
    assertEquals(ChatAnswerSource.GENERAL, streamOut.source)
    assertTrue(streamOut.citations.isEmpty())
  }

  @Test fun `allowDiary false handles offline fallback and statements safely`() = runTest {
    seedAllLevels()
    var nowCalls = 0
    val gatedChat = ChatPresenter(rig.memory, rig.index, rig.pipeline, RecallRig.OFFSET_MIN, nowState = {
      nowCalls++
      error("nowState must not be called")
    })

    val offline = gatedChat.answer(
      gatedChat.retrieve(ChatQuestionInput("สูตรต้มยำทำยังไง", RecallRig.NOW, DiaryStyle(EndingParticle.KA), allowDiary = false)),
      client = null,
    )
    assertEquals(EndingParticle.KA.appendTo(ChatPresenter.GENERAL_UNAVAILABLE), offline.text)
    assertEquals(ChatAnswerSource.RETRIEVAL, offline.source)
    assertTrue(offline.citations.isEmpty())
    assertEquals(null, offline.alternateRoute)

    val stmtModel = ReplyModel("พักผ่อนเยอะ ๆ นะคะ")
    val stmtRetrieval = gatedChat.retrieve(ChatQuestionInput("วันนี้เหนื่อยจัง", RecallRig.NOW, allowDiary = false))
    assertEquals(0, nowCalls)
    assertEquals(ChatRoute.GENERAL, stmtRetrieval.route)
    assertTrue(stmtRetrieval.context.items.isEmpty())
    assertTrue(stmtRetrieval.citations.isEmpty())
    assertFalse(gatedChat.sendsRecords(stmtRetrieval))

    val stmtOut = gatedChat.answer(stmtRetrieval, LocalModelClient(stmtModel))
    assertEquals(ChatAnswerSource.GENERAL, stmtOut.source)
    assertTrue(stmtOut.citations.isEmpty())
    val stmtPrompt = stmtModel.prompts.single()
    for (s in listOf("ออกจากบ้าน", "ร้านกาแฟ", "แพ้ถั่วลิสง", "รหัสลับประจำตัว")) {
      assertFalse(s in stmtPrompt, "statement prompt must not leak $s")
    }
  }

  @Test fun `allowDiary false answers a question about the user's past with the notice, never the model`() = runTest {
    seedAllLevels()
    val gated = { q: String -> chat.retrieve(ChatQuestionInput(q, RecallRig.NOW, DiaryStyle(EndingParticle.KA), allowDiary = false)) }
    val model = ReplyModel("ฉันเป็น AI ไม่ได้ไปไหนค่ะ")
    for (q in listOf("เมื่อวานไปไหนมา", "อาทิตย์ที่แล้วไปไหนบ้าง", "ครั้งก่อนที่เจอพี่เอคือเมื่อไร", "ไปร้านกาแฟกับใคร")) {
      val out = chat.answer(gated(q), LocalModelClient(model))
      assertEquals(EndingParticle.KA.appendTo(ChatPresenter.DIARY_GATED), out.text, q)
      assertTrue(out.citations.isEmpty(), q)
    }
    assertTrue(model.prompts.isEmpty())
    // the folder's own work still reaches the model, also with a time word that is not a question about the user
    for (q in listOf("ช่วยฉันสรุปเอกสารนี้ภายในวันนี้", "สูตรต้มยำทำยังไง", "พรุ่งนี้ควรไปเที่ยวไหนดีไหม", "ไปเชียงใหม่ขับรถกี่ชั่วโมง")) {
      assertEquals(ChatRoute.GENERAL, gated(q).route, q)
    }
  }

  @Test fun `allowDiary true default regression keeps diary route, citations, and sendsRecords`() = runTest {
    seed()
    val r = chat.retrieve(ChatQuestionInput("เมื่อวานไปไหนมา", RecallRig.NOW))
    assertEquals(ChatRoute.DIARY, r.route)
    assertTrue(chat.sendsRecords(r))
    assertEquals(listOf("08:00 ออกจากบ้าน", "12:00 ไปกินข้าวที่ร้านกาแฟ"), r.citations.map { it.text })
    val out = chat.answer(r, LocalModelClient(ReplyModel("ไปกินข้าวที่ร้านกาแฟตอน 12:00")))
    assertEquals(ChatAnswerSource.MODEL, out.source, out.rejectedReasons.toString())
    assertEquals(listOf("12:00 ไปกินข้าวที่ร้านกาแฟ"), out.citations.map { it.text })
  }
}
