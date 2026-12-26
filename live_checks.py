import asyncio
import json
import math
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

        view = "FIRST_PERSON" if (directory / "first-person").exists() else "THIRD_PERSON_BACK"
        for _ in range(180):
            assert process.poll() is None, process.returncode
            state = await call()
            if state.get("ground") and state.get("view") == view:
                break
            await asyncio.sleep(1)
        assert state["ready"] and state["singleplayer"], state
        print(state, flush=True)
        (directory / "record").touch()
        start = time.monotonic()
        samples = []

        async def leg(tool, **args):
            print(tool, flush=True)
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

        with (directory / "trace.jsonl").open("w") as trace:
            plots = 3 if (directory / "farm-only").exists() else 1
            if plots == 1:
                await movement_checks(leg, state, samples, call)
            for i in range(plots):
                if i:
                    await leg("walk_to", x=state["x"] + i * 5, z=state["z"])
                await leg("look", yaw=180, pitch=32)
                preview = await call("plan_wheat_farm")
                print("Farm preflight", preview.get("possible"), preview.get("reason", ""), flush=True)
                assert preview.get("possible"), preview
                assert "error" in await call("build_wheat_farm", plan="invalid")
                if i == 0:
                    preview = await interrupted_build(call, preview)
                before = time.monotonic()
                await leg("build_wheat_farm", plan=preview["plan"])
                print("Farm build seconds", round(time.monotonic() - before, 2))
                assert "error" in await call("build_wheat_farm", plan=preview["plan"])
            (directory / "verify-farm").touch()
            for _ in range(50):
                if (directory / "farm-passed").exists():
                    break
                await asyncio.sleep(.1)
            assert (directory / "farm-passed").exists(), "Server did not confirm farm"
            assert not (await call("plan_wheat_farm"))["possible"]
            print("Server verified", 14 * plots, "wheat plants and", plots, "water sources")
            if plots > 1:
                await leg("walk_to", x=state["x"] + 5, z=state["z"] + 4)
            await leg("look", yaw=180, pitch=35)
            await asyncio.sleep(1)
            (directory / "record").unlink()
            await asyncio.sleep(3)
            print("Live checks passed")


async def interrupted_build(call, preview):
    assert (await call("build_wheat_farm", plan=preview["plan"]))["busy"]
    for _ in range(150):
        sample = await call()
        assert sample.get("busy"), sample
        if sample["status"].startswith("PLANT ") and int(sample["status"].split()[1].split("/")[0]) >= 20:
            break
        await asyncio.sleep(.04)
    assert (await call("stop"))["status"] == "stopped"
    await asyncio.sleep(.65)
    x, y, z = map(int, preview["water"].split(","))
    plan = await call("plan_wheat_farm", resume=True, x=x, y=y, z=z, facing=preview["facing"])
    assert plan.get("possible"), plan
    todo = plan["changes"]
    assert todo["dig"] == todo["water"] == todo["till"] == 0 and 0 < todo["plant"] < 14
    print("Resuming after stop", todo)
    return plan


async def movement_checks(leg, state, samples, call):
    x, z = state["x"], state["z"]
    await leg("look", yaw=179, pitch=-23)
    start = len(samples)
    pos = await leg("look", yaw=-179, pitch=17)
    assert all(abs(s["yaw"]) > 178 for s in samples[start:])
    assert abs(pos["pitch"] - 17) < .12
    pos = await leg("move", direction="back", blocks=.6)
    assert .38 < pos["z"] - z < .8
    pos = await leg("approach_block", x=math.floor(x)+3, y=int(state["y"])-1,
                    z=math.floor(z)+5, distance=2.25)
    assert abs(math.hypot(pos["x"]-x-3, pos["z"]-z-5)-2.25) < .2
    assert 32 < pos["pitch"] < 41
    start = len(samples)
    pos = await leg("walk_route", points=[[x+5,z+4],[x+5,z+7],[x,z+7],[x,z]])
    assert math.hypot(pos["x"]-x, pos["z"]-z) < .22
    route = samples[start:]
    for i in (2, 3, 4):
        first = next(s for s in route if s.get("waypoint") == i)
        assert first["speed"] > .025, first
    await leg("look", yaw=0, pitch=32)
    pos = await leg("move", direction="forward", blocks=5)
    assert abs(pos["z"] - z - 5) < .3
    await leg("move", direction="right", blocks=1.5, pace="sneak")
    pos = await leg("walk_to", x=x+6, z=z+8)
    assert 0 < pos["turnRemainingAtFirstStep"] <= 19, "Turn and gait should overlap"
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
    await leg("walk_to", x=x, z=math.floor(result["z"]) - .5)
