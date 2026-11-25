package com.bbpillow.haku.skill

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.ActionRequestInput
import com.bbpillow.haku.action.ScriptRunOutput

/**
 * Built-in calculation skills backed by sandboxed synchronous JavaScript (`script.run`).
 * Script sources live here in code (not user-supplied or model-supplied), while arguments are validated slots.
 */
object ScriptSkills {
  val LOAN_PAYMENT = SkillFormat.parse(
    """
    ---
    name: loan-payment
    description: Calculate monthly loan payment, total principal, and total interest
    title: ผ่อนต่อเดือน
    aliases: ผ่อน, สินเชื่อ, ดอกเบี้ย, กู้
    action: ${ScriptRunOutput.ACTION}
    slots: principal=เงินต้น (บาท); annualRatePercent=ดอกเบี้ยต่อปี (%); months=จำนวนงวด (เดือน)
    ---
    เรียก tool ครั้งเดียว ใส่ principal เป็นเงินต้น, annualRatePercent เป็นอัตราดอกเบี้ยต่อปี และ months เป็นจำนวนเดือน ห้ามเดาตัวเลขเอง ถ้าผู้ใช้ไม่ได้บอกค่าใดให้ถามก่อน
    """.trimIndent(),
    SkillSource.BUILT_IN,
  )

  val SPLIT_BILL = SkillFormat.parse(
    """
    ---
    name: split-bill
    description: Split a bill equally across people with optional service charge percentage
    title: หารบิล
    aliases: หาร, หารค่าข้าว, แชร์บิล, บิล
    action: ${ScriptRunOutput.ACTION}
    slots: total=ยอดรวม (บาท); people=จำนวนคน; servicePercent?=ค่าบริการ % (ถ้ามี)
    ---
    เรียก tool ครั้งเดียว ใส่ total เป็นยอดรวม, people เป็นจำนวนคน และ servicePercent เป็นเปอร์เซ็นต์ค่าบริการถ้ามี ห้ามเดายอดหรือจำนวนคนเอง
    """.trimIndent(),
    SkillSource.BUILT_IN,
  )

  val ALL: List<SkillRecord> = listOf(LOAN_PAYMENT, SPLIT_BILL)

  private val SCRIPTS: Map<String, String> = mapOf(
    LOAN_PAYMENT.name to """
      const principal = Number(String(args.principal ?? "").replace(/,/g, "").trim());
      const annualRate = Number(String(args.annualRatePercent ?? "").replace(/,/g, "").trim());
      const months = Math.round(Number(String(args.months ?? "").replace(/,/g, "").trim()));
      if (!Number.isFinite(principal) || principal <= 0) {
        return { type: "error", message: "เงินต้นต้องมากกว่า 0" };
      }
      if (!Number.isFinite(annualRate) || annualRate < 0) {
        return { type: "error", message: "อัตราดอกเบี้ยต้องไม่ติดลบ" };
      }
      if (!Number.isFinite(months) || months < 1) {
        return { type: "error", message: "จำนวนเดือนต้องอย่างน้อย 1 เดือน" };
      }
      let monthly;
      if (annualRate === 0) {
        monthly = principal / months;
      } else {
        const r = annualRate / 100 / 12;
        const factor = Math.pow(1 + r, months);
        monthly = (principal * r * factor) / (factor - 1);
      }
      const totalPaid = monthly * months;
      const totalInterest = Math.max(0, totalPaid - principal);
      const fmt = (n) => {
        const rounded = Math.round(n * 100) / 100;
        const parts = rounded.toFixed(rounded % 1 === 0 ? 0 : 2).split(".");
        parts[0] = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ",");
        return parts.join(".");
      };
      return {
        type: "chart",
        title: "สรุปยอดผ่อนต่อเดือน",
        bars: [
          { label: "เงินต้น", value: Math.round(principal * 100) / 100 },
          { label: "ดอกเบี้ยรวม", value: Math.round(totalInterest * 100) / 100 }
        ],
        note: "ผ่อนเดือนละ " + fmt(monthly) + " บาท (" + months + " งวด)"
      };
    """.trimIndent(),
    SPLIT_BILL.name to """
      const total = Number(String(args.total ?? "").replace(/,/g, "").trim());
      const people = Math.round(Number(String(args.people ?? "").replace(/,/g, "").trim()));
      const hasSvc = args.servicePercent !== undefined && args.servicePercent !== null && String(args.servicePercent).trim() !== "";
      const svc = hasSvc ? Number(String(args.servicePercent).replace(/,/g, "").trim()) : 0;
      if (!Number.isFinite(total) || total <= 0) {
        return { type: "error", message: "ยอดรวมต้องมากกว่า 0" };
      }
      if (!Number.isFinite(people) || people < 1) {
        return { type: "error", message: "จำนวนคนต้องอย่างน้อย 1 คน" };
      }
      if (!Number.isFinite(svc) || svc < 0) {
        return { type: "error", message: "ค่าบริการต้องไม่ติดลบ" };
      }
      const grandTotal = total * (1 + svc / 100);
      const perPerson = grandTotal / people;
      const fmt = (n) => {
        const rounded = Math.round(n * 100) / 100;
        const parts = rounded.toFixed(rounded % 1 === 0 ? 0 : 2).split(".");
        parts[0] = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ",");
        return parts.join(".");
      };
      const svcNote = svc > 0 ? " (รวมค่าบริการ " + fmt(svc) + "%)" : "";
      return "ยอดรวม " + fmt(grandTotal) + " บาท" + svcNote + " · หาร " + people + " คน ตกคนละ " + fmt(perPerson) + " บาท";
    """.trimIndent(),
  )

  fun scriptFor(name: String): String? = SCRIPTS[name]

  /**
   * Validates slots and prepares a `script.run` proposal showing the submitted values on the confirmation card.
   * Returns null if [skill] is not a registered built-in script skill.
   */
  fun prepare(
    skill: SkillRecord,
    rawArguments: Map<String, String>,
    nowUtcMs: Long,
    tzOffsetMinutes: Int,
  ): SkillCall? {
    if (skill.action != ScriptRunOutput.ACTION || scriptFor(skill.name) == null) return null
    val args = when (val r = skill.validate(rawArguments)) {
      is SlotResult.Missing -> return SkillCall.AskUser(
        "ยังขาด: " + r.slots.joinToString { n -> skill.slots.first { it.name == n }.description },
      )
      is SlotResult.Ok -> r.arguments
    }
    val valuesSummary = skill.slots.mapNotNull { slot -> args[slot.name] }.joinToString(" · ")
    val detail = skill.slots.mapNotNull { slot ->
      args[slot.name]?.let { value -> "${slot.description}: $value" }
    }.joinToString(" · ")
    return SkillCall.Propose(
      ActionRequestInput(
        action = ScriptRunOutput.ACTION,
        arguments = args + (ScriptRunOutput.KEY_SCRIPT to skill.name),
        title = if (valuesSummary.isNotEmpty()) "${skill.title} · $valuesSummary" else skill.title,
        detail = detail,
        origin = ActionOrigin.SKILL,
      ),
    )
  }
}
