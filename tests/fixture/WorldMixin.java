package fixture;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Packaged only by the live test. Refuse to load an existing save.
@Mixin(Minecraft.class)
abstract class WorldMixin {
    @Unique private boolean requested;
    @Unique private int movementFrames;
    @Unique private int age;
    @Unique private boolean planted;
    @Unique private boolean stocked;
    @Unique private BlockPos coop;
    @Unique private final StringBuilder movementSamples = new StringBuilder();

    @Inject(method = "renderFrame", at = @At("HEAD"))
    private void sampleView(boolean render, CallbackInfo ci) {
        Minecraft mc = (Minecraft)(Object)this;
        if (!planted || mc.player == null || movementSamples.length() > 4_000_000) return;
        var p = mc.player;
        movementSamples.append(System.nanoTime()).append(',').append(p.getX()).append(',')
            .append(p.getZ()).append(',').append(p.getYRot()).append(',').append(p.getXRot())
            .append(',').append(p.getInventory().getSelectedSlot()).append('\n');
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void testWorld(CallbackInfo ci) {
        Minecraft mc = (Minecraft)(Object)this;
        Path dir = mc.gameDirectory.toPath();
        if (!Files.isRegularFile(dir.resolve(".fresh-movement-test"))
            || Files.exists(dir.resolve("demo-complete"))) return;
        if (!requested && mc.gui.screen() instanceof TitleScreen title && mc.gui.overlay() == null) {
            if (Files.exists(dir.resolve("saves/MovementLab"))) throw new IllegalStateException("Existing world");
            requested = true;
            mc.options.pauseOnLostFocus = false;
            mc.options.renderDistance().set(5);
            mc.options.simulationDistance().set(5);
            var settings = new LevelSettings(Files.exists(dir.resolve("coop")) ? "Automatic Egg Farm" :
                Files.exists(dir.resolve("farm-only")) ? "Wheat Farm Demo" : "MovementLab", GameType.SURVIVAL,
                new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false),
                false, WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel("MovementLab", settings,
                new WorldOptions(7341L, false, false),
                registry -> registry.getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), title);
        }
        if (!requested || mc.player == null || mc.gui.screen() != null) return;
        mc.options.setCameraType(Files.exists(dir.resolve("first-person"))
            ? CameraType.FIRST_PERSON : CameraType.THIRD_PERSON_BACK);
        if (!planted && mc.player.onGround() && mc.hasSingleplayerServer()) {
            planted = true;
            BlockPos origin = mc.player.blockPosition();
            if (Files.exists(dir.resolve("coop"))) coop = origin.north(3);
            var server = mc.getSingleplayerServer();
            server.execute(() -> {
                var level = server.overworld();
                var lab = server.getPlayerList().getPlayers().getFirst();
                var inventory = lab.getInventory();
                if (coop != null) {
                    inventory.setItem(0, new ItemStack(Items.BARREL));
                    inventory.setItem(1, new ItemStack(Items.HOPPER));
                    inventory.setItem(2, new ItemStack(Items.GLASS, 8));
                    inventory.setItem(3, new ItemStack(Items.STRIPPED_SPRUCE_LOG, 9));
                    inventory.setItem(5, new ItemStack(Items.STONE_BRICKS, 8));
                    inventory.setItem(6, new ItemStack(Items.LANTERN, 2));
                    return;
                }
                inventory.setItem(0, new ItemStack(Items.IRON_SHOVEL));
                inventory.setItem(1, new ItemStack(Items.WATER_BUCKET));
                inventory.setItem(2, new ItemStack(Items.IRON_HOE));
                boolean farmOnly = Files.exists(dir.resolve("farm-only"));
                inventory.setItem(3, new ItemStack(Items.WHEAT_SEEDS, farmOnly ? 42 : 14));
                if (farmOnly) {
                    inventory.setItem(4, new ItemStack(Items.WATER_BUCKET));
                    inventory.setItem(5, new ItemStack(Items.WATER_BUCKET));
                    inventory.setItem(6, new ItemStack(Items.DIRT, 2));
                    return;
                }
                for (int x : new int[]{-5, -4, 8, 9}) {
                    for (int z = -5; z <= 14; z++) {
                        BlockPos row = origin.offset(x, 0, z);
                        level.setBlockAndUpdate(row.below(), Blocks.FARMLAND.defaultBlockState()
                            .setValue(FarmlandBlock.MOISTURE, 7));
                        level.setBlockAndUpdate(row, Blocks.WHEAT.defaultBlockState()
                            .setValue(CropBlock.AGE, 7));
                    }
                }
                for (int x = -3; x <= 7; x++) {
                    level.setBlockAndUpdate(origin.offset(x, -1, 12), Blocks.AIR.defaultBlockState());
                    level.setBlockAndUpdate(origin.offset(x, 0, 14), Blocks.HAY_BLOCK.defaultBlockState());
                }
            });
        }
        if (coop != null && Files.exists(dir.resolve("stock")) && !Files.exists(dir.resolve("collected"))
            && mc.hasSingleplayerServer()) {
            var server = mc.getSingleplayerServer();
            server.execute(() -> {
                var world = server.overworld();
                if (!world.getBlockState(coop).is(Blocks.HOPPER)
                    || world.getBlockState(coop).getValue(net.minecraft.world.level.block.HopperBlock.FACING) != Direction.NORTH
                    || !(world.getBlockEntity(coop.north()) instanceof net.minecraft.world.level.block.entity.BarrelBlockEntity barrel)) return;
                for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                    if (x == 0 && z == 0) continue;
                    boolean corner = x*z != 0;
                    if (!world.getBlockState(coop.offset(x,1,z)).is(corner ? Blocks.STRIPPED_SPRUCE_LOG : Blocks.GLASS)) return;
                    if (!world.getBlockState(coop.offset(x,0,z)).is(corner ? Blocks.STRIPPED_SPRUCE_LOG :
                        z == -1 ? Blocks.BARREL : Blocks.GLASS)) return;
                }
                if (!world.getBlockState(coop.above(2)).is(Blocks.GLASS)
                    || !world.getBlockState(coop.north().above(2)).is(Blocks.STRIPPED_SPRUCE_LOG)) return;
                // Supply test livestock only after the player completes the pen.
                // Speed up the first lay. Drops and transport are entirely vanilla.
                if (!stocked) {
                    stocked = true;
                    for (int n = 0; n < 3; n++) {
                        var hen = net.minecraft.world.entity.EntityTypes.CHICKEN.spawn(world, coop.above(),
                            net.minecraft.world.entity.EntitySpawnReason.EVENT);
                        if (hen != null) hen.eggTime = 55 + n * 30;
                    }
                }
                if (barrel.getItem(0).getCount() >= 3 && !Files.exists(dir.resolve("collected"))
                    && world.getEntitiesOfClass(net.minecraft.world.entity.animal.chicken.Chicken.class,
                        new net.minecraft.world.phys.AABB(coop.above())).size() == 3) {
                    try { Files.writeString(dir.resolve("collected"), barrel.getItem(0).toString()); }
                    catch (Exception e) { throw new RuntimeException(e); }
                }
            });
        }
        if (Files.exists(dir.resolve("verify-farm")) && !Files.exists(dir.resolve("farm-passed"))
            && mc.hasSingleplayerServer()) {
            var origin = mc.player.blockPosition().below();
            var server = mc.getSingleplayerServer();
            server.execute(() -> {
                var world = server.overworld();
                int plants = 0;
                int plots = Files.exists(dir.resolve("farm-only")) ? 3 : 1;
                Direction facing = Files.exists(dir.resolve("east")) ? Direction.EAST
                    : Files.exists(dir.resolve("south")) ? Direction.SOUTH
                    : Files.exists(dir.resolve("west")) ? Direction.WEST : Direction.NORTH;
                Direction right = facing.getClockWise();
                for (int i = 0; i < plots; i++) {
                    var base = origin.relative(right, -i * 5);
                    if (!world.getFluidState(base.relative(facing, 2)).isSourceOfType(net.minecraft.world.level.material.Fluids.WATER)) return;
                    for (int x = -2; x <= 2; x++) {
                        for (int z = 1; z <= 3; z++) {
                            var soil = base.relative(right, x).relative(facing, z);
                            if (world.getBlockState(soil).is(Blocks.FARMLAND)
                                && world.getBlockState(soil.above()).is(Blocks.WHEAT)) plants++;
                        }
                    }
                }
                if (plants == 14 * plots && !Files.exists(dir.resolve("farm-passed"))) {
                    try { Files.createFile(dir.resolve("farm-passed")); }
                    catch (Exception e) { throw new RuntimeException(e); }
                }
            });
        }
        if (Files.exists(dir.resolve("finish"))) {
            try { Files.writeString(dir.resolve("frames.csv"), movementSamples); }
            catch (Exception e) { throw new RuntimeException(e); }
            mc.stop();
            return;
        }
        if (++age % (Files.exists(dir.resolve("first-person")) ? 1 : 2) == 0
            && Files.exists(dir.resolve("record")) && movementFrames < 1200) {
            Path frame = dir.resolve("frame%04d.png".formatted(movementFrames++));
            Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
                java.util.concurrent.CompletableFuture.runAsync(() -> {
                    try (image) {
                        image.writeToFile(frame);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
            });
        }
    }
}
