# ALERTS: ข้อควรรู้ก่อนแก้โค้ด และการแจ้งเตือนของ Haku (mobile)

ตรวจกับ `main` ที่ commit `baac93a` (22 ธ.ค. 2026) ใช้คู่กับ [BACKEND-MAP](BACKEND-MAP.md) และ [FRONTEND-MAP](FRONTEND-MAP.md)
ส่วนที่ 1 คือกับดักที่ยังมีผลกับโค้ดปัจจุบัน ส่วนที่ 2 คือการแจ้งเตือนทุกชนิดและการ์ดที่ให้ผู้ใช้ตัดสิน

## ส่วนที่ 1: ข้อควรรู้ก่อนแตะแต่ละส่วน

### ข้อมูลและกุญแจ: ปัญหาที่ยังเปิดอยู่

| อาการ | ต้นเหตุ | กติกาตอนแก้ | หลักฐาน | การแก้ |
|---|---|---|---|---|
| "อนุญาตครั้งเดียว" ให้ AI ภายนอก เจ้าของเห็นคำค้นหนึ่ง แต่ AI ส่งคำค้นอื่นแทนได้ภายใน 10 นาที | grant จำแค่ชื่อเครื่องมือ ไม่จำคำค้น คำขอที่ค้างอยู่ก็ไม่อัปเดตข้อความภายใน 2 นาที | ผูก query/question/category กับคำขอและ grant | `ExternalMemoryGateway.kt#allowedTool` · `plan:AUDIT-2026-12-21.md` ควรแก้ก่อน ข้อ 1 | ยังไม่ทำ |
| ถาม "เกี่ยวกับหน้านี้" แล้วปิดก่อนตอบเสร็จ คำถามและคำตอบไปโผล่ในแชทอื่น | `resetChat` ไม่ยกเลิกงานของ `submit` | `submit` ต้องจำ session ตอนเริ่ม แล้วทิ้งผลถ้า session เปลี่ยน | `MainShell.kt#resetChat` · AUDIT ข้อ 2 | ยังไม่ทำ |
| ปิดการจับข้อมูลแล้ว งานหาพิกัดที่ค้างยังบันทึกและตั้ง geofence ได้ | เช็ก `isEnabled` แค่ตอนรับ broadcast ไม่เช็กซ้ำหลัง `takeFix` | เช็กสวิตช์ซ้ำหลังทุกจุดรอ | `LocationWakeReceiver.kt#takeFix` · AUDIT ระดับกลาง | ยังไม่ทำ |
| หมวดที่หน้าล็อกทุกหน้า ชื่อหมวดยังถูกส่งให้ AI ภายนอก | `listCategories` ส่งหมวดพร้อม `lockedCount` | เจ้าของยังไม่ตัดสินว่าตั้งใจหรือไม่ | `CoreMemorySource.kt#lockedCount` · AUDIT ระดับกลาง | ไม่ยืนยัน |
| กู้หน้าที่ลบ แล้วแอปดับกลางทาง ได้หน้าเปล่า | เขียนหน้าและบล็อกแยกสองครั้ง | เขียนใน transaction เดียว | `DeletedPageHolder.kt#restore` | ยังไม่ทำ |
| ไฟล์โมเดลเสียแต่ขนาดถูกจะถูกรับ | ตรวจแค่ขนาด ไม่ตรวจ SHA-256 | อย่าถือว่าดาวน์โหลดสำเร็จเท่ากับไฟล์ถูกต้อง | `ModelDownloader.kt#isComplete` · AUDIT ระดับกลาง | ยังไม่ทำ |

ข้ออื่นใน `plan:AUDIT-2026-12-21.md` (UI ระดับกลางและต่ำ) ไม่ได้ตรวจซ้ำกับโค้ดในรอบนี้

### ข้อมูลและกุญแจ: กติกาที่ห้ามพัง

| ห้าม / ต้อง | ถ้าพังจะเกิดอะไร | หลักฐาน |
|---|---|---|
| ห้าม uninstall บนเครื่องที่มีข้อมูลจริง ลงทับด้วย `install -r` | กุญแจ Keystore และข้อมูลหาย ไม่มี cloud backup หรือ device transfer | `data_extraction_rules.xml` · `plan:ปัญหาและการแก้.md` เครื่องมือ |
| ห้ามสร้างกุญแจใหม่หรือล้างข้อมูลเองเมื่อเปิดไม่ได้ Keystore สะดุดชั่วคราวไม่ใช่กุญแจหาย | ข้อมูลจริงกลายเป็นอ่านไม่ได้ถาวร | `DataKeys.kt#inspect` · `MainActivity.kt#DataKeyStatus` |
| SQLCipher เปิดไม่ได้ต้องเก็บไฟล์ไว้ ตัว default ของไลบรารีจะลบ | ฐานข้อมูลถูกลบเพราะกุญแจผิด | `DataKeys.kt#keepFile` |
| โหลดโปรไฟล์ไม่ได้ ห้ามใช้ `ProfileRecord` ค่าเริ่มต้นแทน | ข้ามล็อกแอปและเขียนทับโปรไฟล์จริง | `MainActivity.kt#loadFailed` |
| store ใหม่ต้องใส่ครบสามที่: สำรอง/กู้คืน, ลืมทุกอย่าง, ล้างหลังกุญแจหาย | ข้อมูลหายตอนกู้คืน หรือค้างหลังสั่งลืม (เคยเกิดกับไฟล์แนบ `b7327bd`) | `BackupArchive.kt#INCLUDED_FILE_ROOTS` · `ForgetEverything.kt` · `DataKeys.kt` |
| ของที่ผู้ใช้ลบต้องไม่กลับมาเมื่อรันซ้ำ | ไดอารี เหตุการณ์ หรือความจำที่ลบแล้วโผล่อีก | `CaptureEventRepository.kt` · `DiaryLedgerStore.kt#markDeleted` · `DreamEngine.kt#syncForgotten` |
| ที่มา EXTERNAL และ SYSTEM ห้ามเข้าความจำถาวร | ข้อความจากภายนอกกลายเป็นข้อเท็จจริงของผู้ใช้ | `MemoryModels.kt#canBePermanent` · `MemoryRepository.kt#ProvenanceNotAllowedException` |
| งานโมเดลที่ช้า ต้องอ่านข้อมูลใหม่ก่อนเขียนผล | สรุปข้อความที่ผู้ใช้เพิ่งลบหรือสั่งลืม | `NightlyWorker.kt` · `MainShell.kt#discarded` |
| release log ห้ามมีข้อความ ชื่อคน สถานที่ เวลา event id ใช้ `BuildConfig.DEBUG` กั้น | ข้อมูลส่วนบุคคลหลุดใน logcat | `LocationWakeReceiver.kt` · `HakuNotificationListener.kt` · `BriefWorker.kt` |
| notification listener ต้องเรียก `mayRead` ก่อนแตะ extras และไม่เก็บข้อความดิบ | อ่านแอปที่ผู้ใช้ไม่ได้เปิดสวิตช์ (PDPA) | `HakuNotificationListener.kt#mayRead` · [docs/permissions.md](../permissions.md) |
| วิดเจ็ตต้องซ่อนข้อความเมื่อเปิดล็อกแอป ยกเว้นผู้ใช้เปิด "show when locked" ของวิดเจ็ตนั้น จดเร็วบนจอล็อกเขียนได้อย่างเดียว | ไดอารีอ่านได้จากจอล็อก | `HakuWidgets.kt#showWhenLocked` · `QuickNote.kt` |
| คีย์ของ MCP และ AI ภายนอกห้ามตาม redirect ห้าม log ห้ามใส่ใน exception | คีย์หลุดไปโฮสต์อื่น | `KtorMcpClient.kt#followRedirects` · `KtorExternalAiClient.kt#followRedirects` |

### เครือข่ายและ Desktop (ฝั่งมือถือ)

| อาการ / กติกา | ต้นเหตุหรือเหตุผล | หลักฐาน |
|---|---|---|
| นาฬิกามือถือเพี้ยนเกิน 60 วินาที หน้าเชื่อมคอมขึ้น "คอมออฟไลน์" ทั้งที่คอมเปิดอยู่ | Desktop ตอบ 401 `clock_skew` มือถือ retry โดยไม่เลิกจับคู่ ข้อความบนจอไม่บอกเรื่องเวลา | haku-desktop/desktop/server/phoneLinkHub.ts (`CLOCK_SKEW_MS`) · `PcLinkClientTest.kt` · `plan:STATUS.md` ยังไม่ได้ทดสอบ หมวด D3b |
| อนุมัติงานเขียนไฟล์บนคอมต้องผ่านการปลดล็อกในแอปเท่านั้น ห้ามเพิ่มปุ่มอนุญาตบนแจ้งเตือน | แตะจากจอล็อกจะแก้ไฟล์บนคอมได้ | `A2aApprovalNotifier.kt` · `PcPromptHost.kt#PcApprovalSheetHost` |
| ลิงก์แชท AI (cloud) ห้ามส่งคำขอ A2A และปุ่มอนุญาตต้องปลดล็อกก่อน ลิงก์ Desktop ไม่บังคับปลดล็อก | เซิร์ฟเวอร์กลางถูกยึดต้องทำอะไรไม่ได้เอง | `PcConnectService.kt#allowA2aNotify` · `ExternalConsentNotifier.kt#setAuthenticationRequired` · `A2aNotifyRefusedOnAiChatTest.kt` |
| คำขอ consent จากแชท AI ค้างได้ไม่เกิน 8 รายการ | กันเซิร์ฟเวอร์ที่ถูกยึดยิงแจ้งเตือนถล่ม | `ExternalMemoryGateway.kt#MAX_PENDING_CLOUD_REQUESTS` |
| ปัญหาฝั่ง Gateway (นับ IPv6 ผิด, ตาราง enrolled ไม่มีเพดาน) อยู่ใน repo haku-desktop | ดู haku-desktop/docs/dev/ALERTS.md | `plan:AUDIT-2026-12-21.md` ข้อ 3 และ 4 |

### โมเดลในเครื่อง

| อาการ | ต้นเหตุ | กติกา | หลักฐาน |
|---|---|---|---|
| คำตอบถัดไปช้า 15 ถึง 20 วินาที หรือค้าง | สร้าง `EmbeddingEngine` ขณะ LLM เปิดอยู่ | โหลด embedder ก่อน LLM เสมอ และเช็กใต้ lock ของ `SharedEngines` | `AppGraph.kt#warmth` · `LiteRtLocalModel.kt#whenNoneOpen` |
| ไฟล์ cache ของ GPU ชนกัน | embedder กับ LLM ใช้ cache dir เดียวกัน | embedder ใช้ `cacheDir/embed` | `AppGraph.kt#"embed"` |
| engine สองตัวเกินแรม | เปิดพร้อมกัน | ใช้ `SharedEngines.acquire` และ `release` เท่านั้น | `LiteRtLocalModel.kt#SharedEngines` |
| GPU ใช้ไม่ได้บน Adreno แล้วตกไป OpenGL ที่ล้ม | Android ซ่อน vendor OpenCL | คง `uses-native-library` สองบรรทัดใน manifest | `main/AndroidManifest.xml#libOpenCL.so` |
| speculative decoding (MTP) โหลดช้าและกินแรมเพิ่ม | ผลวัด 11-03: โหลด 3.8 เป็น 6.4 วินาที | ค่าเริ่มต้นปิด | `plan:ปัญหาและการแก้.md` โมเดลบนเครื่อง · `LocalModel.kt` |
| คิวดาวน์โหลดโมเดล: ไฟล์เสียแต่ขนาดถูก, คิวค้าง, ตัวที่หยุดกลับมาโหลดเอง | ลำดับ start/pause/delete/resume ชนกัน (เกิดใน `3376177` แก้ใน `5b1cd93`) | ก่อนและหลังแก้ `ModelDownloader.kt` หรือ `DownloadQueue.kt` รัน skill นี้ | `verify-model-download-queue/SKILL.md` |
| คำตอบสรุปมีตัวเลขผูกผิดเรื่อง | ตัวตรวจเช็กแค่ว่าตัวเลขมีอยู่ในบันทึก | อย่าถือว่าผ่านตัวตรวจแปลว่าถูก | `plan:ปัญหาและการแก้.md` สรุปตอนเย็น |

### เบื้องหลังและแบตเตอรี่

| อาการ | ต้นเหตุ | กติกา | หลักฐาน |
|---|---|---|---|
| ถามจาก broadcast แล้วไม่มีคำตอบ thread ค้างใน driver GPU | cached-apps freezer แช่โปรเซสหลัง `onReceive` จบ | งานโมเดลนอกหน้าจอต้องอยู่ใน WorkManager หรือ foreground service ห้ามแค่ `scope.launch` จาก receiver | `AskDebugReceiver.kt#DebugJob` · `plan:ปัญหาและการแก้.md` |
| NightlyWorker ไม่เคยรัน | constraint idle ไม่เกิดบนเครื่องที่จอค้างตอนชาร์จ | เหลือแค่ constraint ชาร์จ | `NightlyWorker.kt` |
| โมเดลถูกปล่อยเมื่อแอปลงเบื้องหลัง คำถามแรกจึงช้า | ตั้งใจ: `onTrimMemory` ระดับ UI_HIDDEN ขึ้นไปหยุด warmth | ตัวเลขความเร็วตอนอุ่นต้องวัดตอนแชทเปิดอยู่ | `HakuApplication.kt#onTrimMemory` |
| บริการหน้าจอดับแล้วงานหยุด | ไม่มี wake lock หรือ wake lock หมดอายุ | อัดประชุมและดาวน์โหลดใช้ wake lock 4 ชั่วโมงและต่ออายุทุกช่วง | `MeetingRecorderService.kt#WAKE_LOCK_TIMEOUT_MS` · `ModelDownloadService.kt#WAKE_LOCK_TIMEOUT_MS` |
| แอป crash ตอนหยุดบริการเร็ว | `stopService` ก่อน `onStartCommand` เรียก `startForeground` | ให้ service ดู `busy` แล้วหยุดตัวเอง | `ModelDownloader.kt#stopService` |
| เส้นทางรายวันไม่ครบ | ได้สิทธิ์ตำแหน่งแค่ "ขณะใช้แอป" | เช็ก `ACCESS_BACKGROUND_LOCATION` ก่อนโทษโค้ด | `CaptureController.kt#ACCESS_BACKGROUND_LOCATION` · `plan:STATUS.md` ผลบน Fold5 22 ธ.ค. |
| สรุปหรือเตือนมาช้าหรือหายไปทั้งวัน | WorkManager อาจช้าใน Doze และช้าเกิน 2 ชั่วโมงจะข้าม | อย่าสัญญาเวลาตรงเป๊ะใน UI | `DailyBrief.kt#LATE_LIMIT_MS` · `Task.kt#REMINDER_LATE_LIMIT_MS` |

### UI

| อาการ | ต้นเหตุ | กติกา | หลักฐาน |
|---|---|---|---|
| แตะแจ้งเตือนแล้วแชทหรือหน้าไม่เปิด | ล้าง state ที่เป็น key ของ `LaunchedEffect` ก่อน suspend ทำให้ effect ถูกยกเลิก | ล้างเป็นบรรทัดสุดท้าย แชทแก้แล้ว หน้าโน้ต (`openPageId`) ยังไม่แก้ | `MainShell.kt#openChatSessionId` · AUDIT ข้อ 7 |
| สระและวรรณยุกต์เพี้ยนตอนพิมพ์ในหน้าบล็อก | เขียนทับ `TextFieldValue` ระหว่าง IME composition | ห้ามเขียนทับเมื่อ `composition != null` | `PageBlockRow.kt#composition` · `BlockInputInterpreter.kt#isComposing` |
| คีย์บอร์ดดันช่องพิมพ์สองรอบ | `adjustResize` ซ้อนกับการ pan | คง `adjustResize` และใช้ insets | `main/AndroidManifest.xml#adjustResize` |
| กันแคปจอใน dialog ไม่ได้ผล | ตั้ง flag ที่ window ของ activity ไม่ถึง window ของ dialog | ใช้ `securePolicy` ของ dialog | `A2aApprovalSheet.kt#FLAG_SECURE` · commit `1bc1111` |
| การ์ดนัดเขียนทับคำถามที่ถามระหว่างรอ | ใช้รายการแชทค่าเก่าหลัง insert ปฏิทิน | อ่านรายการล่าสุดก่อนเขียน | `MainShell.kt#latestTurns` |

### ภาษาไทย

| อาการ | ต้นเหตุ | กติกา | หลักฐาน |
|---|---|---|---|
| "31 ก.พ." หรือ "วันที่ 31" ได้นัดต้นเดือนถัดไปเงียบ ๆ | `parseUtc` ไม่ปฏิเสธวันที่เกิน และ parser ไม่ตรวจกลับ (ยังไม่แก้) | ตรวจด้วย round-trip แบบ `validDayOrNull` | `AppointmentParser.kt#dateToEpochDay` · `NotificationWorkRule.kt#validDayOrNull` |
| "วันศุกร์หน้า" ได้ศุกร์นี้ "อาทิตย์หน้า" ได้วันอาทิตย์ที่จะถึง | `extractDueDay` ไม่อ่านคำว่า "หน้า" (ยังไม่แก้) | อย่าเชื่อ due day จากแจ้งเตือนที่มีคำนี้ | `NotificationWorkRule.kt#extractDueDay` · AUDIT ข้อ 6 |
| ค้นคำไทยไม่เจอหรือคะแนนผิด | ไม่เว้นวรรค และ unicode61 ตัดที่สระวรรณยุกต์ | ข้อความทุกชิ้นผ่าน `TextPipeline` ก่อนทำดัชนีหรือเทียบ เก็บต้นฉบับไว้ | `TextPipeline.kt` · `SearchIndexStore.kt#unicode61` |
| อ่านบันทึกรายวันขาดช่วงเช้ามืด | ไฟล์ daily ตั้งชื่อตามวัน UTC | อ่านวันท้องถิ่นผ่าน `DiaryComposer.readDay` | `DiaryComposer.kt#readDay` |
| คำลงท้ายผิด (นะค่ะ) หรือคำอย่าง "ปีหน้า" "ชนะ" ถูกตัด | จับท้ายคำแบบ suffix | เพิ่มคำยกเว้นใน `NOT_SOFTENER` | `DiaryTypes.kt#NOT_SOFTENER` |
| ตัวตรวจสรุปตีกลับชื่อสถานที่ที่โมเดลสะกดถูก | ข้อมูลต้นทางกด Shift ผิดบนแป้นเกษมณี | ทำความสะอาดก่อนเข้า prompt | `PlaceNames.kt#unshiftTypos` |
| คำถามความรู้ทั่วไปถูกส่งไปค้นไดอารี | คำเดียวซ้ำกับบันทึก | แก้ router ต้องรันชุดวัดคำตอบเรื่องชีวิตเทียบ baseline | `ChatPresenter.kt` · `plan:STATUS.md` ยังไม่ได้ทดสอบ หมวด ก |

### build และ release

| กติกา | รายละเอียด | หลักฐาน |
|---|---|---|
| ไฟล์เซ็น release อยู่นอก git | ไม่มีไฟล์จะได้ release ที่ไม่เซ็นโดยไม่ error | `androidApp/build.gradle.kts#signingProps` |
| รอบอัป Play ถัดไป versionCode ต้อง 12 ขึ้นไป และประกาศ FGS แบบ dataSync | ตอนนี้ในโค้ดคือ 11 | `androidApp/build.gradle.kts#versionCode` · `plan:STATUS.md` ยังไม่ได้ทดสอบ หมวด ด |
| ตำแหน่งเบื้องหลังเสี่ยงถูก Play ปฏิเสธ | ต้องมี prominent disclosure และวิดีโอ | [docs/permissions.md](../permissions.md) |
| เครื่องมือ debug อยู่ใน `src/debug` เท่านั้น | receiver ทดสอบห้ามเข้า main manifest | `androidApp/src/debug/AndroidManifest.xml` |
| เอกสารสิทธิ์และ path เก่า | ต้น permissions.md ยังบอกว่าไม่มีหน้าขอสิทธิ์ และ `CLAUDE.md` ชี้ path `F:\` | `OnboardingHost.kt` · `CLAUDE.md` |

### ทดสอบบนเครื่อง

| กติกา | เหตุผล | หลักฐาน |
|---|---|---|
| ปลดล็อกจอก่อนวัดหรือขับหน้าจอ | จอล็อกแล้วแอปถูกแช่ | `plan:ปัญหาและการแก้.md` เครื่องมือ |
| ถามผ่าน adb ทุกครั้งเป็นการวัดแบบเย็น | จบ job แล้วโมเดลถูกปล่อย | `plan:ปัญหาและการแก้.md` โมเดลบนเครื่อง |
| ห้ามลอง "ลืมทุกอย่าง" หรือกู้คืนทับข้อมูลจริง | ย้อนกลับไม่ได้ | `plan:STATUS.md` ยังไม่ได้ทดสอบ |
| ลองแจ้งเตือนของ listener ด้วย `dumpsys notification` | listener ไม่มี log และอ่านเฉพาะแจ้งเตือนที่เข้าหลังเปิดสิทธิ์ | `plan:ปัญหาและการแก้.md` |

## ส่วนที่ 2: การแจ้งเตือนที่ผู้ใช้เห็น

### ช่องแจ้งเตือน

"เนื้อหาจอล็อก" คือ public version ที่ระบบแสดงเมื่อผู้ใช้ตั้งให้ซ่อนเนื้อหาละเอียดอ่อน ถ้าตั้งให้แสดงทั้งหมด ข้อความเต็มและปุ่มจะขึ้นบนจอล็อก

| ช่อง (id) | ทริกเกอร์ | ความสำคัญ / ID | ข้อจำกัด | เนื้อหาจอล็อก | ไฟล์ |
|---|---|---|---|---|---|
| สรุปประจำวัน (`daily-brief`) | สรุปเช้า 07:30, เตรียมงานบ่าย 14:00, เย็น 21:00 (ค่าเริ่มต้น ผู้ใช้เปิดเอง) มีปุ่ม "จดเพิ่ม" ในเช้าและเย็น · ทุกแบบบันทึกลงแชท "เตรียมงานกับ Haku" ก่อน แล้วแตะแจ้งเตือนเปิดแชทนั้น | DEFAULT · 7300 ถึง 7302 | ชนิดละครั้งต่อวัน ช้าเกิน 2 ชม. ข้าม ไม่มีอะไรจะเล่าไม่แจ้ง บ่ายติดเพดานรวมและ quiet hours | ข้อความกลาง ไม่มีเนื้อหา | `BriefNotifier.kt` · `BriefWorker.kt` · `NoteReplyReceiver.kt` |
| สร้างนิสัยที่ดี (`small-habits`) ไม่มีเสียง | ตามเวลา หลังนัด ถึงสถานที่ หรือปลดล็อก (หลัง 05:00 เฉพาะตอน process อยู่) ของนิสัย พลาด และครบ 7/21/66 มีปุ่ม "ทำแล้ว" "ไว้พรุ่งนี้" | DEFAULT · 7600 + tag | นิสัยละครั้งต่อวัน ติดเพดานรวมและ quiet hours · รอทดสอบบนเครื่อง | "Haku มีเรื่องนิสัยเตือนคุณ" | `HabitNotifier.kt` · `HabitReminderWorker.kt` · `HabitActionReceiver.kt` |
| เตือนงานและตามงาน (`task-reminders`) | 09:00 วันก่อนและวันครบกำหนดของงานที่รอคน หรือเวลาที่ตั้งเอง | DEFAULT · 7500 + tag | ช้าเกิน 2 ชม. ข้าม ถ้าแจ้งเตือนถูกปิดก็บันทึกว่าเตือนแล้ว ไม่มีรอบซ้ำ ไม่นับในเพดานรวม | "Haku มีเรื่องงานเตือนคุณ" | `TaskReminderWorker.kt` |
| เตือนตามเงื่อนไข (`intent-reminders`) | "ถ้า/เมื่อ ... ให้เตือน" เจอเหตุการณ์จับข้อมูลหรือโน้ตที่ตรง | DEFAULT · 7400 + tag | ค่าเริ่ม 1 ครั้ง สูงสุด 30 มี cooldown ถ้าแจ้งไม่ได้จะไม่นับครั้ง | "Haku มีเรื่องเตือนตามที่คุณตั้งไว้" | `IntentNotifier.kt` · `AppGraph.kt#fireIntents` |
| นัดจากแชท (`appointment-offers`) | listener หรือเมนูเลือกข้อความเจอนัด มีปุ่ม "เพิ่ม" "ไม่ใช่" | HIGH · 7610 + tag = id ข้อเสนอ | gate รับไม่เกิน 5 ครั้งต่อ 60 วินาทีต่อคำสั่งและต้นทาง เก็บข้อเสนอไม่เกิน 20 ผลลัพธ์หายเองใน 8 วินาที | "Haku พบข้อความที่น่าจะเป็นนัด" | `AppointmentOfferNotifier.kt` · `AppointmentOfferReceiver.kt` |
| คำขออนุมัติงานบนคอม (`a2a_approval`) | Desktop ขออ่าน สร้าง หรือแก้ไฟล์ แตะแล้วเปิดแอปเพื่อปลดล็อก ไม่มีปุ่มอนุญาต | HIGH · 7960 + tag | หายเองใน 90 วินาที · เปิดแอปทันเวลา แชทที่สั่งเปิดเองครั้งเดียว (รอทดสอบ) · จอดับรอทดสอบบนเครื่อง | "Haku Desktop ขออนุมัติการทำงาน" | `A2aApprovalNotifier.kt` |
| Claude ถามบนมือถือ (`a2a_question`) | Claude บนคอมถามเจ้าของ | HIGH · 7961 + tag | หายเองใน 300 วินาที ไม่มีตัวคำถาม · แตะแล้วเปิดแชทที่สั่ง (ผ่านบน Fold5) · เปิดแอปทันเวลา แชทนั้นเปิดเองครั้งเดียว (รอทดสอบ) · จอดับรอทดสอบบนเครื่อง | "Claude ถามคุณ" | `A2aQuestionNotifier.kt` |
| งานบนคอมเสร็จ (`pc_task_done`) | ผลจาก `@pc` หรือคอมมาถึง (done/failed ไม่รวมที่หยุดเอง) และเรื่องนั้นไม่ได้อยู่บนจอ แตะแล้วเปิดเรื่องนั้น | DEFAULT · 7962 + tag `session:topic` (หนึ่งอันต่อเรื่อง) | คอมส่ง `haku/a2a_turn_ready` หรือลิงก์ต่อกลับ = sync แม้ไม่เปิดจอ · ผ่านบน Fold5 ตอนจอเปิด (ราว 5 วินาที) · จอดับนานรอทดสอบ | "งานบนคอมจบแล้ว" ไม่มีชื่องาน | `PcTaskNotifier.kt` |
| งานที่จองไว้เสร็จ (`pc_task_done`) | คอมหรือแชท AI ส่งผลงานที่จองไว้ แตะแล้วเปิดแชทของงานนั้น | DEFAULT · 7962 + tag | คอมเริ่มงานได้เฉพาะตอนแอปยังทำงานอยู่ · รอทดสอบบนเครื่อง | "งานที่จองไว้เสร็จแล้ว" ไม่มีชื่องาน | `BookedJobs.kt` |
| คำขอเข้าถึงจาก AI ภายนอก (`external_access`) | AI ภายนอกขออ่านหรือปลดล็อกหน้า มีปุ่มอนุญาตและไม่อนุญาต | HIGH · 7900 + tag | ไม่ตอบ 2 นาทีแล้วถูกถามซ้ำได้ cloud ต้องปลดล็อกก่อนกดอนุญาต · กดจากจอล็อกรอทดสอบบนเครื่อง | ชื่อการเชื่อมต่อ ไม่มีคำค้นหรือชื่อหน้าล็อก | `ExternalConsentNotifier.kt` · `ExternalConsentReceiver.kt` |
| คำขอเดียวกัน: ข้อเสนอโน้ตใหม่ | Desktop หรือแชท AI เสนอโน้ต | HIGH · 7901 + tag แยกต้นทาง | ค้างหนึ่งใบต่อต้นทาง | ชื่อต้นทาง ไม่มีเนื้อโน้ต | `ExternalConsentNotifier.kt#showProposalNotice` |
| เชื่อมคอม / เชื่อมแชท AI (`pc_connect`, `pc_connect_ai_chat`) | ค้างระหว่าง foreground service มีปุ่มปิด | LOW · 7950, 7952 | ผูกกับอายุ service | "Haku เชื่อมต่อกับ ... อยู่" | `PcConnectService.kt` |
| กำลังอัดและถอดความประชุม (`meeting_recording`) | อัดเสียงและถอดความ แสดงความคืบหน้า | LOW · 7701 | wake lock 4 ชม. | "อัดประชุม" | `MeetingRecorderService.kt` |
| ผลการบันทึกประชุม (`meeting_recording_result`) | สำเร็จ ไม่พบเสียง หรือล้มเหลว | DEFAULT · 7702 | ใบล่าสุดทับใบเก่า | "อัดประชุม" | `MeetingRecorderService.kt#postResultNotification` |
| ดาวน์โหลดโมเดล AI (`model_download`) | ดาวน์โหลดโมเดล มีปุ่มหยุดชั่วคราว | LOW · 7703 | อัปเดตไม่ถี่กว่า 1 วินาที · ปุ่มหยุดรอทดสอบบนเครื่อง | "กำลังดาวน์โหลดโมเดล AI" | `ModelDownloadService.kt` |

ข้อควรระวัง: แจ้งเตือน "นัดจากแชท" แยกกันด้วย tag ต้อง post และ cancel ด้วย tag คู่กับ `AppointmentOfferNotifier.kt#NOTIFICATION_ID` เสมอ

### กติการ่วม

| เรื่อง | พฤติกรรม | ไฟล์ |
|---|---|---|
| สิทธิ์ `POST_NOTIFICATIONS` | ถามครั้งเดียวตอนเปิดแอปครั้งแรก และถามอีกเมื่อเปิดสรุป หรือฟีเจอร์ตั้ง `needNotifications` ปฏิเสธแล้วขึ้น toast บอกทางเปิดในตั้งค่าเครื่อง (permissions.md บอกว่าถามเฉพาะตอนเปิดสรุป โค้ดถามตอนเปิดครั้งแรกด้วย) | `MainShell.kt#notifications_asked` |
| ตรวจก่อนแจ้ง | สิทธิ์ แอปไม่ถูกปิดแจ้งเตือน และช่องไม่ถูกปิด | `NotifyAccess.kt#canPost` |
| เพดานรวมต่อวัน | ค่าเริ่ม 4 ใช้กับสรุปบ่ายและนิสัย สรุปเช้าเย็นไม่ถูกกั้นแต่ถูกนับ | `NudgeBudget.kt` · `ProfileStore.kt#DEFAULT_BRIEF_MAX_PER_DAY` |
| quiet hours และ muted kinds | มีใน logic และไฟล์โปรไฟล์ ไม่มีหน้าตั้งค่าให้ผู้ใช้ | `ProfileStore.kt#quietFromMinute` |
| ลืมทุกอย่าง | ยกเลิกแจ้งเตือนทั้งหมด ล้างตัวนับและคิวเตือน | `AppGraph.kt#cancelAll` |
| นัดจากแจ้งเตือนที่มีในปฏิทินแล้ว | ไม่เสนอ | `HakuApplication.kt#alreadyThere` |

### การ์ดในแอปที่ให้ผู้ใช้ตัดสิน

| การ์ด | ทริกเกอร์ | ข้อจำกัด | ไฟล์ |
|---|---|---|---|
| การ์ดคำสั่งในแชท | เครื่องมือระดับ CONFIRM หรือ BIOMETRIC (ปฏิทิน เครื่อง MCP `@ai` และ `@pc` ที่ส่งออกนอกเครื่อง) | ไม่รันจนกดยืนยัน ยกเว้นเครื่องมือ MCP ที่ผู้ใช้ตั้งอนุญาตเสมอ มีคำสั่งหยุดทั้งหมด | `ActionCard.kt` · `DefaultActionGate.kt#stopAll` · `ExternalAiActionHandler.kt` |
| การ์ดนัดในแชท | พิมพ์หรือเลือก `@ปฏิทิน` แล้วได้ร่างนัด | เตือนเวลาชนบนการ์ด | `AppointmentCard.kt` |
| สิ่งที่รอตัดสินในหน้าวันนี้ | ข้อเสนอนัดที่เก็บไว้ (ยังอยู่แม้ปิดแจ้งเตือน) | ไม่เกิน 20 หมดอายุเมื่อเลยเวลานัด ขอสิทธิ์ปฏิทินตอนกดยืนยัน | `DecisionsSection.kt` · `OfferDecisionHandler.kt` · `PendingOfferStore.kt#MAX_KEPT` |
| ชวนเปิดสรุปบ่าย | หน้าวันนี้เมื่อยังไม่เปิด | ปิดแล้วจำไว้ | `HomeBriefScreen.kt` · `ProfileStore.kt#afternoonInviteDismissed` |
| ข้อเสนองานและคำตอบในแท็บตามงาน | ข้อความ `#tag` หรือคำตอบของงานที่มอบ | ส่งคำตอบรับทราบไม่เปลี่ยนสถานะงาน | `FollowScreen.kt#TaskProposalCard` |
| เมลสำคัญ และร่างตอบ | แจ้งเตือนเมลของแอปที่เปิดสวิตช์ | Haku ไม่ส่งเมลเอง สร้างงานเมื่อกดเท่านั้น | `ImportantMailCard.kt` · `MailDraftSheet.kt` |
| การ์ดร่างของ Haku ในหน้าโน้ต | ร่างมอบงาน หรือสรุปร่างใหม่เมื่อผู้ใช้แก้สรุปเดิม | ผู้ใช้รับหรือไม่รับ | `PageBlockRow.kt#ProposalCard` |
| คำขอจับคู่ คำขอเข้าถึง และข้อเสนอโน้ต | หน้าเชื่อมคอมและแชท AI | ยังรออยู่แม้แจ้งเตือนถูกปัดทิ้ง | `PcConnectScreen.kt#PendingRequestCard` |
| แผ่นอนุมัติไฟล์ และแผ่นคำถาม Claude | หน้า A2A | อนุมัติต้องปลดล็อก กันแคปจอ มีนับถอยหลัง | `A2aApprovalSheet.kt` · `A2aQuestionSheet.kt` |
| การ์ดคำถามและการ์ดขอแก้ไฟล์ในแชท | คอมรอคำตอบอยู่ และเปิดแชทอยู่ | ตอบคำถามบนการ์ดได้ · ไฟล์ต้องกด "ดูและอนุญาต" แล้วไปแผ่นอนุมัติเดิม | `PcPromptCard.kt` · `PcPromptHost.kt` |

toast ใช้แจ้งผลสั้น ๆ (บันทึกไม่สำเร็จ ขาดสิทธิ์ หน้าถูกลบ) กระจายอยู่ใน `MainShell.kt` และไฟล์ Host ไม่นับเป็นการแจ้งเตือน
