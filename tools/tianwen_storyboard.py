#!/usr/bin/env python3
"""
Tianwen Storyboard & HexParse Compiler/Decompiler (问天 · 分镜与 HexParse 编译器)

Zero-dependency module used by `tianwen_studio.py` and CLI workflows to:
- Provide reusable `world_2d` stage templates
- Encode exact Hex Casting Bookkeeper's Gambit & Numerical Reflection patterns
- Compile HexParse / Markdown storyboard scripts into Tianwen steps & cards
- Decompile existing Tianwen scenes back into editable Markdown storyboards
"""
from __future__ import annotations

import argparse
import copy
import json
import re
from collections import deque
from fractions import Fraction
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
RESOURCES = ROOT / "common/src/main/resources"
PONDER_ROOT = RESOURCES / "data/abadoned_greatwork/hex_ponder"
SCENES_DIR = PONDER_ROOT / "scenes"
LANG_ZH = RESOURCES / "assets/abadoned_greatwork/lang/zh_cn.json"
LANG_EN = RESOURCES / "assets/abadoned_greatwork/lang/en_us.json"
EDITOR_HTML = ROOT / "tools/tianwen_editor.html"

HEX_DIRS = ["NORTH_EAST", "EAST", "SOUTH_EAST", "SOUTH_WEST", "WEST", "NORTH_WEST"]
DIR_DELTA = [(1, -1), (1, 0), (0, 1), (-1, 1), (-1, 0), (0, -1)]
CHAR_TO_DELTA = {"w": 0, "e": 1, "d": 2, "s": 3, "a": 4, "q": 5}

WORLD_2D_TEMPLATES: dict[str, dict[str, Any]] = {
    "flat_slate": {
        "label": "平整石板地（施法者）",
        "world": {
            "show_stack": True,
            "blocks": [
                {"pos": [x, 0], "layer": 0, "block": "minecraft:deepslate_tiles"}
                for x in range(-1, 8)
            ],
            "entities": [
                {
                    "id": "caster",
                    "kind": "player",
                    "pos": [1.5, 1],
                    "facing": "right",
                    "hand_item": "hexcasting:staff/oak",
                    "pose": "idle",
                }
            ],
        },
    },
    "pillar_range": {
        "label": "石柱靶场（射线/构光）",
        "world": {
            "show_stack": True,
            "blocks": [
                *[{"pos": [x, 0], "layer": 0, "block": "minecraft:deepslate_tiles"} for x in range(-1, 8)],
                {"pos": [3, 1], "layer": -1, "block": "minecraft:deepslate_bricks"},
                {"pos": [4, 1], "layer": -1, "block": "minecraft:amethyst_block"},
                {"pos": [6, 1], "layer": 0, "block": "minecraft:stone_bricks", "animate": "drop"},
                {"pos": [6, 2], "layer": 0, "block": "minecraft:stone_bricks", "animate": "drop"},
            ],
            "entities": [
                {
                    "id": "caster",
                    "kind": "player",
                    "pos": [1.5, 1],
                    "facing": "right",
                    "hand_item": "hexcasting:staff/oak",
                    "pose": "idle",
                },
                {
                    "id": "allay",
                    "kind": "allay",
                    "pos": [4.5, 2.2],
                    "facing": "left",
                    "hand_item": "minecraft:amethyst_shard",
                },
            ],
        },
    },
    "amethyst_ground": {
        "label": "母岩地面与目标（爆破/范围）",
        "world": {
            "show_stack": True,
            "blocks": [
                *[{"pos": [x, 0], "layer": 0, "block": "minecraft:deepslate_tiles"} for x in range(-1, 4)],
                {"pos": [4, 0], "layer": 0, "block": "minecraft:amethyst_block"},
                {"pos": [5, 0], "layer": 0, "block": "minecraft:budding_amethyst"},
                {"pos": [6, 0], "layer": 0, "block": "minecraft:amethyst_block"},
                *[{"pos": [x, 0], "layer": 0, "block": "minecraft:deepslate_tiles"} for x in range(7, 9)],
            ],
            "entities": [
                {
                    "id": "caster",
                    "kind": "player",
                    "pos": [1.5, 1],
                    "facing": "right",
                    "hand_item": "hexcasting:staff/edified",
                    "pose": "idle",
                },
                {
                    "id": "target",
                    "kind": "zombie",
                    "pos": [5.5, 1],
                    "facing": "left",
                    "pose": "idle",
                },
            ],
        },
    },
    "circle_floor": {
        "label": "石板法阵（促动石与石板链）",
        "world": {
            "show_stack": True,
            "blocks": [
                *[{"pos": [x, 0], "layer": 0, "block": "minecraft:deepslate_tiles"} for x in range(-1, 8)],
                {"pos": [1, 1], "layer": 0, "block": "hexcasting:impetus/rightclick"},
                {"pos": [2, 1], "layer": 0, "block": "hexcasting:slate"},
                {"pos": [3, 1], "layer": 0, "block": "hexcasting:slate"},
                {"pos": [4, 1], "layer": 0, "block": "hexcasting:slate"},
                {"pos": [5, 1], "layer": 0, "block": "hexcasting:slate"},
            ],
            "entities": [
                {
                    "id": "caster",
                    "kind": "player",
                    "pos": [0.5, 1],
                    "facing": "right",
                    "hand_item": "hexcasting:staff/oak",
                    "pose": "idle",
                }
            ],
        },
    },
}


def get_world_templates() -> dict[str, dict[str, Any]]:
    return copy.deepcopy(WORLD_2D_TEMPLATES)


def _trace_edges(start_dir: str, angles: str) -> tuple[tuple[int, int], int, frozenset[tuple[tuple[int, int], tuple[int, int]]]] | None:
    """Trace pattern edges to verify there is zero edge overlap."""
    d = HEX_DIRS.index(start_dir)
    q, r = 0, 0
    nq, nr = q + DIR_DELTA[d][0], r + DIR_DELTA[d][1]
    edges: set[tuple[tuple[int, int], tuple[int, int]]] = set()
    e0 = ((q, r), (nq, nr)) if (q, r) < (nq, nr) else ((nq, nr), (q, r))
    edges.add(e0)
    q, r = nq, nr
    for ch in angles:
        delta = CHAR_TO_DELTA.get(ch)
        if delta is None:
            return None
        d = (d + delta) % 6
        nq, nr = q + DIR_DELTA[d][0], r + DIR_DELTA[d][1]
        edge = ((q, r), (nq, nr)) if (q, r) < (nq, nr) else ((nq, nr), (q, r))
        if edge in edges:
            return None
        edges.add(edge)
        q, r = nq, nr
    return (q, r), d, frozenset(edges)


def encode_bookkeeper_mask(mask_str: str) -> tuple[str, str]:
    """
    Encode a Bookkeeper's Gambit mask string made of '-' (keep) and 'v' (drop)
    into exact (start_dir, angles_signature).
    """
    clean = "".join(ch.lower() for ch in mask_str if not ch.isspace())
    if not clean or any(ch not in ("-", "v") for ch in clean):
        raise ValueError(f"无效的簿记员掩码 '{mask_str}'，仅允许 '-' 与 'v'")

    if clean[0] == "-":
        start_dir = "EAST"
        cur = "EAST"
        angles = ""
    else:
        start_dir = "SOUTH_EAST"
        cur = "NORTH_EAST"
        angles = "a"

    for ch in clean[1:]:
        if cur == "EAST":
            if ch == "-":
                angles += "w"
                cur = "EAST"
            else:
                angles += "ea"
                cur = "NORTH_EAST"
        else:
            if ch == "-":
                angles += "e"
                cur = "EAST"
            else:
                angles += "da"
                cur = "NORTH_EAST"

    return start_dir, angles


def encode_hex_number(value: float) -> tuple[str, str] | None:
    """
    Find an exact edge-safe Numerical Reflection pattern (start_dir, angles)
    for integers and simple dyadic rationals (e.g. 0.5, 0.25, 1.5, -3).
    Returns None if not cleanly representable within 16 suffix strokes.
    """
    neg = value < 0
    prefix = "dedd" if neg else "aqaa"
    start_dir = "NORTH_EAST" if neg else "SOUTH_EAST"

    try:
        frac = Fraction(value).limit_denominator(1024)
    except Exception:
        return None
    target = abs(frac)
    if target == 0:
        return start_dir, prefix

    # Only search clean dyadic rationals whose denominator is a power of 2 <= 16
    if target.denominator & (target.denominator - 1) != 0 or target.denominator > 16:
        return None

    traced = _trace_edges(start_dir, prefix)
    if traced is None:
        return None
    init_pos, init_dir, init_edges = traced

    if target > 1024:
        return None

    ops = (
        ("w", lambda x: x + 1),
        ("q", lambda x: x + 5),
        ("e", lambda x: x + 10),
        ("a", lambda x: x * 2),
        ("d", lambda x: x / 2),
    )

    queue: deque[tuple[Fraction, str, tuple[int, int], int, frozenset[tuple[tuple[int, int], tuple[int, int]]]]] = deque()
    queue.append((Fraction(0), "", init_pos, init_dir, init_edges))
    visited_vals: dict[tuple[Fraction, int], int] = {(Fraction(0), init_dir): 0}
    max_depth = 16

    while queue:
        cur_val, suffix, (cq, cr), cdir, cedges = queue.popleft()
        if len(suffix) >= max_depth:
            continue
        for ch, fn in ops:
            nxt_val = fn(cur_val)
            if nxt_val > 2048 or nxt_val.denominator > 32:
                continue
            ndir = (cdir + CHAR_TO_DELTA[ch]) % 6
            nq, nr = cq + DIR_DELTA[ndir][0], cr + DIR_DELTA[ndir][1]
            edge = ((cq, cr), (nq, nr)) if (cq, cr) < (nq, nr) else ((nq, nr), (cq, cr))
            if edge in cedges:
                continue
            nsuffix = suffix + ch
            if nxt_val == target:
                return start_dir, prefix + nsuffix
            vkey = (nxt_val, ndir)
            if vkey in visited_vals and visited_vals[vkey] <= len(nsuffix):
                continue
            visited_vals[vkey] = len(nsuffix)
            queue.append((nxt_val, nsuffix, (nq, nr), ndir, cedges | {edge}))

    return None


def _split_top_level(s: str) -> list[str]:
    out: list[str] = []
    depth = 0
    cur: list[str] = []
    for ch in s:
        if ch in "{[(":
            depth += 1
        elif ch in "}])":
            depth -= 1
        if ch == "," and depth == 0:
            part = "".join(cur).strip()
            if part:
                out.append(part)
            cur.clear()
        else:
            cur.append(ch)
    tail = "".join(cur).strip()
    if tail:
        out.append(tail)
    return out


def _build_action_lookup(catalog: list[dict[str, Any]]) -> dict[str, dict[str, Any]]:
    lookup: dict[str, dict[str, Any]] = {}
    for item in catalog:
        aid = str(item.get("id") or "").strip()
        if not aid:
            continue
        lookup[aid.lower()] = item
        if ":" in aid:
            short = aid.split(":", 1)[1].lower()
            lookup.setdefault(short, item)
        zh = str(item.get("zh") or "").strip().lower()
        if zh:
            lookup.setdefault(zh, item)
        en = str(item.get("en") or "").strip().lower()
        if en:
            lookup.setdefault(en, item)
    return lookup


def _tokenize_line(line: str) -> list[str]:
    """Split a HexParse / storyboard code line while keeping pattern{...} and quotes intact."""
    tokens: list[str] = []
    i = 0
    n = len(line)
    while i < n:
        while i < n and line[i].isspace():
            i += 1
        if i >= n:
            break
        if line[i] in ("{", "}", "\\"):
            tokens.append(line[i])
            i += 1
            continue
        start = i
        depth = 0
        quote: str | None = None
        while i < n:
            ch = line[i]
            if quote:
                if ch == "\\" and i + 1 < n:
                    i += 2
                    continue
                if ch == quote:
                    quote = None
                i += 1
                continue
            if ch in ('"', "'"):
                quote = ch
                i += 1
                continue
            if ch in "({[":
                depth += 1
                i += 1
                continue
            if ch in ")}]":
                if depth > 0:
                    depth -= 1
                    i += 1
                    continue
                break
            if depth == 0 and ch.isspace():
                break
            if depth == 0 and ch in ("{", "}"):
                break
            i += 1
        tok = line[start:i].strip()
        if tok:
            tokens.append(tok)
    return tokens


def _split_inline_comment(raw_line: str) -> tuple[str, str]:
    """Split trailing '# tip' or '// tip' outside quotes and braces."""
    depth = 0
    quote: str | None = None
    i = 0
    n = len(raw_line)
    while i < n:
        ch = raw_line[i]
        if quote:
            if ch == "\\" and i + 1 < n:
                i += 2
                continue
            if ch == quote:
                quote = None
            i += 1
            continue
        if ch in ('"', "'"):
            quote = ch
            i += 1
            continue
        if ch in "{[(":
            depth += 1
        elif ch in "}])":
            depth = max(0, depth - 1)
        elif depth == 0:
            if ch == "#":
                return raw_line[:i].strip(), raw_line[i + 1 :].strip()
            if ch == "/" and i + 1 < n and raw_line[i + 1] == "/":
                return raw_line[:i].strip(), raw_line[i + 2 :].strip()
        i += 1
    return raw_line.strip(), ""


def _parse_callout_directive(arg: str) -> dict[str, Any]:
    out: dict[str, Any] = {}
    for part in arg.split():
        if "=" not in part:
            continue
        k, v = part.split("=", 1)
        k = k.strip().lower()
        v = v.strip()
        if k == "anchor":
            if v.startswith("stack:"):
                out["anchor"] = "stack"
                try:
                    out["anchor_index"] = int(v.split(":", 1)[1])
                except ValueError:
                    out["anchor_index"] = 0
            elif v.startswith("block:") or v.startswith("coord:"):
                kind, coords = v.split(":", 1)
                out["anchor"] = kind
                nums = [p.strip() for p in coords.split(",")]
                if len(nums) >= 2:
                    try:
                        out["anchor_q"] = int(nums[0])
                        out["anchor_r"] = int(nums[1])
                    except ValueError:
                        pass
            else:
                out["anchor"] = v
        elif k == "color":
            out["color"] = v if v.startswith("#") else f"#{v}"
        elif k == "pause":
            out["pause"] = v.lower() in ("1", "true", "yes", "on")
    return out


def _make_step_text(
    *,
    chapter_zh: str = "",
    chapter_en: str = "",
    title_mode: str = "auto",
    title_key: str = "",
    title_zh: str = "",
    title_en: str = "",
    callout_zh: str = "",
    callout_en: str = "",
) -> dict[str, str]:
    return {
        "chapter_zh": chapter_zh,
        "chapter_en": chapter_en,
        "title_mode": title_mode,
        "title_key": title_key,
        "title_zh": title_zh,
        "title_en": title_en,
        "callout_zh": callout_zh,
        "callout_en": callout_en,
    }


def _default_origin_for(index: int) -> list[int]:
    # Gentle staggered default layout on hex grid so patterns don't pile onto [-1, 2]
    col = index % 4
    row = (index // 4) % 3
    return [-2 + col * 2, 1 + row]


def parse_hexparse_to_steps(text: str, catalog: list[dict[str, Any]]) -> dict[str, Any]:
    """
    Compile HexParse / Storyboard DSL text into Tianwen steps, step_texts, cards, card_texts, and warnings.
    """
    lookup = _build_action_lookup(catalog)
    steps: list[dict[str, Any]] = []
    step_texts: list[dict[str, Any]] = []
    cards: list[dict[str, Any]] = []
    card_texts: list[dict[str, str]] = []
    warnings: list[str] = []

    pending_chapter: tuple[str, str] | None = None
    pending_stage: str | None = None
    pending_world: dict[str, Any] | None = None
    pending_callout_opts: dict[str, Any] | None = None

    def flush_pending(step: dict[str, Any], stext: dict[str, Any]) -> None:
        nonlocal pending_chapter, pending_stage, pending_world, pending_callout_opts
        if pending_chapter is not None:
            stext["chapter_zh"], stext["chapter_en"] = pending_chapter
            pending_chapter = None
        if pending_stage is not None:
            step["stage"] = pending_stage
            pending_stage = None
        if pending_world is not None:
            existing = step.get("world") or {}
            merged = copy.deepcopy(existing)
            merged.update(copy.deepcopy(pending_world))
            step["world"] = merged
            if "stage" not in step:
                step["stage"] = "world_2d"
            pending_world = None
        if pending_callout_opts is not None:
            co = step.get("callout") or {"anchor": "canvas", "color": "#64C8FF", "text": ""}
            co.update(copy.deepcopy(pending_callout_opts))
            step["callout"] = co
            pending_callout_opts = None

    def append_step(step: dict[str, Any], stext: dict[str, Any]) -> None:
        flush_pending(step, stext)
        steps.append(step)
        step_texts.append(stext)

    for line_no, raw_line in enumerate(text.splitlines(), start=1):
        stripped = raw_line.strip()
        if not stripped:
            continue
        if stripped.startswith("//"):
            continue

        # Chapter directive: ## 中文 | EN  or @chapter 中文 | EN
        if stripped.startswith("## ") or stripped.startswith("@chapter "):
            body = stripped[3:].strip() if stripped.startswith("## ") else stripped[9:].strip()
            if "|" in body:
                cz, ce = [p.strip() for p in body.split("|", 1)]
            else:
                cz, ce = body, ""
            pending_chapter = (cz, ce)
            continue

        if stripped.startswith("@stage "):
            stg = stripped[7:].strip()
            if stg in ("hex_grid", "world_2d", "interaction_2d"):
                pending_stage = stg
            else:
                warnings.append(f"第 {line_no} 行: 未知舞台类型 '{stg}'")
            continue

        if stripped.startswith("@template "):
            tid = stripped[10:].strip()
            tpl = WORLD_2D_TEMPLATES.get(tid)
            if tpl:
                pending_stage = "world_2d"
                pending_world = copy.deepcopy(tpl["world"])
            else:
                warnings.append(f"第 {line_no} 行: 未知 2D 模板 '{tid}'（可用: {', '.join(WORLD_2D_TEMPLATES.keys())}）")
            continue

        if stripped.startswith("@callout "):
            pending_callout_opts = _parse_callout_directive(stripped[9:].strip())
            continue

        if stripped.startswith("@world "):
            raw_json = stripped[7:].strip()
            try:
                wobj = json.loads(raw_json)
                if not isinstance(wobj, dict):
                    raise ValueError("必须为 JSON 对象")
                if pending_world is None:
                    pending_world = wobj
                else:
                    pending_world.update(wobj)
            except Exception as e:
                warnings.append(f"第 {line_no} 行: @world JSON 解析失败: {e}")
            continue

        if stripped.startswith("@card "):
            body_raw = stripped[6:].strip()
            inline_iotas: list[str] = []
            if "| iotas:" in body_raw:
                body_raw, iota_part = body_raw.split("| iotas:", 1)
                inline_iotas = _split_top_level(iota_part.strip())
            if "::" in body_raw:
                t_part, b_part = [p.strip() for p in body_raw.split("::", 1)]
            else:
                t_part, b_part = "札记", body_raw.strip()
            card: dict[str, Any] = {"title": "", "body": ""}
            if inline_iotas:
                card["inline_iotas"] = inline_iotas
            cards.append(card)
            card_texts.append({
                "title_zh": t_part,
                "title_en": "",
                "body_zh": b_part,
                "body_en": "",
            })
            continue

        if stripped.startswith("@note "):
            body = stripped[6:].strip()
            if "|" in body:
                nz, ne = [p.strip() for p in body.split("|", 1)]
            else:
                nz, ne = body, ""
            step = {
                "type": "note",
                "hold_ticks": 52,
                "callout": {"anchor": "canvas", "color": "#64C8FF", "text": ""},
            }
            stext = _make_step_text(callout_zh=nz, callout_en=ne)
            append_step(step, stext)
            continue

        if stripped.startswith("@clear"):
            append_step({"type": "clear"}, _make_step_text())
            continue

        if stripped.startswith("@push "):
            code_part, tip = _split_inline_comment(stripped[6:].strip())
            if not code_part:
                warnings.append(f"第 {line_no} 行: @push 缺少 Iota 表达式")
                continue
            step = {
                "type": "push",
                "push": code_part,
                "origin": _default_origin_for(len(steps)),
            }
            if tip:
                step["callout"] = {"anchor": "stack", "anchor_index": 0, "color": "#64C8FF", "text": ""}
            append_step(step, _make_step_text(callout_zh=tip))
            continue

        if stripped.startswith("@peek "):
            code_part, tip = _split_inline_comment(stripped[6:].strip())
            parts = code_part.split()
            if not parts:
                warnings.append(f"第 {line_no} 行: @peek 缺少动作或下标")
                continue
            action_tok = ""
            indices: list[int] = [0]
            for p in parts:
                if p.startswith("indices="):
                    try:
                        indices = [int(x.strip()) for x in p[8:].split(",") if x.strip()]
                    except ValueError:
                        warnings.append(f"第 {line_no} 行: @peek indices 格式错误: {p}")
                elif p.startswith("index="):
                    try:
                        indices = [int(p[6:].strip())]
                    except ValueError:
                        warnings.append(f"第 {line_no} 行: @peek index 格式错误: {p}")
                else:
                    action_tok = p
            hit = lookup.get(action_tok.lower()) if action_tok else None
            if action_tok and not hit and ":" not in action_tok:
                warnings.append(f"第 {line_no} 行: 未识别 @peek 动作 '{action_tok}'")
                continue
            step = {
                "type": "peek",
                "origin": _default_origin_for(len(steps)),
            }
            if hit:
                step["action"] = hit["id"]
            elif action_tok:
                step["action"] = action_tok
            if len(indices) == 1:
                step["index"] = indices[0]
            else:
                step["indices"] = indices
            if tip:
                step["callout"] = {"anchor": "stack", "anchor_index": 0, "color": "#FFD93D", "text": ""}
            append_step(step, _make_step_text(callout_zh=tip))
            continue

        # Standard HexParse token line (with optional trailing '# tip' or '// tip')
        code_part, tip = _split_inline_comment(stripped)
        if not code_part:
            continue
        tokens = _tokenize_line(code_part)
        line_start_idx = len(steps)

        for tok in tokens:
            low = tok.lower()
            if tok == "{":
                append_step(
                    {"type": "execute", "action": "hexcasting:open_paren", "origin": _default_origin_for(len(steps))},
                    _make_step_text(),
                )
            elif tok == "}":
                append_step(
                    {"type": "execute", "action": "hexcasting:close_paren", "origin": _default_origin_for(len(steps))},
                    _make_step_text(),
                )
            elif tok in ("\\", "escape", "consideration"):
                append_step(
                    {"type": "execute", "action": "hexcasting:escape", "origin": _default_origin_for(len(steps))},
                    _make_step_text(),
                )
            elif low.startswith("num_") or low.startswith("number:"):
                num_raw = tok.split("_", 1)[1] if low.startswith("num_") else tok.split(":", 1)[1]
                try:
                    val = float(num_raw)
                except ValueError:
                    warnings.append(f"第 {line_no} 行: 无效数值 '{tok}'")
                    continue
                val_disp = str(int(val)) if val.is_integer() else num_raw
                encoded = encode_hex_number(val)
                if encoded is not None:
                    sdir, angles = encoded
                    append_step(
                        {
                            "type": "execute",
                            "pattern": angles,
                            "start_dir": sdir,
                            "origin": _default_origin_for(len(steps)),
                        },
                        _make_step_text(
                            title_mode="custom",
                            title_zh=f"数字之精思：{val_disp}",
                            title_en=f"Numerical Reflection: {val_disp}",
                        ),
                    )
                else:
                    append_step(
                        {
                            "type": "push",
                            "push": f"double:{val_disp}",
                            "origin": _default_origin_for(len(steps)),
                        },
                        _make_step_text(
                            title_mode="custom",
                            title_zh=f"压入数值 {val_disp}",
                            title_en=f"Push Number {val_disp}",
                        ),
                    )
            elif low.startswith("mask_") or low.startswith("bookkeeper:"):
                mask_raw = tok.split("_", 1)[1] if low.startswith("mask_") else tok.split(":", 1)[1]
                try:
                    sdir, angles = encode_bookkeeper_mask(mask_raw)
                except ValueError as e:
                    warnings.append(f"第 {line_no} 行: {e}")
                    continue
                append_step(
                    {
                        "type": "execute",
                        "pattern": angles,
                        "start_dir": sdir,
                        "origin": _default_origin_for(len(steps)),
                    },
                    _make_step_text(title_mode="key", title_key="hexcasting.action.book.hexcasting:mask"),
                )
            elif (low.startswith("pattern{") and tok.endswith("}")) or (low.startswith("pattern[") and tok.endswith("]")):
                inner = tok[8:-1]
                parts = [p.strip() for p in inner.split(",", 1)]
                sdir = parts[0].upper() if parts and parts[0] else "NORTH_EAST"
                angles = parts[1] if len(parts) > 1 else ""
                if sdir not in HEX_DIRS:
                    warnings.append(f"第 {line_no} 行: 无效起笔朝向 '{sdir}'")
                    continue
                append_step(
                    {
                        "type": "execute",
                        "pattern": angles,
                        "start_dir": sdir,
                        "origin": _default_origin_for(len(steps)),
                    },
                    _make_step_text(),
                )
            else:
                hit = lookup.get(low)
                if hit:
                    if hit["id"] in ("hexcasting:mask", "hexcasting:number"):
                        warnings.append(
                            f"第 {line_no} 行: '{tok}' 请改用 mask_v / num_5 写法以生成具体图案"
                        )
                        continue
                    append_step(
                        {
                            "type": "execute",
                            "action": hit["id"],
                            "origin": _default_origin_for(len(steps)),
                        },
                        _make_step_text(),
                    )
                else:
                    warnings.append(f"第 {line_no} 行: 未识别的图案或指令 '{tok}'")

        # Attach inline '# tip' to the last step produced by this line
        if tip and len(steps) > line_start_idx:
            last_step = steps[-1]
            last_text = step_texts[-1]
            co = last_step.get("callout") or {"anchor": "stack", "anchor_index": 0, "color": "#64C8FF", "text": ""}
            last_step["callout"] = co
            last_text["callout_zh"] = tip

    return {
        "steps": steps,
        "step_texts": step_texts,
        "cards": cards,
        "card_texts": card_texts,
        "warnings": warnings,
    }


def parse_storyboard_md(md_text: str, catalog: list[dict[str, Any]]) -> dict[str, Any]:
    """Parse a Markdown Storyboard document (optional YAML-like frontmatter + HexParse body)."""
    lines = md_text.splitlines()
    meta: dict[str, Any] = {}
    body_lines = lines

    if lines and lines[0].strip() == "---":
        end_idx = -1
        for i in range(1, len(lines)):
            if lines[i].strip() == "---":
                end_idx = i
                break
        if end_idx != -1:
            for fline in lines[1:end_idx]:
                s = fline.strip()
                if not s or s.startswith("#") or ":" not in s:
                    continue
                k, v = s.split(":", 1)
                k = k.strip()
                v = v.strip().strip('"').strip("'")
                if v.lower() in ("true", "false"):
                    meta[k] = v.lower() == "true"
                elif re.fullmatch(r"-?\d+", v):
                    meta[k] = int(v)
                else:
                    meta[k] = v
            body_lines = lines[end_idx + 1 :]

    compiled = parse_hexparse_to_steps("\n".join(body_lines), catalog)
    return {
        "meta": meta,
        **compiled,
    }


def scene_to_storyboard_md(scene: dict[str, Any], texts: dict[str, Any], catalog: list[dict[str, Any]]) -> str:
    """Decompile an existing Tianwen scene + texts back into a readable Markdown Storyboard."""
    title_obj = texts.get("title") or {}
    sub_obj = texts.get("subtitle") or {}
    slug = str(scene.get("id") or "custom_demo").split(":", 1)[-1]

    lines = [
        "---",
        f"slug: {slug}",
        f"title: {title_obj.get('zh') or slug}",
    ]
    if title_obj.get("en"):
        lines.append(f"title_en: {title_obj['en']}")
    if sub_obj.get("zh"):
        lines.append(f"subtitle: {sub_obj['zh']}")
    if sub_obj.get("en"):
        lines.append(f"subtitle_en: {sub_obj['en']}")
    lines.extend([
        f"category: {scene.get('category', 'basics')}",
        f"icon: {scene.get('icon', 'hexcasting:staff/oak')}",
        f"cursor_item: {scene.get('cursor_item', 'hexcasting:staff/oak')}",
        f"default_stage: {scene.get('default_stage', 'hex_grid')}",
        f"clear_before: {'true' if scene.get('clear_before', True) else 'false'}",
        f"interval: {scene.get('interval', 42)}",
        f"stroke_ticks: {scene.get('stroke_ticks', 14)}",
        "---",
        "",
    ])

    steps = scene.get("steps") or []
    step_texts = texts.get("steps") or []
    last_chapter = ""
    current_stage = scene.get("default_stage", "hex_grid")

    for idx, st in enumerate(steps):
        tx = step_texts[idx] if idx < len(step_texts) else {}
        ch_zh = str(tx.get("chapter_zh") or "").strip()
        ch_en = str(tx.get("chapter_en") or "").strip()
        if ch_zh and ch_zh != last_chapter:
            last_chapter = ch_zh
            lines.append(f"## {ch_zh}" + (f" | {ch_en}" if ch_en and ch_en != ch_zh else ""))

        st_stage = st.get("stage")
        if st_stage and st_stage != current_stage:
            current_stage = st_stage
            lines.append(f"@stage {st_stage}")

        wobj = st.get("world") or st.get("stage_data")
        if isinstance(wobj, dict) and wobj:
            lines.append(f"@world {json.dumps(wobj, ensure_ascii=False)}")

        co = st.get("callout")
        tip_zh = str(tx.get("callout_zh") or "").strip()
        if isinstance(co, dict):
            anchor = str(co.get("anchor") or "canvas")
            if anchor == "stack":
                a_str = f"stack:{co.get('anchor_index', 0)}"
            elif anchor in ("block", "coord") and co.get("anchor_q") is not None and co.get("anchor_r") is not None:
                a_str = f"{anchor}:{co['anchor_q']},{co['anchor_r']}"
            else:
                a_str = anchor
            opts = [f"anchor={a_str}"]
            if co.get("color"):
                opts.append(f"color={co['color']}")
            if co.get("pause"):
                opts.append("pause=true")
            if st.get("type") != "note":
                lines.append("@callout " + " ".join(opts))

        stype = st.get("type", "execute")
        tip_suffix = f"  # {tip_zh}" if tip_zh else ""
        if stype == "note":
            tip_en = str(tx.get("callout_en") or "").strip()
            lines.append(f"@note {tip_zh}" + (f" | {tip_en}" if tip_en and tip_en != tip_zh else ""))
        elif stype == "clear":
            lines.append("@clear")
        elif stype == "push":
            lines.append(f"@push {st.get('push', 'null')}{tip_suffix}")
        elif stype == "peek":
            act = st.get("action", "")
            if isinstance(st.get("indices"), list):
                idx_arg = "indices=" + ",".join(str(x) for x in st["indices"])
            else:
                idx_arg = f"index={st.get('index', 0)}"
            lines.append(f"@peek {act} {idx_arg}".strip() + tip_suffix)
        else:
            act = st.get("action", "")
            if act == "hexcasting:open_paren":
                tok = "{"
            elif act == "hexcasting:close_paren":
                tok = "}"
            elif act == "hexcasting:escape":
                tok = "\\"
            elif act:
                tok = act.split(":", 1)[1] if act.startswith("hexcasting:") else act
            elif st.get("pattern"):
                tok = f"pattern{{{st.get('start_dir', 'NORTH_EAST')},{st['pattern']}}}"
            else:
                tok = "get_caster"
            lines.append(f"{tok}{tip_suffix}")

    cards = scene.get("knowledge_cards") or []
    card_texts = texts.get("cards") or []
    if cards:
        lines.append("")
        for idx, c in enumerate(cards):
            ct = card_texts[idx] if idx < len(card_texts) else {}
            kt = ct.get("title_zh") or f"札记 {idx + 1}"
            kb = ct.get("body_zh") or ""
            iotas = c.get("inline_iotas") or []
            iota_part = f" | iotas: {', '.join(iotas)}" if iotas else ""
            lines.append(f"@card {kt} :: {kb}{iota_part}")

    return "\n".join(lines) + "\n"


def _load_catalog_from_editor() -> list[dict[str, Any]]:
    if not EDITOR_HTML.is_file():
        return []
    m = re.search(r"const HEX_CATALOG = (\[.*?\]);", EDITOR_HTML.read_text("utf-8"))
    if not m:
        return []
    try:
        return json.loads(m.group(1))
    except Exception:
        return []


def main() -> None:
    parser = argparse.ArgumentParser(description="问天 · 分镜脚本编译与导出工具")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_comp = sub.add_parser("compile", help="将 Markdown 分镜文件编译为预览 JSON")
    p_comp.add_argument("file", help="Markdown 分镜文件路径")

    p_exp = sub.add_parser("export", help="将已有场景 JSON 导出为 Markdown 分镜")
    p_exp.add_argument("scene_file", help="scenes/ 下的相对路径或文件名，如 basics/staff_and_stack.json")

    args = parser.parse_args()
    catalog = _load_catalog_from_editor()

    if args.cmd == "compile":
        md = Path(args.file).read_text("utf-8")
        res = parse_storyboard_md(md, catalog)
        print(json.dumps(res, ensure_ascii=False, indent=2))
    elif args.cmd == "export":
        sf = Path(args.scene_file)
        if not sf.is_file():
            sf = SCENES_DIR / args.scene_file
        sc = json.loads(sf.read_text("utf-8"))
        zh = json.loads(LANG_ZH.read_text("utf-8"))
        en = json.loads(LANG_EN.read_text("utf-8"))
        texts = {
            "title": {"zh": zh.get(sc.get("title", ""), ""), "en": en.get(sc.get("title", ""), "")},
            "subtitle": {"zh": zh.get(sc.get("subtitle", ""), ""), "en": en.get(sc.get("subtitle", ""), "")},
            "cards": [
                {
                    "title_zh": zh.get(c.get("title", ""), ""),
                    "body_zh": zh.get(c.get("body", ""), ""),
                }
                for c in (sc.get("knowledge_cards") or [])
            ],
            "steps": [
                {
                    "chapter_zh": zh.get(st.get("chapter", ""), ""),
                    "chapter_en": en.get(st.get("chapter", ""), ""),
                    "callout_zh": zh.get((st.get("callout") or {}).get("text", ""), ""),
                    "callout_en": en.get((st.get("callout") or {}).get("text", ""), ""),
                }
                for st in (sc.get("steps") or [])
            ],
        }
        print(scene_to_storyboard_md(sc, texts, catalog))


if __name__ == "__main__":
    main()
