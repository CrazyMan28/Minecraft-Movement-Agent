import asyncio
import json
import sys
import time
from pathlib import Path
from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client


def exercise(directory, process):
    asyncio.run(check(directory, process))


async def check(directory, process):
    params = StdioServerParameters(command=sys.executable,
        args=[str(Path("server.py").resolve()), "--profile", str(directory)])
    async with stdio_client(params) as (read, write), ClientSession(read, write) as client:
        await client.initialize()
        print([t.name for t in (await client.list_tools()).tools])

        async def call(tool="status", **args):
            result = await client.call_tool(tool, args)
            assert not result.isError, result.content
            return json.loads(result.content[0].text)

        for _ in range(180):
            assert process.poll() is None, process.returncode
            state = await call()
            if state.get("ground") and state.get("view") == "THIRD_PERSON_BACK":
                break
            await asyncio.sleep(1)
        assert state["ready"] and state["singleplayer"], state
        print(state, flush=True)
        (directory / "record").touch()
        start = time.monotonic()
        samples = []
        with (directory / "trace.jsonl").open("w") as trace:
            async def leg(tool, **args):
                print(tool, args, flush=True)
                state = await call(tool, **args)
                assert state.get("busy"), state
                while state.get("busy"):
                    await asyncio.sleep(.05)
                    state = await call()
                    samples.append(state)
                    print(json.dumps(dict(t=time.monotonic()-start, **state)), file=trace, flush=True)
                print(state, flush=True)
                assert state.get("status") == "complete", state
                return state

            x, z = state["x"], state["z"]
            await leg("look", yaw=0, pitch=32)
            pos = await leg("move", direction="forward", blocks=5)
            assert abs(pos["z"] - z - 5) < .3
            await leg("move", direction="right", blocks=1.5, pace="sneak")
            pos = await leg("walk_to", x=x+6, z=z+8)
            assert 1 < pos["turnRemainingAtFirstStep"] <= 19, "Turn and gait should overlap"
            await leg("walk_to", x=x, z=z, pace="sprint")
            assert any(s["sprinting"] for s in samples)
            assert any(s["sneaking"] for s in samples)
            await leg("look", yaw=0, pitch=24)
            await call("move", direction="forward", blocks=10)
            await asyncio.sleep(.45)
            assert (await call())["busy"]
            assert "error" in await call("look", yaw=0, pitch=0)
            assert (await call("stop"))["status"] == "stopped"
            await asyncio.sleep(.8)
            assert (await call())["speed"] < .01
            assert (await call("move", direction="forward", blocks=15))["busy"]
            for _ in range(100):
                await asyncio.sleep(.1)
                result = await call()
                if not result["busy"]:
                    break
            assert result["status"] == "unsafe footing or obstruction", result
            assert result["ground"] and 9 < result["z"] - z < 11.6, result
            print("Stopped before trench", result["z"] - z)
            (directory / "record").unlink()
            await asyncio.sleep(3)
            print("Live checks passed")
