# 網路抓取資源（外部權威來源 + 專案自身抓取面）

> 全部來源於 **2026-12-13** 實地取用（`web_search` / `web_fetch` / OSV API）。每筆標註「實際讀到什麼」，避免把沒讀到的內容當成依據。

---

## A. 外部權威來源

| # | 來源 | 取用方式 | 實際取得的內容 | 被引用處 |
|---|---|---|---|---|
| A1 | [OWASP MASVS](https://mas.owasp.org/MASVS/) | `web_fetch`（HTTP 200） | 完整控制項分類：`MASVS-STORAGE-1/2`、`CRYPTO-1/2`、`AUTH-1/2/3`、`NETWORK-1/2`、`PLATFORM-1/2/3`、`CODE-1..4`、`RESILIENCE-1..4`、`PRIVACY-1..4`，以及對應的 **MASWE** 弱點條目（含 `MASWE-0001/0003/0004/0005/0006`、`MASWE-0026`、`MASWE-0031/0032`） | findings.md §3 的 MASVS 對照 |
| A2 | [OWASP MASTG — v2.0.0 發布](https://mas.owasp.org/news/2026/07/04/mastg-v200-release/) | `web_search` 命中 | 確認 MASTG 已到 v2.0.0（測試指南版本基線） | findings.md §9（動態測試尚未執行） |
| A3 | [OWASP Mobile Top 10](https://owasp.org/projects/mobile-top-10) | `web_fetch`（HTTP 200） | 只有專案首頁與「2024 已發布」字樣；**2024 清單本體未在頁面純文字中取得**（頁面為 JS 渲染）→ 因此本報告**不引用具體 M1–M10 編號**，改用 A1 的 MASVS/MASWE 做對照 | — |
| A4 | [Android：前景服務變更](https://developer.android.com/develop/background-work/services/fgs/changes) | `web_fetch`（HTTP 200） | 頁面正文被截斷，未取得具體條文；`dataSync` 6 小時／24 小時上限的出處是**專案自己的** `.trae/documents/local-gguf-llama-cpp-plan.md` 風險 #9，本報告以此標註，不冒充官方引用 | findings.md §2 圖 05 標籤 |
| A5 | [OSV API `POST /v1/query`](https://api.osv.dev/v1/query) | 直接 HTTP 查詢（`tools/osv_query.py`） | 35 個依賴逐一查詢；4 筆命中（jsoup ×2、poi-ooxml ×1、org.json ×1），原始結果 `evidence/osv.json`（SHA-256 `9210BC29…`） | findings.md §4 |
| A6 | [GHSA-65r4-943x-97jj / CVE-2026-75140](https://osv.dev/vulnerability/GHSA-65r4-943x-97jj) | OSV 回傳 | jsoup 深層命名空間宣告造成記憶體耗盡（CVSS3 `AV:N/AC:L/PR:N/UI:N/A:H`） | findings.md §4 第 1 列 |
| A7 | [GHSA-pmhh-3w7g-xqp8 / CVE-2026-71497](https://osv.dev/vulnerability/GHSA-pmhh-3w7g-xqp8) | OSV 回傳 | jsoup Cleaner 對自訂 raw-text 元素的處理問題 | findings.md §4 第 2 列 |
| A8 | [GHSA-gmg8-593g-7mv3 / CVE-2025-31672](https://osv.dev/vulnerability/GHSA-gmg8-593g-7mv3) | OSV 回傳 | Apache POI OOXML 解析的輸入驗證不足 | findings.md §4 第 3 列 |
| A9 | [GHSA-ghc9-756g-vrcv / CVE-2026-59171](https://osv.dev/vulnerability/GHSA-ghc9-756g-vrcv) | OSV 回傳 | `org.json` `JSONTokener` 無界數字字串造成資源耗盡（僅測試範圍觸及） | findings.md §4 第 4 列 |
| A10 | Snyk 套件頁（`security.snyk.io/package/maven/...`，OkHttp / jsoup / PDFBox / POI） | `web_search` 命中 | **頁面內容被截斷，未取得可用資料** → 因此改用 A5 的 OSV 作為唯一 CVE 來源，Snyk 僅記錄為搜尋命中 | — |

### 未取用但建議查閱（本輪沒有讀到，不作引用）

- Android `dataExtractionRules` / `fullBackupContent` 官方規格（修 F-04 時必讀）
- Android `networkSecurityConfig` 官方規格（修 F-06 時必讀）
- OWASP LLM Top 10（F-07 的指示注入分類，本報告暫用 CWE 描述）

---

## B. 專案自身的「網路抓取面」（審計對象，不是資源）

| 抓取點 | 目標 | 風險 | 對應發現 |
|---|---|---|---|
| `SearchEngine.fetchUrlContent()` | **任意 URL**（含 loopback／內網） | SSRF；回應原文進 LLM 上下文 | F-08 |
| `SearchEngine.searchDuckDuckGo/Bing(...)` | 搜尋結果頁 HTML | 攻擊者可控制頁面 → jsoup 解析 DoS、內容注入 | F-08、依賴 CVE |
| `McpManager.callToolHttp()` | bundle 內的 `url` + `headers` | 指向攻擊者端點；配合全域明文流量 | F-01 延伸、F-06 |
| `LocalModelManager` / `HfSearch` | `huggingface.co`（可換鏡像 `hf_endpoint`） | token 邊界由 `HfAuth` 守住；鏡像站可換內容 | F-12（`hf_endpoint` 可被備份改寫） |
| `SkillManager` | skill 來源（URL / 檔案） | 內容進系統提示 → 間接注入 | F-07 |

---

## C. 重跑指令

```powershell
# CVE（即時）
python tools\osv_query.py

# 機械證據（冪等）
python tools\security_probe.py --out docs\security-audit-2026-12\evidence\security_probe.json

# 單筆 OSV 查詢（範例：確認某版本是否受影響）
curl -s -X POST https://api.osv.dev/v1/query `
  -H "Content-Type: application/json" `
  -d '{\"package\":{\"name\":\"org.jsoup:jsoup\",\"ecosystem\":\"Maven\"},\"version\":\"1.16.1\"}'
```

---

## D. 授權合規交叉引用

本報告只談**安全與結構**；第三方元件的授權與署名義務見專案根目錄 [`NOTICE.md`](../../NOTICE.md)（2026-09-18 修訂版，含 llama.cpp / Chaquopy / CPython / PocketPal AI 的聲明與 Google ML Kit 的專有條款）。
