package movement.mixin;

import movement.Agent;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardInput.class)
abstract class InputMixin extends ClientInput {
    @Inject(method = "tick", at = @At("RETURN"))
    private void movementInput(CallbackInfo ci) {
        Input input = Agent.keys(keyPresses);
        if (input == null) return;
        keyPresses = input;
        moveVector = new Vec2((input.left() ? 1 : 0) - (input.right() ? 1 : 0),
            (input.forward() ? 1 : 0) - (input.backward() ? 1 : 0)).normalized();
    }
}
