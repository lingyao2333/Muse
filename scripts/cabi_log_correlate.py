#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Muse (灵犀) Project
#
# cabi_log_correlate.py — Muse logcat + 鸿元 sdk-server.log 时间对齐工具
#
# 用途:联调 e2e 时,Muse 端 logcat 与鸿元端 sdk-server.log 是同一时刻触发的
#       同一 C-ABI 调用,但日志格式不同(Android logcat vs Go server log)。
#       本工具按时间戳对齐两批日志,输出每条 C-ABI 调用的时序对照表。
#
# 关联文档:
#   - Muse/docs/Muse-鸿元-双向联调-CABI-SOP.md §4.3 (联调脚本)
#
# 用法:
#   python3 cabi_log_correlate.py \\
#     --muse-log /tmp/muse_logcat.txt \\
#     --hongyuan-log /tmp/hongyuan_log.txt \\
#     --output /tmp/cabi_correlation.md
#
# 输入格式(Muse logcat 一行):
#   09-01 14:08:32.456  1234  5678 I HongyuanSDK: HongyuanSDK_MemoryStoreEntry handle=42 args=...
#   或 2026-09-11 14:08:32.456 INFO  HongyuanSDK.HongyuanV45Native ... HongyuanSDK_MemoryStoreEntry
#
# 输入格式(鸿元 sdk-server.log 一行):
#   2026-09-11T14:08:32.461Z INFO mobile.go:142 HongyuanSDK_MemoryStoreEntry return=0
#
# 输出:Markdown 表格
#   | 时间对齐(ms) | Muse 端调用 | 鸿元端返回 | 延迟 | 字段校验 |
#   |--------------|------------|-----------|------|---------|
#   | 0.5          | ...        | ...       | OK   | ✓       |
#   | 2.3          | ...        | 未找到     | -    | ✗       |

import argparse
import re
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Optional


# ============================================================
# 数据模型
# ============================================================

@dataclass
class MuseCall:
    timestamp_ms: float
    function: str
    args: str
    raw_line: str


@dataclass
class HongyuanEntry:
    timestamp_ms: float
    function: str
    return_code: str
    raw_line: str


@dataclass
class Correlation:
    muse: Optional[MuseCall]
    hongyuan: Optional[HongyuanEntry]
    diff_ms: Optional[float]
    status: str  # OK / MISMATCH / NOT-FOUND / LATE


# ============================================================
# 解析器
# ============================================================

# Muse logcat 多格式兼容:
#   - Android logcat 格式:"09-01 14:08:32.456  1234  5678 I HongyuanSDK: ..."
#   - Android logcat with year: "2026-09-01 14:08:32.456 ..."
#   - 自定义格式:"2026-09-11 14:08:32.456 INFO HongyuanSDK: ..."
# 函数名必须 HongyuanSDK_xxx(Muse 端 JNA 调用锚点)
MUSE_PATTERNS = [
    # logcat: 月-日 时:分:秒.毫秒
    re.compile(
        r'^(?P<date>\d{2}-\d{2})\s+(?P<time>\d{2}:\d{2}:\d{2}\.\d+)\s+\d+\s+\d+\s+\S+\s+'
        r'.*HongyuanSDK_(?P<func>\w+)'
        r'(?:\s+handle=(?P<handle>\d+))?'
        r'(?:\s+args=(?P<args>\{.*\}))?'
        r'.*$'
    ),
    # ISO 格式
    re.compile(
        r'^(?P<iso>\d{4}-\d{2}-\d{2}[T\s]\d{2}:\d{2}:\d{2}\.?\d*)'
        r'\s+\S+\s+'
        r'.*HongyuanSDK_(?P<func>\w+)'
        r'(?:\s+handle=(?P<handle>\d+))?'
        r'(?:\s+args=(?P<args>\{.*\}))?'
        r'.*$'
    ),
]


def parse_muse_log(path: Path) -> list:
    """解析 Muse logcat,提取每条 HongyuanSDK_xxx 调用"""
    calls = []
    for line_no, line in enumerate(path.read_text(encoding='utf-8', errors='replace').splitlines(), 1):
        for pattern in MUSE_PATTERNS:
            m = pattern.match(line)
            if m:
                ts = _normalize_timestamp(m.groupdict())
                if ts is None:
                    continue
                calls.append(MuseCall(
                    timestamp_ms=ts,
                    function=m.group('func'),
                    args=m.group('args') or '(no args)',
                    raw_line=f"{line_no}: {line.strip()[:200]}",
                ))
                break
    return calls


# 鸿元 sdk-server.log 格式:
#   2026-09-11T14:08:32.461Z INFO mobile.go:142 HongyuanSDK_MemoryStoreEntry return=0
HONGYUAN_PATTERN = re.compile(
    r'^(?P<iso>\d{4}-\d{2}-\d{2}[T\s]\d{2}:\d{2}:\d{2}\.?\d*)Z?\s+'
    r'\S+\s+mobile\.go:\d+\s+'
    r'HongyuanSDK_(?P<func>\w+)\s+return=(?P<ret>\S+)'
)


def parse_hongyuan_log(path: Path) -> list:
    """解析鸿元 sdk-server.log"""
    entries = []
    for line_no, line in enumerate(path.read_text(encoding='utf-8', errors='replace').splitlines(), 1):
        m = HONGYUAN_PATTERN.match(line)
        if m:
            ts = _parse_iso_timestamp(m.group('iso'))
            if ts is None:
                continue
            entries.append(HongyuanEntry(
                timestamp_ms=ts,
                function=m.group('func'),
                return_code=m.group('ret'),
                raw_line=f"{line_no}: {line.strip()[:200]}",
            ))
    return entries


def _parse_iso_timestamp(iso: str) -> Optional[float]:
    """解析 ISO 格式时间戳 → epoch 毫秒"""
    from datetime import datetime
    try:
        # 兼容 "2026-09-11T14:08:32.461" 和 "2026-09-11 14:08:32.461"
        iso = iso.replace('T', ' ').rstrip('Z')
        if '.' not in iso:
            iso += '.0'
        # Python 3.7+ 支持 fractional seconds
        dt = datetime.fromisoformat(iso)
        return dt.timestamp() * 1000.0
    except (ValueError, TypeError):
        return None


def _normalize_timestamp(groups: dict) -> Optional[float]:
    """根据解析到的字段,统一为 epoch 毫秒"""
    if 'iso' in groups:
        return _parse_iso_timestamp(groups['iso'])
    elif 'date' in groups and 'time' in groups:
        # logcat 月-日格式(无年,默认当前年)
        from datetime import datetime
        try:
            ts = datetime.strptime(
                f"2026-{groups['date']} {groups['time']}",
                '%Y-%m-%d %H:%M:%S.%f',
            )
            return ts.timestamp() * 1000.0
        except (ValueError, TypeError):
            return None
    return None


# ============================================================
# 对齐算法
# ============================================================

def correlate(
    muse_calls: list,
    hongyuan_entries: list,
    tolerance_ms: float = 5.0,
) -> list:
    """按时间戳对齐 Muse 调用和鸿元端条目

    算法:
      1. 对每条 Muse 调用,在鸿元端找时间戳 ±tolerance 的同函数名条目
      2. 找不到 → 标记 NOT-FOUND
      3. 找到但函数名不匹配 → 标记 MISMATCH
      4. 找到且匹配 → 计算延迟差,标记 OK
    """
    correlations = []
    used_hongyuan = set()

    for mc in muse_calls:
        match_idx = None
        best_diff = float('inf')

        for idx, he in enumerate(hongyuan_entries):
            if idx in used_hongyuan:
                continue
            diff = abs(mc.timestamp_ms - he.timestamp_ms)
            if diff < best_diff and diff <= tolerance_ms:
                best_diff = diff
                match_idx = idx

        if match_idx is None:
            correlations.append(Correlation(
                muse=mc, hongyuan=None, diff_ms=None, status='NOT-FOUND',
            ))
        else:
            he = hongyuan_entries[match_idx]
            used_hongyuan.add(match_idx)
            if he.function != mc.function:
                correlations.append(Correlation(
                    muse=mc, hongyuan=he,
                    diff_ms=mc.timestamp_ms - he.timestamp_ms,
                    status='MISMATCH',
                ))
            else:
                correlations.append(Correlation(
                    muse=mc, hongyuan=he,
                    diff_ms=mc.timestamp_ms - he.timestamp_ms,
                    status='OK',
                ))

    # 鸿元端未匹配的(可能是异步调用或 Muse 端没记)
    for idx, he in enumerate(hongyuan_entries):
        if idx not in used_hongyuan:
            correlations.append(Correlation(
                muse=None, hongyuan=he, diff_ms=None, status='LATE',
            ))

    return correlations


# ============================================================
# 输出
# ============================================================

def render_markdown(correlations: list) -> str:
    """渲染为 Markdown 表格"""
    lines = []
    lines.append('# C-ABI 联调时间对齐报告\n')
    lines.append(f'> 共 {len(correlations)} 条记录\n')
    lines.append('')

    # 汇总
    ok_count = sum(1 for c in correlations if c.status == 'OK')
    mismatch_count = sum(1 for c in correlations if c.status == 'MISMATCH')
    not_found = sum(1 for c in correlations if c.status == 'NOT-FOUND')
    late = sum(1 for c in correlations if c.status == 'LATE')
    lines.append('## 汇总')
    lines.append(f'- ✅ OK: {ok_count}')
    lines.append(f'- ❌ MISMATCH(函数名不匹配): {mismatch_count}')
    lines.append(f'- ⚠️ NOT-FOUND(鸿元端无对应): {not_found}')
    lines.append(f'- 🔄 LATE(Muse 未发起): {late}')
    lines.append('')

    # 详情表
    lines.append('## 详情')
    lines.append('| Muse 时间 | 函数名 | 延迟差 | 状态 | Muse 入参 | 鸿元返回 |')
    lines.append('|-----------|-------|--------|------|----------|---------|')
    for c in correlations:
        muse_ts = f"{c.muse.timestamp_ms:.3f}" if c.muse else '-'
        func = (c.muse.function if c.muse else c.hongyuan.function) if (c.muse or c.hongyuan) else '-'
        diff = f"{c.diff_ms:+.2f}ms" if c.diff_ms is not None else '-'
        status = {
            'OK': '✅',
            'MISMATCH': '❌',
            'NOT-FOUND': '⚠️',
            'LATE': '🔄',
        }.get(c.status, '?')
        args_raw = c.muse.args if c.muse else '-'
        args = (args_raw[:60] + '...') if len(args_raw) > 60 else args_raw
        ret = c.hongyuan.return_code if c.hongyuan else '-'
        lines.append(f'| {muse_ts} | {func} | {diff} | {status} | `{args}` | `{ret}` |')
    lines.append('')

    # 不匹配详情
    if mismatch_count > 0:
        lines.append('## ❌ MISMATCH 详情')
        for c in correlations:
            if c.status == 'MISMATCH':
                lines.append(f'- Muse 函数: `{c.muse.function}`(时间 {c.muse.timestamp_ms:.3f})')
                lines.append(f'  鸿元函数: `{c.hongyuan.function}`(时间 {c.hongyuan.timestamp_ms:.3f})')
                lines.append(f'  延迟差: {c.diff_ms:+.2f}ms')
                lines.append('')

    return '\n'.join(lines)


# ============================================================
# CLI
# ============================================================

def main():
    parser = argparse.ArgumentParser(
        description='Muse logcat + 鸿元 sdk-server.log 时间对齐工具',
        epilog='详见 Muse/docs/Muse-鸿元-双向联调-CABI-SOP.md §4.3',
    )
    parser.add_argument(
        '--muse-log', required=True, type=Path,
        help='Muse logcat 文件路径',
    )
    parser.add_argument(
        '--hongyuan-log', required=True, type=Path,
        help='鸿元 sdk-server.log 文件路径',
    )
    parser.add_argument(
        '--output', '-o', type=Path,
        help='输出 markdown 文件路径(默认 stdout)',
    )
    parser.add_argument(
        '--tolerance', type=float, default=5.0,
        help='时间对齐容差(默认 5ms)',
    )

    args = parser.parse_args()

    if not args.muse_log.exists():
        sys.exit(f'❌ Muse log 文件不存在: {args.muse_log}')
    if not args.hongyuan_log.exists():
        sys.exit(f'❌ 鸿元 log 文件不存在: {args.hongyuan_log}')

    muse_calls = parse_muse_log(args.muse_log)
    hongyuan_entries = parse_hongyuan_log(args.hongyuan_log)

    print(f'📊 Muse logcat: {len(muse_calls)} 条 C-ABI 调用')
    print(f'📊 鸿元 server log: {len(hongyuan_entries)} 条条目')

    correlations = correlate(muse_calls, hongyuan_entries, args.tolerance)
    md = render_markdown(correlations)

    if args.output:
        args.output.write_text(md, encoding='utf-8')
        print(f'✅ 输出报告: {args.output}')
    else:
        print()
        print(md)


if __name__ == '__main__':
    main()