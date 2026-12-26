package movement.mixin;

import movement.Agent;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class TickMixin {
    // Keep the vanilla break progress between held shovel strokes.
    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void movementDig(boolean held, CallbackInfo ci) {
        if (Agent.digging() && !held) ci.cancel();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void movementTick(CallbackInfo ci) {
        Agent.tick((Minecraft)(Object)this);
    }
}
