"""Run an isolated client with an offline test identity and a fresh save."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import time

from build import BUILD, MOD, FIXTURE, classpath, pack


def launch():
    cp = classpath()
    if "MC_ASSETS" in os.environ:
        assets = Path(os.environ["MC_ASSETS"]).resolve()
    else:
        from dependencies import get_assets
        assets = get_assets()
    pack(Path("tests/fixture"), FIXTURE, cp, "1.0.0")
    directory = Path(tempfile.mkdtemp(prefix="lab-", dir=BUILD))
    mods = directory / "mods"
    mods.mkdir()
    if "TEST_MODS" in os.environ:
        for jar in Path(os.environ["TEST_MODS"]).glob("*.jar"):
            if not jar.name.startswith("movement-agent"):
                shutil.copy(jar, mods)
    shutil.copy(FIXTURE, mods)
    shutil.copy(MOD, mods)
    (directory / ".fresh-movement-test").touch()
    if os.getenv("AUTO_FARM"):
        (directory / "coop").touch()
    if os.getenv("FARM_ONLY"):
        (directory / "farm-only").touch()
        if os.environ["FARM_ONLY"] in ("east", "south", "west"):
            (directory / os.environ["FARM_ONLY"]).touch()
    if os.getenv("LAB_FIRST_PERSON"):
        (directory / "first-person").touch()
    (directory / "options.txt").write_text("""version:5023
onboardAccessibility:false
tutorialStep:none
renderDistance:5
graphicsPreset:"custom"
simulationDistance:5
maxFps:60
pauseOnLostFocus:false
soundCategory_master:0.0
enableVsync:false
preferredGraphicsBackend:"opengl"
""")
    print("Lab", directory, flush=True)
    cmd = [os.environ.get("JAVA", "java"), "-Xmx3G", "-XX:StackShadowPages=32", "-XX:+PerfDisableSharedMem", "--enable-native-access=ALL-UNNAMED",
           "--add-exports", "java.base/jdk.internal.misc=ALL-UNNAMED",
           "-XX:+UnlockDiagnosticVMOptions", "-XX:-UseBASE64Intrinsics",
           "-DFabricMcEmu= net.minecraft.client.main.Main ", "-cp", cp,
           "net.fabricmc.loader.impl.launch.knot.KnotClient", "--username", "MovementLab",
           "--accessToken", "0", "--version", "26.3", "--gameDir", str(directory),
           "--assetsDir", str(assets), "--assetIndex", "34", "--width", "854", "--height", "480"]
    if os.getenv("LAB_HIDDEN"):
        cmd.insert(1, "-Dmovement.lab.hidden=true")
    with (directory / "client.log").open("w") as log:
        process = subprocess.Popen(cmd, cwd=directory, stdout=log, stderr=subprocess.STDOUT)
    return directory, process


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument("--demo", action="store_true", help="Build the automatic coop in a new visible world and leave it open")
    demo = parser.parse_args().demo
    if demo:
        os.environ["AUTO_FARM"] = "1"
        os.environ.pop("LAB_HIDDEN", None)
    directory, process = launch()
    leave_open = False
    try:
        deadline = time.monotonic() + 240
        while not (directory / "saves/MovementLab/session.lock").exists():
            log = (directory / "client.log").read_text(errors="replace")
            if all("Failed to create backend " + api in log for api in ("Vulkan", "OpenGL")):
                process.kill()
                raise RuntimeError("No supported graphics backend")
            if process.poll() is not None or time.monotonic() > deadline:
                raise RuntimeError("Client did not start a movement session, exit code %s" % process.poll())
            time.sleep(1)
        time.sleep(8)
        if os.getenv("AUTO_FARM"):
            from coop_checks import exercise
        else:
            from live_checks import exercise
        exercise(directory, process)
        if demo:
            (directory / "demo-complete").touch()
            leave_open = True
    except Exception:
        print((directory / "client.log").read_text(errors="replace")[-4500:])
        raise
    finally:
        if not leave_open:
            (directory / "finish").touch()
            try:
                code = process.wait(timeout=45)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
                raise RuntimeError("Client did not shut down") from None
    if leave_open:
        print("Demo complete. The client is available for manual testing.")
        raise SystemExit(0)
    if code:
        raise RuntimeError(f"Client exited with {code}")
    assert len(list(directory.glob("frame*.png"))) >= 3, "No usable third-person captures"
    print("Client shut down cleanly")
