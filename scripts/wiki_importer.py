#!/usr/bin/env python3
"""
从官方开源 Drehmal Wiki (https://github.com/drehmal/wiki) 的 docs/ 目录
提取防剧透地点与坐标索引（仅提取地点名、坐标、维度、载体与剧透阶段，绝不注入英文正文）。

支持格式：
1. X, Y, Z（含可选 X:/Y:/Z: 前缀，如 `X: 1420, Y: 68, Z: -3250` 或 `1420, 68, -3250`）
2. Markdown 表格三列（如 `| Port Solitude | 1420 | 68 | -3250 |`）
3. X / Y / Z 或 X Y Z（需出现在 Coordinates / Coords / Location 等提示行附近）
"""
import hashlib
import json
import os
import re
import sys
from collections import Counter

COMMA_COORD_RE = re.compile(
    r"(?:X\s*[:=]?\s*)?(-?\d{1,5})\s*,\s*(?:Y\s*[:=]?\s*)?(-?\d{1,4})\s*,\s*(?:Z\s*[:=]?\s*)?(-?\d{1,5})",
    re.IGNORECASE,
)
SLASH_COORD_RE = re.compile(
    r"(-?\d{1,5})\s*/\s*(-?\d{1,4})\s*/\s*(-?\d{1,5})"
)
SPACE_COORD_RE = re.compile(
    r"(?:coord(?:inate)?s?|location|position|found\s+at|pos)\s*[:|]?\s*(-?\d{1,5})\s+(-?\d{1,4})\s+(-?\d{1,5})",
    re.IGNORECASE,
)
INT_CELL_RE = re.compile(r"^-?\d{1,5}$")
MD_LINK_RE = re.compile(r"\[([^\]]+)\]\([^)]+\)")

GENERIC_HEADINGS = {
    "coordinates", "coords", "location", "locations", "overview", "contents",
    "transcript", "text", "book", "notes", "trivia", "gallery", "history",
    "in-game", "obtain", "obtaining", "where to find", "description", "summary",
}

def clean_md_text(s):
    s = MD_LINK_RE.sub(r"\1", s)
    s = re.sub(r"[*_`~]+", "", s)
    s = re.sub(r"<[^>]+>", "", s)
    return re.sub(r"\s+", " ", s).strip(" :-|")

def valid_coord(x, y, z):
    return abs(x) <= 7000 and abs(z) <= 7000 and -64 <= y <= 320

def infer_spoiler_tier(text):
    low = text.lower()
    if "75%" in low or "endgame" in low or "final" in low:
        return "75%"
    if "50%" in low:
        return "50%"
    if "25%" in low:
        return "25%"
    return "OPEN_WORLD"

def infer_region(x, z):
    if -2500 <= x <= 2500 and -2500 <= z <= 2500:
        return "central"
    if x < -2500 and -4500 <= z <= 4500:
        return "west"
    if x > 2500 and -4500 <= z <= 4500:
        return "east"
    return "outer"

def parse_table_row_location_and_coords(line):
    if "|" not in line:
        return None
    cells = [clean_md_text(c) for c in line.strip().strip("|").split("|")]
    if len(cells) < 3:
        return None
    # Skip header separator rows
    if all(re.fullmatch(r"[:\-]*", c) for c in cells):
        return None
    # Case A: 3 consecutive integer cells | X | Y | Z |
    for i in range(len(cells) - 2):
        if INT_CELL_RE.match(cells[i]) and INT_CELL_RE.match(cells[i + 1]) and INT_CELL_RE.match(cells[i + 2]):
            x, y, z = int(cells[i]), int(cells[i + 1]), int(cells[i + 2])
            if valid_coord(x, y, z):
                loc = next((c for c in cells[:i] if c and not INT_CELL_RE.match(c) and len(c) <= 60), "")
                return (loc, x, y, z)
    # Case B: combined comma/slash coord inside one cell
    for i, c in enumerate(cells):
        m = COMMA_COORD_RE.search(c) or SLASH_COORD_RE.search(c)
        if m:
            x, y, z = int(m.group(1)), int(m.group(2)), int(m.group(3))
            if valid_coord(x, y, z):
                loc = next((cc for j, cc in enumerate(cells) if j != i and cc and not INT_CELL_RE.match(cc) and len(cc) <= 60), "")
                return (loc, x, y, z)
    return None

def extract_from_markdown(content, fallback_loc):
    hits = []
    current_heading = ""
    for line in content.splitlines():
        stripped = line.strip()
        if stripped.startswith("#"):
            h = clean_md_text(stripped.lstrip("#"))
            if h and h.lower() not in GENERIC_HEADINGS and len(h) <= 60:
                current_heading = h
            continue

        t_hit = parse_table_row_location_and_coords(stripped)
        if t_hit:
            loc, x, y, z = t_hit
            hits.append((loc or current_heading or fallback_loc, x, y, z))
            continue

        inline_loc = ""
        m_loc = re.search(r"(?:location|found\s+at|located\s+in)\s*[:\-]\s*([^|;\n]+)", stripped, re.IGNORECASE)
        if m_loc:
            candidate = clean_md_text(re.sub(r"\(.*?\)", "", m_loc.group(1)))
            if candidate and not INT_CELL_RE.match(candidate) and len(candidate) <= 60:
                inline_loc = candidate

        matched_any = False
        for regex in (COMMA_COORD_RE, SLASH_COORD_RE, SPACE_COORD_RE):
            for m in regex.finditer(stripped):
                x, y, z = int(m.group(1)), int(m.group(2)), int(m.group(3))
                if valid_coord(x, y, z):
                    hits.append((inline_loc or current_heading or fallback_loc, x, y, z))
                    matched_any = True
            if matched_any:
                break
    return hits

def main():
    if len(sys.argv) < 3:
        print("Usage: python3 wiki_importer.py <wiki_docs_dir> <output_lore_index.json>")
        sys.exit(1)

    docs_dir, out_path = sys.argv[1], sys.argv[2]
    if not os.path.isdir(docs_dir):
        print(f"ERROR: docs dir not found: {docs_dir}")
        sys.exit(1)

    existing = {}
    if os.path.exists(out_path):
        with open(out_path, "r", encoding="utf-8") as f:
            existing = json.load(f)

    entries = []
    seen = set()
    matched_files = Counter()
    by_type = Counter()
    with_loc = 0

    for root, _, files in os.walk(docs_dir):
        for fn in sorted(files):
            if not fn.endswith(".md"):
                continue
            full = os.path.join(root, fn)
            rel = os.path.relpath(full, docs_dir).replace("\\", "/")
            low_rel = rel.lower()

            entry_type = None
            storyline = "散落纪事"
            if ("lore" in low_rel and "book" in low_rel) or "/books/" in low_rel:
                entry_type = "BOOK"
                parts = rel.split("/")
                storyline = parts[-2] if len(parts) >= 3 else "散落纪事"
            elif "holotext" in low_rel:
                entry_type = "HOLOTEXT"
                storyline = "全息档案"
            elif "fervor" in low_rel:
                entry_type = "FERVOR_STONE"
                storyline = "隐秘收集石"
            elif "cat_map" in low_rel or "catmap" in low_rel:
                entry_type = "CAT_MAP"
                storyline = "彩蛋猫图"

            if not entry_type:
                continue

            matched_files[entry_type] += 1
            fallback_loc = os.path.splitext(fn)[0].replace("_", " ").strip()
            with open(full, "r", encoding="utf-8", errors="ignore") as f:
                content = f.read()
            tier = infer_spoiler_tier(content)

            for loc, x, y, z in extract_from_markdown(content, fallback_loc):
                key = (entry_type, x, y, z)
                if key in seen:
                    continue
                seen.add(key)
                loc_clean = (loc or "").strip()
                if loc_clean:
                    with_loc += 1
                eid = hashlib.sha256(f"{entry_type}:{x},{y},{z}".encode()).hexdigest()[:16]
                entries.append({
                    "id": eid,
                    "type": entry_type,
                    "dimension": "minecraft:overworld",
                    "x": x, "y": y, "z": z,
                    "regionId": infer_region(x, z),
                    "locationName": loc_clean,
                    "storyline": storyline,
                    "carrier": "讲台/箱子",
                    "spoilerTier": tier,
                })
                by_type[entry_type] += 1

    existing["version"] = 1
    existing["entries"] = entries
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(existing, f, ensure_ascii=False, indent=2)

    print("=== Wiki Importer Summary ===")
    print("Matched markdown files:", dict(matched_files))
    print("Exported coordinate entries:", dict(by_type))
    print(f"Total entries: {len(entries)}, with locationName: {with_loc}")

if __name__ == "__main__":
    main()
