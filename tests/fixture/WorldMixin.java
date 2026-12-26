package fixture;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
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

    @Inject(method = "tick", at = @At("TAIL"))
    private void testWorld(CallbackInfo ci) {
        Minecraft mc = (Minecraft)(Object)this;
        Path dir = mc.gameDirectory.toPath();
        if (!Files.isRegularFile(dir.resolve(".fresh-movement-test"))) return;
        if (!requested && mc.gui.screen() instanceof TitleScreen title && mc.gui.overlay() == null) {
            if (Files.exists(dir.resolve("saves/MovementLab"))) throw new IllegalStateException("Existing world");
            requested = true;
            mc.options.pauseOnLostFocus = false;
            mc.options.renderDistance().set(5);
            mc.options.simulationDistance().set(5);
            var settings = new LevelSettings("MovementLab", GameType.SURVIVAL,
                new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false),
                false, WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel("MovementLab", settings,
                new WorldOptions(7341L, false, false),
                registry -> registry.getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), title);
        }
        if (!requested || mc.player == null || mc.gui.screen() != null) return;
        mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        if (!planted && mc.player.onGround() && mc.hasSingleplayerServer()) {
            planted = true;
            BlockPos origin = mc.player.blockPosition();
            var server = mc.getSingleplayerServer();
            server.execute(() -> {
                var level = server.overworld();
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
        if (Files.exists(dir.resolve("finish"))) {
            mc.stop();
            return;
        }
        if (++age % 2 == 0 && Files.exists(dir.resolve("record")) && movementFrames < 1200) {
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
