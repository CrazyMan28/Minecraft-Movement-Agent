package movement;

import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.block.Blocks;

public final class Agent implements ClientModInitializer {
    private static boolean allowMultiplayer;
    private static LocalPlayer owner;
    private static Motion.Turn turn;
    private static Input drive;
    private static String status = "idle", direction, pace;
    private static double startX, startZ, goalX, goalZ, length, leadAngle;
    private static int ticks, settle, strides;
    private static boolean walking;
    private static float expectedYaw, expectedPitch;
    private static Farm farm, preview;

    @Override public void onInitializeClient() {
        var directory = FabricLoader.getInstance().getConfigDir().resolve("movement-agent");
        allowMultiplayer = Files.isRegularFile(directory.resolve("allow-multiplayer"));
        try {
            Bridge.listen(directory);
        } catch (IOException error) {
            System.err.println("Movement Agent disabled: " + error.getClass().getSimpleName());
        }
    }

    private static void end(String result) {
        if (farm != null) farm.release();
        farm = null;
        preview = null;
        status = result;
        owner = null;
        drive = null;
        turn = null;
    }

    public static Input keys(Input manual) {
        if (owner != null && !manual.equals(Input.EMPTY)) end("manual input");
        return drive;
    }

    public static boolean digging() {
        return farm != null && farm.digging;
    }

    private static boolean ready(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.player.isAlive()
            && (mc.hasSingleplayerServer() || allowMultiplayer)
            && mc.gui.screen() == null && mc.gui.overlay() == null && !mc.isPaused()
            && !mc.player.isPassenger() && !mc.player.isSpectator();
    }

    public static void tick(Minecraft mc) {
        if (preview != null && (!ready(mc) || preview.expired(mc.player))) preview = null;
        if (owner != null && (owner != mc.player || !ready(mc))) end("interrupted");
        var request = Bridge.pending.getAndSet(null);
        if (request != null && System.nanoTime() < request.expires()) {
            try {
                request.reply().complete(handle(mc, request.command()));
            } catch (RuntimeException invalid) {
                request.reply().complete(Map.of("error", "invalid command"));
            }
        }
        if (owner != null) advance(mc);
    }

    private static Object handle(Minecraft mc, Bridge.Command cmd) {
        if ("stop".equals(cmd.action())) end("stopped");
        if (!ready(mc)) return Map.of("ready", false, "busy", false,
            "reason", "Join a permitted world, close menus and resume play");
        LocalPlayer p = mc.player;
        if ("status".equals(cmd.action()) || "stop".equals(cmd.action())) return snapshot(mc);
        if (owner != null) return Map.of("error", "busy, stop first");
        if (!p.onGround() || p.getAbilities().flying) return Map.of("error", "stand on solid ground");
        if ("farm_plan".equals(cmd.action())) {
            preview = new Farm(mc);
            return preview.plan();
        }
        if ("farm_build".equals(cmd.action())) {
            if (preview == null || !preview.begin(cmd.plan())) return Map.of("error", "Preview again. Check supplies, area and position.");
            farm = preview;
            preview = null;
            owner = p;
            expectedYaw = p.getYRot();
            expectedPitch = p.getXRot();
            ticks = 0;
            status = "preparing farm";
            return snapshot(mc);
        }
        preview = null;
        double yaw = p.getYRot(), pitch = p.getXRot();
        startX = p.getX();
        startZ = p.getZ();
        walking = !"look".equals(cmd.action());
        if (!walking) {
            yaw = cmd.yaw();
            pitch = cmd.pitch();
        } else {
            pace = cmd.pace();
            if (!Set.of("walk", "sneak", "sprint").contains(pace)) return Map.of("error", "invalid pace");
            if ("walk_to".equals(cmd.action())) {
                direction = "forward";
                goalX = cmd.x();
                goalZ = cmd.z();
                yaw = Motion.bearing(goalX - startX, goalZ - startZ);
                pitch = Math.clamp(pitch, -10, 18);
            } else if ("move".equals(cmd.action())) {
                direction = cmd.direction();
                int offset = switch (direction) {
                    case "forward" -> 0;
                    case "left" -> -90;
                    case "right" -> 90;
                    case "back" -> 180;
                    default -> throw new IllegalArgumentException();
                };
                if (!(cmd.blocks() > 0)) return Map.of("error", "positive distance required");
                double angle = Math.toRadians(yaw + offset);
                goalX = startX - Math.sin(angle) * cmd.blocks();
                goalZ = startZ + Math.cos(angle) * cmd.blocks();
            } else return Map.of("error", "unknown action");
            length = Math.hypot(goalX - startX, goalZ - startZ);
            if (!(length >= 0.19 && length <= 32.001)) return Map.of("error", "distance must be 0.2 to 32");
            if ("sprint".equals(pace) && !"forward".equals(direction))
                return Map.of("error", "only sprint forward");
        }
        if (!(Math.abs(yaw) <= 1e6 && Math.abs(pitch) <= 90)) return Map.of("error", "invalid angle");
        expectedYaw = p.getYRot();
        expectedPitch = p.getXRot();
        turn = new Motion.Turn(expectedYaw, expectedPitch, yaw, pitch);
        if (Math.abs(Motion.wrap(yaw - expectedYaw)) + Math.abs(pitch - expectedPitch) < 0.05) turn = null;
        owner = p;
        ticks = settle = strides = 0;
        leadAngle = 0;
        status = "starting";
        return snapshot(mc);
    }

    private static void advance(Minecraft mc) {
        LocalPlayer p = owner;
        drive = null;
        if (++ticks > 640) { end("timeout"); return; }
        if (Math.abs(Motion.wrap(p.getYRot() - expectedYaw)) > 1 ||
            Math.abs(p.getXRot() - expectedPitch) > 1 ||
            mc.options.keyAttack.isDown() || mc.options.keyUse.isDown()) {
            end("manual input");
            return;
        }
        if (farm != null) {
            String result = farm.tick();
            if (result != null) end(result);
            else {
                expectedYaw = p.getYRot();
                expectedPitch = p.getXRot();
                status = farm.progress();
            }
            return;
        }
        if (turn != null) {
            status = "turning";
            turn.advance();
            p.setYRot(expectedYaw = turn.yaw());
            p.setXRot(expectedPitch = turn.pitch());
            if (turn.done()) turn = null;
            // Lead with the gaze. Begin the stride as the view settles onto the row.
            if (turn != null && (!walking || turn.remainingYaw() > 19 || length < 2)) return;
        }
        if (!walking) { end("complete"); return; }
        if (!p.onGround() || p.horizontalCollision || p.isInWater()) { end("blocked"); return; }
        double dx = (goalX - startX) / length, dz = (goalZ - startZ) / length;
        double left = (goalX - p.getX()) * dx + (goalZ - p.getZ()) * dz;
        double speed = p.getDeltaMovement().horizontalDistance();
        if (settle > 0 || left <= Math.max(0.06, speed * 2.25 + 0.08)) {
            status = "coasting";
            if (++settle >= 7) end(Math.hypot(goalX - p.getX(), goalZ - p.getZ()) < 0.35 ? "complete" : "off course");
            return;
        }
        for (double ahead : new double[]{0.3, 0.65, 1.0}) {
            if (!clear(mc, BlockPos.containing(p.getX() + dx * ahead, p.getY(), p.getZ() + dz * ahead))) {
                end("unsafe footing or obstruction");
                return;
            }
        }
        status = "moving";
        if (strides++ == 0 && turn != null) leadAngle = turn.remainingYaw();
        drive = new Input(direction.equals("forward"), direction.equals("back"),
            direction.equals("left"), direction.equals("right"), false,
            pace.equals("sneak"), pace.equals("sprint") && strides > 3 && left > 1.1);
    }

    private static boolean clear(Minecraft mc, BlockPos pos) {
        var below = pos.below();
        var floor = mc.level.getBlockState(below);
        return floor.isCollisionShapeFullBlock(mc.level, below) && !floor.is(Blocks.MAGMA_BLOCK)
            && mc.level.getBlockState(pos).isAir() && mc.level.getBlockState(pos.above()).isAir();
    }

    private static Object snapshot(Minecraft mc) {
        var p = mc.player;
        var data = new LinkedHashMap<String, Object>();
        data.put("ready", true);
        data.put("busy", owner != null);
        data.put("status", status);
        data.put("x", p.getX());
        data.put("y", p.getY());
        data.put("z", p.getZ());
        data.put("yaw", Motion.wrap(p.getYRot()));
        data.put("turnRemainingAtFirstStep", leadAngle);
        data.put("pitch", p.getXRot());
        data.put("ground", p.onGround());
        data.put("speed", p.getDeltaMovement().horizontalDistance());
        data.put("sneaking", p.isShiftKeyDown());
        data.put("sprinting", p.isSprinting());
        data.put("view", mc.options.getCameraType().name());
        data.put("singleplayer", mc.hasSingleplayerServer());
        String[] map = new String[7];
        for (int z = -3; z <= 3; z++) {
            var row = new StringBuilder();
            for (int x = -3; x <= 3; x++)
                row.append(clear(mc, p.blockPosition().offset(x, 0, z)) ? '.' : '#');
            map[z + 3] = row.toString();
        }
        data.put("footing", map);
        return data;
    }
}
