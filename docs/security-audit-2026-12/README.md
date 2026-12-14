# Sparck 安全與結構審計（2026-12-13）

這是一份**以圖為主**的唯讀審計：不修改任何專案程式碼、不 commit。

## 先看什麼

| 你想知道 | 打開 |
|---|---|
| **結論、15 條發現、修補順序** | [`findings.md`](findings.md) |
| **攻擊面長什麼樣**（總覽） | [`diagrams/01-attack-surface.html`](diagrams/01-attack-surface.html) |
| **最嚴重那條 RCE 怎麼發生的** | [`diagrams/02-mcp-exec-chain.html`](diagrams/02-mcp-exec-chain.html) |
| 秘密存在哪、會流向哪 | [`diagrams/03-secret-flow.html`](diagrams/03-secret-flow.html) |
| 資料落盤地圖 | [`diagrams/04-storage-map.html`](diagrams/04-storage-map.html) |
| 下載 → 推理管線 | [`diagrams/05-hf-pipeline.html`](diagrams/05-hf-pipeline.html) |
| 結構債熱點 | [`diagrams/06-layer-hotspots.html`](diagrams/06-layer-hotspots.html) |
| 修補優先序與驗證迴圈 | [`diagrams/07-remediation-loop.html`](diagrams/07-remediation-loop.html) |
| 外部來源與 CVE 查詢 | [`resources.md`](resources.md) |

圖是**獨立 HTML**（內嵌 SVG，深/淺色可切、可搜尋、可匯出），直接用瀏覽器開即可，不需要伺服器。

> 圖與發現都是 **審計當下（HEAD `30aa8d8`，修復前）** 的快照。**P0 三條已於 2026-12-13 修復**（+35 個單元測試，193 個測試全綠），詳見 [findings.md §7.1](findings.md#71-修復紀錄2026-12-13本輪已落地)。

## 嚴重度圖例

| 級別 | 定義 | 本報告 |
|---|---|---|
| **P0** | 一次使用者互動即可達 app 權限內的程式碼執行 | F-01、F-02、F-03 |
| **P1** | 秘密外洩、傳輸降級、簽章／混淆缺失、可被內容操控的工具執行 | F-04 ～ F-07 |
| **P2** | 需要特定網路位置或本機條件的 SSRF／DoS／過寬共享面 | F-08 ～ F-15 |

> 「app 權限內」是刻意的界定：Android 沙箱下不是 root，但可讀寫全部 app 私有資料、發任意網路請求。

## 基線

- HEAD `30aa8d8`（2026-09-09）＋ 71 個未提交變更（本次不 commit）
- 142 個 `.kt` / 27,849 行；22 個測試檔 / 158 個 `@Test`
- `minSdk 26 / targetSdk 36`；release 目前用 debug keystore 簽名

## 證據與可重跑

```
evidence/security_probe.json   # 29 KB，冪等（連跑兩次同 SHA-256：83E09F65…）
evidence/osv.json              # 35 個依賴的 OSV 查詢結果
diagrams/*.finalize-summary.json # 7 張圖各自的四道閘門結果（全 pass）
diagrams/*.browser-check.json  # archify 的真實瀏覽器檢查收據
diagrams/_shots/*.png          # 我用 Edge headless 截的 1440×1000 圖，已目視核對
```

```powershell
python tools\security_probe.py --out docs\security-audit-2026-12\evidence\security_probe.json
python tools\osv_query.py
```

## 這份審計沒有做什麼（誠實邊界）

- 沒有動態測試／fuzzing／真機驗證；所有「可達」都是**閱讀程式碼推導**的路徑
- 沒有覆蓋效能、無障礙、Room 遷移、國際化
- F-03 的「覆寫 `.so` → 原生執行」一段依 `dlopen` 於 app 私有目錄行為推導，**需實機確認**
- 本目錄與 `tools/security_probe.py`、`tools/osv_query.py`、`.archify/` 都是本輪新增產物，是否進版控由你決定
