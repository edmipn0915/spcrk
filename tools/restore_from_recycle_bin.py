#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""從 Windows 磁碟區回收桶還原檔案（解析 $I / $R 配對）。

背景：Windows 的回收桶每個磁碟區各自一份（`<volume>\\$Recycle.Bin\\<SID>\\`），
每個被刪項目是一組配對：
  - `$I<id>`：metadata（0-7 版本、8-15 檔案大小、16-23 刪除時間 FILETIME、
              24-27 原路徑長度、28- 原路徑 UTF-16LE）
  - `$R<id>`：真正的檔案內容（大小應與 metadata 相符）
因此只要 `$R` 還在，就能還原 —— **不需要**任何第三方救援工具。

安全設計：
  - 預設 dry-run：只讀、只報告，不建立/修改任何檔案。
  - 只有明確加 `--apply` 才會複製檔案；已存在的檔案預設不覆蓋（除非 `--overwrite`）。
  - `--dest` 可還原到別的根目錄（保留原路徑結構），用來「先還原到安全區再比對」。

用法：
  python tools/restore_from_recycle_bin.py --volume E: --prefix "edwin0915\\AI小模型"
  python tools/restore_from_recycle_bin.py --volume E: --prefix "..." --manifest out.json
  python tools/restore_from_recycle_bin.py --volume E: --prefix "..." --apply
  python tools/restore_from_recycle_bin.py --volume E: --prefix "..." --apply --dest "E:\\restored"
"""

from __future__ import annotations

import argparse
import collections
import datetime
import json
import os
import shutil
import struct
import sys
from pathlib import Path

BS = chr(92)
FILETIME_EPOCH = datetime.datetime(1601, 1, 1)


def human(n: int) -> str:
    for unit, div in (("GB", 1024 ** 3), ("MB", 1024 ** 2), ("KB", 1024)):
        if n >= div:
            return f"{n / div:.2f} {unit}"
    return f"{n} B"


def parse_i(path: str) -> dict | None:
    """解析 $I metadata 檔；回傳 None 表示格式不符。"""
    try:
        with open(path, "rb") as fh:
            b = fh.read()
    except OSError:
        return None
    if len(b) < 28:
        return None
    size = struct.unpack_from("<q", b, 8)[0]
    ft = struct.unpack_from("<q", b, 16)[0]
    deleted = FILETIME_EPOCH + datetime.timedelta(microseconds=ft / 10) if ft else None
    original = b[28:].decode("utf-16-le", "replace").split(chr(0))[0]
    if not original:
        return None
    return {"meta": path, "payload": os.path.join(os.path.dirname(path), "$R" + os.path.basename(path)[2:]),
            "size": size, "deleted": deleted, "original": original}


def scan_volume(volume: str, prefix: str) -> list[dict]:
    """掃描單一磁碟區回收桶，回傳原路徑前綴命中的項目。"""
    root = os.path.join(volume.rstrip("/" + BS) + "/", "$Recycle.Bin")
    if not os.path.isdir(root):
        print(f"警告：{root} 不存在（此磁碟區沒有回收桶）", file=sys.stderr)
        return []
    want = prefix.replace(BS, "/").strip("/").lower()
    out = []
    for sid in sorted(os.listdir(root)):
        sid_dir = os.path.join(root, sid)
        if not os.path.isdir(sid_dir):
            continue
        for name in sorted(os.listdir(sid_dir)):
            if not name.startswith("$I"):
                continue
            rec = parse_i(os.path.join(sid_dir, name))
            if not rec:
                continue
            # 原路徑含磁碟機代號（E:\...），前綴通常不含 → 比對時去掉代號
            norm_full = rec["original"].replace(BS, "/").strip("/")
            norm = norm_full.split(":/", 1)[-1].lower()
            if want and not norm.startswith(want):
                continue
            rec["rel"] = norm[len(want):].lstrip("/") if want else norm
            # Windows 刪除「目錄」時，$R 也會是一個目錄（$I 的大小是目錄總和），
            # 因此不能只用 getsize 比對，必須先分辨型別。
            payload = rec["payload"]
            if os.path.isdir(payload):
                rec["kind"] = "dir"
                rec["payload_ok"] = True
                rec["payload_size"] = sum(
                    os.path.getsize(os.path.join(dp, fn)) for dp, _, fs in os.walk(payload) for fn in fs
                )
                rec["payload_files"] = sum(len(fs) for _, _, fs in os.walk(payload))
            elif os.path.exists(payload):
                rec["kind"] = "file"
                rec["payload_size"] = os.path.getsize(payload)
                rec["payload_ok"] = rec["payload_size"] == rec["size"]
                rec["payload_files"] = 1
            else:
                rec["kind"] = "missing"
                rec["payload_ok"] = False
                rec["payload_size"] = None
                rec["payload_files"] = 0
            out.append(rec)
    return out


def report(records: list[dict], volume: str, prefix: str, limit: int = 15) -> None:
    ok = [r for r in records if r["payload_ok"]]
    missing = [r for r in records if not r["payload_ok"]]
    total = sum(r["size"] for r in records)
    print("=" * 78)
    print("回收桶還原盤點（唯讀，未修改任何檔案）")
    print("=" * 78)
    print(f"磁碟區     : {volume}")
    print(f"路徑前綴   : {prefix}")
    print(f"命中條目   : {len(records)}")
    print(f"可還原     : {len(ok)}  （內容完好，{human(sum(r['size'] for r in ok))}）")
    print(f"內容缺漏   : {len(missing)}  （只剩 metadata，無法還原）")
    print(f"合計大小   : {human(total)}")
    times = collections.Counter(r["deleted"].strftime("%Y-%m-%d %H:%M") for r in records if r["deleted"])
    if times:
        print(f"刪除時間   : {len(times)} 個時間點，最早 {min(times)}，最晚 {max(times)}")
        for t, c in sorted(times.items(), reverse=True)[:5]:
            print(f"             {t}  × {c}")
    print()
    print(f"最大的 {limit} 筆（可還原者）:")
    for r in sorted(ok, key=lambda x: -x["size"])[:limit]:
        print(f"   {human(r['size']):>10}  {r['original']}")
    if missing:
        print()
        print("內容缺漏清單:")
        for r in missing[:limit]:
            print(f"   {human(r['size']):>10}  {r['original']}")
        if len(missing) > limit:
            print(f"   ...（其餘 {len(missing) - limit} 筆）")
    print("=" * 78)


def apply_restore(records: list[dict], dest: str | None, overwrite: bool) -> int:
    ok = [r for r in records if r["payload_ok"]]
    done = skipped = failed = files_done = 0
    bytes_done = 0
    for i, r in enumerate(ok, 1):
        target = os.path.join(dest, r["rel"]) if dest else r["original"]
        if os.path.exists(target) and not overwrite:
            skipped += 1
            print(f"   跳過（已存在）{target}")
            continue
        try:
            if r["kind"] == "dir":
                os.makedirs(os.path.dirname(target), exist_ok=True)
                shutil.copytree(r["payload"], target, dirs_exist_ok=overwrite)
                files_done += r["payload_files"]
                print(f"   [目錄] {human(r['size']):>10}  {r['payload_files']:>6} 檔  ->  {target}")
            else:
                os.makedirs(os.path.dirname(target), exist_ok=True)
                shutil.copy2(r["payload"], target)
                files_done += 1
            done += 1
            bytes_done += r["size"]
        except OSError as exc:
            failed += 1
            print(f"   FAIL {target}: {exc}", file=sys.stderr)
        if i % 25 == 0 or i == len(ok):
            print(f"   進度 {i}/{len(ok)} 項目  已還原 {done}  跳過 {skipped}  失敗 {failed}  {human(bytes_done)}")
    print(f"\n還原完成：{done} 個項目 / {files_done} 個檔案 / {human(bytes_done)}；"
          f"跳過（已存在）{skipped}；失敗 {failed}")
    print("提示：原檔案仍留在回收桶，確認無誤後再自行清空（清空後才無法再次還原）。")
    return 0 if failed == 0 else 1


def main() -> int:
    ap = argparse.ArgumentParser(description="從 Windows 回收桶（$I/$R）還原檔案；預設 dry-run")
    ap.add_argument("--volume", required=True, help="磁碟區，例如 E: 或 E:/")
    ap.add_argument("--prefix", required=True, help="原路徑前綴，例如 edwin0915\\AI小模型")
    ap.add_argument("--apply", action="store_true", help="真正執行複製（預設只報告）")
    ap.add_argument("--overwrite", action="store_true", help="覆蓋已存在的檔案（預設跳過）")
    ap.add_argument("--dest", default=None, help="還原到別的根目錄（保留原路徑結構）")
    ap.add_argument("--manifest", default=None, help="把清單寫成 JSON（唯讀模式亦可）")
    args = ap.parse_args()

    records = scan_volume(args.volume, args.prefix)
    if not records:
        print(f"沒有命中任何條目：volume={args.volume} prefix={args.prefix}")
        return 0

    report(records, args.volume, args.prefix)

    if args.manifest:
        payload = [
            {
                "original": r["original"],
                "size": r["size"],
                "deleted": r["deleted"].isoformat() if r["deleted"] else None,
                "payload": r["payload"],
                "payload_ok": r["payload_ok"],
            }
            for r in records
        ]
        Path(args.manifest).write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"清單已寫入 {args.manifest}")

    if not args.apply:
        print("（dry-run：未修改任何檔案；要真的還原請加 --apply）")
        return 0

    return apply_restore(records, args.dest, args.overwrite)


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:
        pass
    raise SystemExit(main())
