# FEATURE-MAP: ฟีเจอร์ที่ผู้ใช้เห็นของ Haku มือถือ

เอกสารพี่น้อง: `BACKEND-MAP.md` (ที่เก็บ, งานเบื้องหลัง, โปรโตคอล), FRONTEND-MAP.md (หน้าแบบกับไฟล์), `ALERTS.md` (กับดักและการแจ้งเตือน), `ROADMAP.md` (ลำดับงาน)

สถานะ:

| คำ | ความหมาย |
|---|---|
| ใช้งานได้ | มีทางเข้าใน UI และไม่อยู่ในรายการยังไม่ได้ทดสอบของ `plan:STATUS.md` (ตัดสินจากโค้ด ไม่ได้รันซ้ำตอนเขียน) |
| บางส่วน | ใช้ได้ไม่ครบ เหตุผลอยู่ในช่อง |
| ยังไม่ทำ | ไม่มีทางใช้ |
| รอทดสอบบนเครื่อง | อยู่ในหัวข้อ "ยังไม่ได้ทดสอบ" ของ `plan:STATUS.md` ทั้งข้อหรือบางส่วน |

## ทางเข้าหลัก

นำทางอยู่ที่ `MainShell.kt` ทั้งหมด ไม่มี navigation library

| ทางเข้า | ไปที่ |
|---|---|
| แท็บ โน้ต (แท็บเริ่มต้น) | พื้นที่ของฉัน `WorkspaceScreen.kt`; เมนู: ความจำของ Haku, สถานที่ของคุณ, สรุปสัปดาห์, ตั้งค่า |
| แท็บ วันนี้ | `HomeBriefScreen.kt`; เมนู: สถิติสัปดาห์นี้ (รายการ Haku Plus ซ่อนอยู่หลัง `StatsTypes.kt#PLUS_FOR_SALE`) |
| แท็บ แผน | `PlanScreen.kt` (ตาราง, บอร์ด, ปฏิทิน) |
| แท็บ ตามงาน | `FollowScreen.kt` |
| ปุ่มลอย ถาม Haku | sheet `ChatScreen.kt` |
| ตั้งค่า | `SettingsScreen.kt` และหน้าย่อยตาม `MainShell.kt#SettingsPage` |
| นอกแอป | widget, Quick Settings tile, share, เมนูเลือกข้อความ, การแจ้งเตือน |

## จำให้

| ฟีเจอร์ | หน้าจอ | แกนโค้ด | เทสต์ | สถานะ |
|---|---|---|---|---|
| บันทึกการเดินทางและนัดอัตโนมัติ (เปิด/ปิดได้) | ตั้งค่า > การจับข้อมูล, `SettingsScreen.kt` | `CaptureController.kt`, `DwellDetector.kt`, `CaptureRecorder.kt` | `DwellDetectorTest.kt`, `CaptureRecorderTest.kt` | รอทดสอบบนเครื่อง (ใช้จริงนอกบ้าน) |
| ไดอารีที่ Haku เขียนเอง | วันนี้; โน้ต > บันทึกประจำวัน, `DiaryDaysScreen.kt` | `DiaryComposer.kt`, `DiaryTemplates.kt` | `DiaryComposerTest.kt`, `DiaryRulesTest.kt` | รอทดสอบบนเครื่อง |
| ไทม์ไลน์: เลือกวัน, เพิ่ม, แก้, ลบ, เลิกทำ | `TimelineScreen.kt` | `TimelinePresenter.kt`, `DiaryLedgerStore.kt` | `TimelinePresenterTest.kt`, `LineSuppressionTest.kt` | ใช้งานได้ |
| แผนที่ย่อของวันและหมุดเปิด Google Maps | ในไทม์ไลน์, `TimelineMiniMap.kt` | `OfflineDayMap.kt`, `GoogleMapsPin.kt` | `TimelineMapTest.kt`, `MapFitTest.kt` | บางส่วน: แผนที่ออฟไลน์ต้องมีไฟล์ที่ push เอง ไม่มีหน้าดาวน์โหลด |
| การ์ดการเดินทางรายวัน | `DayMovementCard.kt` | `DayMovement.kt` | `DayMovementTest.kt` | รอทดสอบบนเครื่อง |
| สถานที่: บ้าน/ที่ทำงานเดาเอง, ตั้งชื่อ, เลือกด้านชีวิต | โน้ต > สถานที่ของคุณ, `PlacesScreen.kt` | `PlaceRecognizer.kt`, `PlacesPresenter.kt` | `PlaceRecognizerTest.kt`, `PlacesPresenterTest.kt` | ใช้งานได้ |
| สรุปเย็นและงานกลางคืน | การ์ดวันนี้, ไทม์ไลน์ | `NightlyWorker.kt`, `EveningSummarizer.kt` | `EveningSummarizerTest.kt`, `NightlyPlanTest.kt` | ใช้งานได้ |
| ย่อยความจำตอนกลางคืน (Dream) และรายงาน | ความจำของ Haku, `TransparencyScreen.kt` | `DreamEngine.kt` | `DreamEngineTest.kt` | ใช้งานได้ |
| พื้นที่ของฉัน: หมวดซ้อนกัน เพิ่ม เปลี่ยนชื่อ ลบ, หน้าล่าสุด, ค้นหา | `WorkspaceScreen.kt` | `WorkspacePresenter.kt`, `PageStore.kt` | `WorkspacePresenterTest.kt`, `PageStoreTest.kt` | ใช้งานได้ |
| หน้าแบบบล็อก: ข้อความ หัวข้อ เช็กลิสต์ สลับซ่อน undo ลบแล้วเลิกทำได้ | `PageScreen.kt`, `PageHost.kt` | `PageEditorState.kt`, `editor/SlashMenu.kt` | `PageEditorTest.kt`, `SlashMenuTest.kt` | บางส่วน: เมนู `/` สามข้อขึ้น "เร็ว ๆ นี้" |
| คุณสมบัติหน้า: หมวด, แท็ก, เปิดให้ AI ภายนอก, ซ่อนชื่อจาก AI | `PropertyRows.kt` | `PageProperties.kt` | `PagePropertiesTest.kt`, `ExternalLockedPageGateTest.kt` | รอทดสอบบนเครื่อง (ซ่อนชื่อ) |
| แนบรูป/เอกสาร, แตะไฟล์ (`.md` อ่านใน Haku จัดรูปแบบ · ชนิดอื่นเปิดแอปนอกแบบอ่านอย่างเดียว), แชร์ออก, เพิ่มหลายไฟล์เข้าหมวด | `PageAttachmentRow.kt`, `AttachmentReaderScreen.kt` | `AttachmentIntake.kt`, `AttachmentStore.kt` | `AttachmentTest.kt`, `OfficeTextExtractorsTest.kt` | รอทดสอบบนเครื่อง |
| อัดประชุม ถอดความและสรุปในเครื่อง | โน้ต > อัดประชุม, `MeetingRecordScreen.kt` | `MeetingRecorderService.kt`, `MeetingPipeline.kt` | `MeetingPipelineTest.kt`, `SilenceChunkerTest.kt` | รอทดสอบบนเครื่อง (ยังไม่เคยอัดจริงด้วยไมค์) |
| รายรับรายจ่าย: พิมพ์ หรือแชร์สลิป | แชท `@รายจ่าย`, share | `ExpenseStore.kt`, `SlipReader.kt` | `ExpenseStoreTest.kt`, `SlipTextTest.kt` | บางส่วน: บันทึกได้ ไม่มีหน้ารายการหรือยอดรวม |
| สถิติสัปดาห์ เดือน ปี และเทียบช่วงก่อน (ฟรีทั้งหมดจนกว่าจะเปิด `PLUS_FOR_SALE`) | `StatsScreen.kt` | `StatsSummarizer.kt`, `StatsPresenter.kt` | `StatsTest.kt`, `StatsPresenterTest.kt` | ใช้งานได้ |
| ก้าวและเส้นทางประจำ | ส่วนท้ายหน้าสถิติ, `StatsExtras.kt` | `TripAnalyzer.kt`, `StepCounterSnapshot.kt` | `TripAnalyzerTest.kt` | ใช้งานได้ |
| เวลาหน้าจอแยกหมวด | ส่วนท้ายหน้าสถิติ | `ScreenTimeReader.kt` | `ScreenTimeStoreTest.kt` | ยังไม่ทำ (รุ่น release): สิทธิ์ประกาศเฉพาะ debug |
| ความพร้อมรายวันจาก Health Connect | ตั้งค่า > ความพร้อม, `ReadinessCard.kt` | `HealthConnectReader.kt`, `ReadinessCalculator.kt` | `ReadinessCalculatorTest.kt`, `HealthStoreTest.kt` | ใช้งานได้ |

จะแก้เรื่องนี้เริ่มที่: `NotesHost.kt` (หน้าโน้ตและหน้าย่อย); การจับข้อมูลเริ่มที่ `CaptureRecorder.kt`

## วางแผนให้

| ฟีเจอร์ | หน้าจอ | แกนโค้ด | เทสต์ | สถานะ |
|---|---|---|---|---|
| งาน: เพิ่ม แก้ ลบ ติ๊กเสร็จ ด่วน/สำคัญ กำหนด เตือน | `PlanScreen.kt`, `TaskEditScreen.kt` | `TaskStore.kt`, `TaskReminderWorker.kt` | `TaskStoreTest.kt`, `TaskRulesTest.kt` | ใช้งานได้ |
| งานเป็นหน้า และผูกหรือสร้างงานจากบล็อก | แตะงานในแผน, `PageScreen.kt` | `TaskPageBridge.kt` | `TaskPageBridgeTest.kt` | ใช้งานได้ |
| มุมมองปฏิทินสัปดาห์/เดือน อ่านปฏิทินเครื่อง | `PlanCalendarWeek.kt`, `PlanCalendarMonth.kt` | `PlanWeekPresenter.kt`, `CalendarReader.kt` | `PlanWeekPresenterTest.kt`, `PlanMonthPresenterTest.kt` | รอทดสอบบนเครื่อง (จอพับ, นัดซ้อน, มุมเดือน) |
| เพิ่มนัดลงปฏิทินเครื่อง: ทำซ้ำ เตือน สถานที่ เตือนเวลาชน | `AddAppointmentDialog.kt` | `NewAppointment.kt`, `CalendarWriter.kt` | `NewAppointmentTest.kt` | ใช้งานได้ |
| รายละเอียดนัด: เข้าประชุม เปิดแผนที่ เปิดในปฏิทินเครื่อง ความสำคัญ | `PlanItemDetailDialog.kt` | `CalendarEventDetail.kt`, `AppointmentImportanceStore.kt` | `CalendarEventDetailTest.kt`, `AppointmentImportanceStoreTest.kt` | รอทดสอบบนเครื่อง |
| บันทึกประกอบนัด (หน้า MEETING) | รายละเอียดนัด | `AppointmentNotePage.kt`, `AppointmentNoteStore.kt` | `AppointmentNotePageTest.kt`, `AppointmentNoteStoreTest.kt` | ใช้งานได้ |
| ข้อเสนอนัดจากแจ้งเตือนแอปแชท (ยืนยันก่อนเพิ่ม) | การ์ดในแชท/วันนี้, แจ้งเตือน | `HakuNotificationListener.kt`, `NotificationAppointmentRule.kt` | `NotificationAppointmentRuleTest.kt`, `PendingOfferStoreTest.kt` | ใช้งานได้ |
| เพิ่มนัดจากข้อความที่เลือกในแอปอื่น | เมนูเลือกข้อความ "Haku: เพิ่มนัด" | `ProcessTextActivity.kt`, `AppointmentParser.kt` | `AppointmentParserTest.kt` | ใช้งานได้ |
| นิสัยเล็ก: ตั้ง ดูวันนี้ ติ๊ก ในปฏิทิน | ตั้งค่า > นิสัยเล็ก หรือแผน; `HabitSetupScreen.kt`, `TodayHabitsSection.kt` | `HabitSetupPresenter.kt`, `HabitDay.kt` | `HabitSetupPresenterTest.kt`, `HabitDayTest.kt` | รอทดสอบบนเครื่อง |
| แจ้งเตือนนิสัย | การแจ้งเตือน | `HabitReminderWorker.kt`, `HabitNudgePlanner.kt` | `HabitNudgePlannerTest.kt` | รอทดสอบบนเครื่อง: "ถึงที่" เตือนเมื่อเริ่มหยุดที่สถานที่ยืนยันแล้ว, "ปลดล็อก" เตือนเฉพาะตอน process อยู่ (`HabitReminderWorker.kt#onSignal`) |
| Haku เสนองานลงช่องว่าง (ใส่ตาราง / ไม่ใช่ตอนนี้) | แผน > ปฏิทิน | `FreeTimeSuggester.kt`, `SuggestionSnoozeStore.kt` | `FreeTimeSuggesterTest.kt`, `FreeSlotFinderTest.kt` | รอทดสอบบนเครื่อง |
| สรุปเช้า/เย็น (ปิดเป็นค่าเริ่ม ตั้งเวลาได้) ลงแชทเดียวกับรอบ 14:00 | ตั้งค่า > การทักและสรุป, `BriefSettingsScreen.kt` | `BriefWorker.kt`, `DailyBrief.kt` | `DailyBriefTest.kt` | ใช้งานได้ |
| เตรียมพรุ่งนี้ตอนบ่าย และตอบต่อในแชท | การ์ดชวนในวันนี้, แจ้งเตือน | `TomorrowPrepSelector.kt`, `TomorrowPrepComposer.kt` | `TomorrowPrepSelectorTest.kt`, `AfternoonPrepWiringTest.kt` | รอทดสอบบนเครื่อง |
| หน้าวันนี้: นัดถัดไป งานค้าง รอตอบ เรื่องรอตัดสิน | `HomeBriefScreen.kt` | `HomeBriefPresenter.kt` | `HomeBriefPresenterTest.kt` | ใช้งานได้ |

จะแก้เรื่องนี้เริ่มที่: `PlanHost.kt` (แท็บแผน); หน้าวันนี้เริ่มที่ `HomeBriefPresenter.kt`

## ตามให้

| ฟีเจอร์ | หน้าจอ | แกนโค้ด | เทสต์ | สถานะ |
|---|---|---|---|---|
| มอบงานให้คนอื่น ส่ง SMS/RCS, LINE, อีเมล | `TaskEditScreen.kt` | `TaskIntents.kt`, `TaskReplyState.kt` | `TasksPresenterTest.kt` | รอทดสอบบนเครื่อง |
| ชวนคนเข้านัด แล้วสร้างงานตามต่อคน | `AddAppointmentDialog.kt`, รายละเอียดนัด | `AppointmentInviteStore.kt` | `AppointmentInviteStoreTest.kt` | รอทดสอบบนเครื่อง |
| บอร์ดตามงาน: รอตอบ รับแล้ว เลยกำหนด ตามอีกครั้ง | แท็บตามงาน, `FollowScreen.kt` | `TasksPresenter.kt` | `TasksPresenterTest.kt` | ใช้งานได้ |
| จับคำตอบจากแจ้งเตือนมาผูกกับงาน | ตามงาน, วันนี้ | `TaskMessageMatcher.kt` | `TaskMessageMatcherTest.kt` | รอทดสอบบนเครื่อง |
| "ถ้า ... ให้เตือน ..." พิมพ์ในแชท ดูและยกเลิกได้ | แชท; ตามงาน > Haku ตามให้; `IntentListScreen.kt` | `IntentCommand.kt`, `IntentService.kt` | `IntentTest.kt` | ใช้งานได้ |
| เมลสำคัญวันนี้: จัดหมวด ร่างคำตอบ เพิ่มเป็นงาน ซ่อน | วันนี้, `ImportantMailCard.kt`, `MailDayScreen.kt` | `MailHost.kt`, `MailClassifier.kt` | `MailClassifierTest.kt`, `MailDraftsTest.kt` | รอทดสอบบนเครื่อง (ยังไม่เจอเมลจริง) |

จะแก้เรื่องนี้เริ่มที่: `FollowHost.kt`; เมลเริ่มที่ `MailHost.kt`

## ถาม Haku

| ฟีเจอร์ | หน้าจอ | แกนโค้ด | เทสต์ | สถานะ |
|---|---|---|---|---|
| แชทถามเรื่องตัวเองหรือทั่วไป สตรีม หยุด ถามใหม่ ตอบกลับ คัดลอก | `ChatScreen.kt` | `ChatPresenter.kt`, `ChatRouter.kt` | `ChatPresenterTest.kt`, `ChatRouterTest.kt` | รอทดสอบบนเครื่อง (ประวัติ markdown router บางข้อ) |
| แชทหลักอันเดียว: คำถาม Haku ทัก งานคอม งานที่จอง | แถว "ส่งถึง" เหนือช่องพิมพ์ · "เรื่องใหม่" ล้างบริบทแต่ข้อความยังอยู่ | `ChatTarget.kt`, `ChatHistoryStore.kt#MAIN_SESSION_ID`, `MainShell.kt` | `ChatTargetTest.kt`, `ChatHistoryStoreTest.kt` | รอทดสอบบนเครื่อง · ให้ Haku เลือกเครื่องมือเองอยู่ในตั้งค่า > ความสามารถเสริม (`ChatMode.kt`) |
| ที่มาของคำตอบ แตะไปวัน หน้า หรือไฟล์แนบ | ใต้คำตอบ | `ContextAssembler.kt`, `ChunkRetriever.kt` | `ContextAssemblerTest.kt`, `ChunkRetrieverTest.kt` | รอทดสอบบนเครื่อง |
| ประวัติแชทและต่อเรื่องเดิม | `ChatHistoryScreen.kt` | `ChatHistoryStore.kt`, `ChatSession.kt` | `ChatHistoryStoreTest.kt`, `ChatSessionTest.kt` | รอทดสอบบนเครื่อง |
| ถามเกี่ยวกับหน้านี้ และถามจากหมวด | หน้าบล็อก, ชิปในแชท | `HakuBlocks.kt`, `CategoryAsk.kt` | `HakuBlocksTest.kt`, `CategoryAskTest.kt` | รอทดสอบบนเครื่อง (ระดับช่วง) |
| แฟ้มเอเจนต์: สลับ นำเข้า/ส่งออก AGENT.md ลบ | หัวแชท | `AgentStore.kt`, `AgentFormat.kt` | `AgentStoreTest.kt`, `AgentFormatTest.kt` | ใช้งานได้ |
| คำสั่ง `/` และบริการ `@` (บันทึกรายจ่าย ค้นบันทึก สรุปข้อความ งานที่ต้องตาม Wikipedia) | ช่องพิมพ์แชท | `HakuBuiltInSkills.kt`, `BuiltInSkillHandlers.kt` | `BuiltInSkillHandlersTest.kt`, `SkillActionsTest.kt` | รอทดสอบบนเครื่อง (รายการบนจอ) |
| ความสามารถเสริม: นำเข้าทักษะ .md หรือลิงก์, สคริปต์, กราฟ | ตั้งค่า > ความสามารถเสริม, `ExtensionsScreen.kt` | `SkillStore.kt`, `JsSandboxRunner.kt` | `SkillStoreTest.kt`, `ScriptSkillsTest.kt` | รอทดสอบบนเครื่อง |
| บริการ MCP ที่ผู้ใช้เพิ่มเอง | หน้าเดียวกัน | `KtorMcpClient.kt`, `McpServerStore.kt` | `McpServerStoreTest.kt`, `McpToolSlotsTest.kt` | รอทดสอบบนเครื่อง |
| คำสั่งเครื่อง: ไฟฉาย ปลุก จับเวลา เสียง เปิดแอป โทร SMS ลิงก์ ตั้งค่า เช็คอิน ผู้ติดต่อ อีเมล แผนที่ | แชท | `DeviceCommand.kt`, `DeviceActionHandlers.kt` | `DeviceCommandParserTest.kt`, `DeviceCommandTest.kt` | ใช้งานได้ |
| การ์ดยืนยันก่อนทำแทน, ประวัติการทำงาน, หยุดทั้งหมด | `ActionCard.kt`, `AuditScreen.kt` | `DefaultActionGate.kt`, `AuditStore.kt` | `DefaultActionGateTest.kt`, `AuditStoreTest.kt` | ใช้งานได้ |
| AI ภายนอกด้วยกุญแจของผู้ใช้ (`@ai`) ยืนยันทุกครั้ง | ตั้งค่า > AI ภายนอก, `ExternalAiScreen.kt` | `KtorExternalAiClient.kt`, `ExternalAiActionHandler.kt` | `ExternalAiActionHandlerTest.kt`, `ExternalAiStoreTest.kt` | ใช้งานได้ |
| สั่งคอมจากแชท (`@pc`) ยืนยันทุกครั้ง ผลกลับมาในแชทเดิม · `@pc` ในแชทที่มีผลแล้ว = คุยต่อ คอมปิดไปแล้วต้องเริ่มใหม่ | แชท, `ActionCard.kt` | `PcTaskAction.kt`, `PcChatTasks.kt`, `PcChatThreads.kt` | `PcTaskActionTest.kt`, `PcThreadListTest.kt` | ใช้งานได้ (Fold5) |
| Haku เสนองานค้าง ผู้ใช้จองให้ AI ทำไม่เกิน 5 งาน (`@job`, `@จอง`) คอมทำก่อน ไม่ได้ก็แชท AI · งานขึ้นในรายการงานเป็น "AI ทำ" รอดำเนินการ/กำลังดำเนินการ · `@job ทำงานที่จองไว้ใน Haku` เริ่มคิวและบอกสถานะ | แชทใหม่และแชท 14:00, `JobCard.kt`, `TaskBoardContent.kt` | `AiJob.kt`, `BookedJobs.kt`, `ExternalJobTools.kt` | `AiJobTest.kt`, `ExternalJobToolsTest.kt` | บางส่วน: ทางคอมใช้งานได้บน Fold5 · ข้อเสนอผ่านบนเครื่องจำลอง · ทางแชท AI รอทดสอบ |
| `/help` หัวข้อและตัวอย่างคำสั่ง แตะแล้วใส่ช่องพิมพ์ · หน้าสอน 7 หน้าพร้อมคลิป | `HelpCard.kt`, `TutorialScreen.kt` | `ChatHelp.kt`, `ChatTutorial.kt`, `TutorialClip.kt`, `assets/tutorial/` | `ChatHelpTest.kt`, `ChatTutorialTest.kt` | ใช้งานได้ (Fold5) |
| ตรวจบริบทล่าสุดที่ส่งให้โมเดล | ตั้งค่า, `ContextInspectorScreen.kt` | `ContextInspector.kt` | `ContextInspectorTest.kt` | ใช้งานได้ |

จะแก้เรื่องนี้เริ่มที่: `MainShell.kt#ChatTab`, ลำดับเลือกทางอยู่ที่ `MainShell.kt#answerWithoutModel` แล้ว `MainShell.kt#askOnce`

## เชื่อมต่อ

ฝั่งคอมและเซิร์ฟเวอร์อยู่ใน repo Haku Desktop (haku-desktop/desktop, haku-desktop/relay)

| ฟีเจอร์ | หน้าจอ | แกนโค้ด | เทสต์ | สถานะ |
|---|---|---|---|---|
| จับคู่ Haku Desktop ยืนยันรหัส 6 หลัก ให้คอมค้นและอ่าน | ตั้งค่า > เชื่อมคอมและแชท AI, `PcConnectScreen.kt` | `PcConnectController.kt`, `PcLinkClient.kt` | `PcConnectControllerTest.kt`, `PcLinkClientTest.kt` | รอทดสอบบนเครื่อง |
| เพิ่มแชท AI ผ่าน MCP, อนุญาตทุกคำขอ, ปลดล็อกชั่วคราว, ถอนสิทธิ์ | หน้าเดียวกัน, `AiChatSetupDialog.kt` | `ExternalMemoryGateway.kt`, `ExternalConsentNotifier.kt` | `ExternalMemoryGatewayTest.kt`, `ExternalConsentWiringTest.kt` | รอทดสอบบนเครื่อง |
| รับหรือไม่รับข้อเสนอโน้ต/แก้หน้าจากคอม | หน้าเดียวกัน | `ExternalNoteAcceptor.kt`, `ExternalPageEditor.kt` | `ExternalNoteAcceptorTest.kt`, `ExternalPageEditTest.kt` | รอทดสอบบนเครื่อง |
| A2A: ส่งงานให้คอมทำ หยุดได้ ส่งหน้าจากเมนูหน้า | `A2aTaskScreen.kt`, `A2aIntroScreen.kt` | `A2aTaskController.kt` | `A2aTaskControllerTest.kt` | รอทดสอบบนเครื่อง |
| คำถามและคำขออนุมัติจากคอม (ปลดล็อกก่อนอนุมัติ · เปิดแอปตอนยังไม่หมดเวลา จะเปิดแชทที่สั่งเองครั้งเดียว) เป็นการ์ดในแชท หน้า A2A ยังเป็นแผ่น | `PcPromptCard.kt`, `A2aQuestionSheet.kt`, `A2aApprovalSheet.kt` | `PcPromptHost.kt`, `A2aQuestionNotifier.kt`, `A2aApprovalNotifier.kt` | `A2aQuestionControllerTest.kt`, `A2aApprovalControllerTest.kt` | คำถามใช้งานได้ (Fold5) · อนุมัติด้วยการปลดล็อกรอทดสอบ |
| รายงานการเชื่อมต่อออกนอกเครื่อง 30 วัน | ความจำของ Haku | `ConnectionStore.kt` | `ConnectionStoreTest.kt` | ใช้งานได้ |

จะแก้เรื่องนี้เริ่มที่: `PcConnectHost.kt` (ตั้งค่า), `A2aTaskHost.kt` (A2A)

## ความเป็นส่วนตัวและตั้งค่า

| ฟีเจอร์ | หน้าจอ | แกนโค้ด | เทสต์ | สถานะ |
|---|---|---|---|---|
| เริ่มใช้ครั้งแรก สิทธิ์ปิดเป็นค่าเริ่ม | `OnboardingScreen.kt` | `OnboardingPresenter.kt`, `AppStart.kt` | `OnboardingPresenterTest.kt`, `AppStartTest.kt` | ใช้งานได้ |
| ล็อกแอปด้วยลายนิ้วมือ | ตั้งค่า > ล็อกแอป | `BiometricLock.kt` | `AppStartTest.kt` | ใช้งานได้ |
| เข้ารหัสข้อมูล และหน้าเมื่อกุญแจหาย | `KeyLostScreen.kt` | `DataKeys.kt`, `SealedFileSystem.kt` | `EncryptedDbTest.kt`, `SealedFileSystemTest.kt` | ใช้งานได้ |
| คำสั่งประจำ, ลืมรายข้อ รายหมวด ทั้งหมด, ให้กลับมาเขียนประเภทที่หยุด | ความจำของ Haku | `TransparencyPresenter.kt`, `ForgetEverything.kt` | `TransparencyPresenterTest.kt`, `ForgetTest.kt` | รอทดสอบบนเครื่อง (ลืมทุกอย่าง) |
| ส่งออกความจำเป็น Markdown | ความจำของ Haku | `MemoryExport.kt` | `PdpaExportTest.kt` | บางส่วน: `plan:STATUS.md` ระบุว่าไม่รวมตารางความสำคัญ คำชวน และบันทึกของนัด |
| สำรองและกู้คืนด้วยรหัสกู้คืน | `BackupScreen.kt` | `BackupManager.kt`, `RecoveryCode.kt` | `BackupArchiveTest.kt`, `RestoreApplierTest.kt` | รอทดสอบบนเครื่อง |
| โมเดล: ดาวน์โหลดแบบคิว หยุด/ต่อ นำเข้าไฟล์ ลบ สลับ Gemini Nano | `ModelManagerScreen.kt` | `ModelDownloader.kt`, `ModelImporter.kt` | `DownloadQueueTest.kt`, `ModelManagerPresenterTest.kt` | รอทดสอบบนเครื่อง |
| ตั้งค่า LLM (บริบท ความเร็ว) | `LlmSettingsScreen.kt` | `LlmSettings.kt`, `LlmSettingsPresenter.kt` | `LlmSettingsTest.kt`, `LlmSettingsPresenterTest.kt` | รอทดสอบบนเครื่อง (จอนอก) |
| คำลงท้ายและชื่อเรียก | `StyleSettingsScreen.kt` | `ProfileStore.kt` | `OnboardingPresenterTest.kt`, `EndingParticleTest.kt` | ใช้งานได้ |
| เลือกแอปที่ให้อ่านแจ้งเตือน (รวมเมล) | `NotificationAppsScreen.kt` | `NotificationAppsPrefs.kt`, `NotificationApps.kt` | `NotificationAppsTest.kt` | ใช้งานได้ |
| Haku Plus: ซื้อและกู้คืนการซื้อ (ทางเข้าซ่อนอยู่ `StatsTypes.kt#PLUS_FOR_SALE` = false) | `PlusScreen.kt` | `PlayBilling.kt`, `Entitlement.kt` | `EntitlementTest.kt`, `PlusOffersTest.kt` | บางส่วน: การซื้อจริงกับ Play Console ไม่ยืนยัน |
| ประกาศความเป็นส่วนตัว และสัญญาอนุญาต | `PrivacyNoticeScreen.kt`, `LicensesScreen.kt` | `OpenSourceNotices.kt` | ไม่พบ | ใช้งานได้ |
| ธีมมืดตามเครื่อง | ทุกหน้า | `HakuTheme.kt` | ไม่พบ | รอทดสอบบนเครื่อง |

จะแก้เรื่องนี้เริ่มที่: `MainShell.kt#SettingsTab`

## widget และทางลัด

ไม่มี launcher shortcut (ไม่มีไฟล์ shortcuts ใน res)

| ฟีเจอร์ | หน้าจอ | แกนโค้ด | เทสต์ | สถานะ |
|---|---|---|---|---|
| widget 7 ตัว: สรุปช่วงเวลา นัดถัดไป จดเร็ว ความคืบหน้าของปี งานสำคัญ แถบสัปดาห์ ปฏิทินเดือน | หน้าจอหลักของเครื่อง | `HakuWidget.kt`, `HakuWidgets.kt`, `CalendarWidgetsRenderer.kt` | `HomeWidgetTest.kt`, `WidgetTextTest.kt` | รอทดสอบบนเครื่อง |
| ตั้งค่า widget และติ๊กงานจาก widget | `WidgetConfigActivity.kt` | `WidgetConfigStore.kt`, `TasksWidgetRenderer.kt` | `WidgetConfigStoreTest.kt`, `WidgetTextFormatTest.kt` | รอทดสอบบนเครื่อง |
| จดเร็ว: บันทึก หรือ ทำเป็นงาน | tile "จด Haku", widget จดเร็ว | `QuickNoteActivity.kt`, `QuickNoteTile.kt` | `QuickNoteTest.kt` | ใช้งานได้ |
| แชร์เข้า Haku: สรุปข้อความ อ่านสลิป เก็บเอกสารเป็นหน้า | share sheet | `SharedIn.kt`, `MainActivity.kt` | `SlipTextTest.kt` | รอทดสอบบนเครื่อง (แชร์เอกสาร) |
| "จดเพิ่ม" จากแจ้งเตือนสรุป | การแจ้งเตือน | `NoteReplyReceiver.kt`, `BriefNotifier.kt` | ไม่พบ | ใช้งานได้ |

จะแก้เรื่องนี้เริ่มที่: `HakuWidgets.kt` (widget), `MainActivity.kt#takeShared` (share)

## มีในโค้ดหรือแผน แต่ผู้ใช้เข้าไม่ถึง

| เรื่อง | สิ่งที่มี | หลักฐานว่าเข้าไม่ถึง |
|---|---|---|
| เป้าฤดูนี้ (P5.11, หน้าแบบ `NGoals.dc.html`, `NGoalSetup.dc.html`) | `GoalStore.kt#putGoal`, การ์ดใน `WorkspaceScreen.kt#onOpenGoals` และแถวในหน้าวันนี้ | หน้าจอเป็นตัวอย่าง (`GoalsScreen.kt`) · ไม่มีโค้ดใน production เรียก putGoal; `NotesHost.kt` ไม่ส่ง onOpenGoals การ์ดจึงกดไปไหนไม่ได้ |
| ขั้นของเป้า และทบทวนสัปดาห์ (`NWeekReview.dc.html`) | `GoalStore.kt#putStep`, `GoalStore.kt#putReview` | ไม่มีผู้เรียกนอก store และเทสต์ |
| เวลาตรงเป้า (เครื่องหมายทำแล้วของเหตุการณ์) | `EventMarkStore.kt`, `EventMarkRepository.kt#mark` | production เรียกแค่ลบของเก่าและล้างตอนลืม ไม่มีการ mark |
| ทักเมื่อถึงสถานที่ (P5.4) | `PlaceStore.kt#setArrivalNudge`, ส่งออกใน `MemoryExport.kt` | ไม่มี UI เรียก setArrivalNudge และไม่พบตัวทักตอนถึง |
| ยอดรายรับรายจ่าย | `ExpenseStore.kt#range` | ไม่มี presenter หรือหน้าจอเรียก |
| เครื่องที่บ้าน (Home Node) | `HomeNodeScreen.kt` เปิดจากความจำของ Haku ได้ | เป็นหน้าเปล่า ขึ้น "เร็ว ๆ นี้" ไม่มีการเชื่อมต่อ |
| haku-host: สั่ง AI CLI บน PC (P7.0) | `host/PROTOCOL.md`, `host/server.go` | แอปมือถือไม่มี client (พบแค่ comment ใน `ActionContract.kt`); ทางใช้จริงคือ A2A กับ Haku Desktop |
| เมนู `/` ข้อ ประชุม ตารางเวลา ฐานข้อมูล | `editor/SlashMenu.kt#comingSoon` | กดไม่ได้ ทั้งที่อัดประชุมกับแผนมีทางเข้าอื่นแล้ว |
| "สรุปประชุมจากเสียง" ใน Plus | `PlusScreen.kt` ติดป้าย "เร็ว ๆ นี้" | ฟีเจอร์อัดประชุมใช้ได้แล้วโดยไม่ตรวจสิทธิ์ Plus ข้อความจึงขัดกับของจริง |
| เวลาหน้าจอ | `ScreenTimeReader.kt`, `ScreenTime.kt#ScreenTimeStore` | `PACKAGE_USAGE_STATS` อยู่ใน debug manifest เท่านั้น และไม่มีปุ่มพาไปเปิดสิทธิ์ |
| หน้ารวมชิ้นส่วน UI | `ComponentShowcase.kt` | ใช้เฉพาะ `ShowcaseActivity.kt` ใน debug |
| เตรียมข้อมูลก่อนประชุม (P5.7), คลังไฟล์ Google Drive (P5.13), นาฬิกา (P6.5) | `plan:02-แผนพัฒนารายเฟส.md` | ไม่พบโค้ด; มีแค่การเตรียมงานของวันพรุ่งนี้ |
| รูปที่เพิ่งบันทึก เสนอให้ส่งต่อ (P4.9) | `docs/CHECKLIST.md` | ยังไม่เริ่ม รอเจ้าของเลือกแบบ |
