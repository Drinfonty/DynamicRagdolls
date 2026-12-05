package com.drinfonty.ragdolls.client.mixin;

import com.drinfonty.ragdolls.client.ClientRagdollManager;
import com.drinfonty.ragdolls.client.RagdollKeybinds;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MinecraftClientGrabMixin {
	@Inject(method = "handleKeybinds", at = @At("HEAD"))
	private void ragdolls$onHandleKeybinds(CallbackInfo ci) {
		Minecraft self = (Minecraft) (Object) this;
		ClientRagdollManager.get().handleGrabInput(self);
	}

	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void ragdolls$onStartUseItem(CallbackInfo ci) {
		Minecraft self = (Minecraft) (Object) this;
		if (ClientRagdollManager.get().isGrabbing()
			&& self.options != null
			&& self.options.keyUse.same(RagdollKeybinds.GRAB_RAGDOLL)) {
			ci.cancel();
		}
	}
}
