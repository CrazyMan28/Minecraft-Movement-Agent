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
import net.minecraft.world.entity.player.Input;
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
    private int index, original, selected, verify;
    private final boolean resume;
    private final Direction right;
    private boolean approved, aiming, returning;
    private double offsetX, offsetZ;
    private int rowStart = -1;
    private double rowDepth, rowLead, clickWindow;
    private int sinceClick = 100, minimumInterval, pause, returnTicks;
    private boolean digging;
    boolean holdAttack(BlockHitResult hit) {
        return digging && safePlayer() && index < steps.size() && steps.get(index).task == Task.DIG
            && hit.getBlockPos().equals(center) && hit.getDirection() == Direction.UP
            && player.getMainHandItem().is(Items.IRON_SHOVEL) && valid(steps.get(index));
    }
    Input keys;

    Farm(Minecraft mc, Bridge.Command command) {
        this.mc = mc;
        player = mc.player;
        resume = command.resume();
        if (resume) {
            facing = switch (command.facing()) {
                case "north" -> Direction.NORTH;
                case "south" -> Direction.SOUTH;
                case "west" -> Direction.WEST;
                case "east" -> Direction.EAST;
                default -> throw new IllegalArgumentException();
            };
            center = BlockPos.containing(command.x(), command.y(), command.z());
            stand = center.above().relative(facing.getOpposite(), 2);
        } else {
            facing = player.getDirection();
            stand = player.blockPosition();
            center = stand.below().relative(facing, 2);
        }
        right = facing.getClockWise();
        steps.add(new Step(Task.DIG, center));
        steps.add(new Step(Task.WATER, center));
        // Start on the side the player is already lined up with. A partial
        // planting run starts at the other end of the tilling pass.
        double look = Motion.wrap(player.getYRot() - Motion.bearing(facing.getStepX(), facing.getStepZ()));
        double side = projection(right) + (resume ? 0 : 3 * Math.sin(Math.toRadians(look)));
        boolean mirror = side > 0;
        if (resume && !pending(steps.get(1))) {
            boolean needsHoe = false;
            for (int row = -1; row <= 1; row++)
                for (int col = -2; col <= 2; col++)
                    if (soil(center.relative(facing, row).relative(right, col))) needsHoe = true;
            if (!needsHoe) mirror = side < 0;
        }
        // Restart on the side where the hoe finished. Work far to near so
        // foreground seedlings don't hide the next target.
        for (Task task : List.of(Task.TILL, Task.PLANT)) {
            for (int row = 1; row >= -1; row--) {
                for (int col = -2; col <= 2; col++) {
                    int across = (row == 0) ^ (task == Task.PLANT) ^ mirror ? -col : col;
                    var pos = center.relative(facing, row).relative(right, across);
                    if (!pos.equals(center)) steps.add(new Step(task, pos));
                }
            }
        }
    }

    private boolean safePlayer() {
        return mc.player == player && mc.getConnection() != null && mc.level.dimension() == Level.OVERWORLD
            && mc.gameMode.getPlayerMode() == GameType.SURVIVAL && player.onGround()
            && !player.isUsingItem() && player.blockPosition().getY() == stand.getY()
            && Math.abs(projection(facing)) < .47 && Math.abs(projection(right)) < 2.5;
    }

    private double projection(Direction direction) {
        return (player.getX() - stand.getX() - .5) * direction.getStepX()
             + (player.getZ() - stand.getZ() - .5) * direction.getStepZ();
    }

    private int slot(Item item, int count) {
        var inventory = player.getInventory();
        for (int i = 0; i < 9; i++) {
            var stack = inventory.getItem(i);
            if (stack.getItem() == item && stack.getCount() >= (item == Items.WHEAT_SEEDS ? count : 1) &&
                (item != Items.IRON_HOE || stack.getMaxDamage() - stack.getDamageValue() > count)
                && (item != Items.IRON_SHOVEL || stack.getMaxDamage() - stack.getDamageValue() > 1)) return i;
        }
        return -1;
    }

    private boolean soil(BlockPos pos) {
        var block = mc.level.getBlockState(pos);
        return block.is(Blocks.GRASS_BLOCK) || block.is(Blocks.DIRT);
    }

    private boolean pending(Step step) {
        if (step.task == Task.DIG) return soil(center);
        return !done(step);
    }

    private int remaining(Task task) {
        return (int)steps.stream().filter(s -> s.task == task && pending(s)).count();
    }

    private String check() {
        if (!safePlayer() || player.getDeltaMovement().horizontalDistance() >= .015 ||
            (!resume && (facing != player.getDirection() || Math.abs(projection(right)) > .23
              || Math.abs(projection(facing)) > .23)))
            return "Check building access and stand still on the work strip in Overworld Survival";
        if (!soil(center.below()) || !mc.level.getBlockState(center.above()).isAir()
            || !(soil(center) || resume && (done(steps.get(0)) || done(steps.get(1)))))
            return "Expected a dirt base with room for one water source";
        for (Step step : steps) {
            BlockPos pos = step.pos;
            if (!mc.level.getWorldBorder().isWithinBounds(pos) || !mc.level.getBlockState(pos.above(2)).isAir())
                return "Plot obstructed at " + pos.toShortString();
            if (pos.equals(center)) continue;
            var above = mc.level.getBlockState(pos.above());
            boolean tilled = mc.level.getBlockState(pos).is(Blocks.FARMLAND);
            if (!(soil(pos) && above.isAir() || resume && tilled && (above.isAir() || above.is(Blocks.WHEAT))))
                return "Unexpected block at " + pos.toShortString();
        }
        for (int col = -2; col <= 2; col++) {
            var pos = stand.relative(right, col);
            if (!Agent.clear(mc, pos)) return "Need a clear, level work strip beside the plot";
        }
        if (steps.stream().noneMatch(this::pending)) return "Already planted";
        for (Task task : Task.values()) {
            int needed = remaining(task);
            if (needed > 0 && slot(task.item, needed) < 0)
                return "Missing supply or low durability: " + task.item + " (" + needed + ")";
        }
        return null;
    }

    Map<String, Object> plan() {
        String issue = check();
        if (issue != null) return Map.of("possible", false, "reason", issue);
        approved = true;
        return Map.of("possible", true, "plan", id, "facing", facing.toString(),
            "water", center.toShortString(), "firstCorner", center.relative(facing).relative(right, -2).toShortString(),
            "oppositeCorner", center.relative(facing, -1).relative(right, 2).toShortString(),
            "changes", Map.of("dig", remaining(Task.DIG), "water", remaining(Task.WATER),
                "till", remaining(Task.TILL), "plant", remaining(Task.PLANT)));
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
        if (returning) return "checking farm";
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

    private void face(Step step, Motion.Hand hand) {
        var random = ThreadLocalRandom.current();
        if (!aiming) {
            offsetX = random.nextDouble(-.08, .08);
            offsetZ = random.nextDouble(-.08, .08);
        }
        var pos = step.pos;
        var velocity = player.getDeltaMovement();
        double dx = pos.getX() + .5 + offsetX - player.getX() - velocity.x;
        double dz = pos.getZ() + .5 + offsetZ - player.getZ() - velocity.z;
        double dy = player.getEyeY() - pos.getY() - switch (step.task) {
            case PLANT -> .9375;
            case WATER -> .79;
            default -> 1.0;
        };
        double yaw = Motion.bearing(dx, dz);
        double pitch = Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        if (!aiming) hand.aim(yaw, pitch, random.nextDouble(.93, 1.10));
        else hand.track(yaw, pitch);
        aiming = true;
    }

    // Hold a strafe across a run of soil. Let new squares pass under the
    // crosshair instead of flicking at each one and counter-turning as we walk.
    private boolean sweep(Step step, int col, int depth, Motion.Hand hand) {
        int start = index;
        while (!stepChanged(start)) start--;
        int end = index;
        while (end + 1 < steps.size() && !stepChanged(end + 1)) end++;
        int direction = Integer.signum(column(steps.get(end)) - column(steps.get(start)));
        var random = ThreadLocalRandom.current();
        boolean entering = start != rowStart;
        if (entering) {
            rowStart = start;
            rowDepth = random.nextDouble(-.12, .12);
            rowLead = random.nextDouble(-.045, .14);
        }
        if (!aiming) clickWindow = random.nextDouble(.19, .37);
        double along = projection(right);
        double forward = projection(facing);
        double gap = col - along;
        boolean aligning = index == start && direction * gap < -.35;
        // On entry, or after resuming at a gap, glance down the row.
        // While passing over soil the feet do most of the aiming.
        double lead = rowLead * direction + Motion.limit(forward * .45, -.09, .09) * direction;
        double across = lead + Motion.limit(gap * .26, -.45, .45)
                              * Motion.limit((Math.abs(gap) - .5) / 1.25, 0, 1);
        double ahead = depth - forward + rowDepth;
        double height = player.getEyeY() - step.pos.getY() - (step.task == Task.PLANT ? .9375 : 1);
        double yaw = Motion.bearing(facing.getStepX(), facing.getStepZ())
                   + Math.toDegrees(Math.atan2(across, ahead));
        double pitch = Math.toDegrees(Math.atan2(height, Math.hypot(across, ahead)));
        if (entering) hand.aim(yaw, pitch, random.nextDouble(.92, 1.07));
        else hand.track(yaw, pitch);
        aiming = true;
        if (pause > 0) return false;
        // Brake for the end of a pass, a missing confirmation or a late click.
        // Keep the key down between adjacent blocks, including across water.
        boolean late = direction * gap < -.18;
        double destination = aligning || late || index == end ? col : column(steps.get(end));
        shift(destination * .97);
        return Math.abs(gap - across) < clickWindow || (keys == null && Math.abs(gap) < .46);
    }

    private int column(Step step) {
        return (step.pos.getX() - center.getX()) * right.getStepX()
             + (step.pos.getZ() - center.getZ()) * right.getStepZ();
    }

    // Follow the row without stepping onto tilled soil. Predict where ground
    // friction will leave us after releasing a key, then correct sideways.
    private void shift(double target) {
        var velocity = player.getDeltaMovement();
        double dx = stand.getX() + .5 + target * right.getStepX() - player.getX() - velocity.x * 2.2;
        double dz = stand.getZ() + .5 + target * right.getStepZ() - player.getZ() - velocity.z * 2.2;
        double distance = Math.hypot(dx, dz);
        // One more key tap would travel roughly .216 blocks. Leave a dead
        // band wider than half a tap so adjacent ticks cannot reverse forever.
        if (distance < (returning ? .145 : .22)) return;
        double along = dx * right.getStepX() + dz * right.getStepZ();
        double across = dx * facing.getStepX() + dz * facing.getStepZ();
        double correction = Motion.limit(across * 1.8, -.45, .45);
        double course = Motion.bearing(along * right.getStepX() + correction * facing.getStepX(),
            along * right.getStepZ() + correction * facing.getStepZ());
        keys = Agent.steer(mc, course, false, false, .42);
    }

    String tick(Motion.Hand hand) {
        keys = null;
        sinceClick++;
        var inventory = player.getInventory();
        if (!safePlayer() || selected != inventory.getSelectedSlot() || player.horizontalCollision)
            return "interrupted";
        if (pause > 0) pause--;
        if (verify > 0 || digging) {
            if (done(steps.get(index))) {
                if (digging) mc.gameMode.stopDestroyBlock();
                digging = false;
                verify = 0;
                aiming = false;
                index++;
                if (index < steps.size()) {
                    Step next = steps.get(index);
                    // The eyes can lead the feet through a reversal. Keep
                    // aiming during tool changes, even while coasting.
                    if (stepChanged(index)) {
                        boolean switchTool = steps.get(index-1).task != next.task;
                        pause = switchTool ? 3 : player.getDeltaMovement().horizontalDistance() > .08 ? 2 : 1;
                    }
                }
            } else if (verify > 0) return ++verify > 25 ? "unconfirmed " + progress() : null;
        }
        while (index < steps.size() && !pending(steps.get(index))) index++;
        if (index == steps.size()) {
            if (!returning) {
                returning = true;
                hand.aim(Motion.bearing(facing.getStepX(), facing.getStepZ()), 32, .95);
            }
            if (++returnTicks > 60) return "work strip blocked";
            shift(0);
            if (keys != null || player.getDeltaMovement().horizontalDistance() >= .012
                || hand.distance() > 1) return null;
            if (Math.hypot(projection(right), projection(facing)) > .2) return "work strip blocked";
            return steps.stream().skip(1).allMatch(this::done) ? "complete" : "farm changed";
        }
        Step step = steps.get(index);
        if (!valid(step)) return "site changed at " + progress();
        if (!aiming) {
            int next = slot(step.task.item, 1);
            if (next < 0) return "missing supply at " + progress();
            boolean switched = selected != next;
            inventory.setSelectedSlot(selected = next);
            minimumInterval = switched ? 6 : stepChanged(index) ? 5 : 3;
        }
        if (player.getMainHandItem().getItem() != step.task.item) return "item changed";
        int depth = (step.pos.getX() - stand.getX()) * facing.getStepX()
                  + (step.pos.getZ() - stand.getZ()) * facing.getStepZ();
        boolean water = step.task == Task.WATER;
        boolean precise = water || step.task == Task.DIG;
        if (precise) {
            face(step, hand);
            if (pause > 0) return null;
            if (!digging) shift(0);
            if (keys != null || player.getDeltaMovement().horizontalDistance() >= .012) return null;
        } else if (!sweep(step, column(step), depth, hand)) return null;
        if (sinceClick < minimumInterval || hand.distance() > (precise ? .65 : 5)
            || hand.speed() > (precise ? 20 : 150)) return null;
        var hit = player.pick(player.blockInteractionRange(), 1, false);
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK ||
            (water ? !block.getBlockPos().relative(block.getDirection()).equals(center)
                   : !block.getBlockPos().equals(step.pos) || block.getDirection() != Direction.UP)) {
            if (keys != null || !hand.settled()) return null;
            return "obstructed at " + progress();
        }
        var mode = mc.gameMode;
        var main = InteractionHand.MAIN_HAND;
        if (step.task == Task.DIG) {
            digging = true;
            return null;
        } else {
            var result = water ? mode.useItem(player, main) : mode.useItemOn(player, main, block);
            if (!result.consumesAction()) return "rejected " + progress();
            verify = 1;
            sinceClick = 0;
        }
        player.swing(main, SwingAnimation.DEFAULT, false);
        return null;
    }

    private boolean stepChanged(int next) {
        if (next == 0) return true;
        Step a = steps.get(next-1), b = steps.get(next);
        return a.task != b.task || (a.pos.getX() - b.pos.getX()) * facing.getStepX()
            + (a.pos.getZ() - b.pos.getZ()) * facing.getStepZ() != 0;
    }
}
