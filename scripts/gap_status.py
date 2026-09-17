#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Muse (灵犀) Project
#
# gap_status.py — GAP-N workaround 状态扫查工具
#
# 用途:扫 Muse 端所有 `// GAP-N` 注释,确认每个缺口都有锚点;
#      输出 markdown 报告,提示缺失 / 孤立的锚点。
#
# 关联文档:
#   - Muse/docs/Hongyuan-CABI-gaps.md v1.1 (11 项缺口清单)
#   - Muse/docs/Muse-鸿元-双向联调-CABI-SOP.md §9 (工具清单)
#
# 用法:
#   python3 gap_status.py --muse-root E:/mm-project/ai-project/Muse
#   python3 gap_status.py --muse-root ../ --output gap_report.md
#
# 输出:
#   - Markdown 表格:每个 GAP-N 的文件:行号锚点列表
#   - ⚠️ 警告:GAP-N 缺锚点(应消除 workaround 但未找到)
#   - ❌ 错误:文档列出但代码无对应 GAP-N 注释
#   - ⚠️ 孤立锚点:代码有 GAP-N 但文档 v1.1 未列

import argparse
import re
import sys
from dataclasses import dataclass
from pathlib import Path


# ============================================================
# 数据模型
# ============================================================

@dataclass
class GapAnchor:
    """一处 GAP-N 锚点"""
    gap_id: int
    file_path: Path
    line_no: int
    line_content: str


@dataclass
class GapStatus:
    """一个 GAP 的整体状态"""
    gap_id: int
    name: str
    priority: str  # P0/P1/P2
    anchors: list


# 鸿元 v45.3 缺口清单(对照 docs/Hongyuan-CABI-gaps.md v1.1)
EXPECTED_GAPS = {
    1: ("RegisterHybridDispatcher", "P0"),
    2: ("MemoryStoreEntry", "P0"),
    3: ("MemoryRetrieveByQuery", "P0"),
    4: ("MemoryEvolve", "P1"),
    5: ("DualModelDecide", "P0"),
    6: ("AgentRunWithTools", "P1"),
    7: ("MemoryEntry schema", "P0"),
    8: ("SubscribeEvent", "P2"),
    9: ("RegisterCallback", "P2"),
    10: ("QuotaGet/QuotaCharge", "P2"),
    11: ("AuditQuery", "P2"),
}


# ============================================================
# 扫锚点
# ============================================================

# 匹配 "GAP-N"(N 是 1-99 整数)
GAP_PATTERN = re.compile(r'\bGAP-(\d{1,2})\b')

# 排除 build / .gradle / node_modules
EXCLUDE_DIRS = {'build', '.gradle', 'node_modules', '.git', 'dist'}


def is_excluded(path: Path) -> bool:
    """判断路径是否应排除"""
    return any(part in EXCLUDE_DIRS for part in path.parts)


def scan_anchors(muse_root: Path) -> list:
    """扫所有 .kt 文件,提取 GAP-N 锚点"""
    anchors = []
    for kt_file in muse_root.rglob('*.kt'):
        if is_excluded(kt_file):
            continue
        try:
            content = kt_file.read_text(encoding='utf-8', errors='replace')
        except (OSError, UnicodeDecodeError):
            continue
        for line_no, line in enumerate(content.splitlines(), 1):
            for m in GAP_PATTERN.finditer(line):
                gap_id = int(m.group(1))
                anchors.append(GapAnchor(
                    gap_id=gap_id,
                    file_path=kt_file.relative_to(muse_root),
                    line_no=line_no,
                    line_content=line.strip()[:200],
                ))
    return anchors


# ============================================================
# 文档解析(v1.1)
# ============================================================

# 缺口状态:从 v1.1 文档表格第 5 列解析
# 格式:`| {id} | {name} | {desc} | {priority} | [{status}] | | ...`
# 注:不要用命名组(Python re 在含中文 + 命名组时偶尔不匹配),用普通 group
DOC_PATTERN = re.compile(
    r'^\|\s*(\d+)\s*\|'
    r'.*?'
    r'\|\s*(\*?\*?P[012]\*?\*?)\s*\|'
    r'\s*`?(\[[^\]]+\])`?\s*\|',
)


def parse_doc_status(muse_root: Path) -> dict:
    """解析 v1.1 文档表格,返回 {gap_id: status}"""
    doc_path = muse_root / 'docs' / 'Hongyuan-CABI-gaps.md'
    if not doc_path.exists():
        return {}
    statuses = {}
    for line in doc_path.read_text(encoding='utf-8', errors='replace').splitlines():
        m = DOC_PATTERN.match(line.strip())
        if m:
            statuses[int(m.group(1))] = m.group(3)
    return statuses


def check_docs(muse_root: Path, anchors: list) -> str:
    """交叉验证:文档状态 vs 代码锚点

    4 项交叉检查:
    1. 文档标 [x] 但代码仍有锚点 → 应删除锚点(workaround 已消除)
    2. 文档标 [ ] 但代码有锚点 → 正常(未消除)
    3. 文档标 [ ] 但代码无锚点 → P2 正常,P0/P1 异常(无 workaround?)
    4. 文档标 [~] 但代码无锚点 → 进行中状态缺锚点(异常)
    """
    statuses = parse_doc_status(muse_root)
    by_gap = {}
    for a in anchors:
        by_gap.setdefault(a.gap_id, []).append(a)

    lines = []
    lines.append('# GAP-N 双向一致性检查(v1.1 文档 ↔ 代码锚点)\n')
    lines.append(f'> 文档共 {len(statuses)} 项缺口;代码共 {len(anchors)} 处锚点\n')
    lines.append('')

    # 4 类不匹配
    stale_anchors = []  # 文档[x] 但代码有锚点
    missing_anchors = []  # 文档[~] 但代码无锚点
    inconsistent_p0 = []  # 文档[P] 状态但代码无锚点(除 P2)
    progress_without = []  # 文档[~] 但代码无锚点(进行中无锚点)

    for gap_id in sorted(EXPECTED_GAPS.keys()):
        name, priority = EXPECTED_GAPS[gap_id]
        doc_status = statuses.get(gap_id, '未列')
        gap_anchors = by_gap.get(gap_id, [])
        has_anchors = len(gap_anchors) > 0

        if doc_status == '[x]' and has_anchors:
            stale_anchors.append((gap_id, name, gap_anchors))
        elif doc_status == '[~]' and not has_anchors:
            progress_without.append((gap_id, name))
        elif doc_status in ('[ ]', '[!]', '[?]') and not has_anchors and priority in ('P0', 'P1'):
            inconsistent_p0.append((gap_id, name, priority, doc_status))

    # 输出
    lines.append('## 状态汇总\n')
    lines.append('| 检查项 | 数量 | 严重性 |')
    lines.append('|--------|------|--------|')
    lines.append(f'| ❌ 文档[x] 但代码有锚点(应删) | {len(stale_anchors)} | 高 |')
    lines.append(f'| ⚠️ 文档[~] 但代码无锚点 | {len(progress_without)} | 中 |')
    lines.append(f'| ⚠️ 文档[未完成] 但 P0/P1 无锚点 | {len(inconsistent_p0)} | 高 |')
    lines.append('')

    if stale_anchors:
        lines.append('## ❌ 文档标完成但代码仍有锚点(应删除)\n')
        for gap_id, name, anchors_list in stale_anchors:
            lines.append(f'### GAP-{gap_id} {name}\n')
            for a in anchors_list:
                lines.append(f'- `{a.file_path}:{a.line_no}`')
            lines.append('')

    if progress_without:
        lines.append('## ⚠️ 文档标进行中但代码无锚点\n')
        for gap_id, name in progress_without:
            lines.append(f'- GAP-{gap_id} {name}')
        lines.append('')

    if inconsistent_p0:
        lines.append('## ⚠️ 文档未完成但 P0/P1 无锚点(异常)\n')
        for gap_id, name, priority, doc_status in inconsistent_p0:
            lines.append(f'- GAP-{gap_id} {name}({priority}, 文档={doc_status})— 应有 workaround 锚点')
        lines.append('')

    if not stale_anchors and not progress_without and not inconsistent_p0:
        lines.append('✅ 文档 ↔ 代码 完全一致\n')

    return '\n'.join(lines)


# ============================================================
# 报告生成
# ============================================================

def build_report(anchors: list) -> str:
    """生成 markdown 报告"""
    lines = []
    lines.append('# GAP-N workaround 状态报告\n')
    lines.append(f'> 共扫到 {len(anchors)} 处锚点\n')
    lines.append('')

    # 按 GAP 聚合
    by_gap = {}
    for a in anchors:
        by_gap.setdefault(a.gap_id, []).append(a)

    # 11 项缺口的状态表
    lines.append('## 11 项缺口锚点状态\n')
    lines.append('| GAP | 名称 | 优先级 | 锚点数 | 文件:行号 | 状态 |')
    lines.append('|-----|------|-------|--------|----------|------|')
    for gap_id in sorted(EXPECTED_GAPS.keys()):
        name, priority = EXPECTED_GAPS[gap_id]
        gap_anchors = by_gap.get(gap_id, [])
        if not gap_anchors:
            status = '⚠️ 缺锚点(应消除 workaround 但未找到)'
            files = '-'
            anchor_count = 0
        else:
            anchor_count = len(gap_anchors)
            files = '<br>'.join(
                f'`{a.file_path}:{a.line_no}`' for a in gap_anchors[:5]
            )
            if anchor_count > 5:
                files += f'<br>... 等 {anchor_count} 处'
            status = f'✅ {anchor_count} 处'
        lines.append(f'| {gap_id} | {name} | **{priority}** | {anchor_count} | {files} | {status} |')
    lines.append('')

    # 警告:孤立的 GAP-N(代码有但 v1.1 未列)
    unexpected = [a for a in anchors if a.gap_id not in EXPECTED_GAPS]
    if unexpected:
        lines.append('## ⚠️ 意外锚点(代码有 GAP-N 但 v1.1 文档未列)\n')
        for a in unexpected:
            lines.append(f'- `{a.file_path}:{a.line_no}` — `{a.line_content}`')
        lines.append('')

    # 详情:每个锚点的具体内容
    lines.append('## 锚点详情\n')
    for gap_id in sorted(by_gap.keys()):
        name, priority = EXPECTED_GAPS.get(gap_id, ('未知', '?'))
        lines.append(f'### GAP-{gap_id} {name} ({priority})\n')
        for a in by_gap[gap_id]:
            lines.append(f'- **`{a.file_path}:{a.line_no}`**')
            lines.append(f'  ```')
            lines.append(f'  {a.line_content}')
            lines.append(f'  ```')
        lines.append('')

    # 决策:何时删除锚点
    lines.append('## 删除锚点的判断\n')
    lines.append('- 鸿元 v45.3+ release 后,P0 缺口 1/2/3/5/7 的 workaround 可删除 → 删 `// GAP-N` 注释 + 简化对应代码')
    lines.append('- 鸿元 v45.4+ release 后,P1 缺口 4/6 可删除')
    lines.append('- P2 缺口 8-11:Muse 不实现,锚点不出现,正常')
    lines.append('')

    return '\n'.join(lines)


# ============================================================
# CLI
# ============================================================

def main():
    parser = argparse.ArgumentParser(
        description='GAP-N workaround 状态扫查',
        epilog='详见 Muse/docs/Hongyuan-CABI-gaps.md v1.1',
    )
    parser.add_argument(
        '--muse-root', required=True, type=Path,
        help='Muse 项目根目录(含 android/ 子目录)',
    ),
    parser.add_argument(
        '--output', '-o', type=Path,
        help='输出 markdown 文件路径(默认 stdout)',
    )
    parser.add_argument(
        '--check-docs', action='store_true',
        help='交叉验证 v1.1 文档状态 ↔ 代码锚点(双向一致性检查)',
    )

    args = parser.parse_args()

    if not args.muse_root.exists():
        sys.exit(f'❌ Muse 项目根目录不存在: {args.muse_root}')

    print(f'🔍 扫 {args.muse_root} ...')
    anchors = scan_anchors(args.muse_root)
    print(f'📊 找到 {len(anchors)} 处 GAP-N 锚点\n')

    if args.check_docs:
        md = check_docs(args.muse_root, anchors)
    else:
        md = build_report(anchors)

    if args.output:
        args.output.write_text(md, encoding='utf-8')
        print(f'✅ 输出报告: {args.output}')
    else:
        print(md)


if __name__ == '__main__':
    main()