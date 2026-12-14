#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""用 OSV.dev API 查詢專案直接依賴的已知漏洞。

來源：https://api.osv.dev/v1/query（Google OSV，聚合 GHSA / CVE / PyPA 等）
特性：
  - 版本從 app/build.gradle 讀取（不寫死，重跑即反映現況）
  - 只打網路做唯讀查詢，不改任何專案檔
  - 輸出 evidence/osv.json 供報告引用；同時印出人類可讀摘要

用法：
    python tools/osv_query.py                       # 查詢並印摘要
    python tools/osv_query.py --out <path.json>     # 指定輸出
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BUILD_GRADLE = ROOT / "app" / "build.gradle"
ROOT_GRADLE = ROOT / "build.gradle"
DEFAULT_OUT = ROOT / "docs" / "security-audit-2026-12" / "evidence" / "osv.json"
API = "https://api.osv.dev/v1/query"

# AndroidX / Google 專有或 Kotlin 生態的套件在 OSV 的 Maven 索引覆蓋有限，仍照樣查
SKIP_ARTIFACTS = {"junit", "kotlin-gradle-plugin", "gradle"}


def gradle_vars() -> dict[str, str]:
    """收集 build.gradle 裡的 name = 'value' 變數（例如 compose_version）。"""
    mapping: dict[str, str] = {}
    for path in (ROOT_GRADLE, BUILD_GRADLE):
        if not path.exists():
            continue
        for name, value in re.findall(r"(\w+)\s*=\s*[\"']([^\"'\s]+)[\"']", path.read_text(encoding="utf-8")):
            mapping.setdefault(name, value)
    return mapping


def declared_packages() -> tuple[list[tuple[str, str]], list[str]]:
    """回傳 (可精確查詢的座標, 無法解析版本而被略過的座標)。"""
    txt = BUILD_GRADLE.read_text(encoding="utf-8")
    variables = gradle_vars()
    out: list[tuple[str, str]] = []
    skipped: list[str] = []
    for _kind, coord in re.findall(
        r"(implementation|kapt|debugImplementation|testImplementation)\s*[\('\"]{1,2}([^'\"\)]+)", txt
    ):
        coord = coord.strip()
        parts = coord.split(":")
        if len(parts) < 3:
            continue
        group, artifact, version = parts[0], parts[1], parts[2]
        if artifact in SKIP_ARTIFACTS:
            continue
        if version.startswith("$"):
            resolved = variables.get(version.lstrip("$").strip("{}"))
            if not resolved:
                skipped.append(f"{group}:{artifact}:{version}")
                continue
            version = resolved
        out.append((f"{group}:{artifact}", version))
    # 去重保序
    seen, uniq = set(), []
    for item in out:
        if item not in seen:
            seen.add(item)
            uniq.append(item)
    return uniq, skipped


def query_osv(name: str, version: str) -> list[dict]:
    body = json.dumps({"package": {"name": name, "ecosystem": "Maven"}, "version": version}).encode()
    req = urllib.request.Request(API, data=body, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8")).get("vulns", [])


def main() -> int:
    ap = argparse.ArgumentParser(description="OSV 依賴漏洞查詢（唯讀網路）")
    ap.add_argument("--out", default=str(DEFAULT_OUT))
    args = ap.parse_args()

    pkgs, skipped = declared_packages()
    print(f"查詢 {len(pkgs)} 個直接依賴（來源：app/build.gradle）")
    if skipped:
        print(f"略過 {len(skipped)} 個（版本是無法解析的變數，未查詢）：{', '.join(skipped)}")
    print()

    results: dict[str, list[dict]] = {}
    total = 0
    for name, version in pkgs:
        try:
            vulns = query_osv(name, version)
        except (urllib.error.URLError, TimeoutError, ValueError) as exc:
            print(f"  {name}:{version}  查詢失敗：{exc}")
            continue
        simplified = [
            {
                "id": v.get("id"),
                "aliases": v.get("aliases", []),
                "summary": v.get("summary"),
                "severity": v.get("severity", []),
                "published": v.get("published"),
                "modified": v.get("modified"),
            }
            for v in vulns
        ]
        results[f"{name}:{version}"] = simplified
        total += len(simplified)
        flag = "OK " if not simplified else "!! "
        print(f"  {flag}{name}:{version}  → {len(simplified)} 筆")
        for v in simplified[:5]:
            sev = " ".join(f"{s.get('type')}={s.get('score')}" for s in v.get("severity") or [])
            print(f"        {v['id']}  {','.join(v.get('aliases') or [])}  {sev}")
            if v.get("summary"):
                print(f"          {v['summary'][:100]}")

    payload = {
        "source": API,
        "ecosystem": "Maven",
        "queried": [f"{n}:{v}" for n, v in pkgs],
        "skipped_unresolved": skipped,
        "total_findings": total,
        "results": results,
    }
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(f"\n總計 {total} 筆已知漏洞；已寫入 {out}")
    return 0


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:
        pass
    raise SystemExit(main())
