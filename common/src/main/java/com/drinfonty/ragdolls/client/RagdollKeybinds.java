package com.drinfonty.ragdolls.client;

import com.drinfonty.ragdolls.RagdollsMod;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

/**
 * Holds client keybindings for interacting with ragdolls.
 */
public final class RagdollKeybinds {
	public static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
		Identifier.fromNamespaceAndPath(RagdollsMod.MOD_ID, "general")
	);

	public static final KeyMapping GRAB_RAGDOLL = new KeyMapping(
		"key.ragdolls.grab",
		InputConstants.Type.MOUSE,
		InputConstants.MOUSE_BUTTON_RIGHT,
		CATEGORY
	);

	private RagdollKeybinds() {
	}
}
