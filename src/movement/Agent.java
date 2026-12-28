package movement;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;

public final class Agent implements ClientModInitializer {
    private static boolean noticeShown;
    private static LocalPlayer owner;
    private static Motion.Hand hand;
    private static long lastFrame;
    private static boolean relative, approach;
    private static Double workYaw;
    private static double travelYaw, travelPitch, targetX, targetY, targetZ;
    private static double[][] route;
    private static int waypoint;
    private static Input drive;
    private static String status = "idle", direction, pace;
    private static double startX, startZ, goalX, goalZ, length, leadAngle;
    private static int ticks, settle, strides;
    private static boolean walking;
    private static float expectedYaw, expectedPitch;
    private static Farm farm, preview;
    private static Placement placement;
    private static SiteAction siteAction;
    private static LocalPlayer sessionOwner;
    private static Object sessionLevel;
    private static Object sessionConnection;
    private static String session;

    @Override public void onInitializeClient() {
        var directory = FabricLoader.getInstance().getConfigDir().resolve("movement-agent");
        try {
            Bridge.listen(directory);
        } catch (IOException error) {
            System.err.println("Movement Agent disabled: " + error.getClass().getSimpleName());
        }
    }

    private static void end(String result) {
        if (siteAction != null) siteAction.release();
        siteAction = null;
        if (placement != null) placement.release();
        placement = null;
        if (farm != null) farm.release();
        farm = null;
        route = null;
        preview = null;
        status = result;
        owner = null;
        drive = null;
        hand = null;
    }

    public static Input keys(Input manual) {
        if (owner != null && !manual.equals(Input.EMPTY)) end("manual input");
        return drive;
    }

    public static boolean holdAttack(Minecraft mc) {
        if (owner == null || owner != mc.player || !ready(mc) || manual(mc)
            || !(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit)
            || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) return false;
        return (farm != null && farm.holdAttack(hit)) || (siteAction != null && siteAction.holdAttack(hit));
    }

    private static boolean ready(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.player.isAlive()
            && mc.getConnection() != null
            && mc.gui.screen() == null && mc.gui.overlay() == null && !mc.isPaused()
            && !mc.player.isPassenger() && !mc.player.isSpectator();
    }

    public static void tick(Minecraft mc) {
        if (!noticeShown && mc.isGameLoadFinished() && mc.gui.overlay() == null) {
            SystemToast.add(mc.gui.toastManager(), new SystemToast.SystemToastId(12000L),
                Component.literal("Movement Agent · Follow server rules"),
                Component.literal("You risk a ban. Use at your own risk."));
            noticeShown = true;
        }
        if (sessionOwner != mc.player || sessionLevel != mc.level || sessionConnection != mc.getConnection()) {
            if (owner != null) end("world changed");
            preview = null;
            sessionOwner = mc.player;
            sessionLevel = mc.level;
            sessionConnection = mc.getConnection();
            session = java.util.UUID.randomUUID().toString();
        }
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
            "reason", "Join a world, close menus and resume play");
        LocalPlayer p = mc.player;
        if ("status".equals(cmd.action()) || "stop".equals(cmd.action())) return snapshot(mc);
        if (owner != null) return Map.of("error", "busy, stop first");
        if (cmd.session() != null && (!cmd.session().equals(session) || !Placement.allowed(mc)))
            return Map.of("error", "world changed");
        if (!p.onGround() || p.getAbilities().flying) return Map.of("error", "stand on solid ground");
        if ("drops".equals(cmd.action())) {
            double radius = cmd.blocks();
            if (!(radius >= 1 && radius <= 32)) return Map.of("error","invalid radius");
            var registry = net.minecraft.core.registries.BuiltInRegistries.ITEM;
            var item = registry.getOptional(net.minecraft.resources.Identifier.parse(cmd.block())).orElseThrow();
            var samples = new java.util.ArrayList<int[]>();
            int total = 0, stacks = 0;
            for (var entity : mc.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    p.getBoundingBox().inflate(radius))) {
                var stack = entity.getItem();
                if (!entity.isAlive() || !stack.is(item) || entity.distanceToSqr(p) > radius * radius) continue;
                total += stack.getCount();
                ++stacks;
                if (samples.size() < 96) samples.add(new int[]{
                    entity.getBlockX(), entity.getBlockY(), entity.getBlockZ(), stack.getCount()});
            }
            return Map.of("session",session,"item",cmd.block(),"total",total,"stacks",stacks,
                "positions",samples,"truncated",stacks > samples.size());
        }
        if ("supplies".equals(cmd.action())) {
            var items = new java.util.ArrayList<Object>();
            for (int i=0; i<36; ++i) {
                var stack = p.getInventory().getItem(i);
                if (!stack.isEmpty()) items.add(Map.of("slot", i, "count", stack.getCount(), "item",
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString()));
            }
            return Map.of("session",session,"items",items);
        }
        if ("equip".equals(cmd.action())) {
            int from = (int)cmd.x(), to = (int)cmd.y();
            if (!session.equals(cmd.session()) || from < 9 || from >= 36 || to < 0 || to >= 9
                || !p.inventoryMenu.getCarried().isEmpty()) return Map.of("error","invalid swap");
            var item = p.getInventory().getItem(from);
            if (item.isEmpty() || !net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item.getItem())
                    .toString().equals(cmd.block())) return Map.of("error","source changed");
            mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, from, to,
                net.minecraft.world.inventory.ContainerInput.SWAP, p);
            return Map.of("status","swap requested");
        }
        if (Set.of("step", "water", "recover_dirt", "remove", "open_barrel").contains(cmd.action())) {
            if (!session.equals(cmd.session())) return Map.of("error", "world changed");
            var action = new SiteAction(mc, cmd);
            String issue = action.check();
            if (issue != null) return Map.of("error", issue);
            preview = null;
            siteAction = action;
            owner = p;
            beginView(p);
            ticks = 0;
            status = cmd.action();
            return snapshot(mc);
        }
        if ("inspect".equals(cmd.action()) || "place".equals(cmd.action())) {
            if (!Placement.allowed(mc)) return Map.of("error",
                "Block access unavailable. Check game mode and inventory.");
            if ("inspect".equals(cmd.action())) return Placement.inspect(mc, cmd, session);
            if (!session.equals(cmd.session())) return Map.of("error", "world changed");
            Placement next = new Placement(mc, cmd);
            if (next.matches()) return Map.of("status", "already placed");
            String issue = next.check();
            if (issue != null) return Map.of("error", issue, "stance",
                issue.startsWith("need a reachable") ? next.approach() : Map.of());
            preview = null;
            placement = next;
            owner = p;
            beginView(p);
            ticks = 0;
            status = "lining up";
            return snapshot(mc);
        }
        if ("farm_plan".equals(cmd.action())) {
            preview = new Farm(mc, cmd);
            return preview.plan();
        }
        if ("farm_build".equals(cmd.action())) {
            if (preview == null || !preview.begin(cmd.plan())) return Map.of("error", "Preview again. Check supplies, area and position.");
            farm = preview;
            preview = null;
            owner = p;
            beginView(p);
            ticks = 0;
            status = "preparing farm";
            return snapshot(mc);
        }
        preview = null;
        double yaw = p.getYRot(), pitch = p.getXRot();
        workYaw = null;
        startX = p.getX();
        startZ = p.getZ();
        approach = "approach".equals(cmd.action());
        relative = "move".equals(cmd.action());
        walking = !"look".equals(cmd.action());
        if (!walking) {
            yaw = cmd.yaw();
            pitch = cmd.pitch();
        } else {
            pace = cmd.pace();
            if (!Set.of("walk", "sneak", "sprint").contains(pace)) return Map.of("error", "invalid pace");
            if ("route".equals(cmd.action())) {
                var points = cmd.points();
                if (points == null || points.length < 2 || points.length > 10)
                    return Map.of("error", "expected 2 to 10 points");
                double x = startX, z = startZ, total = 0;
                for (var point : points) {
                    if (point == null || point.length != 2) return Map.of("error", "expected X/Z pair");
                    double distance = Math.hypot(point[0] - x, point[1] - z);
                    if (!(distance >= 1 && distance <= 32 && (total += distance) <= 64))
                        return Map.of("error", "legs must be 1–32 blocks, 64 total");
                    x = point[0];
                    z = point[1];
                }
                direction = "forward";
                route = points;
                waypoint = 0;
                goalX = points[0][0];
                goalZ = points[0][1];
                yaw = Motion.bearing(goalX - startX, goalZ - startZ);
                pitch = Math.clamp(pitch * .4 + 4, -8, 18);
            } else if (approach) {
                direction = "forward";
                targetX = cmd.x() + .5;
                targetY = cmd.y() + .98;
                targetZ = cmd.z() + .5;
                double dx = targetX - startX, dz = targetZ - startZ;
                double radius = Math.hypot(dx, dz);
                if (!(cmd.blocks() >= 1.5 && cmd.blocks() <= 4 && radius >= cmd.blocks() + .2
                    && Math.abs(targetY - p.getY()) <= 5))
                    return Map.of("error", "invalid approach or already close");
                yaw = Motion.bearing(dx, dz);
                goalX = targetX - dx * cmd.blocks() / radius;
                goalZ = targetZ - dz * cmd.blocks() / radius;
                pitch = Math.toDegrees(Math.atan2(p.getEyeY() - targetY, radius));
            } else if ("walk_to".equals(cmd.action())) {
                direction = "forward";
                goalX = cmd.x();
                goalZ = cmd.z();
                yaw = Motion.bearing(goalX - startX, goalZ - startZ);
                pitch = Math.clamp(pitch * .55 + 4, -8, 18);
                if (cmd.facing() != null) {
                    workYaw = switch (cmd.facing()) {
                        case "north" -> 180.0;
                        case "south" -> 0.0;
                        case "west" -> 90.0;
                        case "east" -> -90.0;
                        default -> throw new IllegalArgumentException();
                    };
                }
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
        beginView(p);
        travelYaw = yaw;
        travelPitch = pitch;
        if (workYaw != null) focusWork(length, true);
        else if (!relative) hand.aim(yaw, pitch, 1);
        owner = p;
        ticks = settle = strides = 0;
        leadAngle = 0;
        status = "starting";
        return snapshot(mc);
    }

    private static void beginView(LocalPlayer p) {
        expectedYaw = p.getYRot();
        expectedPitch = p.getXRot();
        hand = new Motion.Hand(expectedYaw, expectedPitch);
        lastFrame = System.nanoTime();
    }

    // Run immediately after vanilla has consumed real mouse input. Real input
    // always wins. Never touch the operating system cursor or physical keys.
    public static void frame(Minecraft mc) {
        if (owner == null) return;
        if (owner != mc.player || !ready(mc)) { end("interrupted"); return; }
        if (manual(mc)) { end("manual input"); return; }
        long now = System.nanoTime();
        hand.advance((now - lastFrame) * 1e-9);
        lastFrame = now;
        double scale = mc.options.sensitivity().get() * .6 + .2;
        double unit = 8 * scale * scale * scale * .15;
        double dx = Motion.wrap(hand.yaw() - owner.getYRot());
        double dy = hand.pitch() - owner.getXRot();
        // Quantize the accumulated displacement, retaining sub-count residuals.
        if (!hand.settled()) {
            dx = Math.rint(dx / unit) * unit;
            dy = Math.rint(dy / unit) * unit;
        }
        if (dx != 0 || dy != 0) owner.turn(dx / .15, dy / .15);
        expectedYaw = owner.getYRot();
        expectedPitch = owner.getXRot();
    }

    private static boolean manual(Minecraft mc) {
        return Math.abs(Motion.wrap(owner.getYRot() - expectedYaw)) > .005 ||
            Math.abs(owner.getXRot() - expectedPitch) > .005 ||
            mc.options.keyAttack.isDown() || mc.options.keyUse.isDown();
    }

    // Look along the strip, then into the work area before our feet stop.
    // An adjacent site can be reached with diagonal and strafe keys alone.
    private static void focusWork(double left, boolean begin) {
        double lead = Motion.limit((left - .85) / 2.7, 0, 1);
        lead *= lead * (3 - 2 * lead);
        double angle = Motion.wrap(travelYaw - workYaw);
        double glance = Motion.limit(angle, -46, 46);
        double far = Motion.limit((left - 5) / 3, 0, 1);
        double yaw = workYaw + lead * (glance + far * (angle - glance));
        double pitch = 38 - lead * (14 + 9 * far);
        if (begin) hand.aim(yaw, pitch, 1);
        else hand.track(yaw, pitch);
    }

    private static void advance(Minecraft mc) {
        LocalPlayer p = owner;
        drive = null;
        if (++ticks > 900) { end("timeout"); return; }
        if (manual(mc)) { end("manual input"); return; }
        if (siteAction != null) {
            String result = siteAction.tick(hand);
            if (result != null) end(result);
            else drive = siteAction.keys;
            return;
        }
        if (placement != null) {
            String result = placement.tick(hand);
            if (result != null) end(result);
            else {
                drive = placement.keys();
                status = placement.progress();
            }
            return;
        }
        if (farm != null) {
            String result = farm.tick(hand);
            if (result != null) end(result);
            else {
                drive = farm.keys;
                status = farm.progress();
            }
            return;
        }
        if (!walking) {
            status = "turning";
            if (hand.settled()) end("complete");
            return;
        }
        if (!p.onGround() || p.horizontalCollision || p.isInWater()) { end("blocked"); return; }
        double dx = (goalX - startX) / length, dz = (goalZ - startZ) / length;
        double left = (goalX - p.getX()) * dx + (goalZ - p.getZ()) * dz;
        boolean corner = route != null && waypoint + 1 < route.length;
        if (corner && left < .28) {
            if (Math.hypot(p.getX() - goalX, p.getZ() - goalZ) > .55) { end("missed waypoint"); return; }
            waypoint++;
            startX = p.getX();
            startZ = p.getZ();
            goalX = route[waypoint][0];
            goalZ = route[waypoint][1];
            length = Math.hypot(goalX - startX, goalZ - startZ);
            travelYaw = Motion.bearing(goalX - startX, goalZ - startZ);
            hand.aim(travelYaw, travelPitch, 1);
            advance(mc);
            return;
        }
        var velocity = p.getDeltaMovement();
        double speed = velocity.horizontalDistance();
        double drift = (p.getX() - startX) * dz - (p.getZ() - startZ) * dx;
        double lateral = drift + 2.1 * (velocity.x * dz - velocity.z * dx);
        if (!relative) {
            // Smooth cross-track correction without spinning toward a point
            // behind us as friction carries us through the last few centimetres.
            double correction = Math.toDegrees(Math.atan2(lateral, Math.max(1.25, Math.min(4, left))));
            double fraction = Motion.limit(1 - left / length, 0, 1);
            double pitch = travelPitch + 3.5 * fraction * fraction;
            double yaw = travelYaw + Motion.limit(correction, -14, 14);
            if (corner && strides > 0 && left < 1.5) {
                double[] next = route[waypoint + 1];
                double bend = Motion.wrap(Motion.bearing(next[0]-goalX, next[1]-goalZ) - travelYaw);
                yaw += Motion.limit(bend, -85, 85) * (.75 - left * .5);
            }
            if (approach) {
                pitch = Math.toDegrees(Math.atan2(p.getEyeY() - targetY, Math.hypot(targetX - p.getX(), targetZ - p.getZ())));
                if (left < .7) yaw = Motion.bearing(targetX - p.getX(), targetZ - p.getZ());
            }
            if (workYaw != null) focusWork(left, false);
            else hand.track(yaw, pitch);
            double error = Math.abs(Motion.wrap(travelYaw - p.getYRot()));
            if (strides == 0 && (workYaw == null ? error > (length < 2 ? 9 : 70)
                    : hand.distance() > 39)) { status = "turning"; return; }
            if (strides == 0) leadAngle = error;
        }
        if (!corner && (settle > 0 || left <= Math.max(.055, speed * 2.20 + .09))) {
            status = "coasting";
            if (++settle >= 3 && speed < .012 && (!approach || hand.distance() < .3)
                && (workYaw == null || hand.distance() < 1))
                end(Math.hypot(goalX - p.getX(), goalZ - p.getZ()) < .35 ? "complete" : "off course");
            return;
        }
        if (Math.abs(drift) > .6) { end("off course"); return; }
        status = "moving";
        strides++;
        double heading = relative ? Motion.bearing(dx, dz) : p.getYRot();
        if (!relative) {
            double lookAhead = workYaw == null ? Math.max(.65, left) : Math.max(.30, left - .6);
            heading = travelYaw + Math.toDegrees(Math.atan2(lateral, lookAhead));
        }
        boolean sprint = pace.equals("sprint") && strides > 3 && left > 1.1;
        // At the end of a narrow walkway, inspect the remaining stride rather
        // than rejecting a safe stop because the next square is a drop.
        drive = steer(mc, heading, pace.equals("sneak"), sprint,
            sprint || corner ? 1 : Math.clamp(left, .35, 1));
        if (drive == null) end("unsafe footing or obstruction");
    }

    // Convert a world-space intention to the nearest real eight-way key chord.
    // Check the actual chord, including current momentum, before applying it.
    static Input steer(Minecraft mc, double heading, boolean sneak, boolean sprint, double ahead) {
        var p = mc.player;
        int chord = Math.floorMod((int)Math.round(Motion.wrap(heading - p.getYRot()) / 45), 8);
        double angle = Math.toRadians(p.getYRot() + 45 * chord);
        var v = p.getDeltaMovement();
        for (double t : new double[]{.3, .65, 1}) {
            double x = p.getX() + t * (v.x * 1.35 - ahead * Math.sin(angle));
            double z = p.getZ() + t * (v.z * 1.35 + ahead * Math.cos(angle));
            if (!clear(mc, BlockPos.containing(x, p.getY(), z))) return null;
        }
        return new Input(chord == 0 || chord == 1 || chord == 7, chord >= 3 && chord <= 5,
            chord >= 5, chord >= 1 && chord <= 3, false, sneak, sprint && chord == 0);
    }

    static boolean clear(Minecraft mc, BlockPos pos) {
        var below = pos.below();
        var floor = mc.level.getBlockState(below);
        // A top slab has the same walking height as a full block. Bottom
        // slabs still require a half-height transition we don't model.
        boolean levelSurface = floor.isCollisionShapeFullBlock(mc.level, below)
            || floor.getBlock() instanceof SlabBlock && floor.getValue(SlabBlock.TYPE) == SlabType.TOP;
        return levelSurface && !floor.is(Blocks.MAGMA_BLOCK)
            && passable(mc, pos) && passable(mc, pos.above());
    }

    private static boolean passable(Minecraft mc, BlockPos pos) {
        var block = mc.level.getBlockState(pos);
        return block.isAir() || block.is(Blocks.SUGAR_CANE) || block.is(Blocks.TORCH)
            || block.is(Blocks.REDSTONE_WIRE);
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
        if (route != null) data.put("waypoint", waypoint + 1);
        data.put("pitch", p.getXRot());
        data.put("ground", p.onGround());
        data.put("speed", p.getDeltaMovement().horizontalDistance());
        data.put("sneaking", p.isShiftKeyDown());
        data.put("sprinting", p.isSprinting());
        data.put("view", mc.options.getCameraType().name());
        data.put("singleplayer", mc.hasSingleplayerServer());
        data.put("building", Placement.allowed(mc));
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
