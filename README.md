# Minecraft Movement Agent

Direct your own Java Edition player through Codex while laying out farm rows. The Fabric client mod reads local requests from a Python MCP server. Codex interprets your instructions, checks the ground, chooses short moves and checks where you landed.

**Minecraft 26.3 · Fabric Loader 0.20.1 · Java 25 · Python 3.12 · MIT**

## Play

1. Download `movement-agent.jar` and the matching source archive from [development releases](https://github.com/CrazyMan28/Minecraft-Movement-Agent/releases). Put one copy of the JAR in your profile's `mods` directory. Restart that profile.
2. Unpack the source in a location you trust. From that folder, install the server and register the absolute paths. Point `--profile` at the directory containing `mods` and `config`. In PowerShell, for example, adjust the profile name as needed.

   ```powershell
   python -m venv .venv
   .\.venv\Scripts\python.exe -m pip install -r requirements.txt
   codex mcp add minecraft-movement -- "$PWD\.venv\Scripts\python.exe" "$PWD\server.py" --profile "$env:APPDATA\ModrinthApp\profiles\Fabric 26.3"
   codex mcp get minecraft-movement
   ```

3. Start a fresh Codex session and join a single-player world. Stand on a flat, clear path. Close menus. If switching to Codex pauses Minecraft, F3+P toggles pause on lost focus. Switch it back when finished. F5 lets you watch in third person.
4. Ask Codex in chat. There is no in-game command or chat listener.

> Use minecraft-movement to check my surroundings. Face south and look down 32 degrees. Walk five blocks along the row, then sneak one block right while keeping my aim. Check each result and stop if blocked.

> Walk to the center of block X 12 Z 8 if the path is clear. Report my final position.

> Stop moving now.

> Preview a wheat farm in front of me. If the area is clear and I have the supplies, build it and tell me when it's planted.

**Take over immediately** with a movement key, a deliberate mouse turn or the pause menu. A message to Codex takes time to arrive. Releasing movement input still leaves a little momentum.

## Movement and limits

The mod supplies vanilla keyboard input for each tick and lets Minecraft handle friction, acceleration, head movement and limb animation. Turns follow an eased shortest arc. On longer walks the first step overlaps the end of the turn. Relative steps preserve aim for work beside a row. Sprinting starts after a few strides.

| Tool | Behavior |
| --- | --- |
| `status()` | Position, yaw, pitch, motion, perspective and a 7×7 footing map. North is up, the player is at the center. A dot means full support with two air blocks above. Avoid #. |
| `look(yaw, pitch)` | Absolute degrees. South is 0, east −90, west 90 and north ±180. Positive pitch looks down. |
| `move(direction, blocks, pace)` | Forward, back, left or right relative to facing. Use 0.2–32 blocks and walk, sneak or sprint. Sprint forward only. |
| `walk_to(x, z, pace)` | Turn and travel directly on level ground. Use block centers such as 12.5 and 8.5. |
| `stop()` | Abort the current action. |
| `plan_wheat_farm()` | Inspect a 5×3 site and hotbar without changing either. Returns the corners, water position and a one-use plan ID. |
| `build_wheat_farm(plan)` | Use the preview within 60 seconds. Changes the terrain and consumes supplies. |

Wait for `busy` to clear and check `status` and actual position after each leg. Commands never queue behind a move. Use short legs and reassess before turning a corner. The agent checks the path ahead for missing floor, magma and obstructions. It can still encounter moving hazards, ice, lag or knockback. Keep away from dangerous edges. It avoids crops, slabs and tilled soil. It cannot jump, bridge, build arbitrary structures or plan a complete route around obstacles.

## Wheat farm

Only available in a private Survival Overworld, even when multiplayer movement is enabled. Stand still near the center of a block facing the plot. The nearest row starts one block ahead. Each row extends two blocks to either side. Use flat, open, well-lit grass blocks or dirt, with dirt under the center. Put an iron shovel, a water bucket, an iron hoe and at least 14 wheat seeds in one stack on the hotbar. Leave spare tool durability.

The agent selects tools, aims at each target and checks the actual hit before using it. It digs the center, pours the water, tills the surrounding blocks and plants from the back row toward the player. It verifies the result after each action. A stop or obstruction leaves partial work in place. The agent restores the original hotbar selection unless you changed it. To extend the farm, walk six blocks sideways along the clear path and repeat with fresh supplies. Crops grow normally and need manual harvesting.

## Server rules and privacy

Designed for single-player. **You must obey the rules of every server you join. If you use this mod on a multiplayer server and get banned, that is your responsibility, not the creators'.** Check whether automation is allowed before joining. Multiplayer control is disabled by default. Only where permitted, create an empty `config/movement-agent/allow-multiplayer` file in the profile and restart. Remove it and restart to disable. The setting applies to all remote servers in that profile.

The mod listens on IPv4 loopback with a random port and a per-launch token in `config/movement-agent/session.json`. Keep that file private. Anyone with access to the token on the same computer can issue commands. Only connect trusted clients. Codex receives position, pose and nearby footing when you use the tools. The release JAR contains no test-world creator or screenshot recorder. To disconnect, run `codex mcp remove minecraft-movement` and remove the JAR with the game closed.

## Development

With JDK 25 on PATH and Python dependencies installed, run the commands below from the repository root. The build downloads checksum-verified libraries and the official client to a local cache. Only the mod is packaged.

```sh
python build.py
javac -d build tests/MotionTest.java src/movement/Motion.java
java -ea -cp build MotionTest
python live.py
```

The live test launches a separate, muted Fabric client with a local test identity. It creates a new flat world under a unique `build/lab-*` directory, plants rows, opens a trench and uses the real stdio MCP protocol. Expect offline account warnings. Inspect `trace.jsonl`, `frame*.png` and `client.log` locally. Never publish lab directories. For private compatibility testing, set `TEST_MODS` to a trusted directory of JARs and optionally `MC_ASSETS` to the launcher's assets directory. No existing saves, account tokens or profile settings are required.

GitHub-hosted jobs build and test pull requests and main pushes. Every successful main build, including a merged PR, creates a uniquely tagged development prerelease with the JAR and SHA-256 checksum. The graphics test runs independently. Check its result before installing. Only the release job can write repository contents. For a private runner, run the same commands in a trusted private project on a reviewed commit. Never route untrusted public pull requests to that machine.

An independent community project, unaffiliated with Mojang or Microsoft.

The optional [private compatibility workflow](.github/workflows/private-live.yml) accepts calls from a manually dispatched workflow on a protected branch in a private repository. Pin the reusable workflow to a reviewed SHA, pass that SHA as `commit` and supply an existing private Linux runner label as `runner_label`. The runner needs JDK 25, Python 3.12 with venv, Xvfb and OpenGL. The job uploads no artifacts and does not register runners. It stays inactive for this public repository's pushes and pull requests.
