#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Sparck 安全探測器（唯讀、冪等）。

用途：把安全與結構審計的「機械可驗證事實」抽成 JSON，供報告與圖表引用。
限制：只讀檔、不執行 Gradle、不打網路。輸出不含時間戳（同輸入必得同輸出）。

用法：
    python tools/security_probe.py                  # 人類可讀摘要
    python tools/security_probe.py --json           # 只輸出 JSON
    python tools/security_probe.py --out evidence/security_probe.json
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "app"
MAIN = APP / "src" / "main"
JAVA = MAIN / "java"
KT_FILES = sorted(p for p in JAVA.rglob("*.kt") if p.is_file()) if JAVA.exists() else []
MANIFEST = MAIN / "AndroidManifest.xml"
BUILD_GRADLE = APP / "build.gradle"
RES_XML = MAIN / "res" / "xml"
TEST_DIR = APP / "src" / "test"


def read(p: Path) -> str:
    try:
        return p.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""


def rel(p: Path) -> str:
    return str(p.relative_to(ROOT)).replace("\\", "/")


def grep(pattern: str, files=None, flags=0) -> list[tuple[str, int, str]]:
    """回傳 (檔案, 行號, 該行) 清單。"""
    rx = re.compile(pattern, flags)
    hits: list[tuple[str, int, str]] = []
    for p in (files if files is not None else KT_FILES):
        text = read(p)
        for i, line in enumerate(text.splitlines(), 1):
            if rx.search(line):
                hits.append((rel(p), i, line.strip()[:200]))
    return hits


def git(*args: str) -> str:
    try:
        out = subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, timeout=20)
        return out.stdout.strip()
    except Exception:
        return ""


# ---------------------------------------------------------------- 1. 倉庫基線

# 審計自身的產物不列入 dirty 統計，否則「寫出報告」會改變下一次的輸入（破壞冪等）
EXCLUDE_FROM_STATUS = ("docs/security-audit-2026-12/",)


def probe_repo() -> dict:
    status = git("status", "--porcelain")
    lines = [l for l in status.splitlines()
             if l.strip() and not any(x in l for x in EXCLUDE_FROM_STATUS)]
    kinds = {"M": 0, "A": 0, "D": 0, "??": 0}
    for l in lines:
        code = l[:2].strip()
        kinds[code] = kinds.get(code, 0) + 1
    return {
        "head": git("rev-parse", "--short", "HEAD"),
        "head_date": git("log", "-1", "--format=%cI"),
        "branch": git("rev-parse", "--abbrev-ref", "HEAD"),
        "dirty_total": len(lines),
        "dirty_by_kind": kinds,
        "tracked_files": len([l for l in git("ls-files").splitlines() if l.strip()]),
        "has_ci": (ROOT / ".github").exists(),
        "has_gradle_wrapper": (ROOT / "gradlew.bat").exists(),
    }


# ------------------------------------------------------------- 2. Manifest 面

def probe_manifest() -> dict:
    txt = read(MANIFEST)
    def attr(name: str) -> str | None:
        m = re.search(rf'android:{name}="([^"]*)"', txt)
        return m.group(1) if m else None

    perms = re.findall(r'<uses-permission[^>]*android:name="([^"]+)"[^>]*?(?:android:maxSdkVersion="(\d+)")?[^>]*/>', txt)
    activities = re.findall(r'<activity\b[^>]*?android:name="([^"]+)"[^>]*?android:exported="(true|false)"', txt, re.S)
    services = re.findall(r'<service\b[^>]*?android:name="([^"]+)"[^>]*?android:exported="(true|false)"', txt, re.S)
    receivers = re.findall(r'<receiver\b[^>]*?android:name="([^"]+)"[^>]*?android:exported="(true|false)"', txt, re.S)
    providers = re.findall(r'<provider\b[^>]*?android:name="([^"]+)"[^>]*?android:exported="(true|false)"', txt, re.S)

    return {
        "allowBackup": attr("allowBackup"),
        "usesCleartextTraffic": attr("usesCleartextTraffic"),
        "requestLegacyExternalStorage": attr("requestLegacyExternalStorage"),
        "networkSecurityConfig": attr("networkSecurityConfig"),
        "fullBackupContent": attr("fullBackupContent"),
        "dataExtractionRules": attr("dataExtractionRules"),
        "debuggable": attr("debuggable"),
        "permissions": [{"name": n, "maxSdk": s or None} for n, s in perms],
        "exported": {
            "activities": activities, "services": services,
            "receivers": receivers, "providers": providers,
        },
        "exported_true_total": sum(1 for group in (activities, services, receivers, providers) for _, e in group if e == "true"),
        "file_provider_paths_xml": rel(RES_XML / "provider_paths.xml") if (RES_XML / "provider_paths.xml").exists() else None,
        "res_xml_files": sorted(p.name for p in RES_XML.glob("*.xml")) if RES_XML.exists() else [],
    }


# ------------------------------------------------------- 3. 建置硬化（發布面）

def probe_build() -> dict:
    txt = read(BUILD_GRADLE)
    def grab(pattern: str) -> str | None:
        m = re.search(pattern, txt)
        return m.group(1) if m else None

    release_block = ""
    m = re.search(r"buildTypes\s*\{([\s\S]*?)\n    \}", txt)
    if m:
        release_block = m.group(1)

    return {
        "release_signing": "debug" if re.search(r"signingConfig\s+signingConfigs\.debug", txt) else grab(r"signingConfig\s+signingConfigs\.(\w+)"),
        "release_minify": "true" if re.search(r"minifyEnabled\s+true", txt) else ("false" if re.search(r"minifyEnabled\s+false", txt) else None),
        "release_shrinkResources": "true" if re.search(r"shrinkResources\s+true", txt) else None,
        "release_debuggable": "true" if re.search(r"debuggable\s+true", txt) else None,
        "min_sdk": grab(r"minSdk\s+(\d+)"),
        "target_sdk": grab(r"targetSdk\s+(\d+)"),
        "compile_sdk": grab(r"compileSdk\s+(\d+)"),
        "version_name": grab(r'versionName\s+"([^"]+)"'),
        "abi_filters": re.findall(r'abiFilters\s+"([^"]+)"', txt),
        "has_ndk_version_decl": bool(re.search(r"ndkVersion", txt)),
        "has_chaquopy": "com.chaquo.python" in txt,
        "packaging_excludes": re.findall(r'excludes\s*\+=\s*\[(.*?)\]', txt, re.S),
        "lint_disables": re.findall(r"disable\s+'([^']+)'", txt),
    }


# ------------------------------------------------- 4. 儲存 / 秘密 / 加密

def probe_storage() -> dict:
    prefs = grep(r"getSharedPreferences\(\s*\"([^\"]+)\"")
    prefs_names = sorted({m.group(1) for m in (re.search(r'getSharedPreferences\(\s*"([^"]+)"', h[2]) for h in prefs) if m})
    encrypted = grep(r"EncryptedSharedPreferences|MasterKey|androidx\.security")
    keystore = grep(r"KeyStore\.getInstance|AndroidKeyStore|biometric|BiometricPrompt")

    # 備份是否包含秘密來源
    backup = read(JAVA / "com" / "spcrk" / "app" / "data" / "BackupManager.kt")
    includes_settings = bool(re.search(r"prefsToJson\(settingsPrefs\(\)", backup))
    includes_mcp = bool(re.search(r"mcpServers", backup))
    wipe_before_parse = backup.find("wipeAllData") < backup.find("parseList") if "wipeAllData" in backup and "parseList" in backup else None

    return {
        "shared_prefs_names": prefs_names,
        "shared_prefs_read_sites": [{"file": f, "line": l} for f, l, _ in prefs],
        "encrypted_prefs_or_masterkey": [{"file": f, "line": l} for f, l, _ in encrypted],
        "keystore_or_biometric": [{"file": f, "line": l} for f, l, _ in keystore],
        "backup_includes_settings": includes_settings,
        "backup_includes_mcp_servers": includes_mcp,
        "backup_wipes_before_parse": wipe_before_parse,
    }


# --------------------------------------------------- 5. 輸入面：檔案/程序/網路

def probe_sinks() -> dict:
    def pack(pairs):
        return [{"file": f, "line": l, "code": c} for f, l, c in pairs]

    return {
        "process_builder": pack(grep(r"ProcessBuilder\(")),
        "runtime_exec": pack(grep(r"Runtime\.getRuntime\(\)\.exec|\.exec\(")),
        "zip_input": pack(grep(r"ZipInputStream|ZipFile|GZIPInputStream")),
        "random_access_file": pack(grep(r"RandomAccessFile")),
        "unbounded_read": pack(grep(r"\.readText\(\)|readBytes\(\)|\.readAllBytes\(\)")),
        "bytearray_from_parsed_int": pack(grep(r"ByteArray\((jsonLen|len|size|n)\b")),
        "file_from_string": pack(grep(r"File\([^)]*(fileName|displayName|path|url[\w]*)\b")),
        "canonical_path_check": pack(grep(r"canonicalPath|canonicalFile|normalize\(\)|startsWith\(.*filesDir")),
        "mcp_url_from_config": pack(grep(r"\.url\(server\.url\)")),
        "mcp_headers_from_config": pack(grep(r"headersFromJson\(server\.headers\)")),
        "cleartext_urls": pack(grep(r'"http://[^"]+"')),
        "okhttp_clients": pack(grep(r"OkHttpClient\.Builder\(\)")),
        "tls_overrides": pack(grep(r"sslSocketFactory|hostnameVerifier|trustAllCerts|X509TrustManager")),
        "webview": pack(grep(r"WebView|addJavascriptInterface")),
        "file_import_filename": pack(grep(r"getFileNameFromUri|cursor\.getString\(nameIndex\)|lastPathSegment")),
    }


# ----------------------------------------------------- 6. 錯誤處理 / 日誌衛生

def probe_hygiene() -> dict:
    catch_all = grep(r"catch\s*\(\s*e\s*:\s*Exception\s*\)")
    swallow = grep(r"catch\s*\([^)]*\)\s*\{\s*\}")
    println = grep(r"\bprintln\(")
    log_calls = grep(r"\bLog\.[dviwe]\(")
    secret_log = grep(r"Log\.[dviwe]\(.*\b(token|apiKey|api_key|password|secret|authorization)\b", flags=re.I)
    return {
        "catch_exception_count": len(catch_all),
        "empty_catch_count": len(swallow),
        "println_count": len(println),
        "log_call_count": len(log_calls),
        "secret_in_log": [{"file": f, "line": l, "code": c} for f, l, c in secret_log],
        "catch_files": sorted({f for f, _, _ in catch_all}),
    }


# ------------------------------------------------------------- 7. 結構規模

def probe_structure() -> dict:
    sizes = []
    for p in KT_FILES:
        sizes.append({"file": rel(p), "lines": len(read(p).splitlines())})
    sizes.sort(key=lambda x: -x["lines"])
    test_files = sorted(TEST_DIR.rglob("*.kt")) if TEST_DIR.exists() else []
    test_methods = 0
    for p in test_files:
        test_methods += len(re.findall(r"@Test\b", read(p)))
    return {
        "kt_files": len(KT_FILES),
        "kt_lines_total": sum(s["lines"] for s in sizes),
        "top_15_by_lines": sizes[:15],
        "screens": len([s for s in sizes if s["file"].endswith("Screen.kt")]),
        "viewmodels": len([s for s in sizes if s["file"].endswith("ViewModel.kt")]),
        "test_files": len(test_files),
        "test_methods": test_methods,
        "app_container_queries": len(grep(r"getAppContainer\(")),
        "global_scope": len(grep(r"\bGlobalScope\b")),
        "run_blocking": len(grep(r"\brunBlocking\b")),
        "not_null_assert": len(grep(r"[^=!<>]!![^=]")),
    }


# ---------------------------------------------------------- 8. 依賴與版本

def probe_deps() -> dict:
    txt = read(BUILD_GRADLE)
    deps = []
    for kind, coord in re.findall(r"(implementation|kapt|debugImplementation|testImplementation)\s*[\('\"]{1,2}([^'\"\)]+)", txt):
        coord = coord.strip()
        if ":" in coord:
            deps.append({"kind": kind, "coord": coord})
    seen, uniq = set(), []
    for d in deps:
        key = (d["kind"], d["coord"])
        if key not in seen:
            seen.add(key)
            uniq.append(d)
    return {"declared": uniq, "count": len(uniq), "uses_compose_bom": "platform(" in txt}


# ---------------------------------------------------------------- 9. 輸出

def render(rep: dict) -> str:
    out = []
    add = out.append
    r = rep["repo"]
    add("=" * 78)
    add("Sparck 安全探測摘要（唯讀）")
    add("=" * 78)
    add(f"HEAD {r['head']} ({r['head_date']}) on {r['branch']}  dirty={r['dirty_total']} {r['dirty_by_kind']}")
    add(f"CI: {r['has_ci']}   tracked files: {r['tracked_files']}")

    m = rep["manifest"]
    add("\n[Manifest]")
    add(f"  allowBackup={m['allowBackup']}  cleartext={m['usesCleartextTraffic']}  "
        f"networkSecurityConfig={m['networkSecurityConfig']}  dataExtractionRules={m['dataExtractionRules']}")
    add(f"  exported=true 元件數: {m['exported_true_total']}")
    add(f"  res/xml: {', '.join(m['res_xml_files']) or '（無）'}")

    b = rep["build"]
    add("\n[Build]")
    add(f"  signing={b['release_signing']}  minify={b['release_minify']}  shrinkResources={b['release_shrinkResources']}")
    add(f"  minSdk={b['min_sdk']} targetSdk={b['target_sdk']} compileSdk={b['compile_sdk']} v{b['version_name']}")
    add(f"  ndkVersion 宣告: {b['has_ndk_version_decl']}  chaquopy={b['has_chaquopy']}")

    s = rep["storage"]
    add("\n[Storage / Secrets]")
    add(f"  SharedPreferences: {', '.join(s['shared_prefs_names'])}")
    add(f"  加密儲存: {len(s['encrypted_prefs_or_masterkey'])} 處   Keystore/Biometric: {len(s['keystore_or_biometric'])} 處")
    add(f"  備份含設定={s['backup_includes_settings']} 含MCP={s['backup_includes_mcp_servers']} "
        f"解析前先清空={s['backup_wipes_before_parse']}")

    k = rep["sinks"]
    add("\n[Sinks]")
    for key in ("process_builder", "runtime_exec", "zip_input", "unbounded_read",
                "bytearray_from_parsed_int", "file_from_string", "canonical_path_check",
                "tls_overrides", "webview"):
        add(f"  {key:<28} {len(k[key])}")
    add(f"  OkHttpClient 實例: {len(k['okhttp_clients'])}")

    h = rep["hygiene"]
    add("\n[Hygiene]")
    add(f"  catch(Exception)={h['catch_exception_count']}  empty catch={h['empty_catch_count']}  "
        f"println={h['println_count']}  Log.*={h['log_call_count']}  secret-in-log={len(h['secret_in_log'])}")

    st = rep["structure"]
    add("\n[Structure]")
    add(f"  kt={st['kt_files']} lines={st['kt_lines_total']} screens={st['screens']} viewmodels={st['viewmodels']} "
        f"tests={st['test_files']}/{st['test_methods']} assertions")
    add(f"  getAppContainer()={st['app_container_queries']}  GlobalScope={st['global_scope']}  "
        f"runBlocking={st['run_blocking']}  !!={st['not_null_assert']}")
    add("  最大的檔案:")
    for item in st["top_15_by_lines"][:8]:
        add(f"    {item['lines']:>5}  {item['file']}")

    add("\n[Deps]")
    add(f"  宣告依賴 {rep['deps']['count']} 項（compose bom: {rep['deps']['uses_compose_bom']}）")
    add("=" * 78)
    return "\n".join(out)


def main() -> int:
    ap = argparse.ArgumentParser(description="Sparck 安全探測器（唯讀、冪等）")
    ap.add_argument("--json", action="store_true", help="只輸出 JSON")
    ap.add_argument("--out", default=None, help="同時把 JSON 寫到指定路徑")
    args = ap.parse_args()

    if not MANIFEST.exists():
        print(f"錯誤：找不到 {MANIFEST}", file=sys.stderr)
        return 2

    rep = {
        "repo": probe_repo(),
        "manifest": probe_manifest(),
        "build": probe_build(),
        "storage": probe_storage(),
        "sinks": probe_sinks(),
        "hygiene": probe_hygiene(),
        "structure": probe_structure(),
        "deps": probe_deps(),
    }
    data = json.dumps(rep, ensure_ascii=False, indent=2, sort_keys=True)

    if args.out:
        out_path = Path(args.out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(data + "\n", encoding="utf-8")
        print(f"JSON 已寫入 {args.out}", file=sys.stderr)

    print(data if args.json else render(rep))
    return 0


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:
        pass
    raise SystemExit(main())
