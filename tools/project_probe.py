#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Sparck 專案現況探測器（唯讀、可重跑）。

目的：把「讀項目能得到的事實」變成機械檢查，而不是人眼目測 ——
檔案規模、建置設定、**文檔聲稱 ↔ 實測 的雙向落差**、疑似死碼、單元測試結果、產物狀態。

安全性：只讀檔，不寫入、不刪除、不打網路，可放心重跑。

用法：
    python tools/project_probe.py            # 人類可讀報告
    python tools/project_probe.py --json     # 機器可讀（給後續自動化用）

v2 修正（由首次實跑自我校驗發現）：
  1. abiFilters 舊正則 `\\s+"([^"]+)"` 只吃到第一個 ABI → 漏報 armeabi-v7a / x86_64。
     改為取整行後抓出全部引號字串。
  2. 測試數落差檢查原本只讀 docs/ 的計畫書，但「152 個測試全綠」寫在
     .trae/documents/local-gguf-llama-cpp-plan.md → 檢查永不觸發。
     改為每份文檔各自宣告「它聲稱什麼」，再逐一對實測值。
"""

from __future__ import annotations

import argparse
import datetime
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "app"
MAIN = APP / "src" / "main"
SRC_PKG = MAIN / "java" / "com" / "spcrk" / "app"
KT_TEST = APP / "src" / "test"
BUILD_GRADLE = APP / "build.gradle"

DOC_SPLIT = ROOT / "docs" / "前后端分离计划.md"
DOC_LLAMA = ROOT / ".trae" / "documents" / "local-gguf-llama-cpp-plan.md"

# 使用者已明確刪除、缺席屬預期狀態的文檔：缺席只記為「已退役」，不當成落差
RETIRED_DOCS = {DOC_SPLIT.name}


def read_text(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""


def kt_files(base: Path) -> list[Path]:
    if not base.exists():
        return []
    return sorted(p for p in base.rglob("*.kt") if p.is_file())


def size_str(n: int) -> str:
    if n >= 1024 ** 3:
        return f"{n / 1024 ** 3:.2f} GB"
    if n >= 1024 ** 2:
        return f"{n / 1024 ** 2:.1f} MB"
    if n >= 1024:
        return f"{n / 1024:.1f} KB"
    return f"{n} B"


def mtime_str(p: Path) -> str:
    return datetime.datetime.fromtimestamp(p.stat().st_mtime).strftime("%Y-%m-%d %H:%M")


# ---------------------------------------------------------------- 1. 建置設定

def probe_build_config() -> dict:
    txt = read_text(BUILD_GRADLE)

    def grab(pattern: str, default: str = "?") -> str:
        m = re.search(pattern, txt)
        return m.group(1) if m else default

    # 修正 1：取整行後抓全部引號字串，避免只吃到第一個 ABI
    abi_line = re.search(r"abiFilters\s+([^\n]+)", txt)
    abis = re.findall(r'"([^"]+)"', abi_line.group(1)) if abi_line else []
    return {
        "namespace": grab(r"namespace\s+'([^']+)'"),
        "minSdk": grab(r"minSdk\s+(\d+)"),
        "targetSdk": grab(r"targetSdk\s+(\d+)"),
        "compileSdk": grab(r"compileSdk\s+(\d+)"),
        "versionName": grab(r'versionName\s+"([^"]+)"'),
        "versionCode": grab(r"versionCode\s+(\d+)"),
        "abiFilters": abis,
        "has_chaquopy_plugin": "com.chaquo.python" in txt,
        "chaquopy_python": grab(r"chaquopy\s*\{[\s\S]*?version\s*=\s*\"(\d+\.\d+)\""),
        "chaquopy_buildPython": grab(r'buildPython\("([^"]+)"\)', ""),
        "has_externalNativeBuild": "externalNativeBuild" in txt,
        "engine_abis_declared": [s.strip() for s in re.findall(r"engineAbis\s*=\s*\[([^\]]+)\]", txt)[0]
                                 .replace("'", "").replace('"', "").split(",") if s.strip()]
        if re.search(r"engineAbis\s*=\s*\[", txt) else [],
    }


# ---------------------------------------------------------------- 2. 檔案規模

def probe_inventory() -> dict:
    main_kt = kt_files(SRC_PKG)
    return {
        "files_all": len([p for p in SRC_PKG.rglob("*") if p.is_file()]) if SRC_PKG.exists() else 0,
        "kt_main": len(main_kt),
        "kt_test": len(kt_files(KT_TEST)),
        "screens": len([p for p in main_kt if p.name.endswith("Screen.kt")]),
        "viewmodels": [p.name for p in main_kt if p.name.endswith("ViewModel.kt")],
        "python_files": [str(p.relative_to(ROOT)) for p in sorted((MAIN / "python").rglob("*.py"))]
        if (MAIN / "python").exists() else [],
        "cpp_files": [str(p.relative_to(ROOT)) for p in sorted((MAIN / "cpp").rglob("*")) if p.is_file()]
        if (MAIN / "cpp").exists() else [],
    }


# ------------------------------------------------- 3. 文檔聲稱 ↔ 實測（雙向）

# 每份文檔自己宣告「它聲稱什麼」，再逐條對實測值，避免檢查讀錯來源而永遠不觸發
DOC_CLAIMS = [
    (DOC_SPLIT, [
        {"id": "主源碼檔案總數", "pattern": r"全部\s*(\d+)\s*个文件", "measure": "files_all"},
        {"id": "Screen 檔數", "pattern": r"(\d+)\s*个\s*Screen\s*文件", "measure": "screens"},
        {"id": "ViewModel 數", "pattern": r"(\d+)\s*个\s*ViewModel、", "measure": "viewmodels_count"},
    ]),
    (DOC_LLAMA, [
        {"id": "單元測試數（全綠）", "pattern": r"(\d+)\s*個測試全綠", "measure": "tests"},
    ]),
]


def measure(name: str, inv: dict, tests: dict) -> object:
    if name == "files_all":
        return inv["files_all"]
    if name == "screens":
        return inv["screens"]
    if name == "viewmodels_count":
        return len(inv["viewmodels"])
    if name == "tests":
        return tests.get("tests") if tests.get("available") else None
    return None


def probe_doc_drift(inv: dict, tests: dict, dead_code: list[dict]) -> list[dict]:
    findings: list[dict] = []

    for doc, claims in DOC_CLAIMS:
        if not doc.exists():
            retired = doc.name in RETIRED_DOCS
            findings.append({
                "check": f"{doc.name}｜{'已退役' if retired else '存在'}",
                "verdict": "已退役（使用者刪除，缺席屬預期，略過檢查）" if retired else "找不到",
                "evidence": f"{doc} 不存在" + ("；此為預期狀態，非缺陷" if retired else ""),
            })
            continue
        txt = read_text(doc)
        for c in claims:
            m = re.search(c["pattern"], txt)
            if not m:
                findings.append({
                    "check": f"{doc.name}｜{c['id']}",
                    "verdict": "文檔無此聲稱（檢查項失效，需更新本腳本）",
                    "evidence": f"找不到 pattern: {c['pattern']}",
                })
                continue
            claimed = int(m.group(1))
            actual = measure(c["measure"], inv, tests)
            if actual is None:
                verdict = "無法比對（缺實測值）"
            elif claimed == actual:
                verdict = "一致"
            else:
                verdict = f"不一致（實測 {actual}，文檔 {claimed}）"
            findings.append({
                "check": f"{doc.name}｜{c['id']}",
                "verdict": verdict,
                "evidence": f"文檔聲稱 {claimed}；實測 {actual}",
            })

    # 文字型聲稱：無 .py
    if DOC_SPLIT.exists():
        txt = read_text(DOC_SPLIT)
        if re.search(r"[无無]\s*`?\.py`?", txt):
            findings.append({
                "check": f"{DOC_SPLIT.name}｜聲稱「專案下無 .py」",
                "verdict": "不一致" if inv["python_files"] else "一致",
                "evidence": "、".join(inv["python_files"]) or "確實找不到 .py",
            })
        if re.search(r"纯客户端|純客戶端", txt):
            findings.append({
                "check": f"{DOC_SPLIT.name}｜聲稱「純客戶端、零內嵌」",
                "verdict": "敘述需補註（本地推理引擎非服務端，但已非純 HTTP 客戶端）",
                "evidence": "app/build.gradle 載入 Chaquopy（嵌入 Python）+ externalNativeBuild(CMake) + 引擎壓成 assets/engine/*.xz",
            })

    # 死碼聲稱：拿文檔的說法與本次實測對撞
    if DOC_LLAMA.exists():
        txt = read_text(DOC_LLAMA)
        for d in dead_code:
            if d["symbol"] in txt and re.search(r"死碼|死代码|dead", txt):
                findings.append({
                    "check": f"{DOC_LLAMA.name}｜聲稱 `{d['symbol']}` 為死碼",
                    "verdict": "一致（實測仍無呼叫點）" if d["verdict"].startswith("死碼") else f"不一致（實測：{d['verdict']}）",
                    "evidence": f"宣告 {', '.join(d['declared_in']) or '無'}；呼叫 {', '.join(d['call_sites']) or '無'}",
                })
    return findings


# ------------------------------------------------------------- 4. 疑似死碼探測

DEAD_CODE_SYMBOLS = [
    {"symbol": "getModelPath", "decl_pattern": r"\bfun\s+getModelPath\s*\(", "call_pattern": r"getModelPath\s*\("},
    {"symbol": "DownloadService", "decl_pattern": r"\bclass\s+DownloadService\b", "call_pattern": r"\bDownloadService\b"},
]


def probe_dead_code() -> list[dict]:
    files = kt_files(APP / "src")
    out = []
    for spec in DEAD_CODE_SYMBOLS:
        decl, calls = [], []
        for p in files:
            for i, line in enumerate(read_text(p).splitlines(), 1):
                if re.search(spec["decl_pattern"], line):
                    decl.append(f"{p.relative_to(ROOT)}:{i}")
                elif re.search(spec["call_pattern"], line):
                    calls.append(f"{p.relative_to(ROOT)}:{i}")
        verdict = "死碼（僅宣告、全庫無呼叫）" if decl and not calls else ("找不到宣告（已移除？）" if not decl else "有呼叫點")
        out.append({"symbol": spec["symbol"], "declared_in": decl, "call_sites": calls, "verdict": verdict})
    return out


# ------------------------------------------------------------ 5. 單元測試結果

def probe_tests() -> dict:
    results_dir = APP / "build" / "test-results"
    if not results_dir.exists():
        return {"available": False}
    variants: dict[str, dict] = {}
    for xml in sorted(results_dir.rglob("TEST-*.xml")):
        try:
            root = ET.parse(xml).getroot()
        except ET.ParseError:
            continue
        v = variants.setdefault(xml.parent.name, {"suites": 0, "tests": 0, "failures": 0, "errors": 0, "skipped": 0, "latest": ""})
        v["suites"] += 1
        for k in ("tests", "failures", "errors", "skipped"):
            v[k] += int(root.get(k, 0) or 0)
        v["latest"] = max(v["latest"], root.get("timestamp", ""))
    if not variants:
        return {"available": False}
    latest = max(variants, key=lambda k: variants[k]["latest"])
    return {"available": True, "variants": variants, "latest_variant": latest, **variants[latest]}


# ---------------------------------------------------------------- 6. 產物 / 交叉檢查

def probe_artifacts() -> dict:
    apks = []
    apk_dir = APP / "build" / "outputs" / "apk"
    if apk_dir.exists():
        for p in sorted(apk_dir.rglob("*.apk")):
            apks.append({"path": str(p.relative_to(ROOT)), "size": size_str(p.stat().st_size), "mtime": mtime_str(p)})
    engine = []
    gen = APP / "build" / "generated" / "engineAssets"
    if gen.exists():
        for p in sorted(gen.rglob("*.xz")):
            engine.append({"path": str(p.relative_to(ROOT)), "size": size_str(p.stat().st_size)})
    return {"apks": apks, "engine_assets": engine}


def probe_cross_checks(build: dict, artifacts: dict) -> list[dict]:
    """跨事實交叉檢查：宣告 ABI vs 實際編出的引擎資產。"""
    out: list[dict] = []
    engine_abis = sorted({p.split("engine")[-1].split("\\")[1] for p in [e["path"] for e in artifacts["engine_assets"]]
                          if "engine" in p and len(p.split("engine")[-1].split("\\")) > 1})
    declared = build.get("engine_abis_declared") or []
    out.append({
        "check": "build.gradle engineAbis vs 實際 .xz 產物",
        "verdict": "一致" if declared and engine_abis and set(declared) == set(engine_abis) else "需人判讀",
        "evidence": f"engineAbis={declared}；產物 ABI={engine_abis}",
    })
    out.append({
        "check": "APK abiFilters 含 32 位 v7a，但引擎只編 64 位（Phase 2 守門前提）",
        "verdict": "符合設計" if "armeabi-v7a" in build["abiFilters"] and "armeabi-v7a" not in (declared or []) else "需人判讀",
        "evidence": f"APK ABI={build['abiFilters']}；引擎 ABI={declared}",
    })
    return out


# -------------------------------------------------------------------- 報告輸出

def render(rep: dict) -> str:
    L: list[str] = []
    add = L.append
    add("=" * 78)
    add("Sparck 專案現況探測報告（唯讀）")
    add("=" * 78)

    b = rep["build"]
    add("\n[1] 建置設定（app/build.gradle）")
    add(f"    {b['namespace']}  v{b['versionName']}({b['versionCode']})   "
        f"minSdk {b['minSdk']} / targetSdk {b['targetSdk']} / compileSdk {b['compileSdk']}")
    add(f"    APK ABI: {', '.join(b['abiFilters']) or '?'}")
    add(f"    引擎 ABI（engineAbis）: {', '.join(b['engine_abis_declared']) or '?'}")
    add(f"    Chaquopy 外掛: {b['has_chaquopy_plugin']}"
        + (f"（Python {b['chaquopy_python']}，buildPython={b['chaquopy_buildPython']}）" if b["has_chaquopy_plugin"] else ""))
    add(f"    externalNativeBuild(CMake): {b['has_externalNativeBuild']}")

    inv = rep["inventory"]
    add("\n[2] 檔案規模")
    add(f"    com/spcrk/app 檔案總數: {inv['files_all']}    其中 .kt: {inv['kt_main']}    測試 .kt: {inv['kt_test']}")
    add(f"    *Screen.kt: {inv['screens']}    *ViewModel.kt: {len(inv['viewmodels'])}")
    add(f"    cpp: {', '.join(Path(p).name for p in inv['cpp_files']) or '無'}")
    add(f"    python: {', '.join(inv['python_files']) or '無'}")

    add("\n[3] 文檔聲稱 ↔ 實測（雙向校驗）")
    for f in rep["doc_drift"]:
        add(f"    - {f['check']}")
        add(f"        判定：{f['verdict']}")
        add(f"        證據：{f['evidence']}")

    add("\n[4] 疑似死碼探測（宣告存在、全庫無呼叫）")
    for d in rep["dead_code"]:
        add(f"    - {d['symbol']}: {d['verdict']}")
        add(f"        宣告：{', '.join(d['declared_in']) or '（無）'}")
        add(f"        呼叫：{', '.join(d['call_sites']) or '（無）'}")

    add("\n[5] 跨事實交叉檢查")
    for c in rep["cross_checks"]:
        add(f"    - {c['check']}")
        add(f"        判定：{c['verdict']}")
        add(f"        證據：{c['evidence']}")

    t = rep["tests"]
    add("\n[6] 單元測試結果（讀 build/test-results/*.xml，非重跑）")
    if t.get("available"):
        for name, v in t["variants"].items():
            add(f"    {name:22s} suite {v['suites']:2d}  測試 {v['tests']:3d}  "
                f"失敗 {v['failures']}  錯誤 {v['errors']}  跳過 {v['skipped']}  最後 {v['latest']}")
        add(f"    => 最新一輪：{t['latest_variant']}，{t['tests']} 個測試，失敗 {t['failures']}")
    else:
        add("    （找不到測試結果：尚未跑過 :app:test*）")

    add("\n[7] 產物")
    for apk in rep["artifacts"]["apks"]:
        add(f"    {apk['path']}  {apk['size']}  {apk['mtime']}")
    if rep["artifacts"]["engine_assets"]:
        add(f"    引擎壓縮資產 {len(rep['artifacts']['engine_assets'])} 個 .xz：")
        for e in rep["artifacts"]["engine_assets"]:
            add(f"      {e['path']}  {e['size']}")
    else:
        add("    引擎壓縮資產：無（尚未建置 engineAssets）")

    add("\n" + "=" * 78)
    add("註：本報告只反映「檔案內容 + 既有建置產物」，不代表程式實際執行結果。")
    add("=" * 78)
    return "\n".join(L)


def main() -> int:
    ap = argparse.ArgumentParser(description="Sparck 專案現況探測器（唯讀）")
    ap.add_argument("--json", action="store_true", help="輸出 JSON")
    args = ap.parse_args()

    if not BUILD_GRADLE.exists():
        print(f"錯誤：找不到 {BUILD_GRADLE}；請把本腳本放在 <專案根>/tools/ 下執行。", file=sys.stderr)
        return 2

    build = probe_build_config()
    inv = probe_inventory()
    tests = probe_tests()
    dead = probe_dead_code()
    artifacts = probe_artifacts()
    rep = {
        "root": str(ROOT),
        "build": build,
        "inventory": inv,
        "doc_drift": probe_doc_drift(inv, tests, dead),
        "dead_code": dead,
        "cross_checks": probe_cross_checks(build, artifacts),
        "tests": tests,
        "artifacts": artifacts,
    }

    if args.json:
        print(json.dumps(rep, ensure_ascii=False, indent=2))
    else:
        print(render(rep))
    return 0


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(encoding="utf-8")  # Windows 主控台中文不炸
    except Exception:
        pass
    raise SystemExit(main())
