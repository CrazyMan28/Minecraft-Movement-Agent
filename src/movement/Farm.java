package movement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

// One small, inspectable recipe. The client only ever acts on a raycast hit.
final class Farm {
    private enum Task {
        DIG(Items.IRON_SHOVEL), WATER(Items.WATER_BUCKET),
        TILL(Items.IRON_HOE), PLANT(Items.WHEAT_SEEDS);
        final Item item;
        Task(Item item) { this.item = item; }
    }

    private record Step(Task task, BlockPos pos) {}
    private final Minecraft mc;
    private final LocalPlayer player;
    private final BlockPos stand, center;
    private final Direction facing;
    private final String id = UUID.randomUUID().toString();
    private final long expires = System.nanoTime() + 60_000_000_000L;
    private final List<Step> steps = new ArrayList<>();
    private int index, original, selected, cooldown, verify;
    private Motion.Turn aim;
    private boolean approved;
    boolean digging;

    Farm(Minecraft mc) {
        this.mc = mc;
        player = mc.player;
        stand = player.blockPosition();
        facing = player.getDirection();
        center = stand.below().relative(facing, 2);
        steps.add(new Step(Task.DIG, center));
        steps.add(new Step(Task.WATER, center));
        // Sweep rows from far to near so planted crops never hide the next hit.
        for (Task task : List.of(Task.TILL, Task.PLANT)) {
            for (int row = 1; row >= -1; row--) {
                for (int col = -2; col <= 2; col++) {
                    var pos = center.relative(facing, row)
                        .relative(facing.getClockWise(), row == 0 ? -col : col);
                    if (!pos.equals(center)) steps.add(new Step(task, pos));
                }
            }
        }
    }

    private boolean safePlayer() {
        return mc.player == player && mc.getSingleplayerServer() != null
            && !mc.getSingleplayerServer().isPublished() && mc.level.dimension() == Level.OVERWORLD
            && mc.gameMode.getPlayerMode() == GameType.SURVIVAL && player.onGround()
            && !player.isUsingItem() && stand.equals(player.blockPosition())
            && Math.abs(player.getX() - stand.getX() - .5) < .21
            && Math.abs(player.getZ() - stand.getZ() - .5) < .21
            && player.getDeltaMovement().horizontalDistance() < .01;
    }

    private int slot(Item item, int count) {
        var inventory = player.getInventory();
        for (int i = 0; i < 9; i++) {
            var stack = inventory.getItem(i);
            if (stack.getItem() == item && stack.getCount() >= count &&
                (item != Items.IRON_HOE || stack.getMaxDamage() - stack.getDamageValue() > Math.min(14, 16 - index))
                && (item != Items.IRON_SHOVEL || stack.getMaxDamage() - stack.getDamageValue() > 1)) return i;
        }
        return -1;
    }

    private boolean soil(BlockPos pos) {
        var block = mc.level.getBlockState(pos);
        return block.is(Blocks.GRASS_BLOCK) || block.is(Blocks.DIRT);
    }

    private String check() {
        if (!safePlayer() || facing != player.getDirection())
            return "Stand still at a block center in private Overworld Survival";
        for (Task task : Task.values()) {
            if (slot(task.item, task == Task.PLANT ? 14 : 1) < 0)
                return "Missing hotbar supply or low durability: " + task.item;
        }
        if (!soil(center.below())) return "Need solid dirt under irrigation";
        for (Step step : steps) {
            BlockPos pos = step.pos;
            if (!soil(pos) || !mc.level.getBlockState(pos.above()).isAir()
                || !mc.level.getBlockState(pos.above(2)).isAir()
                || !mc.level.getWorldBorder().isWithinBounds(pos))
                return "Need unobstructed grass or dirt at " + pos.toShortString();
            if (!player.isWithinBlockInteractionRange(pos, 0)) return "Outside reach";
        }
        return null;
    }

    Map<String, Object> plan() {
        String issue = check();
        if (issue != null) return Map.of("possible", false, "reason", issue);
        approved = true;
        return Map.of("possible", true, "plan", id, "facing", facing.toString(),
            "water", center.toShortString(), "firstCorner", steps.get(2).pos.toShortString(),
            "oppositeCorner", steps.getLast().pos.toShortString(),
            "changes", "Dig one center block, pour one water bucket, till 14 blocks and plant 14 wheat seeds");
    }

    boolean expired(LocalPlayer current) {
        return player != current || expires < System.nanoTime();
    }

    boolean begin(String token) {
        if (!approved || !id.equals(token) || expired(mc.player) || check() != null) return false;
        original = selected = player.getInventory().getSelectedSlot();
        return true;
    }

    String progress() {
        return steps.get(index).task.name() + " " + (index + 1) + "/" + steps.size();
    }

    void release() {
        if (mc.player == player && mc.gameMode != null) {
            if (digging) mc.gameMode.stopDestroyBlock();
            if (player.getInventory().getSelectedSlot() == selected)
                player.getInventory().setSelectedSlot(original);
        }
        digging = false;
    }

    private boolean done(Step step) {
        var pos = step.pos;
        return switch (step.task) {
            case DIG -> mc.level.getBlockState(pos).isAir();
            case WATER -> mc.level.getFluidState(pos).isSourceOfType(Fluids.WATER);
            case TILL -> mc.level.getBlockState(pos).is(Blocks.FARMLAND);
            case PLANT -> mc.level.getBlockState(pos.above()).is(Blocks.WHEAT);
        };
    }

    private boolean valid(Step step) {
        var pos = step.pos;
        if (!mc.level.getBlockState(pos.above()).isAir()) return false;
        return switch (step.task) {
            case DIG, TILL -> soil(pos);
            case PLANT -> mc.level.getBlockState(pos).is(Blocks.FARMLAND);
            case WATER -> mc.level.getBlockState(pos).isAir() && soil(pos.below())
                && soil(pos.north()) && soil(pos.south()) && soil(pos.east()) && soil(pos.west());
        };
    }

    private void face(Step step) {
        var random = ThreadLocalRandom.current();
        var pos = step.pos;
        double dx = pos.getX() + .5 + random.nextDouble(-.075, .075) - player.getX();
        double dz = pos.getZ() + .5 + random.nextDouble(-.075, .075) - player.getZ();
        double dy = player.getEyeY() - pos.getY() - switch (step.task) {
            case PLANT -> .9375;
            case WATER -> .79;
            default -> 1.0;
        };
        aim = new Motion.Turn(player.getYRot(), player.getXRot(), Motion.bearing(dx, dz),
            Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))), random.nextInt(3, 6));
    }

    // Return null while active. Every step needs an observed result before moving on.
    String tick() {
        var inventory = player.getInventory();
        if (!safePlayer() || selected != inventory.getSelectedSlot()) return "interrupted";
        Step step = steps.get(index);
        if (cooldown > 0) { cooldown--; return null; }
        if (verify > 0 || digging) {
            if (done(step)) {
                if (digging) mc.gameMode.stopDestroyBlock();
                digging = false;
                verify = 0;
                aim = null;
                if (++index == steps.size()) {
                    return steps.stream().skip(1).allMatch(this::done) ? "complete" : "farm changed";
                }
                return null;
            }
            if (verify > 0) return ++verify > 25 ? "unconfirmed " + progress() : null;
        }
        if (!valid(step)) return "site changed at " + progress();
        if (aim == null) {
            int next = slot(step.task.item, 1);
            if (next < 0) return "missing supply at " + progress();
            inventory.setSelectedSlot(selected = next);
            face(step);
        }
        if (player.getMainHandItem().getItem() != step.task.item) return "item changed";
        if (!aim.done()) {
            aim.advance();
            player.setYRot(aim.yaw());
            player.setXRot(aim.pitch());
            if (!aim.done()) return null;
        }
        var hit = player.pick(player.blockInteractionRange(), 1, false);
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK)
            return "no line of sight at " + progress();
        boolean water = step.task == Task.WATER;
        if (water ? !block.getBlockPos().relative(block.getDirection()).equals(center)
                  : !block.getBlockPos().equals(step.pos) || block.getDirection() != Direction.UP)
            return "obstructed at " + progress();
        var mode = mc.gameMode;
        var hand = InteractionHand.MAIN_HAND;
        if (step.task == Task.DIG) {
            if (!digging) mode.startDestroyBlock(step.pos, block.getDirection());
            else mode.continueDestroyBlock(step.pos, block.getDirection());
            digging = true;
        } else {
            var result = water ? mode.useItem(player, hand) : mode.useItemOn(player, hand, block);
            if (!result.consumesAction()) return "rejected " + progress();
            verify = 1;
            cooldown = ThreadLocalRandom.current().nextInt(1, 4);
        }
        player.swing(hand, SwingAnimation.DEFAULT, false);
        return null;
    }
}
