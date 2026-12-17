# Sparck 功能階段進度

> 目的：跨對話/跨輪次延續「九項功能分階段落地」的進度與決策。
> 每次改動都要同步：本檔的階段狀態、`NOTICE.md` Appendix B、以及對應的單元測試。

## 狀態總覽

| 階段 | 內容 | 狀態 | 驗證 |
|---|---|---|---|
| **P1** | 保質期管理（OCR → 解析 → 儲存 → 分組 → 每日提醒） | **完成**（2026-12-13） | 29 個測試；DB v5→v6 遷移；`assembleDebug` 成功 |
| **P2a** | AES-256 加密備份（AES-256-GCM + PBKDF2 密碼派生，`.spbk` 格式） | **完成**（2026-12-13） | 17 個測試（`CryptoBoxTest` 7、`BackupCipherTest` 10）；`assembleDebug` 成功 |
| **P2b** | 靜態資料加密（Keystore AES-256 保護 WebDAV 密碼／搜尋 key／HF token／供應商 apiKey；舊明文就地遷移；備份排除敏感值） | **完成**（2026-12-13） | 12 個測試（`SecretCodecTest` 8、`SecretPrefPolicyTest` 4）；`assembleDebug` 成功 |
| **P3a** | 小說資料層（books/chapters、DB v6→v7 遷移、字數聚合查詢、備份整合）＋ 筆記單頁模型（`NotePager`）＋ 文字統計 | **完成**（2026-12-13） | 17 個測試（`TextStatsTest` 5、`NotePagerTest` 8、`NovelMigrationTest` 4）；`assembleDebug` 成功 |
| **P3b** | 小說／筆記 UI（書櫃、章節列表＋統計列、章節編輯器：字體/字號/複製貼上/插圖/復原重做/自動存稿、筆記本只能加頁、首頁入口） | **完成**（2026-12-13） | 編譯＋268 個測試全綠；`assembleDebug` 成功 |
| **P4** | 媒體工具：影片→音訊（AAC remux 成 M4A）、影片→GIF（自寫 GIF89a + LZW）、圖片壓縮（降採樣 + JPEG） | **完成**（2026-12-13） | 14 個測試（`GifEncoderTest` 9、`ImageScalingTest` 5）；`assembleDebug` 成功 |
| **P5** | 文本轉換：OCR／PDF／DOCX／貼上文字 → Markdown（啟發式標題/清單/表格） | **完成**（2026-12-13） | 18 個測試（`MarkdownConverterTest` 13、`TextExtractorsTest` 5，含即時產生的 PDF/DOCX）；`assembleDebug` 成功 |
| **P6** | 局域網傳輸：10 位配對碼（10^10 空間）→ PBKDF2 對稱金鑰 → 每 frame AES-256-GCM；TCP 分塊 + SHA-256 校驗 + 一次性/5 分鐘逾時；NFC 標籤備援；**網頁下載**（HTTPS 自簽憑證 + 瀏覽器 WebCrypto：PBKDF2→AES-GCM 逐塊解密，配對碼不離開瀏覽器） | **完成**（2026-12-13） | 33 個測試（`LanProtocolTest` 11、`NfcPairingTest` 7、`SelfSignedCertificateTest` 2、`WebTransferProtocolTest` 8、`LanAddressSelectorTest` 5）；`assembleDebug` 成功。**藍牙通道刻意不做**：Android 12+ 需 `BLUETOOTH_CONNECT/SCAN` 執行時權限與配對 UX，吞吐量遠低於 Wi-Fi，需求允許「NFC 或藍牙」二選一 |
| **P7** | 安全監控：使用時間排名、自啟動清單、敏感權限統計、Wi-Fi 每 App 流量、裝置管理員、ADB 授權引導（可複製指令） | **完成**（2026-12-13） | 8 個測試（`SecurityInsightsTest`）；`assembleDebug` 成功 |
| **P8** | 保固延伸（復刻概念圖）：購買日期／保固月數（自動推算到期日）／分類 emoji／**桌面小工具**／通知與小工具**深連結**到商品明細；DB v7→v8 | **完成**（2026-12-13） | 21 個測試（`WarrantyMathTest` 6、`ExpiryCategoryTest` 5、`ExpiryTextTest` 8、`ExpiryMigrationTest` +1、`BackupRestorePolicyTest` +1）；`assembleDebug` 成功 |
| **P9** | 排程任務真正執行：5 欄位 cron 解析／計算下次執行、一次性 WorkManager 排程、動作改為列舉（提醒通知／清理快取）、`lastRun`/`nextRun` 落庫、「立即執行」 | **完成**（2026-12-13） | 11 個測試（`CronScheduleTest`）；`assembleDebug` 成功。原本的 `ScheduleIntervalTest`（固定週期夾緊）已移除 |
| **P10** | WebDAV 備份（原本只跳「coming soon」）：PROPFIND 測連線、上傳 AES-256-GCM 加密備份、下載並還原、記住最近上傳檔名 | **完成**（2026-12-13） | 3 個測試（`WebDavUrlTest`）；沿用既有 OkHttp，零新依賴；`assembleDebug` 成功 |
| **P11** | 筆記同步（原本 4 個空 AssistChip）：改用 WebDAV 同步 `notes`，以標題合併、`updatedAt` 較新者勝出，支援上傳／下載合併 | **完成**（2026-12-13） | 7 個測試（`NoteSyncTest`）；`assembleDebug` 成功 |
| **P12** | 筆記可編輯／刪除（卡片點擊編輯、刪除確認、頁碼重排）；媒體工具修復（圖片壓縮必失敗的 `decodeStream` 回傳值 bug、GIF 缺 LZW 最小碼長 byte、逐幀編碼與縮放抽幀避免 OOM）；可調選項（GIF 寬度/fps/最長/循環、圖片長邊/品質/JPEG-PNG、記住選擇）、儲存到裝置（MediaStore）、EXIF 轉正、透明填白、LAN 連接埠可調 | **完成**（2026-12-14） | `NotePagerTest` 15、`GifPlanTest` 4、`GifEncoderTest` 新增結構測試；共 **389** 測試；`assembleDebug` 成功 |

首頁入口：P1 已加「保質期」卡片；後續階段完成時同步加卡（目標：功能統一在主頁）。

## 不可違反的規則

1. **遷移紀律**：新增/修改 Room 實體 → `version + 1` + 手寫 `MIGRATION_n_n+1` + 對應一致性測試；
   **禁止**再使用 `fallbackToDestructiveMigration()`（會靜默清空使用者資料）。
2. **備份相容**：新表一律加入 `buildBackupJson` / `restoreFromJson`；缺鍵＝空清單。
3. **新依賴流程**：先確認「能解析、能編譯、能跑」→ 更新 `NOTICE.md` Appendix B → 才寫功能程式碼。
4. **安全不倒退**：外部輸入不得直達檔案/程序（沿用 `FileNamePolicy` / `McpCommandPolicy` / `BackupRestorePolicy` / `UrlPolicy`）。
5. **驗證門檻**：`.\gradlew.bat --offline :app:testDebugUnitTest` 全綠 + `:app:assembleDebug` 成功 + 每階段至少一個「行為級」測試。

## 已建立的技術決策

- 到期日存 `LocalDate.toEpochDay()`（日曆日語意，避免時區位移）。
- OCR 解析（`ExpiryDateParser`）：先佔用匹配範圍，避免無效完整日期被 M/D 規則二次解釋。
- 加密備份格式：`"SPBK" | ver=2 | iters(4) | salt(16) | [ver=1 | IV(12) | ct+tag]`；
  密碼不落盤，PBKDF2-HMAC-SHA256 預設 150k 次；解密失敗統一報「密碼錯誤或檔案損毀」。
- `CryptoBox` 為純 JVM AES-256-GCM 原語，供 P2b（Keystore）與後續功能共用。
- 靜態秘密：Keystore alias `spcrk_secrets_v1`（AES-256-GCM、不可匯出）；prefs 值格式 `enc:v1:<base64>`；
  舊明文在首次讀取時就地改寫；Keystore 不可用時退回明文並記警告（可用性取捨）。
- 備份**排除**敏感值（`webdav_password`、`search_api_key`、`model_*_apiKey`）：Keystore 密文不可攜；
  還原時先保留本機敏感值、還原後寫回，避免「還原備份＝密碼被清空」。
- 小說：`books` / `chapters`（`chapters.bookId` 外鍵 `ON DELETE CASCADE` + 索引）；`charCount` 於儲存時算好，
  統計用 SQL 聚合（`COUNT` / `SUM` / `AVG`），列表頁不重算全文。
- 筆記「只能加一頁」：單一純文字文件 + 固定頁標記 `--- 第 N 頁 · yyyy-MM-dd HH:mm ---`，
  只能 append、不可插入中間；舊多筆筆記以 `updatedAt` 升冪合併成頁（空白筆記丟棄）。
- 小說編輯器：停止輸入 1.2 秒自動存稿、返回前再存一次；undo/redo 上限 100 步；
  插圖先複製到 `filesDir/novel/<bookId>/images/`，再於文末插入 `[圖片: <檔名>]` token
  （尚未做行內圖片渲染，屬後續強化）。
- 筆記本遷移：第一次開啟時合併舊筆記，以 prefs 旗標 `legacy_notes_merged` 確保只做一次；
  舊 `NoteListScreen`/`NoteEditScreen` 保留但正常流程不再進入。
- 媒體：影片→音訊採 **AAC remux**（不解碼重編碼、零依賴）；Android 無系統 MP3 編碼器，
  非 AAC 音軌明確報錯。GIF 用自寫 GIF89a 編碼器（3-3-2 色盤、LZW「先打包後遞增」碼長）。
  圖片壓縮兩段式降採樣，**不保留 EXIF**（旋轉會遺失）。
- 文本轉換：標題判定保守（`# `、`第X章/節/篇/部/卷`、`一、`、或前後空行的 4–20 字獨立短行），
  避免 OCR 短句被誤判；表格需連續 ≥2 行且欄數一致，否則降級為純文字。
- 局域網：配對碼 **10 位**（10^10 種）→ PBKDF2-HMAC-SHA256(120k) 32-byte 金鑰；每個 frame 獨立
  AES-256-GCM（隨機 IV）；frame = `SPTX|ver|type|len|sealed(header+0x00+payload)`；
  傳輸後以 SHA-256 校驗，失敗丟棄 `.part`。只用既有 `INTERNET` 權限，未加新權限。
- NFC 備援：`NdefRecord.createExternal("spcrk.app", "lan", "spcrk://lan?host=..&port=..&code=..")`；
  reader mode 只在傳輸頁顯示期間開啟；寫入前檢查 `isWritable` 與 `maxSize`，無 Ndef 時嘗試 `NdefFormatable`。
  權限 `NFC`（安裝時授予）＋ `uses-feature android.hardware.nfc required=false`。
- 網頁下載：手機端 `SSLServerSocket`（執行期以純 JDK DER 組出自簽 X.509，不引入 BouncyCastle）；
  瀏覽器端 `crypto.subtle` 做 PBKDF2-HMAC-SHA256（12 萬次、每 session 隨機 16-byte salt）→
  AES-256-GCM 逐塊解密；伺服器只送密文（`[ver][IV][ct+tag]`），配對碼不經過網路。
  自簽憑證會跳瀏覽器警告，但內容另有應用層加密。逾時 5 分鐘、瀏覽器呼叫 `/done` 後自動關閉。

- 保固延伸（P8）：`ExpiryItem` v8 新增 `purchaseEpochDay` / `warrantyMonths` / `category`；
  兩個 NOT NULL 欄位帶 `@ColumnInfo(defaultValue)` 以配合 SQLite `ADD COLUMN`；`MIGRATION_7_8` 三條 ALTER；
  舊備份由 `BackupRestorePolicy.sanitizeExpiryItems` 補預設值。
- 桌面小工具：平台 `RemoteViews`（不引入 Glance）；顯示最近 3 件與倒數、`updatePeriodMillis=0`，
  資料異動與每日 worker 發廣播刷新；點列開啟該商品明細。
- 深連結：通知／小工具帶 `extra_expiry_item_id`；`MainActivity` `singleTop` + `onNewIntent`，
  `AppNavigation` 導航到保質期頁並消費 id；找不到項目就只留在列表。
- 主題（2026-12-13）：**固定深色**。移除 `LightColorScheme`、主題模式切換與 `AppBackground` 的
  `Color.White(0.72)` 遮罩；不再呼叫 `isSystemInDarkTheme()`，避免系統淺色模式把背景洗白。
  舊設定 `theme_mode = light/system` 在啟動時就地改寫為 `dark`。
- 局域網傳輸加固（2026-12-13）：本機位址依「Wi-Fi + 私有網段」排序並顯示介面名（rmnet/tun 排後、可複製）；
  發送端接受 `IP:port` 並提供「測試連線」（PING/PONG，可分辨 IP/防火牆/配對碼問題）；接收器改為可重試，
  單次失敗不再退出；網頁下載在瀏覽器端以 SHA-256 驗證整檔，解密後內容不符會拒絕儲存（App 模式原本就有校驗）。
- 排程任務（P9）：原本 Worker 只發一則「任務已執行」通知，**沒有任何實際動作**，且 `lastRun/nextRun` 從不更新。
  現在 `CronSchedule`（純 Kotlin）解析 5 欄位 cron 並算出下次時間；`SchedulePlanner` 以**一次性** WorkManager
  工作排程（不再用固定週期硬套 cron），執行後 Worker 寫回 `lastRun/nextRun` 並掛下一次；動作改為列舉
  （提醒通知／清理快取），「立即執行」走 `force=true` 不影響原排程。
- 局域網配對分享（2026-12-13）：接收端可複製 `spcrk://lan?host=..&port=..&code=..` 配對連結
  （可經任何通訊軟體傳給對方），發送端「貼上配對連結」會從剪貼簿解析並自動填入 IP／port／配對碼。
  注意：`LanTransferScreen` 曾在第 4 輪因 PowerShell 重新編碼事故被重寫成精簡版，**NFC 讀寫入口已於第 5 輪補回**
  （接收頁「寫入 NFC」、發送頁「用 NFC 讀取」，reader mode 進出畫面自動開關）。

## P9 排程任務：延伸與精細方向

已落地：cron 解析（`*`、步長、範圍、列表、週日 0/7、DOM/DOW OR 語義）、一次性排程、實際動作、
執行紀錄、立即執行。後續可延伸（按價值排序）：

1. **更多動作**：加密備份（需處理密碼來源）、AI 摘要（本地/遠端模型）、下載指定 URL（重用下載器）。
2. **通知權限引導**：Android 13+ 首次建立任務時提示開啟通知，避免「執行了但看不到」。
3. **執行歷史**：新增 `task_runs` 表（時間／結果／耗時），取代只有 `lastRun` 的單點紀錄。
4. **精確度**：WorkManager 一次性工作在 Doze 下仍可能延遲；若需要準點，改用 `AlarmManager`
   （Android 12+ 需 `SCHEDULE_EXACT_ALARM`，要先在 `NOTICE.md` 記錄）。
5. **cron 欄位擴充**：`?`、`L`、`#`、秒欄位（目前固定 5 欄位）。

## P10 WebDAV 備份：延伸與精細方向

已落地：`WebDavClient`（Basic Auth、PROPFIND 測連線、PUT/GET）、上傳前用 `BackupCipher` 加密、
下載後解密還原、持久化「最近上傳檔名」。延伸方向：

1. **遠端檔案列表**：PROPFIND Depth:1 + XML 解析（`XmlPullParser`，平台內建）讓使用者選要還原的備份。
2. **認證方式**：Digest、Bearer/OAuth（目前 Basic only）。
3. **自動備份**：排程任務新增「備份到 WebDAV」動作（重用 P9 動作引擎）。
4. **還原前預覽**：先比對備份時間／資料筆數，再走 10 秒倒數確認，避免直接覆蓋。
5. **檔名策略**：固定時間戳＋輪替保留 N 份，避免資料夾無限增長。

## P11 筆記同步：延伸與精細方向

已落地：WebDAV `sparck_notes.json`、標題配對、較新者勝、上傳／下載合併。延伸方向：

1. 雙向同步：合併後把結果回寫遠端，形成真正的雙向同步。
2. 衝突紀錄：同標題但兩邊都改過時保留兩份（`標題 (衝突)`）。
3. 筆記刪除傳播：需要 tombstone（刪除標記）才不會復活。
4. 端到端加密：目前遠端是明文 JSON，可改用 `BackupCipher` 加密後上傳。
5. 其他後端：Notion/Obsidian 需 OAuth/檔案系統權限，難度較高。

## 進度快照（2026-12-13 第 8 輪，交接用）

- 已完成：P1–P11（保質期、加密備份/靜態秘密、小說/筆記、媒體、文本轉換、局域網、安全監控、
  保固延伸＋小工具、排程任務真執行、WebDAV 備份、筆記同步）；LAN 加固（Wi-Fi IP 排序、PING/PONG
  測試連線、可重試接收、網頁 SHA-256）；配對連結複製／貼上；NFC 讀寫入口復原；排程通知通道修正。
- 待辦（建議順序）：① 局域網 mDNS 自動發現（`NsdManager`，零依賴）② 排程新增「備份到 WebDAV」動作
  ③ 配對連結 QR Code ④ 通知權限引導 ⑤ 遠端備份列表（PROPFIND Depth:1）。
- 注意：本 session 上下文已滿，**請在新 session 接續**；工作區有大量未 commit 的改動，
  先 `git status` 檢視、確認要提交的範圍再 commit（勿一次全加）。

## 精細化規劃（2026-12-14，已完成 P12 後）

### 已落地（P12）
- 筆記：卡片點擊編輯、刪除確認、刪除後頁碼重排、刪光回到空狀態。
- 媒體：修正圖片壓縮必失敗（`decodeStream` 回傳值誤判）與 GIF 無效（缺 LZW 最小碼長 byte）；
  逐幀編碼＋`getScaledFrameAtTime` 降記憶體；EXIF 轉正、透明填白；
  新增寬度／fps／最長／循環、長邊／品質／JPEG-PNG 選項並記住選擇；
  輸出可「儲存到裝置」（MediaStore：Pictures/Sparck、Music/Sparck）或分享。
- 局域網：接收連接埠可調（1024–65535，啟動後鎖定）。

### 下一批（規劃，未排程）
1. 筆記：頁面搜尋、匯出 Markdown、刪除復原（Undo）。
2. 媒體：GIF 起始時間／裁切、圖片裁切／旋轉、批次壓縮。
3. 局域網：mDNS 自動發現、配對 QR。
4. 排程：更多動作（WebDAV 備份、AI 摘要）。
5. 設定：把媒體預設選項集中到設定頁；**下載功能維持不動**（依使用者要求）。

## 純 JVM 操作模擬器（2026-12-16，不需要模擬器/裝置）

- 筆記操作已抽成 `domain/note/NotebookEngine`（注入 `NotebookStorage` 與時鐘），
  `NotebookViewModel` 與模擬器共用同一份邏輯，避免「模擬版」和 App 行為分叉。
- 執行方式：
  - `gradlew simulate`（預設情境）
  - `gradlew simulate -PsimScript="notes add 第一頁; notes edit 1 改過; notes list; gif 160 5 2"`
  - 輸出寫在 `app/build/sim/simulation.txt`（UTF-8，避免 Windows 主控台亂碼）
- 指令：`notes add|edit|delete|list|reset`、`gif <寬> <fps> <秒> [loop|once]`、
  `image <寬> <高> <長邊> [品質]`、`sync`、`schedule <cron> [次數]`、`help`、`exit`。
- 模擬器用獨立的完整 `GifReader`（GIF89a 解析 + LZW 解碼）逐幀比對像素，等於在 JVM 上驗證
  「編碼器輸出真的是可解碼的 GIF」；`OperationSimulationTest` 另有 6 個情境測試
  （筆記流程、舊筆記轉換、GIF loop/once、損壞最小碼長被拒、同步合併、排程）。
- **不模擬的部分**：Android 的 Bitmap 實際解碼/編碼、Room/SQLite、權限、Compose 畫面渲染。
  這些仍需要裝置/模擬器，或未來加入 Robolectric（需新增測試依賴）才能覆蓋。
- 測試總數（當時）：**403**（`OperationSimulationTest` 8、`OperationSimulatorCliTest` 1，其餘為既有測試；`NotePagerTest` 20）；修復回合後為 **476**。
- 2026-12-16 追加（舊筆記相容性）：
  - 模擬器新增 `notes legacy <內容>`，可重現舊版「無頁面標記」筆記；`schedule` 無效 cron 只提示一次；
    `image` 非正尺寸改用預設值。
  - 修正「舊版單頁筆記按新增一頁後，舊內容從畫面消失、編輯/刪除會永久遺失」：
    `NotePager` 改用統一 parser（第一個標記前的文字視為 legacy 第 1 頁），新增 `ensureMarked`
    正規化；`appendPage` 追加前先正規化、`replacePage`/`deletePage` 一致處理混合格式；
    `NotebookViewModel.mergeLegacyNotesOnce` 對單則舊筆記就地 `ensureMarked`。

## 修復回合 R1（2026-12-16，多子代理）

- 調查：4 個唯讀子代理（資料完整性、LAN/WebDAV/同步、核心、UI/建置）盤點 40+ 項缺陷；
  4 個實作子代理各自修改互斥檔案；獨立 verifier 子代理逐項審查（1–14 全部 PASS）；
  Lead 依 verifier 回報補修 2 項 MEDIUM（還原時保留端點設定、要求核心備份表齊全）與 DST 低階問題。
- 資料：`MIGRATION_5_6` 改用凍結的 v6 DDL（修正 v5→v8 `duplicate column name` 崩潰）；
  備份還原先做完整驗證（核心表齊全、id 唯一、必填/範圍/章節外鍵），並保留 app_settings 與
  model_config_prefs 的秘密值與端點設定；wipe+restore 包在 Room `withTransaction`；
  還原後重置筆記合併旗標並重掛工作。
- 筆記：UI 與引擎統一以 `title = 筆記` 的單一資料列為筆記本（`observeNotebook`/`snapshotNotebook`）；
  `NotebookEngine` 加 Mutex（併發 append 不丟頁）；頁面內容若含有頁面標記樣式的文字會轉義、解析還原。
- LAN/同步：`ServerHandle` 停止時關閉 listener+已連線 socket、session token 過濾過期回呼；
  `WebTransferServer` onStarted/onStopped 讓 VM 正確重置網頁分享狀態；接收埠改成可逐字輸入的草稿；
  IP 在 ON_RESUME/啟動前刷新；NFC 寫入 30 秒逾時/切頁自動解除；WebDAV 有帳密時強制 HTTPS、
  測連線只接受 207/DAV、下載 64 MiB 上限、密碼欄遮罩、PBKDF2 在 IO 執行、還原走 10 秒倒數+reload+WorkResync；
  筆記同步改為 pull→merge→apply→upload（只同步筆記本）、JSON 嚴格解析、遠端重複標題正則化去重。
- 核心：小工具排除已過期項目且所有路徑都刷新；通知改為「設定+系統+API33 權限」閘門且未授權不記當天已通知；
  PendingIntent 改用 data URI（避免與小工具 requestCode 碰撞）；深連結消費後清除 intent extra 且只在
  `savedInstanceState == null` 讀取；cron 保證 next>from（DST 回撥用較晚偏移）、`a/n`、5 年視界含 2/29、
  新增 CUSTOM cron UI 與驗證；`CLEAN_CACHE` 只清白名單快取；`WorkResync` 在還原/清空/啟動時重新掛上
  排程、保質期提醒與小工具刷新（不動下載相關 work）。
- 媒體/UI/建置：GIF 依 `METADATA_KEY_VIDEO_ROTATION` 旋轉每幀（含 getScaledFrameAtTime 失敗 fallback、
  純函式 `GifPlan.frameGeometry`）；`ImageScaling` 加 24MP 解碼預算；API 26–28 儲存前重新請求
  WRITE_EXTERNAL_STORAGE；輸出檔名加毫秒避免同秒覆蓋；4 個設定頁返回鍵修好；themes.xml 改深色防冷啟動白閃；
  About targetSdk 改為實際值並移除死按鈕；Appearance 死主題 radio 移除；Search 筆記結果改開筆記本、
  移除舊 `note_edit` 路由；移除 ComingSoon 死字串；無效的檔案處理/依賴設定改為唯讀說明；
  9 個畫面的 TopAppBar 補 `windowInsets = WindowInsets(0)`；`buildPython` 改讀
  local.properties `chaquopy.python` → `CHAQUOPY_PYTHON` → 舊路徑 fallback。
- 驗證：**476 個單元測試全數通過**（新增 73）、`:app:assembleDebug` 成功、`gradlew simulate` 通過；
  `downloader/**` 未修改、無新依賴。
- 尚待真機驗收：v5/v6/v7→v8 實際 SQLite 遷移、MediaStore 儲存、直式影片 GIF 方向、API 33 通知權限、
  WebDAV 實際伺服器、深色冷啟動、Compose inset。
- R2（未在本輪）：真正自動備份 worker（或移除開關）、未使用路由清理、Search chat/history 選取、
  WebDAV 遠端列表、Web server 並發、NoteSync 衝突副本/tombstone、l10n 全面化、About 診斷匯出、
  release signing/versionCode、Robolectric/Compose UI 測試。

## 修復回合 R2（2026-12-17，多子代理）

- 3 個實作子代理（自動備份、筆記同步衝突、Search 導航＋死路由）＋獨立 verifier 子代理。
- 自動備份：`AutoBackupWorker`（CoroutineWorker）＋`AutoBackupPlanner` 真正把開關接上：
  `auto_backup_daily` 每 24 小時以 WorkManager 執行，將**未加密** JSON 寫入所選 SAF 資料夾
  （`spcrk_auto_yyyyMMdd_HHmmss.json`；資料夾選取時取得 persistable 讀寫權限，取不到就不儲存
  該路徑並提示；排程前也會確認仍有持久化寫入權限，沒有就取消工作並在 UI 顯示紅字警告，
  避免還原自其他裝置的設定造成靜默不備份；寫入失敗會刪除半成品）；
  設定開關/選資料夾/還原/啟動時由 `AutoBackupPlanner.sync` 重掛或取消；
  UI 標明未加密、未選資料夾時提示。純策略 `AutoBackupPolicy` 有 9 個測試。
- 筆記同步衝突保留：`NoteSync.mergeNotebook` 在兩邊筆記本內容不同時保留 winner，把 loser 的
  完整內容追加成「衝突副本」頁（標題註明「來自遠端／來自本機」與時間，NotePager 會轉義
  頁面標記行）；本機勝出時沿用本機 id/createdAt；上傳失敗重試或 loser 頁已存在時不再重複追加
  （比對時兩邊都 trim；裝置時鐘落後時 `updatedAt = max(時間戳, winner.updatedAt)`，避免重試又被
  遠端勝出而重複追加）；`NoteSyncService` 的 upload/sync 都改用此合併（拉取→合併→套用→上傳合併結果）。
  新增 16 個衝突測試（NoteSyncTest 共 28 個）。
- Search 導航：`Screen.Chat` 改為 `chat?convId={convId}`、`Screen.History` 改為
  `history?historyId={historyId}`（保留 `chat`/`history` 基本路由與底部列選取，過渡動畫以
  `baseRouteOf` 比對）；Search 的聊天結果會選取指定對話，下載歷史結果會捲動並高亮該列；
  `ChatViewModel.selectConversation` 接上既有 `switchConversation`。
- 死路由清理：移除 Assistants、ModelManage、McpManage、Stats、Documents、Schedule、SkillManage
  等沒有 navigate 呼叫者的路由與 Screen 物件（設定的 Stats/Schedules/Mcp 等對應頁面保留）；
  刪除舊 `NoteListScreen.kt`、`NoteEditScreen.kt`、`NoteViewModel.kt`（grep 確認無引用）。
  新增 6 個純 JVM 導航路由測試。
- 模擬器擴充：`sync` 指令加入「本機較新、遠端不同內容 → 衝突頁追加=true、重試=false」情境；
  新增 `backup` 指令模擬 `AutoBackupPolicy.shouldSchedule` 與檔名；預設 CLI 腳本包含兩者。
- 驗證：**507 個單元測試全數通過**（新增 31）、`gradlew simulate` 通過（GIF 解碼驗證、衝突頁、
  重試不重複、自動備份策略、檔名）、`:app:assembleDebug` 成功；`downloader/**` 未修改。
  獨立 verifier 子代理複核 A–D 全部 PASS，其回報的 3 項（衝突副本尾端空白造成重試重複、
  時鐘偏差更新時間、自動備份持久權限靜默失效）已全數修復並補測試。
- 尚待真機：自動備份實際 SAF 寫入（不同文件提供者）、Chat/History 路由參數、History 高亮捲動。
- R2 尚未做：WebDAV 遠端檔案列表、Web server 並發、l10n 全面化、About 診斷匯出、
  release signing/versionCode、Robolectric/Compose UI 測試、刪除其他已無人引用的畫面檔。

## 後續強化候選（非阻擋，未排程）

1. 真機／模擬器手動驗收（目前所有驗證都是單元測試 + 編譯 + 打包）。
2. l10n 收斂：把各功能頁的中文字面值搬進 `AppStrings`（目前只有設定入口有 4 語系）。
3. 小說明細：插入圖片改成行內渲染；圖片壓縮保留 EXIF（需 `androidx.exifinterface`）。
4. 局域網：mDNS 自動發現、QR 配對（需 zxing，先更新 `NOTICE.md`）、斷點續傳。
5. 小說：章節拖曳排序、更完整的富文字（粗體/斜體）。
6. 安全監控：AppOps 逐一檢視、`BatteryStats` 耗電排行。

## 全階段完成（2026-12-13）

九項需求已全部落地，且**全部可從主頁進入**：影片下載、歷史、保質期、小說、筆記、媒體工具、
文本轉換、局域網傳輸、安全監控、加密備份（設定 → 資料）。

- 全部 476 個單元測試通過；`:app:assembleDebug` 成功。
- `NOTICE.md` Appendix B 逐階段登記；九項功能**沒有新增任何第三方依賴**。
- 已知限制統一記在各階段下方與 `NOTICE.md`：
  - 未做真機手動驗收（無裝置）。
  - OCR/PDF/DOCX→Markdown 為啟發式，版面不保證。
  - 影片→音訊只支援 AAC remux（M4A）；GIF/圖片壓縮有色階與 EXIF 限制。
  - 局域網傳輸需手動輸入 IP；未做 mDNS/QR/藍牙。
  - 安全監控只做可觀測性，使用狀況存取需 ADB 授權；Android 11+ 套件可見性有限制。
  - 加密備份密碼忘記即無法還原；備份不含敏感值（換機需重新輸入）。
  - 排程任務動作目前只有「提醒通知／清理快取」；WorkManager 一次性工作在 Doze 下可能延遲數分鐘。
  - WebDAV 只支援 Basic Auth；沒有遠端檔案列表（還原用「最近上傳」的檔名）；還原會直接覆蓋本機資料。

## 提醒機制（P1 已交付）

- WorkManager 每日一次、09:00 對齊、同日去重、通知權限被拒時靜默降級。
- 已過期項目不提醒；提前天數可逐項調整（0–365）。
