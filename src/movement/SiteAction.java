package movement;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A single change of elevation, bucket click or temporary dirt removal. */
final class SiteAction {
    private final Minecraft mc;
    private final LocalPlayer p;
    private final BlockPos start, target;
    private final boolean step, water, up;
    private final boolean remove, open;
    private final Block expected;
    private final int original;
    private Vec3 aim;
    private int slot, ticks, moving, verify;
    Input keys;
    private boolean digging;

    boolean holdAttack(BlockHitResult hit) {
        return digging && !step && !water && !open && p.onGround() && valid() && matches(hit)
            && p.getInventory().getSelectedSlot() == slot && Placement.allowed(mc);
    }

    SiteAction(Minecraft mc, Bridge.Command cmd) {
        this.mc = mc;
        p = mc.player;
        start = p.blockPosition();
        target = Placement.position(mc, cmd);
        step = cmd.action().equals("step");
        water = cmd.action().equals("water");
        remove = cmd.action().equals("remove");
        open = cmd.action().equals("open_barrel");
        expected = remove ? BuiltInRegistries.BLOCK.getOptional(Identifier.tryParse(cmd.block())).orElseThrow()
            : open ? Blocks.BARREL : Blocks.DIRT;
        up = target.getY() > start.getY();
        original = slot = p.getInventory().getSelectedSlot();
    }

    private boolean clear() {
        var high = up ? target : start;
        var low = up ? start : target;
        return Agent.clear(mc, high) && Agent.clear(mc, low)
            && mc.level.getBlockState(low.above(2)).isAir()
            && mc.level.getBlockState(low.above(3)).isAir()
            && mc.level.getBlockState(high.above(2)).isAir();
    }

    private boolean valid() {
        if (water) return mc.level.getBlockState(target).isAir()
            && !mc.level.getBlockState(target.below()).isAir()
            && p.getInventory().getItem(slot).is(Items.WATER_BUCKET);
        var state = mc.level.getBlockState(target);
        if (open) return state.is(Blocks.BARREL);
        if (remove && (state.isAir() || state.getDestroySpeed(mc.level,target)<0
            || !state.getFluidState().isEmpty() || state.hasBlockEntity() && !state.is(Blocks.BARREL))) return false;
        return state.is(expected)
            && (remove || mc.level.getBlockState(target.above()).isAir())
            && !p.getBoundingBox().move(0,-.1,0).intersects(new net.minecraft.world.phys.AABB(target));
    }

    private boolean matches(BlockHitResult hit) {
        if (hit.getType() != HitResult.Type.BLOCK) return false;
        return water ? hit.getBlockPos().relative(hit.getDirection()).equals(target)
            : hit.getBlockPos().equals(target);
    }

    String check() {
        if (!mc.level.getWorldBorder().isWithinBounds(target)) return "outside border";
        if (step) {
            int rise = target.getY()-start.getY();
            if ((rise != 1 && rise != -1 && rise != -2)
                || Math.abs(start.getX()-target.getX()) + Math.abs(start.getZ()-target.getZ()) != 1
                || !clear() || p.getDeltaMovement().horizontalDistance() > .025)
                return "need a clear adjacent step from rest (+1, -1 or -2)";
            aim = Vec3.atBottomCenterOf(target).add(0, up ? 1.05 : 1.7, 0);
            return null;
        }
        if (water) {
            for (int i=0; i<9; i++)
                if (p.getInventory().getItem(i).is(Items.WATER_BUCKET)) { slot = i; break; }
        }
        if (!valid()) return water ? "check water bucket, support and target" : "target changed or unsupported";
        if (remove) {
            var state = mc.level.getBlockState(target);
            double best = -1;
            for (int i=0; i<9; i++) {
                var stack = p.getInventory().getItem(i);
                if (state.requiresCorrectToolForDrops() && !stack.isCorrectToolForDrops(state)) continue;
                if (stack.isDamageableItem() && stack.nextDamageWillBreak()) continue;
                double score = stack.getDestroySpeed(state) + (stack.isEmpty() ? .01 : 0);
                if (score>best) { best = score; slot = i; }
            }
            if (best<0) return "no suitable hotbar tool";
        }
        var eye = p.getEyePosition();
        for (var face : new Direction[]{Direction.UP, Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH, Direction.DOWN}) {
            var base = water ? target.relative(face.getOpposite()) : target;
            for (double offset : new double[]{0, .38, -.38}) {
                var point = Vec3.atCenterOf(base).add(.5*face.getStepX(), .5*face.getStepY(),
                    .5*face.getStepZ() + (face == Direction.UP ? offset : 0));
                var hit = mc.level.clip(new ClipContext(eye, point.add(point.subtract(eye).normalize().scale(.4)),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
                if (matches(hit) && eye.distanceTo(hit.getLocation()) < p.blockInteractionRange()) {
                    aim = hit.getLocation();
                    return null;
                }
            }
        }
        return "no reachable face";
    }

    void release() {
        if (mc.player != p) return;
        if (digging && mc.gameMode != null) mc.gameMode.stopDestroyBlock();
        if (slot != original && p.getInventory().getSelectedSlot() == slot)
            p.getInventory().setSelectedSlot(original);
    }

    String tick(Motion.Hand hand) {
        keys = null;
        if (p != mc.player || !Placement.allowed(mc) || ++ticks > (remove ? 240 : 100)) return "interrupted";
        if (ticks == 1) {
            p.getInventory().setSelectedSlot(slot);
            var diff = aim.subtract(p.getEyePosition());
            hand.aim(Motion.bearing(diff.x, diff.z),
                -Math.toDegrees(Math.atan2(diff.y, diff.horizontalDistance())), 1);
        }
        if (p.getInventory().getSelectedSlot() != slot) return "item changed";
        if (step && moving > 0) return travel();
        if (!p.onGround()) return "left ground";
        if (hand.distance() > .65 || hand.speed() > 32) return null;
        if (step) {
            if (!start.equals(p.blockPosition()) || !clear()) return "step changed";
            return travel();
        }
        if (verify > 0 || (digging && mc.level.getBlockState(target).isAir())) {
            if (digging) { mc.gameMode.stopDestroyBlock(); digging = false; }
            boolean done = water ? mc.level.getFluidState(target).isSourceOfType(Fluids.WATER)
                : mc.level.getBlockState(target).isAir();
            if (++verify >= 12 && done) return "complete";
            return verify > 42 ? "unconfirmed action" : null;
        }
        if (!valid() || !(p.pick(p.blockInteractionRange(), 1, false) instanceof BlockHitResult hit)
            || !matches(hit)) return "site or aim changed";
        var main = InteractionHand.MAIN_HAND;
        if (open) {
            if (p.isShiftKeyDown()) return "sneaking";
            if (!mc.gameMode.useItemOn(p, main, hit).consumesAction()) return "barrel unavailable";
            return "barrel requested";
        }
        if (water) {
            if (!mc.gameMode.useItem(p, main).consumesAction()) return "bucket rejected";
            verify = 1;
        } else {
            digging = true;
            return null;
        }
        p.swing(main, SwingAnimation.DEFAULT, false);
        return null;
    }

    private String travel() {
        if (++moving > 27 || !clear() || p.isInWater()) return "step obstructed";
        if (moving > 3 && p.onGround() && p.blockPosition().equals(target)) {
            return p.getDeltaMovement().horizontalDistance() < .012 ? "complete" : null;
        }
        var offset = Vec3.atBottomCenterOf(target).subtract(p.position());
        var forward = offset.x * (target.getX()-start.getX()) + offset.z * (target.getZ()-start.getZ());
        double coast = p.getDeltaMovement().horizontalDistance() * (p.onGround() ? 2.3 : 4.0);
        boolean push = forward > Math.max(.08, coast);
        keys = new Input(push, false, false, false, up && moving == 1, false, false);
        return null;
    }
}
