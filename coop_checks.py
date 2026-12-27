"""An isolated MCP client verifies a real barrel, hopper and first egg."""
import asyncio
import json
import math
from pathlib import Path
import sys
from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client
from nbtlib import ByteArray, Compound, File, Int, Short


def exercise(directory, process):
    asyncio.run(demo(directory, process))


async def demo(directory, process):
    params = StdioServerParameters(command=sys.executable,
        args=[str(Path("server.py").resolve()), "--profile", str(directory)])
    async with stdio_client(params) as (r, w), ClientSession(r, w) as client:
        await client.initialize()

        async def call(tool="status", **kw):
            result = await asyncio.wait_for(client.call_tool(tool, kw), timeout=60)
            assert not result.isError, result.content
            return json.loads(result.content[0].text)

        async def action(tool, **kw):
            s = await call(tool, **kw)
            while s.get("busy"):
                await asyncio.sleep(.10)
                s = await call()
            assert s.get("status") == "complete", s

        for _ in range(90):
            assert process.poll() is None
            s = await call()
            if s.get("ready") and s.get("ground") and s.get("singleplayer"):
                break
            await asyncio.sleep(1)
        else:
            raise RuntimeError("Lab not ready")
        x, y, z = math.floor(s["x"]), round(s["y"]), math.floor(s["z"])-3
        print("Coop origin", x, y, z, flush=True)
        (directory / "record").touch()
        await action("look", yaw=180, pitch=25)
        await action("walk_to", x=x+.5, z=z+2.85, facing="north")
        spec = dict(x=x, y=y, z=z, filename="example:egg-coop.json")
        for start, count in [(0,2), (0,17)]:
            plan = await call("plan_schematic", **spec, start=start, count=count)
            assert plan.get("count") == count, plan
            print("Start", count, "blocks", flush=True)
            result = await call("build_schematic", plan=plan["plan"])
            print(result, flush=True)
            assert result.get("complete") and result["placed"] + result["skipped"] == count, result
            if count == 17:
                assert result["skipped"] == 2
        occupied = await call("place_block", x=x, y=y, z=z, block="stone_bricks")
        assert occupied.get("error") == "occupied", occupied
        missing = await call("place_block", x=x+2, y=y, z=z, block="diamond_block")
        assert missing.get("error") == "missing hotbar block", missing
        assert "error" in await call("build_schematic", plan=plan["plan"])
        (directory / "stock").touch()
        await action("walk_to", x=x+2.9, z=z+3.65)
        await action("look", yaw=144, pitch=13)
        for _ in range(220):
            if (directory/"collected").exists():
                break
            await asyncio.sleep(.1)
        collected = (directory/"collected").read_text()
        print("Barrel received", collected, flush=True)
        assert "egg" in collected, collected
        # Import an independent Sponge schematic wider than the player's reach.
        folder = directory / "schematics"
        folder.mkdir(exist_ok=True)
        File(dict(Width=Short(8), Length=Short(1), Height=Short(2),
                  Palette=Compound({"minecraft:air": Int(0), "minecraft:stone_bricks": Int(1),
                                    "minecraft:lantern": Int(2)}),
                  BlockData=ByteArray([1]*8+[2]+[0]*6+[2]))).save(folder/"wall.schem", gzipped=True)
        wall = dict(x=x+2, y=y, z=z, filename="wall.schem")
        page = await call("plan_schematic", **wall)
        assert page["count"] == 10
        result = await call("build_schematic", plan=page["plan"], walk=True)
        print("Imported wall", result, flush=True)
        assert result.get("complete") and result["placed"] == 10 and result["walks"] > 0, result
        for i in range(8):
            tile = await call("inspect_block", x=x+2+i, y=y, z=z)
            assert tile["block"] == "minecraft:stone_bricks"
        await action("walk_to", x=x+3.5, z=z+5.5, facing="north")
        await action("look", yaw=185, pitch=20)
        await asyncio.sleep(1)
        (directory / "record").unlink()
        print("Live coop passed", flush=True)
