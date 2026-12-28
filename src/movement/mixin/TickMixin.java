package movement.mixin;

import movement.Agent;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class TickMixin {
    @Inject(method = "runTick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/MouseHandler;handleAccumulatedMovement()V", shift = At.Shift.AFTER))
    private void movementCamera(boolean render, CallbackInfo ci) {
        Agent.frame((Minecraft)(Object)this);
    }

    // Let the client handle the whole held attack, including its normal
    // multiplayer interaction and swing. Never synthesize a click on an entity.
    @ModifyVariable(method = "continueAttack", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private boolean movementDig(boolean held) {
        return held || Agent.holdAttack((Minecraft)(Object)this);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void movementTick(CallbackInfo ci) {
        Agent.tick((Minecraft)(Object)this);
    }
}
