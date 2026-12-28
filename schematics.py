"""Read block layouts only. No commands, inventories, entities or world writes."""
from dataclasses import dataclass
import gzip
import io
import json
import math
from pathlib import Path
import re

import nbtlib

MAX_BYTES = 8 * 1024 * 1024
MAX_CELLS = 1_000_000
MAX_BLOCKS = 32768
FACES = ("up", "down", "north", "east", "south", "west")


@dataclass(frozen=True)
class Step:
    xyz: tuple[int, int, int]
    block: str
    face: str | None

    @property
    def name(self):
        return self.block.split("[")[0]

def normalize(rows):
    cells = {}
    for row in rows:
        if len(row) not in (4, 5):
            raise ValueError("Expected [x,y,z,block,optional face]")
        x, y, z, spec = row[:4]
        face = row[4] if len(row) == 5 else None
        if face is not None and face not in FACES:
            raise ValueError("Invalid support face")
        if not all(type(n) is int and abs(n) <= 32768 for n in (x, y, z)):
            raise ValueError("Invalid relative coordinate")
        if not isinstance(spec, str) or len(spec) > 384 or not re.fullmatch(
                r"(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+(?:\[[a-z0-9_]+=[a-z0-9_-]+(?:,[a-z0-9_]+=[a-z0-9_-]+)*\])?", spec):
            raise ValueError("Invalid block state")
        if ":" not in spec:
            spec = "minecraft:" + spec
        if spec in {"minecraft:air", "minecraft:cave_air", "minecraft:void_air", "minecraft:structure_void"}:
            continue
        step = Step((x, y, z), spec, face)
        if cells.setdefault(step.xyz, step) != step:
            raise ValueError("Conflicting blocks at one coordinate")
        if len(cells) > MAX_BLOCKS:
            raise ValueError("Split the build into smaller pieces")
    if not cells:
        raise ValueError("Empty layout")
    return list(cells.values())


def state(entry):
    fields = entry.get("Properties", {})
    props = ",".join(f"{k}={v}" for k, v in fields.items())
    return str(entry["Name"]) + (f"[{props}]" if props else "")


def varints(data):
    number = shift = 0
    for value in data:
        n = int(value) & 255
        number |= (n & 127) << shift
        if n < 128:
            yield number
            number = shift = 0
        else:
            shift += 7
            if shift >= 35:
                raise ValueError("Invalid palette index")
    if shift:
        raise ValueError("Truncated palette index")


def unpack(region, bits, total):
    data = region["BlockStates"]
    mask = (1 << bits) - 1
    if len(data) != (total * bits + 63) // 64:
        raise ValueError("Incorrect packed block count")
    for i in range(total):
        j, offset = divmod(i * bits, 64)
        value = (int(data[j]) & ((1 << 64) - 1)) >> offset
        if offset + bits > 64:
            value |= int(data[j+1]) << (64-offset)
        yield value & mask


def grid(start, size, palette, indices):
    width, height, length = size
    total = math.prod(size)
    if min(size) < 1 or total > MAX_CELLS:
        raise ValueError("Invalid region size")
    count = 0
    for i, key in enumerate(indices):
        if i >= total or key not in palette:
            raise ValueError("Invalid block data")
        count += 1
        yield (start[0]+i%width, start[1]+i//(width*length), start[2]+(i//width)%length, palette[key])
    if count != total:
        raise ValueError("Truncated block data")


def nbt_rows(root):
    if "Regions" in root:  # Litematica, retain relative region offsets and negative sizes.
        budget = MAX_CELLS
        for region in root["Regions"].values():
            dims = [int(region["Size"][k]) for k in "xyz"]
            start = [int(region["Position"][k]) + min(0, n+1) for k, n in zip("xyz", dims)]
            size = list(map(abs, dims))
            total = math.prod(size)
            budget -= total
            if budget < 0:
                raise ValueError("Too many cells")
            palette = dict(enumerate(map(state, region["BlockStatePalette"])))
            bits = max(2, (len(palette)-1).bit_length())
            yield from grid(start, size, palette, unpack(region, bits, total))
    elif "blocks" in root:  # Java structure template
        palette = list(map(state, root["palette"]))
        for cell in root["blocks"]:
            index = int(cell["state"])
            if not 0 <= index < len(palette):
                raise ValueError("Invalid palette index")
            yield (*map(int, cell["pos"]), palette[index])
    else:  # Sponge v2/v3
        doc = root.get("Schematic", root)
        size = [int(doc[k]) for k in ("Width", "Height", "Length")]
        section = doc.get("Blocks", doc)
        palette = {int(v): k for k, v in section["Palette"].items()}
        yield from grid((0,0,0), size, palette, varints(section.get("Data", doc.get("BlockData"))))


def load(folder: Path, filename: str):
    # Resolve strictly before opening. Never follow a link outside the schematic folder.
    base = folder.resolve(strict=True)
    path = (base / filename).resolve(strict=True)
    if (not path.is_relative_to(base) or not path.is_file() or path.stat().st_size > MAX_BYTES
            or path.suffix.lower() not in (".json", ".schem", ".litematic", ".nbt")):
        raise ValueError("Choose a supported file inside the schematic folder")
    with path.open("rb") as stream:
        raw = stream.read(MAX_BYTES+1)
    if raw.startswith(b"\x1f\x8b"):
        with gzip.GzipFile(fileobj=io.BytesIO(raw)) as stream:
            raw = stream.read(MAX_BYTES+1)
    if len(raw) > MAX_BYTES:
        raise ValueError("Schematic too large")
    if path.suffix.lower() == ".json":
        return normalize(json.loads(raw))
    root = nbtlib.File.parse(io.BytesIO(raw))
    return sorted(normalize(nbt_rows(root)), key=lambda step: step.xyz[1])
