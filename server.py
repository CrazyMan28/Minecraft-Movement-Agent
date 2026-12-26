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
def walk_to(x: float, z: float, pace: Pace = "walk") -> dict:
    """Turn and travel directly to nearby absolute X/Z on clear, flat ground (32 blocks max).
    Plan short legs around obstacles with status. Poll until idle and verify arrival.
    """
    if not all(math.isfinite(v) and abs(v) <= 30_000_000 for v in (x, z)):
        raise ValueError("Invalid destination")
    return send("walk_to", x=x, z=z, pace=pace)


@mcp.tool()
def plan_wheat_farm() -> dict:
    """Read-only preview for a 5x3 wheat patch ahead in private single-player Survival.
    Stand near the center of a block facing a cardinal direction. Report the footprint
    and required supplies before building. A plan expires after 60 seconds.
    """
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
