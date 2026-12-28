"""Local stdio MCP interface. No remote connections or game console commands."""
import argparse
import asyncio
from collections import Counter
import json
import math
from pathlib import Path
import socket
import secrets
import time
import schematics

from typing import Literal

from mcp.server.fastmcp import FastMCP, Image

import photos

mcp = FastMCP("Minecraft Movement Agent", log_level="WARNING")
Pace = Literal["walk", "sneak", "sprint"]
Direction = Literal["forward", "back", "left", "right"]


@mcp.tool()
def minecraft_photo(source: Literal["live", "saved"] = "live", index: int = 0,
                    view: Literal["center", "full", "menu"] = "center") -> Image:
    """Read one Minecraft window image on Windows or an F2 PNG from this profile.
    Saved index 0 is the newest. Center omits most HUD edges. Menu zooms the middle.
    Full may include chat and coordinates. No control inputs or desktop fallback."""
    return Image(data=photos.photo(profile, source, index, view), format="png")


@mcp.tool()
def minecraft_photos() -> list[dict]:
    """List up to twelve recent F2 capture names in this profile, newest first."""
    return [{"index": i, "filename": p.name} for i, p in enumerate(photos.saved(profile))]


def send(action, **params):
    try:
        session = json.loads((profile / "config/movement-agent/session.json").read_text())
        request = json.dumps(dict(action=action, token=session["token"], **params), allow_nan=False)
        with socket.create_connection(("127.0.0.1", int(session["port"])), timeout=3) as client:
            client.sendall((request + "\n").encode())
            return json.loads(client.makefile("rb").readline(8192))
    except (OSError, ValueError, KeyError, TypeError):
        raise RuntimeError("Movement Agent unavailable. Check profile, mod and running client.") from None


@mcp.tool()
def status() -> dict:
    """Inspect position, yaw (0 south, -90 east), pitch, activity and footing.
    The 7x7 map is north up, player at center. Dot means clear, # means avoid.
    """
    return send("status")


@mcp.tool()
def look(yaw: float, pitch: float) -> dict:
    """Ease to absolute angles in degrees. Positive pitch looks down. Poll status until idle."""
    if not (-360 <= yaw <= 360 and -90 <= pitch <= 90):
        raise ValueError("Expected yaw ±360 and pitch ±90")
    return send("look", yaw=yaw, pitch=pitch)


@mcp.tool()
def move(direction: Direction, blocks: float, pace: Pace = "walk") -> dict:
    """Move 0.2 to 32 blocks relative to current facing, keeping aim. Sprint only forward.
    Check footing first. Poll status until idle. No jumping or block interaction.
    """
    if not 0.2 <= blocks <= 32 or (pace == "sprint" and direction != "forward"):
        raise ValueError("Use 0.2–32 blocks and sprint only forward")
    return send("move", direction=direction, blocks=blocks, pace=pace)


@mcp.tool()
def walk_to(x: float, z: float, pace: Pace = "walk",
            facing: Literal["north", "south", "east", "west"] | None = None) -> dict:
    """Turn and travel directly to nearby absolute X/Z on clear, flat ground (32 blocks max).
    For a work site, specify facing to look toward the next row while walking.
    Between adjacent plots walk five blocks sideways with the same facing, skip a separate look.
    Plan short legs around obstacles with status. Poll until idle and verify arrival.
    """
    if not all(math.isfinite(v) and abs(v) <= 30_000_000 for v in (x, z)):
        raise ValueError("Invalid destination")
    return send("walk_to", x=x, z=z, pace=pace, facing=facing)


@mcp.tool()
def walk_route(points: list[tuple[float, float]]) -> dict:
    """Walk a continuous route of 2–10 absolute [x,z] points on clear flat ground.
    Turns begin before intermediate points. Leave a block of clearance at bends.
    Each leg is 1–32 blocks, 64 total. Stop and verify results with status."""
    if not 2 <= len(points) <= 10 or not all(
        math.isfinite(v) and abs(v) <= 30_000_000 for point in points for v in point
    ):
        raise ValueError("Supply 2–10 finite X/Z pairs")
    return send("route", points=points, pace="walk")


@mcp.tool()
def approach_block(x: int, y: int, z: int, distance: float = 2.4) -> dict:
    """Approach a visible block along a clear level path. Ease the gaze onto its top
    and stop 1.5 to 4 blocks away horizontally. Does not change any blocks."""
    if not 1.5 <= distance <= 4:
        raise ValueError("Stand-off distance must be 1.5 to 4 blocks")
    return send("approach", x=x, y=y, z=z, blocks=distance, pace="walk")


@mcp.tool()
def plan_wheat_farm(resume: bool = False, x: int | None = None, y: int | None = None,
                    z: int | None = None, facing: Literal["north", "south", "east", "west"] | None = None) -> dict:
    """Read-only preview for a 5x3 wheat patch ahead in a building-enabled Survival Overworld.
    Stand near the center of a block facing a cardinal direction. Report the footprint
    and required supplies before building. A plan expires after 60 seconds. For
    resume, use the original water block X/Y/Z and facing from the last preview.
    Stand on the same clear strip beside the plot. Existing wheat will be preserved.
    """
    if resume:
        if None in (x, y, z, facing):
            raise ValueError("Resume needs the original water coordinates and facing")
        return send("farm_plan", resume=True, x=x, y=y, z=z, facing=facing)
    return send("farm_plan")


@mcp.tool()
def build_wheat_farm(plan: str) -> dict:
    """Build only a requested wheat farm using the latest preview's plan ID.
    Digs one block, pours water, tills and plants 14 crops using the hotbar.
    Poll status until idle. A stop leaves any completed work in place.
    """
    return send("farm_build", plan=plan)


plans = {}
generation = 0
running = False


@mcp.tool()
def inspect_block(x: int, y: int, z: int) -> dict:
    """Read a loaded block within 64 blocks and hotbar blocks in the connected world."""
    return send("inspect", x=x, y=y, z=z)


def _site_action(action: str, x: int, y: int, z: int) -> dict:
    seen = inspect_block(x, y, z)
    if "session" not in seen:
        return seen
    return send(action, x=x, y=y, z=z, session=seen["session"])


@mcp.tool()
def dropped_items(item: str, radius: int = 12) -> dict:
    """Count loose items of one type within 1–32 blocks of the player.
    Only includes drops tracked by the client. Reports up to 96 stack positions
    as [x, y, z, count]. Items in inventories and hoppers are excluded.
    """
    if not 1 <= radius <= 32 or not item or len(item) > 128:
        raise ValueError("Expected a short item ID and radius from 1 to 32")
    return send("drops", block=item if ":" in item else "minecraft:"+item, blocks=radius)


@mcp.tool()
def inventory_supplies() -> dict:
    """Read item IDs, counts and zero-based slots for the hotbar and main inventory."""
    return send("supplies")


@mcp.tool()
def equip_stack(source: int, hotbar: int, item: str) -> dict:
    """Swap inventory 9..35 with hotbar 0..8 after matching the named stack. Recheck afterward."""
    if not 9 <= source < 36 or not 0 <= hotbar < 9:
        raise ValueError("invalid swap")
    seen = inventory_supplies()
    if "session" not in seen:
        return seen
    return send("equip", x=source, y=hotbar, block=item if ":" in item else "minecraft:"+item,
                session=seen["session"])


@mcp.tool()
def open_barrel(x: int, y: int, z: int) -> dict:
    """Right-click a visible barrel. Read the resulting menu with minecraft_photo."""
    return _site_action("open_barrel", x, y, z)


@mcp.tool()
def remove_block(x: int, y: int, z: int, expected: str) -> dict:
    """Break one matching visible block with a suitable hotbar tool. Empty barrels first.
    Check nearby fluids and gravity blocks, permissions and support before removal.
    """
    seen = inspect_block(x, y, z)
    if "session" not in seen:
        return seen
    key = expected if ":" in expected else "minecraft:"+expected
    if seen.get("block") != key or seen.get("air"):
        return {"error": "unexpected target"}
    return send("remove", x=x, y=y, z=z, block=key, session=seen["session"])


@mcp.tool()
def step_to(x: int, y: int, z: int) -> dict:
    """Climb one or descend one or two blocks to adjacent clear feet coordinates. Poll status until idle."""
    return _site_action("step", x, y, z)


@mcp.tool()
def pour_water(x: int, y: int, z: int) -> dict:
    """Empty one hotbar water bucket into an air cell. Check containment first. Poll status."""
    return _site_action("water", x, y, z)


@mcp.tool()
def recover_dirt(x: int, y: int, z: int) -> dict:
    """Break one specified exposed temporary dirt block. Verify its identity before calling."""
    return _site_action("recover_dirt", x, y, z)


@mcp.tool()
def place_block(x: int, y: int, z: int, block: str, face: str | None = None) -> dict:
    """Place one hotbar block into air using a visible supporting face. Poll status until idle.
    For example a hopper facing north clicks the south face of its northern support.
    Use a block ID with optional properties, such as hopper[facing=north]."""
    step = schematics.normalize([[0, 0, 0, block, face]])[0]
    seen = inspect_block(x, y, z)
    if "session" not in seen:
        return seen
    return send("place", x=x, y=y, z=z, block=step.block, face=face, session=seen["session"])


@mcp.tool()
def plan_schematic(x: int, y: int, z: int, filename: str | None = None,
                   blocks: list[list[int | str]] | None = None, start: int = 0,
                   count: int = 64) -> dict:
    """Preview a page at an absolute origin. Provide a profile schematics filename (.schem,
    .litematic, .nbt or .json), example:egg-coop.json, OR ordered [dx,dy,dz,block,optional face]
    rows. Ignores air, entities and block entity data. Check the site, orientation and materials.
    Stand three blocks south of the coop origin at foot height. Provide livestock separately.
    Re-preview the same page after interruption. Existing matching blocks are skipped."""
    if (filename is None) == (blocks is None) or start < 0 or not 1 <= count <= 128:
        raise ValueError("Choose one source and a page size of 1 to 128")
    if filename is None:
        steps = schematics.normalize(blocks)
    elif filename == "example:egg-coop.json":
        steps = schematics.load(Path(__file__).parent / "examples", "egg-coop.json")
    else:
        steps = schematics.load(profile / "schematics", filename)
    page = steps[start:start+count]
    if not page:
        raise ValueError("Page out of bounds")
    coords = [(x+a, y+b, z+c) for a, b, c in (s.xyz for s in page)]
    seen = inspect_block(*coords[0])
    if "session" not in seen:
        return seen
    now = time.monotonic()
    for key in list(plans):
        if plans[key][0] < now:
            del plans[key]
    if len(plans) >= 32:
        del plans[next(iter(plans))]
    token = secrets.token_hex(12)
    plans[token] = (now+300, seen["session"], list(zip(coords, page)))
    return dict(plan=token, start=start, total=len(steps), count=len(page),
                next=start+len(page) if start+len(page)<len(steps) else None,
                minimum=list(map(min, zip(*coords))), maximum=list(map(max, zip(*coords))),
                materials=dict(Counter(s.name for s in page)), hotbar=seen["hotbar"],
                layout=[[*pos, s.block, s.face] for pos, s in zip(coords, page)])


@mcp.tool()
async def build_schematic(plan: str, walk: bool = False) -> dict:
    """Build a previewed page with normal placement and verification. On clear level
    ground set walk=True to change stance automatically (up to eight blocks per move).
    Leaves existing work in place. On reach or angle errors use walk_to on clear ground,
    refill the hotbar if needed, then preview and retry the same page. Never breaks blocks."""
    global running
    if running:
        return {"error": "build in progress"}
    entry = plans.pop(plan, None)
    if not entry or entry[0] < time.monotonic():
        return {"error": "preview again"}
    _, session, page = entry
    progress = dict(placed=0, skipped=0, walks=0)
    epoch = generation
    running = True
    try:
        for pos, step in page:
            x, y, z = pos
            problem = dict(at=pos, block=step.block)
            if epoch != generation:
                return dict(**progress, **problem, error="stopped")
            result = send("place", x=x, y=y, z=z, block=step.block, face=step.face, session=session)
            if walk and result.get("stance"):
                stance = result["stance"]
                moved = send("walk_to", pace="walk", session=session, **stance)
                while moved.get("busy"):
                    await asyncio.sleep(.07)
                    if epoch != generation:
                        return dict(**progress, **problem, error="stopped")
                    moved = send("status")
                if moved.get("status") != "complete":
                    return dict(**progress, **problem, error=moved.get("status", "walk interrupted"))
                progress["walks"] += 1
                result = send("place", x=x, y=y, z=z, block=step.block, face=step.face, session=session)
            if result.get("status") == "already placed":
                progress["skipped"] += 1
                await asyncio.sleep(0)
                continue
            if not result.get("busy"):
                return dict(**progress, **problem, error=result.get("error", "not ready"),
                            stance=result.get("stance"))
            while result.get("busy"):
                await asyncio.sleep(.07)
                if epoch != generation:
                    return dict(**progress, **problem, error="stopped")
                result = send("status")
            if result.get("status") != "complete":
                return dict(**progress, **problem, error=result.get("status", "interrupted"))
            progress["placed"] += 1
        return dict(**progress, complete=True)
    finally:
        running = False


@mcp.tool()
def stop() -> dict:
    """Cancel movement and turning immediately. Vanilla momentum still applies."""
    global generation
    generation += 1
    return send("stop")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--profile", type=Path, required=True)
    profile = parser.parse_args().profile.resolve()
    mcp.run(transport="stdio")
