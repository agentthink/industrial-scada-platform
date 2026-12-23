#!/usr/bin/env python3
"""
External adapter script: converts multi-sheet crane PLC point-table Excel
into the generic platform's flat standard tag import Excel (StandardTagExcelRow).

Usage:
    python convert_crane_excel.py <input.xlsx> <output.xlsx> [--datasource ds-modbus-01]
"""

from __future__ import annotations

import argparse
import re
from pathlib import Path
from typing import Any

import openpyxl

STANDARD_HEADERS = [
    "资产路径",
    "语义标签",
    "数据源编码",
    "采集分组",
    "Tag编码",
    "Tag名称",
    "描述",
    "PLC地址",
    "数据类型",
    "缩放",
    "偏移",
    "单位",
    "读写模式",
    "记录历史",
    "启用",
]


def clean_str(val: Any) -> str:
    if val is None:
        return ""
    return str(val).strip()


ASSET_ALIASES = {
    "支持": "支持机构",
    "开闭": "开闭机构",
    "变幅": "变幅机构",
    "大车": "大车机构",
    "旋转": "旋转机构",
    "公共": "整机",
    "辅助": "整机",
    "PLC通讯": "PLC通讯与电源",
}


def normalize_asset_name(name: str) -> str:
    s = clean_str(name)
    return ASSET_ALIASES.get(s, s)


def parse_float(val: Any, default: float) -> float:
    s = clean_str(val)
    if not s:
        return default
    try:
        return float(s)
    except ValueError:
        return default


def normalize_enabled(val: Any, default: str = "是") -> str:
    s = clean_str(val)
    if not s:
        return default
    if s in ("是", "true", "TRUE", "1", "启用", "Y", "y"):
        return "是"
    if s in ("否", "false", "FALSE", "0", "禁用", "N", "n"):
        return "否"
    return default


def infer_value_type(plc_addr: str, default_type: str) -> str:
    upper = plc_addr.upper()
    if upper.startswith("%MX") or upper.startswith("%IX") or upper.startswith("%QX"):
        return "BOOLEAN"
    if upper.startswith("%MD") or upper.startswith("%ID") or upper.startswith("%QD"):
        return "INT32"
    if upper.startswith("%MW") or upper.startswith("%IW") or upper.startswith("%QW"):
        return "INT16"
    return default_type


def build_merged_lookup(ws: openpyxl.worksheet.worksheet.Worksheet) -> dict[tuple[int, int], Any]:
    """Map every cell coordinate inside a merged range to the top-left cell value."""
    lookup: dict[tuple[int, int], Any] = {}
    for merged_range in ws.merged_cells.ranges:
        top_val = ws.cell(merged_range.min_row, merged_range.min_col).value
        for r in range(merged_range.min_row, merged_range.max_row + 1):
            for c in range(merged_range.min_col, merged_range.max_col + 1):
                lookup[(r, c)] = top_val
    return lookup


def cell_val(ws: Any, merged: dict[tuple[int, int], Any], row: int, col: int) -> Any:
    if (row, col) in merged:
        return merged[(row, col)]
    return ws.cell(row, col).value


def make_unique_code(prefix: str, plc_addr: str, seen: set[str]) -> str:
    sanitized = re.sub(r"[^a-zA-Z0-9]+", "_", plc_addr.lstrip("%")).strip("_").lower()
    base = f"{prefix}_{sanitized}" if sanitized else prefix
    code = base
    idx = 2
    while code in seen:
        code = f"{base}_{idx}"
        idx += 1
    seen.add(code)
    return code


def parse_status_sheet(ws: Any, ds_code: str, seen: set[str]) -> list[list[Any]]:
    # Row 2: B2=所属机构, C2=所属分组, D2=序号, E2=PLC地址, F2=中文描述, G2=状态显示约定, H2=是否启用
    merged = build_merged_lookup(ws)
    rows: list[list[Any]] = []
    last_org = "整机"
    last_group = ""
    for r in range(3, ws.max_row + 1):
        org = clean_str(cell_val(ws, merged, r, 2)) or last_org
        group = clean_str(cell_val(ws, merged, r, 3)) or last_group
        last_org = org
        last_group = group

        plc_addr = clean_str(ws.cell(r, 5).value)
        name = clean_str(ws.cell(r, 6).value)
        display_rule = clean_str(ws.cell(r, 7).value)
        enabled = normalize_enabled(ws.cell(r, 8).value, "是")

        if not plc_addr or not name:
            continue

        tag_code = make_unique_code("status", plc_addr, seen)
        desc = f"状态显示约定: {display_rule}" if display_rule else ""
        rows.append([
            f"门机/{normalize_asset_name(org)}",
            group,
            ds_code,
            "status-fast",
            tag_code,
            name,
            desc,
            plc_addr,
            infer_value_type(plc_addr, "BOOLEAN"),
            1.0,
            0.0,
            "",
            "READ",
            "是",
            enabled,
        ])
    return rows


def parse_analog_sheet(ws: Any, ds_code: str, seen: set[str]) -> list[list[Any]]:
    # Row 3: B3=所属机构, C3=序号, D3=PLC地址, E3=中文描述, F3=缩放比例, G3=单位, H3=额定值, I3=是否启用
    merged = build_merged_lookup(ws)
    rows: list[list[Any]] = []
    last_org = "模拟量"
    for r in range(4, ws.max_row + 1):
        org = clean_str(cell_val(ws, merged, r, 2)) or last_org
        last_org = org

        plc_addr = clean_str(ws.cell(r, 4).value)
        name = clean_str(ws.cell(r, 5).value)
        scale = parse_float(ws.cell(r, 6).value, 1.0)
        unit = clean_str(ws.cell(r, 7).value)
        rated = clean_str(ws.cell(r, 8).value)
        enabled = normalize_enabled(ws.cell(r, 9).value, "是")

        if not plc_addr or not name:
            continue

        tag_code = make_unique_code("analog", plc_addr, seen)
        desc = f"额定值: {rated}" if rated else ""
        rows.append([
            f"门机/{normalize_asset_name(org)}",
            "模拟量",
            ds_code,
            "analog-fast",
            tag_code,
            name,
            desc,
            plc_addr,
            infer_value_type(plc_addr, "INT16"),
            scale,
            0.0,
            unit,
            "READ",
            "是",
            enabled,
        ])
    return rows


def parse_fault_sheet(ws: Any, ds_code: str, seen: set[str]) -> list[list[Any]]:
    # Row 2: B2=MW, C2=代号, D2=中文, E2=英文, F2..N2=机构矩阵
    org_cols: list[tuple[int, str]] = []
    for c in range(6, 15):
        header = clean_str(ws.cell(2, c).value)
        if header:
            org_cols.append((c, header))

    rows: list[list[Any]] = []
    for r in range(3, ws.max_row + 1):
        plc_addr = clean_str(ws.cell(r, 2).value)
        fault_code = clean_str(ws.cell(r, 3).value)
        name = clean_str(ws.cell(r, 4).value)
        en_name = clean_str(ws.cell(r, 5).value)

        if not plc_addr or not name:
            continue

        orgs = [label for c, label in org_cols if clean_str(ws.cell(r, c).value) in ("1", "1.0", "是", "true", "TRUE")]
        org = normalize_asset_name(orgs[0] if orgs else "公共")

        tag_code = make_unique_code("fault", plc_addr, seen)
        desc_parts = []
        if fault_code:
            desc_parts.append(f"代号: {fault_code}")
        if en_name:
            desc_parts.append(f"EN: {en_name}")
        rows.append([
            f"门机/{org}",
            "故障点位",
            ds_code,
            "fault-slow",
            tag_code,
            name,
            " | ".join(desc_parts),
            plc_addr,
            infer_value_type(plc_addr, "BOOLEAN"),
            1.0,
            0.0,
            "",
            "READ",
            "是",
            "是",
        ])
    return rows


def parse_io_sheet(ws: Any, ds_code: str, seen: set[str]) -> list[list[Any]]:
    # Row 1: A1=序号, B1=PLC地址, C1=模块, D1=IO点地址, E1=中文, F1=所属站点
    merged = build_merged_lookup(ws)
    rows: list[list[Any]] = []
    last_site = "IO站点"
    last_module = ""
    for r in range(2, ws.max_row + 1):
        plc_addr = clean_str(ws.cell(r, 2).value)
        module = clean_str(cell_val(ws, merged, r, 3)) or last_module
        io_addr = clean_str(ws.cell(r, 4).value)
        name = clean_str(ws.cell(r, 5).value)
        site = clean_str(cell_val(ws, merged, r, 6)) or last_site
        last_module = module
        last_site = site

        if not plc_addr or not name:
            continue

        tag_code = make_unique_code("io", plc_addr, seen)
        desc_parts = []
        if module:
            desc_parts.append(f"模块: {module}")
        if io_addr:
            desc_parts.append(f"IO: {io_addr}")
        rows.append([
            f"门机/{site}",
            module or "模块IO",
            ds_code,
            "io-slow",
            tag_code,
            name,
            " | ".join(desc_parts),
            plc_addr,
            infer_value_type(plc_addr, "BOOLEAN"),
            1.0,
            0.0,
            "",
            "READ",
            "是",
            "是",
        ])
    return rows


def parse_station_sheet(ws: Any, ds_code: str, seen: set[str]) -> list[list[Any]]:
    # Row 2: B2=所属机构, C2=序号, D2=PLC地址, E2=类型, F2=中文描述, G2=内容, H2=备注, I2=是否启用
    merged = build_merged_lookup(ws)
    rows: list[list[Any]] = []
    last_org = "操作站"
    for r in range(3, ws.max_row + 1):
        org = clean_str(cell_val(ws, merged, r, 2)) or last_org
        last_org = org

        plc_addr = clean_str(ws.cell(r, 4).value)
        typ = clean_str(ws.cell(r, 5).value)
        name = clean_str(ws.cell(r, 6).value)
        content = clean_str(ws.cell(r, 7).value).replace("\n", "; ")
        remark = clean_str(ws.cell(r, 8).value)
        enabled = normalize_enabled(ws.cell(r, 9).value, "是")

        if not plc_addr or not name:
            continue

        # Fix 6-digit typo %MW200xxx -> %MW20xxx (e.g. %MW200860 -> %MW20860)
        plc_addr = re.sub(r"^(%MW)200(\d{3})$", r"\g<1>20\2", plc_addr, flags=re.IGNORECASE)
        tag_code = make_unique_code("station", plc_addr, seen)
        desc_parts = []
        if content:
            desc_parts.append(content)
        if remark:
            desc_parts.append(f"备注: {remark}")
        rows.append([
            f"门机/{normalize_asset_name(org)}",
            typ or "操作站",
            ds_code,
            "station",
            tag_code,
            name,
            " | ".join(desc_parts),
            plc_addr,
            infer_value_type(plc_addr, "INT16"),
            1.0,
            0.0,
            "",
            "READ",
            "是",
            enabled,
        ])
    return rows


def parse_comm_power_sheet(ws: Any, ds_code: str, seen: set[str]) -> list[list[Any]]:
    # Row 2: B2=所属机构, C2=序号, D2=PLC地址, E2=中文描述, F2=备注, G2=是否启用
    merged = build_merged_lookup(ws)
    rows: list[list[Any]] = []
    last_org = "PLC通讯与电源"
    for r in range(3, ws.max_row + 1):
        org = clean_str(cell_val(ws, merged, r, 2)) or last_org
        last_org = org

        plc_addr = clean_str(ws.cell(r, 4).value)
        name = clean_str(ws.cell(r, 5).value)
        remark = clean_str(ws.cell(r, 6).value)
        enabled = normalize_enabled(ws.cell(r, 7).value, "是")

        if not plc_addr or not name:
            continue

        tag_code = make_unique_code("comm", plc_addr, seen)
        rows.append([
            f"门机/{normalize_asset_name(org)}",
            "通讯电源",
            ds_code,
            "comm-power",
            tag_code,
            name,
            remark,
            plc_addr,
            infer_value_type(plc_addr, "BOOLEAN"),
            1.0,
            0.0,
            "",
            "READ",
            "是",
            enabled,
        ])
    return rows


def parse_stats_sheet(ws: Any, ds_code: str, seen: set[str]) -> list[list[Any]]:
    # Row 2: B2=所属功能, C2=序号, D2=项目名称, E2=单位, F2=标准值, G2=PLC地址, H2=判断逻辑
    merged = build_merged_lookup(ws)
    rows: list[list[Any]] = []
    last_func = "统计与维护"
    for r in range(3, ws.max_row + 1):
        func = clean_str(cell_val(ws, merged, r, 2)) or last_func
        last_func = func

        name = clean_str(ws.cell(r, 4).value)
        unit = clean_str(ws.cell(r, 5).value)
        std_val = clean_str(ws.cell(r, 6).value)
        plc_addr = clean_str(ws.cell(r, 7).value)
        logic = clean_str(ws.cell(r, 8).value)

        if not plc_addr or not name:
            continue

        tag_code = make_unique_code("stats", plc_addr, seen)
        desc_parts = []
        if std_val:
            desc_parts.append(f"标准值: {std_val}")
        if logic:
            desc_parts.append(f"逻辑: {logic}")
        rows.append([
            "门机/整机",
            f"统计维护,{func}" if func else "统计维护",
            ds_code,
            "stats",
            tag_code,
            name,
            " | ".join(desc_parts),
            plc_addr,
            infer_value_type(plc_addr, "INT16"),
            1.0,
            0.0,
            unit,
            "READ",
            "是",
            "是",
        ])
    return rows


def convert(input_path: Path, output_path: Path, ds_code: str) -> dict[str, int]:
    wb_in = openpyxl.load_workbook(input_path, data_only=True)
    try:
        seen_codes: set[str] = set()
        counts: dict[str, int] = {}
        all_rows: list[list[Any]] = []

        parsers = [
            ("各机构-状态点", parse_status_sheet),
            ("模拟量", parse_analog_sheet),
            ("故障点位", parse_fault_sheet),
            ("模块IO点", parse_io_sheet),
            ("操作站", parse_station_sheet),
            ("PLC通讯与电源", parse_comm_power_sheet),
            ("统计与维护", parse_stats_sheet),
        ]

        for sheet_name, parser in parsers:
            if sheet_name not in wb_in.sheetnames:
                counts[sheet_name] = 0
                continue
            parsed = parser(wb_in[sheet_name], ds_code, seen_codes)
            counts[sheet_name] = len(parsed)
            all_rows.extend(parsed)
    finally:
        wb_in.close()

    wb_out = openpyxl.Workbook()
    ws_out = wb_out.active
    ws_out.title = "Tags"
    ws_out.append(STANDARD_HEADERS)
    for row in all_rows:
        ws_out.append(row)

    output_path.parent.mkdir(parents=True, exist_ok=True)
    wb_out.save(output_path)
    counts["TOTAL"] = len(all_rows)
    return counts


def main() -> None:
    parser = argparse.ArgumentParser(description="Convert crane PLC Excel to standard platform import format.")
    parser.add_argument("input", type=Path, help="Input crane multi-sheet .xlsx path")
    parser.add_argument("output", type=Path, help="Output standard flat .xlsx path")
    parser.add_argument("--datasource", default="ds-modbus-01", help="Target DataSource code (default: ds-modbus-01)")
    args = parser.parse_args()

    counts = convert(args.input, args.output, args.datasource)
    for k, v in counts.items():
        print(f"{k}: {v}")


if __name__ == "__main__":
    main()
