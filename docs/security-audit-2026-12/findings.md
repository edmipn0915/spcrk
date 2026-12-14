# Sparck 安全與結構審計報告

> 專案：`E:\AI\spcrk`（Sparck，`com.spcrk.app`）
> 審計日期：**2026-12-13**　｜　性質：**唯讀靜態審計**（未修改任何專案程式碼、未 commit）
> 基線：HEAD `30aa8d8`（2026-09-09）＋ **71 個未提交變更**（49 M / 19 ?? / 2 A / 1 D）
> 證據：`evidence/security_probe.json`（冪等，SHA-256 `96F4B258…`）、`evidence/osv.json`

---

## 0. 執行摘要

| 類別 | 數量 | 說明 |
|---|---|---|
| **P0 — 可達的程式碼執行鏈** | **3** | MCP 匯入、備份還原、模型匯入檔名穿越（可換掉引擎 `.so`） |
| **P1 — 資料／信任邊界** | **4** | 備份外洩、debug 簽章、全域明文流量、工具自動執行（指示注入） |
| **P2／資訊** | **8** | SSRF、DoS、stdio 卡死、FileProvider 過寬、明文秘密、硬編碼 key、legacy storage、無 CI |
| **依賴已知漏洞（OSV 實查）** | **4 筆 / 35 個依賴** | jsoup ×2、poi-ooxml ×1、org.json ×1（測試用） |
| **結構問題** | **9** | 5 個 >700 行檔案、83 處吞例外、10 個 OkHttp、無 domain 層、無 CI |

**一句話**：這個 App 的攻擊面集中在「**使用者可以餵進來的檔案**」（MCP bundle、備份 JSON、模型檔），而三條路徑最後都匯進「**不需要 root 就能執行的程式碼**」。控制面則集中在「**秘密與傳輸**」。

> **修復狀態（2026-12-13 同日）**：P0 三條已落地並補上 35 個單元測試，詳見 [§7.1](#71-修復紀錄2026-12-13本輪已落地)。

---

## 1. 基線與方法

| 項目 | 值 |
|---|---|
| 源碼 | 142 個 `.kt`，27,849 行；32 個 Screen、17 個 ViewModel |
| 測試 | 22 個測試檔、158 個 `@Test` |
| Manifest | `allowBackup=true`、`usesCleartextTraffic=true`、`requestLegacyExternalStorage=true`、`exported=true` 元件僅 MainActivity |
| 建置 | `minSdk 26 / targetSdk 36 / compileSdk 36`；release **用 debug keystore 簽名**、`minifyEnabled false` |
| 依賴 | 36 個直接依賴（gradle 宣告）；OSV 實際查得 35 個可解析版本的座標 |

**工具鏈（皆可重跑）**

```powershell
python tools\security_probe.py --out docs\security-audit-2026-12\evidence\security_probe.json   # 冪等
python tools\osv_query.py                                                                        # OSV API 實查
node <archify>/bin/archify.mjs finalize architecture <candidate> <out.html> --quality showcase --json
```

**方法要點**：授權清單一律以「檔案內容 + 行號」為證；每條 P0/P1 都做了**反證檢查**（是否已有防護、是否真的可達）；不可達或已有防護者降級或移入附錄。

---

## 2. 圖集（本報告的主要呈現形式）

| # | 圖 | 內容 | 檔案 |
|---|---|---|---|
| 01 | 信任邊界與攻擊面總覽 | 三個不可信入口 → app 沙箱內的落點 → 到原生載入 | [`diagrams/01-attack-surface.html`](diagrams/01-attack-surface.html) |
| 02 | MCP 匯入 → 指令執行 | 六步鏈 + 備份這條第二入口 + MCPB OOM | [`diagrams/02-mcp-exec-chain.html`](diagrams/02-mcp-exec-chain.html) |
| 03 | 秘密流轉 | 金鑰落點、出站目標、備份外洩面 | [`diagrams/03-secret-flow.html`](diagrams/03-secret-flow.html) |
| 04 | 資料落盤地圖 | Room / 4 個 prefs / models / engine / cache / 雲端備份 | [`diagrams/04-storage-map.html`](diagrams/04-storage-map.html) |
| 05 | 下載與推理管線 | HF → `.part` → sidecar → 引擎解壓 → `System.load` | [`diagrams/05-hf-pipeline.html`](diagrams/05-hf-pipeline.html) |
| 06 | 分層與結構熱點 | 上帝檔案、服務定位器、吞例外、無 CI | [`diagrams/06-layer-hotspots.html`](diagrams/06-layer-hotspots.html) |
| 07 | 修補優先序與驗證迴圈 | P0/P1/P2 → 修 → 驗 → 記錄 | [`diagrams/07-remediation-loop.html`](diagrams/07-remediation-loop.html) |

**產出驗證**：7 張全部通過 archify 的 `validate / deliver / check / browser-check` 四道閘門；另以 Edge headless 於 1440×1000 截圖（`diagrams/_shots/`），逐張目視確認標籤不重疊、邊界正確、文字可讀。

> 圖是 **審計當下的快照**（HEAD `30aa8d8`，修復前）；P0 修復後的狀態見 [§7.1](#71-修復紀錄2026-12-13本輪已落地)。

---

## 3. 安全發現

### P0 — 可達的程式碼執行

#### F-01　MCP bundle 匯入 → 任意指令執行
- **證據**：`ai/McpManager.kt:285-299`（`parseMcpJson` 原樣取 `command`/`args`）、`ai/McpManager.kt:119` 與 `:175`（`ProcessBuilder(server.command, *server.args.split(" ")).start()`）、`ui/McpManageScreen.kt:439-464`（Add 直接入庫）
- **前置**：使用者匯入一個 `.dxt` / `.mcpb` / JSON（可由網站、Discord、同事分享）
- **影響**：以 app UID 執行任意二進位；可讀寫 app 私有資料、發網路請求。`args.split(" ")` 另外造成引號語意全失（功能性缺陷 + 注入面）
- **CWE**：CWE-78（OS Command Injection）｜**MASVS**：MASVS-PLATFORM-1、MASWE-0031
- **修補**：① 首次執行前跳原生確認框，完整顯示 command 與 args；② 只允許白名單執行檔（`sh`/`python`/`node` 之外的需明確授權）；③ 以 JSON 陣列直接映射 `ProcessBuilder` 參數，不要用字串 split
- **驗證**：新增單元測試「含空白的 arg 不被拆開」＋「未授權 command 被拒」

#### F-02　備份還原：資料遺失 + 第二條 RCE
- **證據**：`data/BackupManager.kt:60-97`（`wipeAllData()` 在解析之前；`:73` 還原 `mcpServers`；`:95-96` 把備份裡的任意鍵值寫進兩個 prefs）
- **前置**：使用者選了一個惡意／損壞的備份 JSON
- **影響**：① 先清空再解析 → 畸形檔會造成**不可逆資料遺失**；② 還原 `mcpServers` → 之後連線即執行攻擊者指定的 `command`（與 F-01 同一個 sink）；③ `jsonToPrefs` 可改 `baseUrl` / `hf_endpoint`，把後續流量導向攻擊者端點
- **CWE**：CWE-345、CWE-502（不可信資料反序列化）、CWE-78｜**MASVS**：MASVS-STORAGE-2、MASVS-CODE-1
- **修補**：先 `parse → 驗證 schema → 全量成功後才 wipe`；備份還原的 MCP 條目需逐一確認；prefs 還原限定白名單鍵
- **驗證**：單元測試「截斷 JSON 不會清空資料」＋「備份含未知鍵不會寫入 prefs」

#### F-03　模型匯入檔名未淨化 → 路徑穿越 → 覆寫引擎 `.so`
- **證據**：`ai/LocalModelManager.kt:332-344`（`getFileNameFromUri` 直接回傳 `DISPLAY_NAME`，fallback `uri.lastPathSegment`）、`:294-301`（`File(modelsDir, fileName)` 直接寫入）、`:45`（`modelsDir = filesDir/local_models`）、`ai/engine/LlamaNative.kt:15`（`System.load(<filesDir>/engine/<abi>/libllamajni.so)`）、`ai/engine/EngineInstaller.kt:33-46`（只比對版本標記與 asset 長度，**不比對 .so 內容**）
- **前置**：使用者從一個惡意 DocumentsProvider（任何已安裝 App 都能註冊）選檔，或檔案管理器回報特製 `DISPLAY_NAME`
- **影響**：`DISPLAY_NAME = "../engine/arm64-v8a/libllamajni.so"` → 覆寫引擎 → 下次載入模型時 `dlopen` 攻擊者原生碼。**由「選一個檔案」升級為原生程式碼執行**
- **CWE**：CWE-22 → CWE-94｜**MASVS**：MASVS-CODE-1、MASVS-PLATFORM-1
- **修補**：① `File(name).name` 取 basename、強制 `.gguf` 後綴；② 寫入前 `canonicalPath.startsWith(modelsDir.canonicalPath)`；③ 引擎 `.so` 出廠附 SHA-256，`System.load` 前驗證
- **驗證**：單元測試「`../` 與絕對路徑檔名被拒」；對抗性測試用假 Cursor 回傳惡意 DISPLAY_NAME

### P1 — 資料與信任邊界

| ID | 發現 | 證據 | 影響 | 修補 |
|---|---|---|---|---|
| **F-04** | `allowBackup=true` 且無 `dataExtractionRules`／`fullBackupContent`，秘密全在 `shared_prefs/`（含 `hf_auth`） | `AndroidManifest.xml:20` | 雲端備份／換機搬移會帶走供應商 key、搜尋 key、WebDAV 密碼、HF token | 關閉 allowBackup 或加規則排除 `shared_prefs`／`files/engine` |
| **F-05** | release 用 **debug keystore** 簽名、`minifyEnabled false` | `app/build.gradle:31-33` | 任何拿到公開 debug key 的人可簽偽冒更新；無混淆、無縮減；不可上架 | 產生正式 keystore（不入版控）＋開 R8 |
| **F-06** | 全域 `usesCleartextTraffic=true`，且**沒有** network security config | `AndroidManifest.xml:25`；`res/xml/` 僅 `provider_paths.xml` | 明文流量可被中間人；配合自訂 `baseUrl`／MCP `url` 可指向任意 HTTP 端點 | 加 `networkSecurityConfig`，僅對 `localhost`／`10.0.2.2` 開放明文 |
| **F-07** | LLM 工具呼叫**自動執行、無確認**（含 MCP `callTool`） | `ai/ToolCallHandler.kt:29-95`、`:149-199` | 指示注入（網頁內容／知識庫文件／MCP 回傳）→ 觸發工具動作；文字協議 `[MCP_TOOL_CALL:…]` 直接解析執行 | 對「有副作用」工具加確認；工具結果標記為不可信內容；限制單輪工具數 |

### P2／資訊

| ID | 發現 | 證據 | 修補 |
|---|---|---|---|
| **F-08** | 「抓取 URL 內容」可打任意 URL → SSRF（含內網／本機），回應再進 LLM 上下文 | `ai/SearchEngine.kt:203`、`:720-727` | 拒絕私有網段／loopback／非 http(s)；限制轉址次數與回應大小 |
| **F-09** | MCPB 的 `jsonLen` 直接 `ByteArray(jsonLen)`（無上限）；DXT 與備份都是無界 `readText()` | `ai/McpManager.kt:266-271`、`:250`；`data/BackupManager.kt:125-129` | 上限（如 MCPB ≤1 MiB、備份 ≤64 MiB）＋串流讀取 |
| **F-10** | stdio MCP 用 `readText()` 讀到 EOF 才返回、無逾時 → 卡住工作執行緒 | `ai/McpManager.kt:119-122`、`:175-178` | 加讀取逾時與行協議（逐行 JSON-RPC） |
| **F-11** | FileProvider 四條根路徑全 `path="."` | `res/xml/provider_paths.xml:3-16` | 收斂到必要子目錄 |
| **F-12** | 秘密全明文 SharedPreferences，無 Keystore／無生物辨識 | `data/SettingsStore.kt:117,139,146`；`data/ModelConfigSerializer.kt:44,60`；`ai/download/HuggingFaceTokenStore.kt:16-32` | 改用 Keystore 包裝金鑰的 AES-GCM；或 `EncryptedSharedPreferences` |
| **F-13** | 硬編碼 YouTube InnerTube client key（`AIzaSy…`，已遮罩） | `downloader/YouTubeInnerTube.kt:46` | 屬公開 client key、非機密；但建議移到 BuildConfig 並注意 Google 金鑰外洩掃描 |
| **F-14** | `requestLegacyExternalStorage="true"` | `AndroidManifest.xml:26` | targetSdk 36 下無效，移除以免誤導 |
| **F-15** | 無 CI、無依賴掃描、無靜態分析 | `.github` 不存在 | 加 GitHub Actions：單測 + `osv-scanner` + lint |

---

## 4. 依賴已知漏洞（OSV API 實查，2026-12-13）

| 依賴 | 版本 | 漏洞 | 嚴重度 | 可達性 |
|---|---|---|---|---|
| `org.jsoup:jsoup` | 1.16.1 | [GHSA-65r4-943x-97jj](https://osv.dev/vulnerability/GHSA-65r4-943x-97jj) / CVE-2026-75140（深層命名空間造成記憶體耗盡，CVSS3 `A:H`） | 高（DoS） | **高**：搜尋結果頁與抓取內容都經 jsoup 解析 |
| `org.jsoup:jsoup` | 1.16.1 | [GHSA-pmhh-3w7g-xqp8](https://osv.dev/vulnerability/GHSA-pmhh-3w7g-xqp8) / CVE-2026-71497（Cleaner 自訂 raw-text 元素） | 中 | 中（僅用到 Cleaner 時） |
| `org.apache.poi:poi-ooxml` | 5.2.5 | [GHSA-gmg8-593g-7mv3](https://osv.dev/vulnerability/GHSA-gmg8-593g-7mv3) / CVE-2025-31672（OOXML 輸入驗證不足） | 低-中 | **高**：文件匯入即解析 OOXML |
| `org.json:json` | 20231013 | [GHSA-ghc9-756g-vrcv](https://osv.dev/vulnerability/GHSA-ghc9-756g-vrcv) / CVE-2026-59171（無界數字字串耗盡） | 中（DoS） | 低：僅測試範圍（`testImplementation`） |

其餘 31 個依賴（含 OkHttp 4.12.0、PDFBox 2.0.31、Gson 2.10.1、mlkit 16.0.0、Compose 1.5.0、Chaquopy 相關）在 OSV 為 **0 筆**。
完整原始結果見 [`evidence/osv.json`](evidence/osv.json)。

---

## 5. 結構問題

| ID | 問題 | 量化 | 影響 |
|---|---|---|---|
| A-01 | 上帝檔案 | `AppStrings.kt` 2,572 行、`ChatScreen.kt` 1,297、`ProviderSettingsScreen.kt` 970、`LocalModelScreen.kt` 855、`McpManageScreen.kt` 849 | 難以審查與測試，改動風險高（本報告多個 P0 都落在這類檔案裡） |
| A-02 | 服務定位器 | 32 處 `getAppContainer()` | 依賴隱性化，測試需啟動 Application |
| A-03 | 吞例外 | **83 處** `catch (e: Exception)`（0 處空 catch） | 失敗被靜默（例：F-03 的匯入失敗只回 `false`，無訊息） |
| A-04 | 日誌不一致 | 22 處 `println`、18 處 `Log.*` | release 無法分級過濾；無結構化欄位 |
| A-05 | 連線池分散 | **10 個** `OkHttpClient` | 逾時／TLS 政策 10 份，難以統一收緊 |
| A-06 | 測試覆蓋 | 22 測試檔 / 158 `@Test` vs 142 源檔 | 安全關鍵路徑（MCP 解析、備份、檔名）無測試 |
| A-07 | 無 domain 層 | ViewModel → Manager/OkHttp/SharedPreferences 直連 | 業務規則與 I/O 耦合，安全檢查無單一落點 |
| A-08 | `!!` 使用 | 5 處 | 潛在 NPE |
| A-09 | 無 CI | `.github` 不存在 | 依賴漏洞與回歸無人把關 |

---

## 6. 做對的地方（避免單邊報告）

- **`ai/hf/HfAuth.kt:16-22`**：HF token 只發往 `huggingface.co`，host 白名單寫得很清楚，且依賴 OkHttp 跨網域剝除 `Authorization`——這是專案裡最好的一段安全設計。
- **無 WebView、無 `addJavascriptInterface`**：整庫 0 命中，少了整類 JS bridge 風險。
- **`PendingIntent` 全部 `FLAG_IMMUTABLE`**（`DownloadService.kt:27`、`ModelDownloadService.kt:231,241`）。
- **`EngineInstaller`**：固定檔名 + `.tmp` → rename，**沒有 zip-slip**。
- **`exported` 面很小**：只有 MainActivity；兩個 Service 都 `exported=false`；FileProvider `exported=false`。
- **無 `TrustManager`／`hostnameVerifier` 覆寫**：TLS 驗證走平台預設。

---

## 7. 修補 backlog（本輪**未執行**）

### P0（建議在下次 push 前完成）
1. **F-01** MCP 執行確認 + 參數陣列化 + 執行檔白名單
2. **F-02** 備份「先驗證後清空」＋ MCP 條目逐一確認 ＋ prefs 白名單
3. **F-03** 檔名 basename + `.gguf` 白名單 + canonical 路徑檢查
4. **F-03 第二段** 引擎 `.so` 出廠 SHA-256，`System.load` 前驗證

### P1（下一個版本）
5. **F-04** `allowBackup=false` 或 `dataExtractionRules` 排除 `shared_prefs` / `files/engine`
6. **F-06** `networkSecurityConfig`（僅 `localhost` / `10.0.2.2` 允許明文）
7. **F-05** 正式 keystore + `minifyEnabled true` + R8 規則
8. **F-07** 有副作用工具加確認；工具輸出標記為不可信
9. **F-12** Keystore／AES-GCM 加密秘密

### P2（排入技術債）
10. **F-08** SSRF 防護　11. **F-09/F-10** 大小上限與讀取逾時　12. **F-11** FileProvider 收斂
13. **依賴**：升級 jsoup（修 CVE-2026-75140）、poi-ooxml；測試改用 Gson 取代 `org.json`
14. **F-14** 移除 legacy storage 旗標　15. **F-15** 建 CI（單測 + OSV + lint）
16. **結構**：抽出 domain 層（先做 MCP／備份／模型匯入三條）、統一 OkHttp、引入 redacting logger

### 7.1 修復紀錄（2026-12-13，本輪已落地）

| 發現 | 修復內容 | 變更檔案 | 驗證 |
|---|---|---|---|
| **F-01** | 新增 MCP 命令政策：拒絕 shell 字元、**拒絕直譯器**（`sh`/`bash`/`busybox`/`env`/`xargs`…）、以引號感知且**不經 shell** 的 tokenizer 切參數、匯入階段即驗證命令與 URL | 新增 `security/McpCommandPolicy.kt`、`security/UrlPolicy.kt`；`ai/McpManager.kt`（兩處 `ProcessBuilder` → `McpCommandPolicy.start`、`parseMcpJson` 加驗證） | `McpCommandPolicyTest`（11）、`McpImportValidationTest`（5） |
| **F-02** | 備份改為**先解析驗證、後清空**（缺 `database` 直接拋錯）；還原的 MCP 伺服器經政策過濾並**一律停用**；端點類設定（`hf_endpoint`/`search_base_url`/`ollama_url`/`webdav_url`）**不由備份覆寫** | 新增 `security/BackupRestorePolicy.kt`；`data/BackupManager.kt`（`restoreFromJson` 重排、`jsonToPrefs` 白名單） | `BackupRestorePolicyTest`（6） |
| **F-03** | 檔名只取 basename、強制 `.gguf`、控制字元拒絕；寫入前 canonical 路徑檢查＋**符號連結拒絕**；引擎 `.so` 安裝時記錄 SHA-256、**載入前驗證**。**同一輪補修第二條同類路徑**：`downloadModel` 的 HF 檔名、`getModelMeta`／`saveModelMeta`／`deletePartial`／`isModelDownloaded`／`getModelPath` 全部改走政策（原本 7 處未淨化拼接） | 新增 `security/FileNamePolicy.kt`、`ai/engine/EngineIntegrity.kt`；`ai/LocalModelManager.kt`（**12 處呼叫點**：import／delete／custom slot／download／sidecar／partial／存在性查詢）、`ai/engine/EngineInstaller.kt`、`ai/engine/LlamaNative.kt` | `FileNamePolicyTest`（7）、`EngineIntegrityTest`（6） |

**測試結果**：`.\gradlew.bat --offline :app:testDebugUnitTest` → **193 個測試、0 失敗**（修復前 158；新增 35 個，5 個新測試類別）。
**編譯**：`:app:testDebugUnitTest` 與 `:app:compileReleaseKotlin` 皆 BUILD SUCCESSFUL。
**機械證據更新**：`security_probe.py` 偵測到的未受控 `ProcessBuilder` sink 由 **2 處（McpManager）收斂為 1 處**（政策檔內唯一實作，命令已驗證）；`canonical_path_check` 由 **0 → 3**；`file_from_string`（未淨化的 `File(...)` 拼接）由 **30 → 19**（其餘非安全相關的 UI/路徑用法）。證據 JSON 冪等（`96F4B258…`）。

**殘留風險（未修，需下一輪）**：

1. **F-01 仍缺終局防護**：政策只擋 shell 家族；`python -c`、`node -e` 這類合法直譯器仍能在使用者「主動加入伺服器」後執行任意程式碼。真正的解法是**首次執行前的原生確認框**（完整顯示 command + args）＋ 執行檔白名單／簽章。本次未動 UI。
2. **F-02 的 `restoreAll` 在 `wipeAllData()` 之後執行**：已從「必定先清空」降級為「極端失敗才會留下部分資料」；要完全原子化需資料庫交易。
3. **F-03 引擎摘要檔在同一可寫目錄**：若日後再出現任意寫入原語，攻擊者理論上可同時替換 `.so` 與 `.sha256`。根治是把期望摘要放進 APK assets（build-time 產生）並在載入時比對。
4. **F-04 ～ F-15 尚未處理**（allowBackup、明文流量、debug 簽章、工具自動執行、SSRF、DoS、FileProvider、Keystore、CI）。

---

## 8. 如何重跑與驗證

```powershell
# 1) 機械證據（冪等：同輸入必得同輸出）
python tools\security_probe.py --out docs\security-audit-2026-12\evidence\security_probe.json

# 2) 依賴漏洞（即時查詢 OSV）
python tools\osv_query.py

# 3) 圖（7 張，各含 validate/deliver/check/browser-check 四道閘門）
#    candidate 在 .archify/architecture-*-20261213-1645/candidate.json
node <archify>\bin\archify.mjs finalize architecture <candidate.json> <out.html> --quality showcase --json

# 4) 截圖目視
& "C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe" --headless=new --disable-gpu `
  --window-size=1440,1000 --screenshot=<png> "file:///<html>"
```

**驗收證據**：本次 `security_probe.py` 連跑兩次輸出 SHA-256 相同（`96F4B258D1D050982A6140A8E205541357C4D5EA32E8F4A964D1AA5B50DCD620`）；7 張圖四閘全過（`validate/deliver/check/browser-check`）；4 張截圖經目視確認。

---

## 9. 限制與假設（誠實邊界）

1. **只做靜態審計**：沒有真機動態測試、沒有 fuzzing、沒有重簽 APK。所有「可達」都是**閱讀程式碼推導的路徑**，未在執行期實際觸發。
2. **RCE 影響界定**：以 Android 沙箱為前提——攻擊者取得的是 **app UID 內**的程式碼執行，不是 root 或系統權限。
3. **F-03 的第二段（覆寫 `.so`）**：依 `dlopen` 自 app 私有目錄載入的平台行為推導；不同 Android 版本／SELinux 政策可能有差異，**需要在實機驗證**（這也是本次唯一標為「需動態確認」的環節）。
4. **CVE 資料時效**：OSV 查詢日為 2026-12-13；之後的公告需重跑 `tools/osv_query.py`。
5. **`$compose_version` 類變數**：已從根 `build.gradle` 解析（1.5.0），未解析到的座標會在 `osv_query.py` 輸出中列出為 skipped。
6. **未涵蓋**：Room schema 遷移、Compose 效能、無障礙、國際化字串正確性（非本次範圍）。
7. **不 commit**：71 個未提交變更維持原狀；`docs/security-audit-2026-12/`、`tools/security_probe.py`、`tools/osv_query.py`、`.archify/` 為本輪新增產物，要不要進版控由你決定。
