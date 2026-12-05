package com.drinfonty.ragdolls.client.mixin;

import com.drinfonty.ragdolls.client.RagdollKeybinds;
import java.util.Arrays;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Options.class)
public class OptionsMixin {
	@Shadow
	@Final
	@Mutable
	public KeyMapping[] keyMappings;

	@Inject(method = "load", at = @At("HEAD"))
	private void ragdolls$registerKeyMappings(CallbackInfo ci) {
		if (this.keyMappings == null) {
			return;
		}
		for (KeyMapping existing : this.keyMappings) {
			if (existing == RagdollKeybinds.GRAB_RAGDOLL) {
				return;
			}
		}
		KeyMapping[] expanded = Arrays.copyOf(this.keyMappings, this.keyMappings.length + 1);
		expanded[this.keyMappings.length] = RagdollKeybinds.GRAB_RAGDOLL;
		this.keyMappings = expanded;
	}
}
