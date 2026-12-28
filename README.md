# Minecraft Movement Agent

Direct your Java Edition player through Codex while building structures and farms. The Fabric client mod reads local requests from a Python MCP server. Codex can inspect individual blocks, follow a schematic, walk to the next work area and resume unfinished construction.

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

3. Start a fresh Codex session and join your world. **MCP controls are available on every server by default.** Read [server rules and privacy](#server-rules-and-privacy) first. Stand on a flat, clear path. Close menus. If switching to Codex pauses Minecraft, F3+P toggles pause on lost focus. Switch it back when finished. F5 lets you watch in third person.
4. Ask Codex in chat. There is no in-game command or chat listener.

> Use minecraft-movement to check my surroundings. Face south and look down 32 degrees. Walk five blocks along the row, then sneak one block right while keeping my aim. Check each result and stop if blocked.

> Walk to the center of block X 12 Z 8 if the path is clear. Report my final position.

> Stop moving now.

> Preview a wheat farm in front of me. If the area is clear and I have the supplies, build it and tell me when it's planted.

**Take over immediately** with a movement key, a deliberate mouse turn or the pause menu. A message to Codex takes time to arrive. Releasing movement input still leaves a little momentum.

## Viewing Minecraft

> Show me the two newest F2 screenshots in this profile and compare the room from each end. Keep the coordinates private.

Use `minecraft_photos()` to list the latest 12 F2 filenames, newest first. Request `minecraft_photo(source="saved", index=0, view="full")` for the latest screenshot. Indexes shift when new screenshots arrive. For a single live view on Windows, use `minecraft_photo()`. It requires one visible, unminimized Minecraft Java window launched with the configured profile's absolute `--gameDir`. If capture fails, take an F2 screenshot and explicitly select saved mode. Update the Python requirements and start a fresh MCP session to discover the tools. No JAR update is needed for photos.

These tools send an image or filename list to your MCP client on request. They work independently of movement permissions, including on servers. They never send input or fall back to a desktop screenshot. The default `center` view crops the edges. Use `menu` for a tighter horizontal crop or `full` for the entire frame. **Crops do not guarantee privacy.** Images may show chat, player names, coordinates and server information. Hide sensitive overlays before requesting a view.

## Movement and limits

The mod updates gaze after Minecraft reads mouse input on each rendered frame. It uses the player's own turn method, sensitivity and current angular velocity. A turn from rest combines a quick swipe with a small finishing adjustment. The arc and tempo vary once per swipe. Tracking a moving target keeps the current turn velocity without replaying the initial arc. Actual mouse input cancels the action. The mod never moves your desktop cursor.

Walking uses vanilla directional keys and friction. The agent accounts for sideways drift and stopping distance. On longer walks the first stride overlaps the turn. Route turns start before the corner, while relative steps preserve aim for work beside a row.

| Tool | Behavior |
| --- | --- |
| `status()` | Position, yaw, pitch, motion, perspective and a 7×7 footing map. North is up, the player is at the center. A dot means full support with two passable cells above. Avoid #. Sugar cane, floor torches and redstone dust are passable. |
| `step_to(x,y,z)` | From rest, climb one block or descend one or two blocks into a clear adjacent column. Give the integer coordinates of the destination at foot level. |
| `pour_water(x,y,z)` | Empty a hotbar water bucket into a visible air cell with support. Check the whole channel first. Water can spread outside the target. |
| `recover_dirt(x,y,z)` | Hold a normal attack on one exposed dirt block. Verify that it is your temporary step before calling. The mod cannot determine ownership. Check the block and inventory afterward, since drops may land out of reach. |
| `look(yaw, pitch)` | Absolute degrees. South is 0, east −90, west 90 and north ±180. Positive pitch looks down. |
| `move(direction, blocks, pace)` | Forward, back, left or right relative to facing. Use 0.2–32 blocks and walk, sneak or sprint. Sprint forward only. |
| `walk_to(x, z, pace, facing)` | Turn and travel directly on level ground. Use block centers such as 12.5 and 8.5. Optionally set facing to north, south, east or west to look toward a work area before stopping. |
| `walk_route(points)` | Follow 2–10 absolute X/Z waypoints without stopping between legs. Allow a block of clearance at corners. Each leg is 1–32 blocks and the route can total up to 64. |
| `approach_block(x, y, z, distance)` | Walk toward the top of a block while tracking it, stopping 1.5–4 blocks away horizontally. Does not interact with it. |
| `stop()` | Abort the current action. |
| `plan_wheat_farm()` | Inspect a 5×3 site and hotbar without changing either. Returns the corners, water position and a one-use plan ID. |
| `build_wheat_farm(plan)` | Use the preview within 60 seconds. Changes the terrain and consumes supplies. |

Wait for `busy` to clear and check `status` and actual position after each leg. Commands never queue behind a move. Use short legs and reassess before turning a corner. The agent checks the path ahead for missing floor, magma and obstructions. It can still encounter moving hazards, ice, lag or knockback. Keep away from dangerous edges. It can walk across top slabs flush with the floor. It avoids bottom slabs and tilled soil. It can jump in place to reach an upper face when building. It cannot jump gaps, bridge or plan a complete route around obstacles.

## Building from blocks and schematics

Use a single-player world or a server where automation is permitted. Put the materials on your hotbar. Update the Python dependencies and restart the MCP server when upgrading. Try asking Codex to do the following.

> Preview the egg coop three blocks north of my feet. Check the footprint and supplies. If the ground is clear, build it and tell me where the output goes.

> Preview my cottage.litematic at X 10, Y 64, Z 18. Show me the first layer before placing anything.

| Tool | What it does |
| --- | --- |
| `inspect_block(x,y,z)` | Reads the block ID, properties and hotbar materials. Coordinates must be loaded and within 64 blocks. |
| `inventory_supplies()` | Lists item IDs and quantities in the hotbar and main inventory, using zero-based slot numbers. |
| `dropped_items("sugar_cane", 24)` | Counts loose items within 24 blocks and gives up to 96 stack positions. The client only knows about drops the server sends it. Check storage counts too, since zero loose items alone cannot prove collection. |
| `equip_stack(source,hotbar,item)` | Swaps a matching stack from slots 9–35 with a hotbar slot from 0–8. Read the inventory again to verify the change. |
| `open_barrel(x,y,z)` | Right-clicks a visible barrel. Use a menu photo to check the contents and close the screen before moving. |
| `remove_block(x,y,z,expected)` | Mines a visible block after checking its ID, reach and hotbar tool. This can destroy builds and drop items. Confirm ownership, surrounding support and water flow first. Barrels must be checked and emptied manually. Other block entities are excluded. |
| `place_block(x,y,z,block,face)` | Places a single block in air. The optional face is the **support's** clicked face. Poll status to completion. |
| `plan_schematic(x,y,z,filename=...)` | Reads a layout and returns a page with the absolute positions, total materials for the page, bounds and a one-use plan. Inspect the site separately. |
| `build_schematic(plan,walk=False)` | Executes that page, verifies results and reports the first failure. Enable walking only on safe level ground. A change of stance uses a checked straight path of at most eight blocks. |

Use a trusted file inside the profile's `schematics` directory. Supported inputs are Sponge v2/v3 `.schem`, Litematica `.litematic` regions, Java single-palette structure `.nbt` and ordered JSON. The origin is the minimum corner for Sponge and Java structures. Litematica retains region offsets relative to the schematic origin. Air and structure void are skipped. The reader ignores entities, command text, inventory contents and other block entity data. Limits are 8 MiB compressed and expanded, one million grid cells and 32,768 non-air blocks. NBT layouts start on the lowest layer. Use `start` and `count` to page through a build, following the returned `next` value. A page defaults to 64 blocks and can contain up to 128.

Instead of a file, pass `blocks` with ordered rows of relative X, Y, Z, block ID and optional support face. This example connects a hopper to the south face of a barrel.

```json
[[0,0,-1,"barrel","up"], [0,0,0,"hopper[facing=north]","south"]]
```

Plans expire after five minutes and are tied to the current world session. To resume, preview the same source, page and origin again. Correct blocks are skipped. Occupied positions, unavailable supplies, a blocked view or incompatible orientation can stop work. The player must have a reachable support and a placeable block item. Prepare scaffolding, refill the hotbar and change viewing angle as necessary. The builder doesn't excavate, load containers, rotate layouts, handle every multi-block or redstone state, place fluids from a schematic or automatically bring animals. Neighbor-dependent states may require a custom order or manual finishing.

### Automatic egg coop

Use `example:egg-coop.json` as the filename. Stand three blocks south of the origin, which is the hopper at foot level. Supply one barrel, one hopper, eight glass and nine stripped spruce logs. Leave overhead clearance for a standing jump. To stock the coop in Survival, preview and build the first 17 steps, bring chickens through the open front, then preview the whole layout again to close it. The roof and glass sides prevent the chickens from jumping onto the corner posts. The hopper transfers eggs to the barrel on the north side. The farm keeps working in a ticking world without Codex.

For a fresh demonstration after building the JAR, run `python live.py --demo`. The lab supplies materials and stocks three chickens after verifying the enclosure. It shortens their first laying timers, checks that three eggs reach the barrel with all three chickens inside, imports a generated Sponge wall with two lanterns and leaves the client open. Use `AUTO_FARM=1` with regular `python live.py` for an automated run that exits. The demo fixture is excluded from the mod JAR.

## Wheat farm

Use a Survival Overworld with building enabled. Stand still near the center of a block facing the plot. The nearest row starts one block ahead. Each row extends two blocks to either side. Use flat, open, well-lit grass blocks or dirt, with dirt under the center. Put an iron shovel, a water bucket, an iron hoe and at least 14 wheat seeds in one stack on the hotbar. Leave spare tool durability.

Keep a five-block-wide work strip clear alongside the closest row. The agent digs the center and pours water. It lines up with a row, holds a sideways movement key and uses the hoe as the soil passes under the crosshair. It plants from the far row toward the player, starting on the side where the hoe finished. It checks each hit and result and restores the original hotbar selection unless you changed it. Crops grow normally and need manual harvesting.

For another plot, move five blocks sideways with the same facing and preview again. From X 10.5 Z 8.5 facing north, for example, use `walk_to(x=15.5, z=8.5, facing="north")`. This lets the agent look toward the next patch on the way over. Check the arrival position and supplies before building.

### Resume an interrupted plot

Save the water coordinates and facing returned by the preview. A stop leaves completed work in place. Stand on the same work strip in the same world and ask Codex to resume using those coordinates. For example, call `plan_wheat_farm(resume=True, x=8, y=-61, z=2, facing="north")` for a north-facing plot whose water block is at (8, −61, 2). Check the returned counts and pass the new plan ID to `build_wheat_farm`. The preview inspects the blocks again and only requires the supplies for the remaining steps. It accepts an excavated center, existing irrigation, farmland and wheat. Unexpected crops or obstructions stop the build. Nothing resumes automatically.

## Server rules and privacy

**You must obey the rules of every server you join. If you use this mod on a multiplayer server and get banned, that is your responsibility, not the creators'.** Check whether automation is permitted before use. The client grants no server permissions. A server can reject or reverse a placement even after the client shows it.

Movement, inspection, placement, schematics and farming are available in single-player and multiplayer without a server list, configuration file or confirmation screen. A short reminder appears once when Minecraft starts. Joining a world never starts an action on its own. If upgrading from a restricted build, previous server preferences are ignored. Remove the mod or use a separate unmodded profile wherever you do not want MCP control.

After joining, close menus and check `status()`. Look for `ready: true` and `building: true`. The latter indicates client eligibility, not permission from the server. A disconnect, dimension change or player replacement invalidates pending plans. Start with a read-only block inspection. Never share a session token or include private server addresses in public reports.

The mod listens on IPv4 loopback with a random port and a per-launch token in `config/movement-agent/session.json`. Keep that file private. Anyone with access to the token on the same computer can issue commands. Only connect trusted clients. Codex receives position, pose and nearby footing when you use the tools. The release JAR contains no test-world creator or screenshot recorder. To disconnect, run `codex mcp remove minecraft-movement` and remove the JAR with the game closed.

## Development

With JDK 25 on PATH and Python dependencies installed, run the commands below from the repository root. The build downloads checksum-verified libraries and the official client to a local cache. Only the mod is packaged.

```sh
python build.py
javac -d build tests/MotionTest.java src/movement/Motion.java
java -ea -cp build MotionTest
python live.py
```

The live test launches a separate, muted Fabric client with a local test identity. It creates a new flat world under a unique `build/lab-*` directory, plants rows, opens a trench and uses the real stdio MCP protocol. It exercises a short step, angle wrapping, a block approach, a continuous route, walking, sprinting, sneaking, stopping, a ledge and interrupted planting. Expect offline account warnings. Set `LAB_HIDDEN=1` for offscreen rendering, `LAB_FIRST_PERSON=1` to check the player view or `FARM_ONLY=1` for three connected plots. Run `python tests/measure.py build/lab-EXAMPLE` with a completed lab directory for frame and motion measurements. Inspect `trace.jsonl`, `frame*.png` and `client.log` locally. Never publish lab directories. For private compatibility testing, set `TEST_MODS` to a trusted directory of JARs and optionally `MC_ASSETS` to the launcher's assets directory. No existing saves, account tokens or profile settings are required.

To rotate the three-plot test, use `FARM_ONLY=east`, `south` or `west`. The default faces north. The measurement script reports how far the player walked and the total horizontal camera rotation during each hoe pass.

GitHub-hosted jobs build and test pull requests and main pushes. Every successful main build, including a merged PR, creates a uniquely tagged development prerelease with the JAR and SHA-256 checksum. The graphics test runs independently. Check its result before installing. Only the release job can write repository contents. For a private runner, run the same commands in a trusted private project on a reviewed commit. Never route untrusted public pull requests to that machine.

An independent community project, unaffiliated with Mojang or Microsoft.

The optional [private compatibility workflow](.github/workflows/private-live.yml) accepts calls from a manually dispatched workflow on a protected branch in a private repository. Pin the reusable workflow to a reviewed SHA, pass that SHA as `commit` and supply an existing private Linux runner label as `runner_label`. The runner needs JDK 25, Python 3.12 with venv, Xvfb and OpenGL. The job uploads no artifacts and does not register runners. It stays inactive for this public repository's pushes and pull requests.
