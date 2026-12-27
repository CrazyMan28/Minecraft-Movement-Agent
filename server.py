"""Local stdio MCP interface. No remote connections or game console commands."""
import argparse
import json
import math
from pathlib import Path
import socket

from typing import Literal

from mcp.server.fastmcp import FastMCP

mcp = FastMCP("Minecraft Movement Agent", log_level="WARNING")
Pace = Literal["walk", "sneak", "sprint"]
Direction = Literal["forward", "back", "left", "right"]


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
    """Read-only preview for a 5x3 wheat patch ahead in private single-player Survival.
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


@mcp.tool()
def stop() -> dict:
    """Cancel movement and turning immediately. Vanilla momentum still applies."""
    return send("stop")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--profile", type=Path, required=True)
    profile = parser.parse_args().profile.resolve()
    mcp.run(transport="stdio")
