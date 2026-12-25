# FRONTEND MAP: artifact ถึงโค้ด (Haku mobile)

วิธีเทียบ: อ่าน HTML ของ artifact (48 หน้า เวอร์ชันตาม docs/dev/map.json) เทียบกับ source ของ Compose และ widget XML วันที่ 2026-12-23 ไม่ได้เทียบ pixel จากภาพ render และไม่ได้เปิดแอปบนเครื่อง "ตรงแบบ" หมายถึงองค์ประกอบและข้อความใน source ตรงกันเท่านั้น

ที่เกี่ยวข้อง: `FEATURE-MAP.md` · `BACKEND-MAP.md` · `ALERTS.md` · `ROADMAP.md`

คู่ light กับ Dk: ข้อความในหน้าเหมือนกันทั้ง 19 คู่ ต่างที่สี ในแอปเป็น composable เดียว สลับ `HakuTheme.kt#DarkHakuPalette` ตาม `isSystemInDarkTheme`

## 1. หน้า artifact ถึงจอในแอป

### โน้ตเป็นหลัก

| Light | Dark | จอ / ไฟล์ | สถานะ | ต่างตรงไหน |
|---|---|---|---|---|
| `NWorkspace.dc.html` | `DkWorkspace.dc.html` | แท็บโน้ต: `WorkspaceScreen.kt`, `WorkspaceTree.kt`, `NotesHost.kt` | ต่างจากแบบ | ปุ่มตั้งค่าเป็นเมนู ⋯ (ความจำ, สถานที่, สรุปสัปดาห์, ตั้งค่า) · มีปุ่มอัดประชุมและ banner เพิ่ม |
| `NPage.dc.html` | `DkPage.dc.html` | `PageScreen.kt`, `PageTopBar.kt`, `PageBlockRow.kt`, `PropertyRows.kt`, `PageHost.kt` | ต่างจากแบบ | toolbar (`PageEditorToolbar.kt`) ไม่มีปุ่ม @ คน, พูดแทนพิมพ์, ถาม Haku · มีปุ่มรูป ไฟล์ ย่อหน้า undo redo ลบแทน |
| `NSlash.dc.html` | `DkSlash.dc.html` | `note/page/SlashMenu.kt`, `page/editor/SlashMenu.kt` | ต่างจากแบบ | รายการแถวเดียว ไม่แบ่งกลุ่ม ไม่มีคำอธิบาย · สรุปประชุมจากเสียง, ใส่ลงตารางเวลา, ฐานข้อมูลแบบตาราง ขึ้น "เร็ว ๆ นี้" · มีรูป ไฟล์ สร้างงานเพิ่ม |
| `NJournal.dc.html` | `DkJournal.dc.html` | `TimelineScreen.kt`, `TimelineHost.kt` | ต่างจากแบบ | เข้าจากโน้ต > บันทึกประจำวัน ไม่ใช่แท็บวันนี้ · ไม่มีการ์ดเสนอเวลาตามเป้าและทบทวนสัปดาห์ · มี mini map, การ์ดการเดินทาง, ช่องจดเร็วเพิ่ม |
| `NMeeting.dc.html` | `DkMeeting.dc.html` | หน้าชนิด MEETING บน `PageScreen.kt` (สร้างโดย `MeetingPipeline.kt#MeetingPageBuilder`) | ต่างจากแบบ | มีแค่หัวข้อ สรุป และ ถอดความ · ไม่มีวันที่ ผู้เข้าร่วม ประเภท ตัวเล่นเสียง (เสียงถูกลบหลังบันทึก) งานจากประชุม ปุ่มส่งต่อให้ Claude |
| `NTaskDb.dc.html` | `DkTaskDb.dc.html` | `TaskBoardContent.kt#TaskDatabaseTable` | ต่างจากแบบ | อยู่ที่แท็บแผน > บอร์ด > ชิปตาราง ไม่ใช่หน้า ฐานข้อมูล · ไม่มีชิปเป้าฤดูนี้ บรรทัดเป้าใต้ชื่อ แถว Haku เสนอช่องว่าง |
| `NCalendarDb.dc.html` | `DkPlan.dc.html` | `PlanScreen.kt`, `PlanCalendarWeek.kt`, `PlanHost.kt` | ต่างจากแบบ | แท็บย่อยเป็น ตาราง บอร์ด ปฏิทิน (แบบ: ปฏิทิน งาน เวลาตรงเป้า) · เปิดแท็บแผนเจอตารางก่อน · ไม่มีแถบเป้า รายการเสนอใต้ตาราง ปุ่มมอบ · มีมุมมองเดือนและ + เพิ่มนัด |
| `NFollowBoard.dc.html` | `DkFollow.dc.html` | แท็บตามงาน: `FollowScreen.kt`, `FollowHost.kt` | ต่างจากแบบ | โครงและการ์ดตรง · เพิ่มปุ่ม เสร็จ บนการ์ด, ข้อเสนองาน, รอคุณตัดสิน, Haku ตามให้ |
| `NAskSheet.dc.html` | `DkAskSheet.dc.html` | `AskHakuSheet.kt`, `ChatScreen.kt`, `AskSheetHeader.kt`, `TutorialScreen.kt` (หน้าสอนจาก `/help` ไม่มีในแบบ) | ต่างจากแบบ | แชทหลักอันเดียว: ป้ายชื่อผู้พูดทุกข้อความ แถว "ส่งถึง" (`ChatTarget.kt`) แทนปุ่มโหมด · ไม่มีปุ่ม แทรกลงหน้า, สร้างงาน, ส่งให้ Claude ช่วยต่อ และปุ่มพูด · มีแฟ้ม ประวัติแชท chip หมวดเพิ่ม |

### เป้าและนิสัย

| Light | Dark | จอ / ไฟล์ | สถานะ | ต่างตรงไหน |
|---|---|---|---|---|
| `NGoals.dc.html` | `DkGoals.dc.html` | `GoalsScreen.kt` เปิดจากการ์ดเป้าในโน้ต หรือตั้งค่า > ฟีเจอร์ที่กำลังพัฒนา | กำลังพัฒนา | ข้อมูลตัวอย่าง ไม่ต่อ `GoalStore.kt` · ไม่มีแถบนำทาง |
| `NGoalSetup.dc.html` | `DkGoalSetup.dc.html` | `GoalSetupScreen.kt` | กำลังพัฒนา | ครบ 5 ขั้น ไม่บันทึก |
| `NWeekReview.dc.html` | `DkWeekReview.dc.html` | `WeekReviewScreen.kt` | กำลังพัฒนา | ข้อมูลตัวอย่าง ไม่มีแท็บย่อยของแผน · `StatsScreen.kt` คนละหน้า |
| `NHabitSetup.dc.html` | ไม่มี | `HabitSetupScreen.kt`, `HabitHost.kt` | ต่างจากแบบ | เป็นจอเดี่ยว "นิสัยเล็ก" เข้าจากตั้งค่าหรือแผน ไม่ใช่ขั้น 5/5 · ไม่มี ย้อนกลับ ไว้ทีหลัง เสร็จ |
| `NHabitPlan.dc.html` | ไม่มี | `PlanCalendarWeek.kt`, `PlanItemDetailDialog.kt` | ต่างจากแบบ | มีช่องนิสัยและช่องเสนอ · dialog ไม่มี ข้ามวันนี้ · ไม่มีรายการเสนอวันว่างใต้ตาราง |
| `NHabitToday.dc.html` | ไม่มี | `TodayHabitsSection.kt` บน `PlanScreen.kt`, `HabitNotifier.kt` | ต่างจากแบบ | การ์ดอยู่บนมุมมองตารางและบอร์ด · การทักวันที่พลาดและฉลองมีข้อความ (`HabitNudgePlanner.kt`) แต่ปุ่มแจ้งเตือนมีแค่ ทำแล้ว กับ ไว้พรุ่งนี้ |

### ธีมที่เลือก (หน้าหลัก)

| Light | Dark | จอ / ไฟล์ | สถานะ | ต่างตรงไหน |
|---|---|---|---|---|
| `ThC1.dc.html` | `DkHome.dc.html` | แท็บวันนี้: `HomeBriefScreen.kt`, `MainShell.kt#HomeTab` | ต่างจากแบบ | ไม่มีปุ่มกลับและบรรทัด "พิมพ์ / เพื่อแทรกบล็อก" · ข้อเสนอรวมเป็น "รอคุณตัดสิน" (`DecisionsSection.kt`) · มีการ์ดอีเมล ชวนเปิดบรีฟบ่าย สถานะการบันทึก และจอวันแรก |
| `ThC2.dc.html` | `DkAssign.dc.html` | `TaskEditScreen.kt` | ต่างจากแบบ | คุณสมบัติและร่างข้อความตรง · เป็นฟอร์มแก้ (ช่อง ชื่องาน, checkbox ทำเสร็จ) · ไม่มี งานย่อย |
| `ThC3.dc.html` | `DkReply.dc.html` | `TaskEditScreen.kt` | ต่างจากแบบ | การ์ดคำตอบ เสนอแก้ 2 ช่อง กิจกรรม ตรง · อยู่ในฟอร์มแก้เดียวกับแถวบน |

แท็บแผนแตะงานแล้วเปิดเป็นหน้า (`PageHost.kt`) ก่อน ส่วนแท็บวันนี้และตามงานเปิด `TaskEditScreen.kt` ตรง

### การเชื่อมต่อ

| Light | Dark | จอ / ไฟล์ | สถานะ | ต่างตรงไหน |
|---|---|---|---|---|
| `NConnect.dc.html` | `DkConnect.dc.html` | `PcConnectScreen.kt`, `PcConnectHost.kt`, `ExternalAiScreen.kt` | ต่างจากแบบ | ไม่มีรายชื่อคนและ AI ของเขา · AI ภายนอกแยกเป็นอีกจอ · มี Haku ID, คำขอรออนุญาต, ข้อเสนอรอรับ, ประวัติการเข้าถึง |
| `NPair.dc.html` | `DkPair.dc.html` | `PcConnectScreen.kt` | ต่างจากแบบ | พิมพ์รหัส 8 ตัวแล้วเทียบ 6 หลัก ไม่สแกน QR · ไม่มีสวิตช์เลือกว่าคอมทำอะไรได้ |
| `NPcTask.dc.html` | `DkPcTask.dc.html` | `A2aTaskScreen.kt`, `A2aApprovalSheet.kt`, `A2aTaskHost.kt`, `PcPromptHost.kt` | ต่างจากแบบ | ช่องสั่งงานมีขั้นตรวจก่อนส่ง · คำขออนุมัติเป็น sheet สำหรับไฟล์ (อนุมัติ, ปฏิเสธ) ไม่ใช่การ์ดคำสั่งในรายการ · ไม่มี log ทีละขั้น |
| `NA2A.dc.html` | `DkA2A.dc.html` | `TalkScreen.kt` เปิดจากแถว "ส่งถึง" ในแชท | กำลังพัฒนา | ข้อมูลตัวอย่าง ไม่ส่งอะไร |

### วิดเจ็ต (ไม่มีหน้า Dk แบบวาดเป็นพื้นเข้มอยู่แล้ว)

| หน้า | โค้ด | สถานะ | หมายเหตุ |
|---|---|---|---|
| `NWidgets.dc.html` | `HakuWidget.kt`, `HakuWidgets.kt`, `TasksWidgetRenderer.kt` | ตรงแบบ | ปุ่ม "ถาม Haku" เปิดแชทหลังล็อกแอป (`MainActivity.kt#askIntent`) |
| `NWidgetPicker.dc.html` | widget_*_preview.xml ใน res/layout, widget_*_info.xml ใน res/xml | ต่างจากแบบ | ตัวอย่างตรง · งานสี่ช่องใช้ป้าย "งานสำคัญ" และคำอธิบายคนละข้อความกับแบบ |
| `NWidgetsCal.dc.html` | `CalendarWidgetsRenderer.kt`, `HakuWidgets.kt` | ตรงแบบ | เดือน 5 สัปดาห์ ช่องละไม่เกิน 3 chip · แถบหลายวันสีเขียวเมื่ออยู่ในปฏิทินวันหยุดหรือชื่อบอกว่าหยุด (`CaptureRecorder.kt#isHolidayCalendar`) |
| `NWidgetsTasks.dc.html` | `CalendarWidgetsRenderer.kt`, `TasksWidgetRenderer.kt` | ตรงแบบ | แถบสัปดาห์ช่องละ 2 chip แล้ว +N |

### หน้าอ้างอิง (ไม่ใช่จอ)

| หน้า | ใช้ทำอะไร | สถานะเนื้อหา |
|---|---|---|
| `DesignRules.dc.html` | กติกาสี ตาราง ปฏิทิน กราฟ ปุ่ม ตัวอักษร | ใช้อยู่ ดูหัวข้อ 4 และ 5 |
| `Map.dc.html` | แผนที่ 71 หน้าจอพร้อมรหัสเฟส | เก่า: นับ "มีในแอป 12 หน้า" ไม่ตรงโค้ดปัจจุบัน |
| `Gaps.dc.html` | รายการที่ยังขาด | เก่า: โหมดมืด วิดเจ็ตครบชุด คลังสถานที่ ค้นด้วยคำ มีในโค้ดแล้ว |

## 2. จอในโค้ดที่ไม่มีหน้า artifact

| กลุ่ม | จอ / ไฟล์ |
|---|---|
| เริ่มใช้และล็อก | `OnboardingScreen.kt` + `OnboardingHost.kt` · LockGate ใน `MainActivity.kt` · `KeyLostScreen.kt` · `DownloadConfirm.kt` (ยืนยันโหลดโมเดล) |
| ใต้แท็บโน้ต | `DiaryDaysScreen.kt` · `TransparencyScreen.kt` (ความจำ) · `IntentListScreen.kt` · `HomeNodeScreen.kt` · `PlacesScreen.kt` · `StatsScreen.kt` · `AttachmentReaderScreen.kt` + `AttachmentReaderHost.kt` |
| ประชุมและอีเมล | `MeetingRecordScreen.kt` + `MeetingHost.kt` · `MailDayScreen.kt`, `MailDraftSheet.kt`, `ImportantMailCard.kt` + `MailHost.kt` |
| แชท | `ChatHistoryScreen.kt` · `A2aIntroScreen.kt` (งานบนคอมเมื่อยังไม่เชื่อมคอม) · `A2aQuestionSheet.kt` · การ์ด `PcPromptCard.kt`, `ActionCard.kt`, `AppointmentCard.kt`, `ScriptChart.kt` |
| แผน | `AddAppointmentDialog.kt` · `PlanCalendarMonth.kt` · บอร์ด 4 ช่องใน `TaskBoardContent.kt` |
| ตั้งค่า | `SettingsScreen.kt` · `StyleSettingsScreen.kt` · `BriefSettingsScreen.kt` · `LlmSettingsScreen.kt` · `ModelManagerScreen.kt` · `ExtensionsScreen.kt` · `AuditScreen.kt` · `ContextInspectorScreen.kt` · `ExternalAiScreen.kt` · `HealthConsentScreen.kt` · `PrivacyNoticeScreen.kt` · `LicensesScreen.kt` · `NotificationAppsScreen.kt` · `BackupScreen.kt` + `BackupHost.kt` · `AiChatSetupDialog.kt` |
| อื่น | `PlusScreen.kt` · `ReadinessCard.kt` (ใน `StatsExtras.kt`) · `QuickNoteActivity.kt` · `WidgetConfigActivity.kt` · `ComponentShowcase.kt` (debug เท่านั้น) |
| ฟีเจอร์ที่ยังไม่มีโค้ด (ป้าย "กำลังพัฒนา" จาก `Developing.kt` ข้อมูลตัวอย่าง ไม่รับ `AppGraph.kt`) | `SoonScreen.kt` (รายการ) · `ShareNoteScreen.kt` · `VoiceDiaryScreen.kt` · `SecretScreen.kt` · `KeepScreen.kt` |

## 3. Navigation

ไม่ใช้ navigation library ทุกอย่างเป็น state ใน `MainShell.kt#MainShell` แต่ละ Host โหลดข้อมูลจาก `AppGraph.kt` แล้วส่ง state ให้จอใน ui/

| แท็บ (ลำดับ) | เนื้อหา | Host |
|---|---|---|
| โน้ต (0, จอเริ่มต้น) | workspace · sub-page `NotesSub`: DIARY_DAYS, TIMELINE, MEMORY (มี intents, เครื่องบ้าน), PLACES, STATS | `NotesHost.kt` |
| วันนี้ (1) | home brief · สถิติ (`homeStatsOpen`) | `MainShell.kt#HomeTab` |
| แผน (2) | ตาราง บอร์ด ปฏิทิน (สัปดาห์ เดือน) · กว้างเต็มจอ แท็บอื่นจำกัด 640dp | `PlanHost.kt` |
| ตามงาน (3) | บอร์ดตามสถานะ | `FollowHost.kt` |

- จอเต็มที่บังแท็บ เรียงตามลำดับชนะใน `when`: หน้าที่กำลังพัฒนา (`SoonHost.kt`), Plus, จัดการโมเดล, ตั้งค่า, A2A, แก้งาน, อ่านไฟล์แนบ, หน้าโน้ต, อัดประชุม, อีเมลวันนี้ · ขณะเปิดจะซ่อน `FloatingNav` และ `AskHakuFab` · ทั้งคู่ซ่อนเมื่อ keyboard ขึ้นด้วย
- แชทไม่ใช่แท็บ เป็น bottom sheet สูง 80% (`AskHakuSheet.kt`) เปิดจาก FAB, จาก "ถามเกี่ยวกับหน้านี้" (ผูกกับหน้า ปิดแล้วทิ้ง), จากแจ้งเตือน และจากของที่แชร์เข้ามา
- หน้าย่อยตั้งค่า: `SettingsPage` ใน `MainShell.kt` (15 ค่า)
- Back ใน `MainShell.kt`: หน้าที่กำลังพัฒนา > Plus > โมเดล > ตั้งค่า > A2A > แก้งาน > ประชุม > อีเมล > แชท > สถิติของวันนี้ · หน้าโน้ตและไฟล์แนบจัด Back เองใน `PageHost.kt` และ `AttachmentReaderHost.kt`
- Back พิเศษ: TIMELINE ที่เปิดจาก DIARY_DAYS กลับไปรายการวัน · หน้า LLM ที่เปิดจากแชทกลับไปแชท · นิสัยเล็กที่เปิดจากแผนกลับไปแผน · สำรองข้อมูลกิน Back ระหว่างทำงาน
- สลับแท็บล้าง sub-page และ overlay และรีเซ็ต scroll ของแท็บปลายทาง
- ทางเข้าจากแจ้งเตือนและวิดเจ็ต: intent extra ใน `MainActivity.kt` ส่งต่อเป็น flow ใน `AppGraph.kt` (openTab, openTaskId, openPageId, openMeeting, openPcConnect, openA2aScreen, openA2aApproval, openChatSessionId)

## 4. Design tokens

แหล่งจริงของแอปคือ `HakuTheme.kt` · แบบคือ `DesignRules.dc.html`, CSS ของแต่ละหน้า และ `plan:DESIGN.md` (หัวข้อ สีบอกอะไร)

### สีที่ตรงกัน (Strong / Soft / Ink)

| Tone | Light | Dark | ความหมาย |
|---|---|---|---|
| Red | #C2362B / #FBE4E1 / #9B2C2C | #EF6F62 / #3B1F1C / #F6B0A7 | ด่วน เลยกำหนด |
| Blue | #2F6BD8 / #E3EDFA / #1D4E89 | #6E9EF2 / #1B2A43 / #AFCBF8 | สำคัญ เป้า |
| Orange | #C77700 / #FBEBDD / #8A4A1F | #E39B3C / #3A2915 / #F3C88C | รอตอบ ต้องดู |
| Green | #2E8B57 / #E3F2E9 / #1E5A40 | #52B882 / #173022 / #9BDAB5 | รับแล้ว กำลังเดิน |
| Violet | #7C5CF0 / #F6F3FE / #5B3FC4 | #A48CF8 / #272040 / #CBBEFC | Haku พูด ร่าง เสนอ |
| Grey | #8A8A84 / #EDEDEB / #4A4A45 | #93938C / #2A2A27 / #C8C8C1 | ค่าเริ่มต้น เสร็จ |

| กลาง | Light | Dark |
|---|---|---|
| Bg / Surface | #FFFFFF / #FFFFFF | #141413 / #1C1C1A |
| SurfaceSubtle / SurfaceSelected | #F7F7F5 / #F1F1EF | #232321 / #2B2B28 |
| Ink / Body / Muted | #1F1F1C / #4A4A45 / #6B6B66 | #EDEDE9 / #C8C8C1 / #A3A39C |
| Line / LineStrong / Track | #E8E8E4 / #CFCFCA / #EDEDEB | #2E2E2B / #46463F / #2A2A27 |

ค่า dark ตรงกับ note "dark_tokens" ใน canvas.json

### สีในแบบที่ไม่มี token

| ค่าในแบบ | ใช้ที่ | ในแอป |
|---|---|---|
| #111116 | พื้น FAB ถาม Haku (11 หน้า light) | Ink #1F1F1C |
| #E6F3EA | พื้นเขียวใน `NGoals.dc.html`, `NHabitPlan.dc.html`, `NHabitSetup.dc.html` | GreenSoft #E3F2E9 |
| #FBE4E4 | `NFollowBoard.dc.html` จุดเดียว | RedSoft #FBE4E1 |
| #F2F2EF | `NHabitPlan.dc.html` | ไม่มี |
| #DDDDD8 | `NAskSheet.dc.html`, `NTaskDb.dc.html`, `NHabitPlan.dc.html` (dark #3A3A36) | ไม่มี |
| #C9C9C4 | แท่งคลื่นเสียง `NMeeting.dc.html`, `NPage.dc.html` (dark #5C5C56) | ไม่มี (แอปไม่มีตัวเล่นเสียง) |
| #9DBDEF, #E3E3DF | กราฟรองและลายขีด `NWeekReview.dc.html` (dark #3D5C8F) | ลายขีดใช้ Track กับ Surface (`Hatch.kt`) |
| #D3D3CE, #E4E4E0, #2B2B2E | handle, แป้น, กรอบกล้อง QR | ไม่มี |
| #FDF6EE (dark #251D12) | พื้นคำขออนุญาต `NPcTask.dc.html` | ไม่มี |
| #23201C | สีตัวอักษรกรอบนอก `DesignRules.dc.html` | Ink #1F1F1C |

Shadow (#141412 light, #000000 dark) เป็น token ของแอปที่ใช้แทน rgba ใน CSS

สีวิดเจ็ตแยกชุดใน `WidgetPalette.kt` · ชุดมืดตรงกับหน้า NWidgets · ชุดสว่างไม่มีหน้าในแบบ และบางค่าไม่ตรงธีมแอป: แดง #D93E36 (ธีม #C2362B), ส้ม #C2780A (#C77700), ม่วง #7356E8 (#7C5CF0), เขียว #2B925B (#2E8B57), ตัวอักษรน้ำเงิน #1E54B7 (#1D4E89), ตัวอักษร #141413 (#1F1F1C)

### ขนาดตัวอักษร

| แบบ (px) | ใช้กับ | ในแอป (sp) | ผล |
|---|---|---|---|
| 34 | หัว `DesignRules.dc.html` | displayLarge 34 | ตรง |
| 30 (line 1.3) | หัวหน้าจอ | headlineMedium 28 (line 44) · แก้งาน 26 | ต่าง |
| 25 | คำถามใน `NGoalSetup.dc.html` | titleLarge 22 | ต่าง |
| 20, 19, 18 | หัวข้อ | titleLarge 22, titleMedium 18 | ไม่มี 19, 20 |
| 17 | บางหน้าแผนและโน้ต | ไม่มี | ต่าง |
| 15, 14 | เนื้อหา | bodyLarge 15, titleSmall 15, bodyMedium 14, labelLarge 14 | ตรง |
| 14.5, 13.5 | เนื้อหาในหน้า Th และ N | ไม่มี (ใช้ 14 หรือ 15) | ต่าง |
| 13 | รายละเอียด | bodySmall, labelMedium, labelSmall 13 | ตรง |
| 12 | แท็บ ช่องปฏิทิน ป้าย Haku | `HakuTheme.kt#micro` 12 | ตรง |
| 11 | อักษรย่อใน `NA2A.dc.html`, วิดเจ็ตชุดงาน | แอปไม่มี · วิดเจ็ตใช้ 10, 11 | ต่าง |

### Radius และ spacing

| รายการ | แบบ | แอป |
|---|---|---|
| ป้าย / ปุ่ม / การ์ด | 6 / 8 / 8 | `HakuTheme.kt#HakuRadius` 6 / 8 / 8 ตรง |
| แถบนำทาง / แท็บที่เลือก | 20 / 14, สูง 64 / 52 | 20 / 14, 64 / 52 ตรง (`FloatingNav.kt`) |
| บล็อกนัดในปฏิทิน | 5 | 5 ตรง (`PlanCalendarWeek.kt#EventBlockRadius`) |
| มุมบน sheet ถาม Haku | 20 | 24 (`AskHakuSheet.kt`) |
| ระยะขอบหน้า | 24 (หัวและเนื้อหา) | 20 (`MainShell.kt#TabPadding`) |
| ขอบแถบนำทาง | ซ้าย ขวา ล่าง 16 | ซ้าย ขวา 20, ล่าง 12 |
| FAB | 56, ขวา 20, ล่าง 96 | 56, ขวา 20, ล่าง 88 |
| ความสูงปุ่มต่ำสุด | 44 | 44 (`CapsuleButton.kt`) ตรง |
| แถบซ้ายความสำคัญ | 4 | 4 (`Cards.kt#AccentRow`) ตรง |

## 5. Fonts

| ที่ | Font family | Weight | หมายเหตุ |
|---|---|---|---|
| artifact ทุกหน้า | IBM Plex Sans Thai (Google Fonts) | 400 500 600 700 | ไม่ได้ฝังในแอป |
| artifact `NPcTask.dc.html`, `DkPcTask.dc.html` | Consolas, monospace | | คำสั่งบนคอม |
| แอป Compose | Anuphan 3.002 variable, ui/src/commonMain/composeResources/font: `anuphan_variable.ttf` (แกน wght 100 ถึง 700) | Normal, Medium, SemiBold, Bold | ทุก typography slot ใช้ตัวนี้ |
| แอป code และรหัส | FontFamily.Monospace ของระบบ | | `ChatScreen.kt`, `A2aApprovalSheet.kt`, `PcConnectScreen.kt`, `AiChatSetupDialog.kt` |
| วิดเจ็ต, `QuickNoteActivity.kt` | ฟอนต์ระบบ (ไม่ระบุ fontFamily) | normal, bold | ไม่มี weight 500, 600 |
| `WidgetConfigActivity.kt` | Anuphan ผ่าน `HakuTheme` | | |

- ความต่างจากแบบ: ฟอนต์เป็น Anuphan แทน IBM Plex Sans Thai · `plan:DESIGN.md` (หัวข้อ ตัวหนังสือ) ระบุว่ายังไม่ตัดสิน และเขียนว่าแอปใช้ Anuphan + Outfit แต่โค้ดมีไฟล์ Anuphan ไฟล์เดียว
- glyph ที่ UI เขียนเป็นข้อความแต่ Anuphan ไม่มี จึง fallback ไปฟอนต์ระบบ: U+25BE, U+25B8 (`FollowScreen.kt`, `ChatScreen.kt`), U+2715, U+FF0B (`ChatScreen.kt`)
- U+22EF และ U+22EE ในแบบไม่มีใน Anuphan แอปวาดเป็น icon (`HakuIcons.kt#More`) · U+2713, U+0E3F, ลูกศร U+2192 มีในฟอนต์
- การที่ variable weight แสดงครบ 4 ระดับบนเครื่อง: ไม่ยืนยัน

## 6. Component กลาง (ui/.../surface/components)

| Component | ไฟล์ | ใช้เมื่อ |
|---|---|---|
| SurfaceCard | `Cards.kt` | การ์ดเรียบขอบ 1dp มี leftBar สีความหมายได้ (ค่าเริ่มต้นของการ์ด) |
| HighlightCard | `Cards.kt` | การ์ดที่ถูกเลือก ขอบ Ink 1.5dp |
| HakuCallout | `Cards.kt` | เฉพาะสิ่งที่ Haku พูด ร่าง เสนอ · dashed = ข้อเสนอที่ยังไม่ยืนยัน |
| AccentRow | `Cards.kt` | แถวตารางหรือรายการ มีแถบซ้ายและเส้นคั่น |
| hakuShadow | `Cards.kt` | เฉพาะแถบนำทางลอย FAB และ popup |
| ScreenBackdrop | `Cards.kt` | พื้นหลังจอ |
| StatusChip | `Chips.kt` | สถานะ ไม่มีธง |
| ImportanceFlag | `Chips.kt` | ความสำคัญ มีธงเฉพาะ RED และ BLUE |
| FilterChip | `Chips.kt` | ตัวเลือกกรอง ที่เลือกทึบและมีเครื่องหมายถูก สูง 44 |
| ProvenanceBadge | `Chips.kt` | ที่มาของความจำ (คุณพิมพ์เอง, ระบบสรุป, ภายนอก) |
| EgressCounter | `Chips.kt` | จำนวนครั้งที่ข้อมูลออกนอกเครื่องวันนี้ |
| CapsuleButton, HakuSwitch | `CapsuleButton.kt` | ปุ่มหลักทึบหนึ่งปุ่มต่อเรื่อง ปุ่มรอง outline · สวิตช์ |
| ScreenTitle / BackTitle | `Headers.kt` | หัวแท็บ / หัวหน้าย่อยที่มีปุ่มกลับ |
| SectionHeader, SectionLabel, BackIconButton | `Headers.kt` | หัวข้อ 18 / ป้ายกลุ่ม 13 / ปุ่มกลับเดี่ยว |
| DatePill, TimelineRow, MemoryRow | `Rows.kt` | แถบวันที่ / บรรทัดไดอารี / บรรทัดความจำพร้อมปุ่มลืม |
| ConfirmDialog | `Rows.kt` | ยืนยันก่อนลบหรือกระทำที่ย้อนไม่ได้ |
| StackedBar, drawHatch | `StackedBar.kt`, `Hatch.kt` | กราฟแท่งซ้อน · ลายขีด = ไม่มีข้อมูล |
| DecisionsSection | `DecisionsSection.kt` | ข้อเสนอรอตัดสิน (หน้าวันนี้และตามงาน) |
| FloatingNav, AskHakuFab | `FloatingNav.kt` | ใช้ใน `MainShell.kt` เท่านั้น |
| HakuIcons | `HakuIcons.kt` | icon เส้นของแอป เพิ่มที่นี่ ไม่ใช้ emoji |

ใช้ร่วมนอก components: `TaskBoardContent.kt#TaskCheckbox`, `TaskStatusBadge`, `TaskDueText`, `taskLeftBar` · `UndoBar.kt`

## 7. canvas.json: การจัดกลุ่มใน artifact

| แถว (note) | ชื่อบน canvas | หน้า |
|---|---|---|
| row_map | ภาพรวม | Map, Gaps |
| row_notes | โน้ตเป็นหลัก 18 พ.ย. แบบ workspace แชทเป็นปุ่มลอย | NWorkspace, NPage, NSlash, NJournal, NMeeting, NTaskDb, NCalendarDb, NFollowBoard, NAskSheet |
| row_goals | เป้าฤดูนี้ 24 พ.ย. เวลาตรงเป้า นิสัยเล็ก 21 ธ.ค. | NGoals, NGoalSetup, NWeekReview, NHabitSetup, NHabitPlan, NHabitToday |
| row_theme | ธีมที่เลือก 24 พ.ย. ค สมุดงานเรียบ สีมีความหมาย | ThC1, ThC2, ThC3, DesignRules |
| row_dec | เพิ่ม 2 ธ.ค. วิดเจ็ต คอม A2A | NWidgets, NWidgetsTasks, NWidgetsCal, NWidgetPicker, NConnect, NPair, NPcTask, NA2A |
| row_dark | ธีมมืด 8 ธ.ค. ตามระบบเครื่อง ทุกหน้าแอป | Dk ทั้ง 19 หน้า |

row_dark เขียนว่าทุกหน้าแอป แต่หน้านิสัย 3 หน้า (21 ธ.ค.) ไม่มีคู่ Dk
