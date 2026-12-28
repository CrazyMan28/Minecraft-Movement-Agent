package movement;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

// One normal right click. Never remove an obstruction or write a world state.
final class Placement {
    private final Minecraft mc;
    private final LocalPlayer player;
    private final BlockPos target;
    private final Block block;
    private final Map<String, String> properties = new LinkedHashMap<>();
    private final Direction requested;
    private final int original;
    private int selected = -1, ticks, wait;
    private boolean crouch;
    private int jump;
    private Direction face;
    private BlockPos support;
    private Vec3 point;

    static boolean allowed(Minecraft mc) {
        return mc.getConnection() != null
            && mc.gameMode != null && mc.player != null && !mc.player.isSpectator()
            && !mc.player.isUsingItem() && mc.player.containerMenu == mc.player.inventoryMenu;
    }

    static BlockPos position(Minecraft mc, Bridge.Command cmd) {
        var pos = BlockPos.containing(cmd.x(), cmd.y(), cmd.z());
        if (pos.getX() != cmd.x() || pos.getY() != cmd.y() || pos.getZ() != cmd.z()
            || !mc.level.isInWorldBounds(pos) || !mc.level.isLoaded(pos)
            || mc.player.position().distanceToSqr(Vec3.atCenterOf(pos)) > 64*64)
            throw new IllegalArgumentException();
        return pos;
    }

    static Map<String,Object> inspect(Minecraft mc, Bridge.Command cmd, String session) {
        var pos = position(mc, cmd);
        var state = mc.level.getBlockState(pos);
        var props = new LinkedHashMap<String,String>();
        for (var key : state.getProperties()) props.put(key.getName(), value(state, key));
        var items = new ArrayList<Object>();
        for (int slot = 0; slot < 9; slot++) {
            var stack = mc.player.getInventory().getItem(slot);
            if (!stack.isEmpty() && stack.getItem() instanceof BlockItem item)
                items.add(Map.of("slot", slot, "block", BuiltInRegistries.BLOCK.getKey(item.getBlock()).toString(),
                                 "count", stack.getCount()));
        }
        return Map.of("block", BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),
            "properties", props, "air", state.isAir(), "session", session, "hotbar", items);
    }

    private static <T extends Comparable<T>> String value(BlockState state, Property<T> key) {
        return key.getName(state.getValue(key));
    }

    Placement(Minecraft mc, Bridge.Command cmd) {
        this.mc = mc;
        player = mc.player;
        target = position(mc, cmd);
        original = player.getInventory().getSelectedSlot();
        String spec = cmd.block();
        int bracket = spec.indexOf('[');
        block = BuiltInRegistries.BLOCK.getOptional(Identifier.tryParse(bracket < 0 ? spec : spec.substring(0, bracket)))
            .orElseThrow();
        if (bracket >= 0) {
            if (!spec.endsWith("]")) throw new IllegalArgumentException();
            for (String pair : spec.substring(bracket + 1, spec.length()-1).split(",")) {
                String[] kv = pair.split("=", -1);
                var property = block.getStateDefinition().getProperty(kv[0]);
                if (kv.length != 2 || property == null || property.getValue(kv[1]).isEmpty()
                    || properties.put(kv[0], kv[1]) != null) throw new IllegalArgumentException();
            }
        }
        requested = cmd.face() == null ? null : Direction.valueOf(cmd.face().toUpperCase(java.util.Locale.ROOT));
    }

    private boolean matches(BlockState state) {
        if (state == null || !state.is(block)) return false;
        for (var e : properties.entrySet())
            if (!e.getValue().equals(value(state, block.getStateDefinition().getProperty(e.getKey())))) return false;
        return true;
    }
    boolean matches() { return matches(mc.level.getBlockState(target)); }

    private boolean held(int slot) {
        var item = player.getInventory().getItem(slot);
        return !item.isEmpty() && item.getItem() instanceof BlockItem b && b.getBlock() == block;
    }

    // Find a nearby stance on the same floor. Test the whole straight walk,
    // then the supporting face from eye height at the proposed destination.
    Map<String,Object> approach() {
        var start = player.position();
        BlockPos best = null;
        double score = Double.MAX_VALUE;
        Direction facing = null;
        for (var side : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            for (int radius = 2; radius <= 3; radius++) {
                var pos = new BlockPos(target.getX(), player.blockPosition().getY(), target.getZ()).relative(side, radius);
                var goal = Vec3.atBottomCenterOf(pos);
                double distance = goal.distanceTo(start);
                if (distance < .35 || distance > 8 || !mc.level.getWorldBorder().isWithinBounds(pos)) continue;
                boolean clear = true;
                int samples = (int)Math.ceil(distance * 5);
                for (int i = 1; i <= samples; i++) {
                    var feet = BlockPos.containing(start.lerp(goal, (double)i / samples));
                    if (!Agent.clear(mc, feet) || feet.equals(target)) { clear = false; break; }
                }
                if (!clear) continue;
                double cost = distance + .35 * (radius - 2);
                if (cost < score && findSupport(goal.add(0, player.getEyeHeight(), 0))) {
                    score = cost;
                    best = pos;
                    facing = side.getOpposite();
                }
            }
        }
        return best == null ? Map.of() : Map.of("x", best.getX()+.5, "z", best.getZ()+.5, "facing", facing.getName());
    }

    String check() {
        if (!mc.level.getBlockState(target).isAir()) return "occupied";
        if (!mc.level.getWorldBorder().isWithinBounds(target)) return "outside border";
        if (held(original)) selected = original;
        for (int i = 0; selected < 0 && i < 9; i++) if (held(i)) selected = i;
        if (selected < 0) return "missing hotbar block";
        if (findSupport(player.getEyePosition())) return null;
        // A single standing jump can expose the top face of a two-high
        // support. Pre-aim at the apex and require a real hit while airborne.
        var feet = player.blockPosition();
        if (target.getY() == feet.getY() + 2 && !player.getAbilities().flying
            && player.getDeltaMovement().horizontalDistance() < .01
            && Agent.clear(mc, feet) && mc.level.getBlockState(feet.above(2)).isAir()
            && mc.level.getBlockState(feet.above(3)).isAir()
            && findSupport(player.getEyePosition().add(0,1.24,0)) && !crouch) {
            jump = -1;
            return null;
        }
        return "need a reachable visible support face";
    }

    private boolean findSupport(Vec3 eye) {
        for (Direction d : new Direction[]{Direction.UP, Direction.NORTH, Direction.SOUTH,
                                            Direction.EAST, Direction.WEST, Direction.DOWN}) {
            if (requested != null && requested != d) continue;
            var base = target.relative(d.getOpposite());
            if (mc.level.getBlockState(base).isAir()) continue;
            var normal = new Vec3(d.getStepX(), d.getStepY(), d.getStepZ());
            var middle = Vec3.atCenterOf(base).add(normal.scale(.5));
            // Give horizontally aimed observers a shallower click from a walkway.
            boolean peer = block == Blocks.OBSERVER && d == Direction.UP && eye.y > middle.y + 1.4;
            if (peer) {
                var look = Direction.byName(properties.getOrDefault("facing", ""));
                if (look != null && look.getStepY() == 0)
                    middle = middle.add(.41 * look.getStepX(), 0, .41 * look.getStepZ());
                else peer = false;
            }
            if (eye.subtract(middle).dot(normal) <= 0) continue;
            for (double offset : new double[]{0, .27, -.27}) {
                var aim = middle.add(0, d.getStepY() == 0 ? offset : 0, d.getStepY() != 0 ? offset : 0);
                var hit = mc.level.clip(new ClipContext(eye, aim.add(aim.subtract(eye).normalize().scale(.35)),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
                if (hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != d || !hit.getBlockPos().equals(base)
                    || eye.distanceTo(hit.getLocation()) > player.blockInteractionRange()) continue;
                support = base;
                face = d;
                point = hit.getLocation();
                crouch = peer || mc.level.getBlockState(base).hasBlockEntity();
                return true;
            }
        }
        return false;
    }

    Input keys() {
        if (jump == ticks) return new Input(false,false,false,false,true,false,false);
        return crouch ? new Input(false,false,false,false,false,true,false) : null;
    }
    String progress() { return wait > 0 ? "checking placement" : "aiming"; }
    void release() {
        if (mc.player == player && player.getInventory().getSelectedSlot() == selected)
            player.getInventory().setSelectedSlot(original);
    }
    String tick(Motion.Hand hand) {
        if (mc.player != player || !allowed(mc) || (!player.onGround() && jump <= 0)) return "interrupted";
        var inventory = player.getInventory();
        if (++ticks == 1) inventory.setSelectedSlot(selected);
        if (inventory.getSelectedSlot() != selected) return "item changed";
        if (wait > 0) {
            // Give a remote server time to correct a predicted local placement.
            boolean remote = !mc.hasSingleplayerServer();
            if (++wait >= (remote ? 12 : 5) && matches() && player.onGround()) return "complete";
            return wait > (remote ? 60 : 25) ? "unconfirmed placement" : null;
        }
        if (!held(selected) || !mc.level.getBlockState(target).isAir()) return "site or item changed";
        var eye = player.getEyePosition();
        if (jump != 0) eye = new Vec3(eye.x, target.getY() - 2 + player.getEyeHeight() + 1.24, eye.z);
        var diff = point.subtract(eye);
        double yaw = Motion.bearing(diff.x, diff.z);
        double pitch = -Math.toDegrees(Math.atan2(diff.y, diff.horizontalDistance()));
        if (ticks == 1) hand.aim(yaw, pitch, 1);
        else hand.track(yaw, pitch);
        if (ticks > 45) return "aim blocked";
        if (ticks < (crouch ? 5 : 3) || hand.distance() > 1.2 || hand.speed() > 55
            || (crouch && !player.isShiftKeyDown())) return null;
        if (jump < 0) { jump = ticks; return null; }
        if (jump > 0 && ticks - jump < 4) return null;
        if (jump > 0 && player.onGround()) return "missed jump placement";
        var hit = player.pick(player.blockInteractionRange(), 1, false);
        if (!(hit instanceof BlockHitResult h) || hit.getType() != HitResult.Type.BLOCK
            || !support.equals(h.getBlockPos()) || h.getDirection() != face)
            return jump == 0 && hand.settled() ? "line of sight changed" : null;
        var main = InteractionHand.MAIN_HAND;
        var context = new BlockPlaceContext(player, main, player.getMainHandItem(), h);
        if (!context.canPlace() || !context.getClickedPos().equals(target)) return "placement blocked";
        var predicted = block.getStateForPlacement(context);
        if (!matches(predicted) || !predicted.canSurvive(mc.level, target)) return "wrong orientation or support";
        var result = mc.gameMode.useItemOn(player, main, h);
        if (!result.consumesAction()) return "placement rejected";
        player.swing(main, SwingAnimation.DEFAULT, false);
        wait = 1;
        return null;
    }
}
