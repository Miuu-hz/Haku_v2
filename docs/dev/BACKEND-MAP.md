# Haku mobile: BACKEND MAP

ขอบเขต: process, ที่เก็บข้อมูล, งานเบื้องหลัง, โมเดล, network, trust boundary และ backup ของ repo haku-v2
feature ดู [FEATURE-MAP](FEATURE-MAP.md) · หน้าจอดู [FRONTEND-MAP](FRONTEND-MAP.md) · ข้อควรระวังดู [ALERTS](ALERTS.md) · งานถัดไปดู [ROADMAP](ROADMAP.md)
สถานะใช้คำว่า ใช้งานได้, บางส่วน, ยังไม่ทำ, รอทดสอบบนเครื่อง (อ้างอิง `plan:STATUS.md`) นอกนั้นเขียน ไม่ยืนยัน

## Modules และ process

| ส่วน | หน้าที่ | พึ่งพา |
|---|---|---|
| `core/build.gradle.kts` (core) | logic ล้วนแบบ KMP: store, memory, thinking, action, network protocol · target jvm, android, ios | coroutines, okio, androidx.sqlite, bouncycastle (jvmCommonMain) |
| `ui/build.gradle.kts` (ui) | หน้าจอ Compose Multiplatform | core |
| `androidApp/build.gradle.kts` (androidApp) | ของที่แตะ Android: `platform/`, `*Host`, DI ด้วยมือใน `AppGraph.kt`, `MainActivity.kt`, `MainShell.kt` | core, ui, litertlm, SQLCipher, WorkManager, ktor, MCP SDK |
| host (Go) | ไม่อยู่ใน build และไม่ได้ใช้ (ดูท้ายไฟล์) | แยกต่างหาก |

`settings.gradle.kts` include เฉพาะ :core, :ui, :androidApp
process หลักคือ `HakuApplication.kt` · มี process :phoenix สำหรับรีสตาร์ตหลังกู้คืน (`AppRestarter.kt`) ซึ่งไม่เปิด graph

## Data flow

```text
input: พิมพ์/แชร์/PROCESS_TEXT/เสียง/ตำแหน่ง/ปฏิทิน/Health/แจ้งเตือน/AI ภายนอก
  -> androidApp platform + Host (ขอสิทธิ์, ตรวจ input)
  -> core: capture, memory, thinking, surface presenter
  -> ActionGate (ทุกคำสั่งที่มีผลข้างเคียง)
  -> Store บน thread เดียว (CaptureController.dispatcher, เรียกผ่าน AppGraph.io)
  -> haku.db (SQLCipher) + ไฟล์ sealed
  -> ui / widget / แจ้งเตือน
ออกนอกเครื่อง: PcLinkClient (คอม, AI chat) · External AI · MCP · Wikipedia · skill import · ดาวน์โหลดโมเดล
```

ผังรายละเอียดเดิมอยู่ใน `haku-v2/SKILL.md` (บางส่วนเก่า ดูหัวข้อข้อขัดกัน)

## ชั้นเก็บข้อมูล

### กุญแจและการเข้ารหัส (D11): ใช้งานได้

| เรื่อง | ข้อเท็จจริง | ที่ |
|---|---|---|
| กุญแจหลัก | Android Keystore AES-256-GCM alias haku-d11 ไม่ผูก biometric (worker ต้องทำงานตอนล็อกจอ) | `DataKeys.kt` |
| DB | ไฟล์เดียว haku.db ใน noBackupFilesDir · SQLCipher raw key 32 byte ที่ seal ไว้ใน haku.dbkey | `DataKeys.kt#openDatabase` |
| ไฟล์ | AES-GCM ต่อไฟล์ หัว HKE1 | `SealedFileSystem.kt` |
| plaintext เก่า | แปลง DB ให้เอง · seal ย้อนหลังเฉพาะ memory, summaries, profile, entitlement | `DataKeys.kt#sealLegacyFiles` |
| กุญแจหาย | สถานะ KEY_LOST แสดงหน้าแจ้ง ผู้ใช้กดล้างเอง | `DataKeyStatus.kt`, `DataKeys.kt#wipeAfterKeyLoss` |
| DB เสีย | ไม่ลบไฟล์อัตโนมัติ | `DataKeys.kt#keepFile` |

### Schema และ migration

- ไม่มีเลข schema กลาง ไม่มี migration ตาม user_version
- แต่ละ store รัน CREATE TABLE IF NOT EXISTS เอง แล้ว ALTER TABLE ADD COLUMN เมื่อคอลัมน์ขาด
- ข้อยกเว้นที่ DROP: `PageChunkStore.kt` (schema เก่า สร้าง index ใหม่), `ExternalMemoryStore.kt` (คู่จับ LAN เก่าและ grants เก่า), `DailySteps.kt` (step_counter_state), `WidgetConfigStore.kt` (rebuild ตาราง)
- store ไม่ thread-safe ผู้เรียกต้องอยู่บน `CaptureController.kt#dispatcher`

### SQLite store (ตารางใน haku.db, เข้ารหัสทั้งก้อน)

path ใน core/src/commonMain/kotlin/com/bbpillow/haku/

| Store | Repository interface แยกไฟล์ | ตาราง | อายุ/เพดาน |
|---|---|---|---|
| `CaptureEventStore.kt` | `CaptureEventRepository.kt` | events, deleted_ids | ไม่ยืนยัน |
| `EventMarkStore.kt` | `EventMarkRepository.kt` | event_marks | 30 วัน |
| `PlaceStore.kt` | `PlaceRepository.kt` | places | |
| `DailySteps.kt` | ในไฟล์ | daily_steps, step_counter_anchor | |
| `ScreenTime.kt` | ในไฟล์ | screen_time | |
| `DiaryLedgerStore.kt` | `DiaryLedgerRepository.kt` | diary_lines, diary_type_strikes | |
| `AuditStore.kt` | ในไฟล์ | action_audit | 90 วัน |
| `PendingOfferStore.kt` | ในไฟล์ | pending_offers | 20 |
| `SearchIndexStore.kt` | `SearchRepository.kt` | records, idx (FTS5) | ดัชนีสร้างใหม่ได้ |
| `VectorStore.kt` | ในไฟล์ | vectors | |
| `PageStore.kt` | `PageRepository.kt` | categories, pages, blocks | |
| `PageChunkStore.kt` | `PageChunkRepository.kt` | page_chunks, page_chunks_fts, page_chunk_vectors | |
| `ExpenseStore.kt` | ในไฟล์ | expenses | |
| `GoalStore.kt` | ในไฟล์ | goals, goal_steps, life_areas, minimums, minimum_hits, weekly_reviews | |
| `HealthStore.kt` | ในไฟล์ | health_consent, health_daily | |
| `ImportantMailStore.kt` | ในไฟล์ | important_mails | 200 แถว, 7 วัน |
| `TaskStore.kt` | ในไฟล์ | tasks, task_proposals | |
| `ToolMemoryStore.kt` | ในไฟล์ | tool_results | 30 วัน |
| `ChatHistoryStore.kt` | ในไฟล์ | chat_sessions, chat_turns, chat_citations, chat_turn_refs, pc_sections (เรื่องไหนคู่กับ section ไหนบนคอม) | 7 วันถ้าไม่ปักหมุด · แถวที่ลบแล้วอยู่จนคอมยืนยัน |
| `RouteExampleStore.kt` | ในไฟล์ | route_examples | 200 |
| `AppointmentImportanceStore.kt` | ในไฟล์ | appointment_importance | |
| `AppointmentInviteStore.kt` | ในไฟล์ | appointment_invites | |
| `AppointmentNoteStore.kt` | ในไฟล์ | appointment_notes | |
| `WidgetConfigStore.kt` | ในไฟล์ | widget_configs | |
| `BriefMetricsStore.kt` | ในไฟล์ | brief_metrics | |
| `NotificationCueStore.kt` | ในไฟล์ | notification_cues | 50 |
| `SuggestionSnoozeStore.kt` | ในไฟล์ | suggestion_snoozes | |
| `AiJobStore.kt` | ในไฟล์ | ai_jobs | งานที่จองให้ AI ลบเมื่อเสร็จ ยกเลิก หรือสั่งลืมทั้งหมด |
| `RoutingStatsStore.kt` | ในไฟล์ | routing_counts | |
| `ConnectionStore.kt` | `ConnectionRepository.kt` | connections (log การออกเน็ต) | 30 วัน |
| `ExternalMemoryStore.kt` | ในไฟล์ | ext_projects, ext_connections, ext_grants, ext_consent_requests, ext_access_log, ext_notes, ext_settings, ext_pc_link, ext_chat_link | log 1,000 แถว |

`A2aTaskStateStore.kt` อยู่ใน RAM อย่างเดียว ไม่ลง disk

### File store (filesDir, sealed เว้นที่ระบุ)

| Store | path | หมายเหตุ |
|---|---|---|
| `memory/MemoryStore.kt` | memory/ | ไฟล์คือของจริง · `IndexedMemoryRepository.kt` หุ้มแล้วอัปเดต index + vector · interface `memory/MemoryRepository.kt` |
| `EveningSummaryStore.kt` | summaries/ | |
| `ProfileStore.kt` | profile.txt | คำนำหน้า โมเดลที่เลือก ล็อก |
| `AttachmentStore.kt` | attachments/ (แยกตาม page) | ลบกำพร้าตอน NightlyWorker |
| `McpServerStore.kt` | mcp/ | ตั้งค่า |
| `McpKeyStore.kt` | mcp-keys/ | หนึ่งไฟล์ต่อ server |
| `SkillStore.kt` | skills/ | |
| `AgentStore.kt` | agents/ | แฟ้ม/agent ที่เลือก |
| `ExternalAiStore.kt` | external-ai/config, external-ai/key | |
| `EntitlementStore.kt` | entitlement.txt | สถานะซื้อ |
| `RecoveryCodeStore.kt` | noBackupFilesDir/backup.code | |

ไม่เข้ารหัส: ไฟล์โมเดล, แผนที่ offline (`OfflineDayMap.kt`), เสียงประชุมค้างถอด (noBackupFilesDir/meetings, `MeetingRecorderController.kt`, ลบเองราว 24 ชม. ไม่พบเสียงพูดลบทันที), สำเนาแชร์ใน cache/shared_attachments, SharedPreferences
SharedPreferences: capture, haku-brief, haku-habit-nudges, pc_connect, pc_connect_ai_chat, llm_settings, notification_apps (`NotificationAppsPrefs.kt`), actions (`ActionStopPrefs.kt`), pc_chat_threads (`PcChatThreads.kt` แชทไหนต่อจากงานคอมไหน เก็บแค่ id สูงสุด 20)

## ชั้นโมเดล

| ส่วน | พฤติกรรม | ที่ |
|---|---|---|
| Gemma (LiteRT-LM) | engine แชร์แบบนับอ้างอิง · GPU พังตกไป CPU · speculative decoding มี fallback | `LiteRtLocalModel.kt#SharedEngines` |
| Embedder | EmbeddingGemma · ต้องเปิดก่อน LLM ไม่งั้นค้าง | `LiteRtTextEmbedder.kt` |
| Gemini Nano | ผ่าน AICore (ML Kit GenAI) ระบบดาวน์โหลดเอง · พังแล้วตกไป Gemma | `GeminiNanoLocalModel.kt`, `GeminiNanoAvailability.kt` |
| Agent (tool calling) | session แบบมี state | `AgentSession.kt`, `LiteRtAgentSession.kt` |
| client/เลือก backend | interface กลางใน core | `thinking/LocalModel.kt`, `LocalModelClient.kt`, `ChatBackendPolicy.kt` |
| รายการโมเดล | Gemma E2B, E4B, Qwen 1.5B, EmbeddingGemma · Hugging Face pin ที่ commit | `OnboardingPresenter.kt#ModelChoice` |
| ดาวน์โหลด | ต่อจาก .part ด้วย Range · ตรวจขนาด ไม่ตรวจ hash · คิวเดียว · เน็ตมือถือเฉพาะเมื่ออนุญาต · คิวหยุด/ต่อ: รอทดสอบบนเครื่อง | `ModelDownloader.kt`, `ModelDownloadService.kt` |
| นำเข้าเอง | เลือกไฟล์ .litertlm ผ่าน SAF | `ModelImporter.kt` |

engine ถูกปล่อยเมื่อ idle หรือ onTrimMemory (`AppGraph.kt#warmth`)

## งานเบื้องหลัง

### Workers และ services

| ตัว | trigger | ทำอะไร |
|---|---|---|
| `NightlyWorker.kt` | periodic 3 ชม. เมื่อชาร์จและแบตไม่ต่ำ (ไม่มีเงื่อนไข idle) ตั้งจาก MainActivity หลัง onboarding | ชื่อสถานที่, ไดอารี, purge ตามอายุ, embedding, สรุปเย็น, สรุปหน้า, จัดหมวดเมล, dream, widget |
| `BriefWorker.kt` | one-time ตามเวลาของแต่ละ brief แล้วตั้งรอบถัดไปเอง | แจ้งสรุปเช้า/เย็น |
| `HabitReminderWorker.kt` | one-time ที่เวลาเตือนถัดไป · sync จาก AppGraph, `HabitActionReceiver.kt`, BriefWorker | เตือนนิสัย |
| `TaskReminderWorker.kt` | one-time ตามงานที่ใกล้สุด · sync เมื่อเปิดแอปหรืองานเปลี่ยน | เตือนงาน |
| `PendingAudioPurgeWorker.kt` | one-time 24 ชม. + 5 นาทีหลังเริ่มอัดประชุม ไม่มีเงื่อนไข · ตั้งจาก `MeetingRecorderController.kt` | ลบเสียงประชุมที่ค้างถอดความ แม้ไม่เปิดแอป |
| `PcConnectService.kt` | foreground connectedDevice เมื่อเปิดใช้และจับคู่แล้ว · START_NOT_STICKY · มีคลาสลูกสำหรับ AI chat ในไฟล์เดียวกัน | long poll relay/gateway |
| `MeetingRecorderService.kt` | foreground microphone เมื่อผู้ใช้กดอัด | อัด แล้วถอดเสียงหลังปิด engine แชท |
| `ModelDownloadService.kt` | foreground dataSync + wake lock | ดาวน์โหลดโมเดล |
| `HakuNotificationListener.kt` | ระบบ bind เมื่อผู้ใช้ให้สิทธิ์ · อ่านเฉพาะแอปใน allowlist | ข้อเสนอนัด, งาน, cue, เมลสำคัญ (ต่อสายใน HakuApplication) |
| `QuickNoteTile.kt` | แตะ Quick Settings | เปิดจดด่วน |

### Receivers และ trigger อื่น

| ตัว | trigger |
|---|---|
| `BootReceiver.kt` | BOOT_COMPLETED, MY_PACKAGE_REPLACED: เริ่มจับข้อมูลใหม่ถ้าเปิดไว้ |
| `LocationWakeReceiver.kt` | activity transition และ geofence exit จาก Play services |
| `DeviceSignalReceiver.kt` | ลงทะเบียนตอนรัน: ชาร์จ, ปลดล็อก, จอเปิด/ปิด (เฉพาะตอน process อยู่) |
| `ExternalConsentReceiver.kt` | ปุ่มอนุญาต/ปฏิเสธบนแจ้งเตือน |
| `AppointmentOfferReceiver.kt` | ปุ่มยืนยัน/ปัดข้อเสนอนัด |
| `BriefDismissReceiver.kt` | ปัดแจ้งเตือน brief |
| `HabitActionReceiver.kt` | ปุ่มบนแจ้งเตือนนิสัย |
| `NoteReplyReceiver.kt` | ตอบจดจากแจ้งเตือน (RemoteInput) |
| `HakuWidgets.kt` | ระบบอัปเดต widget และติ๊กงานจาก widget |

intention ที่ตั้งไว้ถูกเช็กเมื่อมี capture ใหม่หรือจดโน้ต (`IntentService.kt`) ไม่มี worker ของตัวเอง · manifest ไม่ใช้ exact alarm

## Network

| ปลายทาง | code | การป้องกัน | สถานะ |
|---|---|---|---|
| Haku Desktop ผ่าน relay https://relay.phopy.net | `PcLinkClient.kt`, `PcConnectController.kt`, `PcLinkModels.kt#PcLinkConstants`, `PcLinkCrypto.kt` | จับคู่ ECDH P-256 + ยืนยัน SAS 6 หลัก · request เซ็น · AES-GCM envelope · กัน replay | ใช้งานได้ |
| AI chat gateway https://hakurelay.phopy.net (MCP ที่ /mcp) | slot AI_CHAT ใน `PcConnectConfig.kt`, `AiChatSetupRpc.kt` | ปิดเป็นค่าเริ่มต้น · enroll ไม่ใช้ SAS อาศัย TLS · รหัสเชื่อมมีอายุ · แยกสิทธิ์ต่อ client | รอทดสอบบนเครื่อง (ต่อกับ AI บนเว็บจริง) |
| A2A: มือถือสั่งงานคอม | `A2aTaskController.kt`, `A2aTaskContract.kt`, `A2aTaskStateStore.kt` | ช่องเข้ารหัสเดิม · เฉพาะ slot desktop · อนุมัติแก้ไฟล์ต้อง biometric | บางส่วน: ส่งงานใช้งานได้ · อนุมัติแก้ไฟล์จริงรอทดสอบบนเครื่อง |
| สั่งคอมจากแชท (`@pc`) | `PcTaskAction.kt`, `PcChatTasks.kt` | ใช้ช่อง A2A เดิม · CONFIRM ทุกครั้ง · หนึ่งเรื่องคู่กับหนึ่ง section บนคอม (`section.sync`) ผลรออยู่บนคอมจนมือถือรับ | ใช้งานได้ |
| ส่งไฟล์ให้คอม | `PcFilePrep.kt`, `PcFileSender.kt` | ส่งเฉพาะข้อความ (gzip) หรือรูปย่อ ไม่ส่งไฟล์ต้นฉบับ · ทีละชิ้นไม่เกิน 128 KiB ต่อจากที่ค้างได้ | ใช้งานได้ |
| งานที่จองให้ AI (ไม่เกิน 5) | `AiJob.kt`, `AiJobMemory.kt`, `AiJobRunner.kt`, `BookedJobs.kt`, `ExternalJobTools.kt` | คอมก่อนผ่าน A2A แบบ READ (อ่านไฟล์ในโฟลเดอร์งานได้ แก้ไม่ได้ · คอมไม่มีโฟลเดอร์หรือเป็นรุ่นเก่า ถอยไป THINK) · คอมทำไม่ได้ แชท AI รับผ่าน MCP · การกดจองคือความยินยอมต่อข้อความและหมวดความจำที่เลือก · ค้นความจำและตรวจล็อกใหม่ตอนเริ่มงาน ไม่ส่งหน้าล็อก ไดอารี core · ผลเป็นแชทใหม่ | บางส่วน: ทางคอมใช้งานได้บน Fold5 · ข้อเสนอและทางแชท AI รอทดสอบบนเครื่อง |
| External AI (OpenAI-compatible) | `KtorExternalAiClient.kt`, `ExternalAiActionHandler.kt` | ผู้ใช้ใส่ URL และ key · HTTPS · ไม่ตาม redirect · CONFIRM ทุกครั้ง | ไม่ยืนยัน |
| MCP client | `KtorMcpClient.kt`, `McpActionHandler.kt` | HTTPS (debug ยอม http loopback) · tool ใหม่ปิดไว้ · CONFIRM · ตัดผลลัพธ์ | ไม่ยืนยัน |
| Wikipedia / นำเข้า skill | `KtorWikipediaClient.kt`, `SkillUrlFetcher.kt` | HTTPS · จำกัดขนาดและเวลา | ไม่ยืนยัน |
| Hugging Face | `ModelDownloader.kt` | HTTPS pin commit | ใช้งานได้ |

ช่องทางอื่นที่ออกจากแอป: Android Geocoder (ชื่อสถานที่), Google Maps ผ่าน intent (`GoogleMapsPin.kt`), Play Billing (`PlayBilling.kt`)
ตาราง connections บันทึกเฉพาะ `ConnectionRepository.kt#ConnectionPurpose` · ไม่รวม relay และ AI chat (ฝั่งนั้นมี ext_access_log บันทึกการเรียก tool)

ฝั่ง server อยู่อีก repo: haku-desktop/relay/relay.mjs และ haku-desktop/desktop/server/cloudGatewayMain.ts

### มือถือเป็น MCP server ให้ปลายทาง

- `ExternalMcpProtocol.kt` รับ initialize, ping, tools/list, tools/call ผ่าน link · เรียกจาก cloud ต้องมีตัวตน client
- tool อยู่ใน `ExternalMemoryContract.kt#ExternalTool` · อ่าน/ค้น, เสนอโน้ต, แก้หน้า (edit_page), ขอปลดล็อกหน้า, check_items (คอมถามว่า id ไหนยังอ่านได้ · ไม่ขอ consent · สำเร็จไม่ลง log)
- ผลสำเร็จของ tools/call มี `_meta["haku/item_ids"]` = id ของรายการที่มีเนื้อหาอยู่ในคำตอบ (`ExternalToolOutput.itemIds`)
- AI chat ใช้ read_page_blocks, edit_page และ check_items ไม่ได้ (`ExternalMemoryContract.kt#CLOUD_ALLOWED`)
- list_jobs, take_job, finish_job ไม่ผูกโปรเจกต์และไม่ขอ consent ซ้ำ · take_job แนบได้เฉพาะหน้าที่ไม่ล็อกในหมวดที่ผู้ใช้เลือกตอนจอง (`AiJobMemory.kt`) · รับได้ทีละราย 30 นาที (`ExternalJobTools.kt`)
- list_locked_titles และ request_unlock ใช้ได้ทั้งแชท AI และคอม ตามสวิตช์ "ชื่อหน้าที่ล็อก" · สวิตช์ "สรุปสั้น" เพิ่มสรุปที่มือถือเขียนไว้ ปิดตัวเลข (`CoreMemorySource.kt#lockedSummary`)

## Trust boundary และ consent

| ด่าน | กติกา | ที่ |
|---|---|---|
| ActionGate | คำสั่งมีผลข้างเคียงผ่านจุดเดียว · ระดับ AUTO, NOTIFY, CONFIRM, BIOMETRIC กำหนดโดย handler · rate limit · ปุ่มหยุดทั้งหมด · audit | `ActionContract.kt`, `DefaultActionGate.kt` |
| Handler | เครื่อง, ปฏิทิน, skill, MCP, script | `DeviceActionHandlers.kt`, `CalendarActionHandler.kt`, `BuiltInSkillHandlers.kt`, `CheckInActionHandler.kt`, `ScriptActionHandler.kt` |
| JS skill | isolate ของ androidx JavaScriptEngine ไม่มี network/ไฟล์ จำกัด heap และเวลา | `JsSandboxRunner.kt` |
| AI ภายนอกขอข้อมูล | grant ต่อ connection/project/scope · แจ้งเตือนขออนุญาต · หนึ่งครั้ง, ชั่วโมง, วันนี้, ปลดล็อก · สวิตช์ซ่อน CORE/DAILY/ชื่อหน้าล็อก | `ExternalMemoryGateway.kt`, `ExternalConsentNotifier.kt` |
| โน้ตจาก AI ภายนอก | เป็นข้อเสนอ ต้องกดรับก่อน | `ExternalNoteAcceptor.kt` |
| แก้หน้าจากคอม | ต้องมี grant แก้ และ revision ตรง | `ExternalPageEditor.kt` |
| Memory provenance | EXTERNAL และ SYSTEM เขียนลง memory ถาวรไม่ได้ | `MemoryModels.kt#canBePermanent` |
| input จากแอปอื่น | แชร์รับหลังผ่านล็อกแอป · PROCESS_TEXT · แจ้งเตือนเฉพาะ allowlist | `MainActivity.kt#takeShared`, `ProcessTextActivity.kt` |
| ล็อกแอป | ด่าน UI เท่านั้น ไม่ผูกกับกุญแจ DB | `BiometricLock.kt` |
| สิทธิ์และ PDPA | ปิดเป็นค่าเริ่มต้น · health ยินยอมรายชนิด · allowBackup=false | `docs/permissions.md`, `HealthStore.kt`, `main/AndroidManifest.xml` |
| debug only | receiver ทดสอบ export แบบต้องมีสิทธิ์ DUMP ไม่อยู่ใน release | `debug/AndroidManifest.xml` |

## Backup, restore, ลืมทั้งหมด

Haku ID: สำรองเฉพาะคีย์ `phone_id` ของ `pc_connect` ไม่รวมกุญแจจับคู่ เครื่องที่จับคู่อยู่แล้วคง ID เดิม (`BackupArchive.kt#ALLOWED_PREF_KEYS`)

สถานะ backup: รอทดสอบบนเครื่อง (สำรองผ่านหน้าจอ และกู้คืนตอนพื้นที่เต็ม)

| เรื่อง | ข้อเท็จจริง | ที่ |
|---|---|---|
| ไฟล์ | .hakubak หัว HKBK format 1 · Argon2id + AES-GCM เป็น chunk | `BackupContainer.kt`, `BackupCrypto.kt` |
| รหัส | คำ 6 คำ หรือ passphrase 12 ตัวขึ้นไป | `RecoveryCode.kt`, `Bip39Words.kt` |
| มีอะไร | DB ทั้งก้อน (รวมตารางคู่จับ) + profile, memory, summaries, agents, skills, mcp, external-ai/config, attachments + prefs บางชุด | `BackupArchive.kt#BackupPaths` |
| ไม่มี | mcp-keys, external-ai/key, entitlement, โมเดล | `BackupArchive.kt#EXCLUDED_PREFIXES` |
| สร้าง/ตรวจ | อ่านกลับยืนยันก่อนถือว่าสำเร็จ | `BackupManager.kt` |
| กู้คืน | stage ก่อน แล้ว apply ตอน process เริ่มใหม่ · ไม่รับไฟล์จากรุ่นใหม่กว่า | `BackupManager.kt#applyPendingRestore`, `RestoreApplier.kt` |
| ลืมทั้งหมด | ปิดการจับข้อมูล การอ่านแจ้งเตือน และสรุปเช้า/บ่าย/เย็น แล้วล้างข้อมูลผู้ใช้ทุก store, คู่จับ, เสียงค้าง, สำเนาแชร์, แจ้งเตือน · คง skills, agents, MCP, external AI ไว้ | `ForgetEverything.kt`, `AppGraph.kt#forgetEverything` |

## Go host: ไม่ได้ใช้แล้ว

- โค้ดยังอยู่ใน host/ (`host/main.go`, `host/server.go`, `host/PROTOCOL.md`) · WebSocket บน loopback + Noise IK
- ไม่อยู่ใน `settings.gradle.kts` · ใน androidApp, core, ui ไม่มี client ของ protocol นี้ เหลือเพียง ActionOrigin.HOST และคอมเมนต์ใน `ActionContract.kt`
- `plan:E2E-CORE-2026-12-18.md` (แผน A2A ระยะที่ 1): ไม่ใช้ Go haku-host แล้ว ยืมเฉพาะรูปแบบคำสั่งใน PROTOCOL
- บทบาทนี้ย้ายไป Haku Desktop (repo haku-desktop)

## ข้อขัดกันระหว่างเอกสารกับโค้ด (ยึดโค้ด)

| เอกสาร | บอกว่า | โค้ด |
|---|---|---|
| `haku-v2/SKILL.md` | package action และ network ยังว่าง | มีโค้ดใช้งานทั้งคู่ |
| `haku-v2/SKILL.md` | NightlyWorker ต้องชาร์จ+idle | ชาร์จ + แบตไม่ต่ำ |
| `haku-v2/SKILL.md` | เข้ารหัส D11 ยังไม่ทำ | SQLCipher + SealedFileSystem แล้ว |
| `haku-v2/SKILL.md` | EmbeddingGemma ยังค้าง | ดาวน์โหลดและใช้แล้ว |
| `plan:STATUS.md` | ยังมีคำสั่ง build/test ของ host | host ไม่ได้ใช้ |
