package fixture;

import com.mojang.blaze3d.platform.Window;
import org.lwjgl.sdl.SDLVideo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

// The lab still renders real frames, without focusing or showing a desktop window.
@Mixin(Window.class)
abstract class HiddenMixin {
    @ModifyArg(method = "createWindow", index = 3, at = @At(value = "INVOKE",
        target = "Lcom/mojang/renderpearl/api/device/GpuBackend;createWindow(Ljava/lang/String;IIJ)J"))
    private long background(long flags) {
        return Boolean.getBoolean("movement.lab.hidden") ? flags | SDLVideo.SDL_WINDOW_HIDDEN : flags;
    }
}
