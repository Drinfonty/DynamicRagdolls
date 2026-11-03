package com.drinfonty.ragdolls.neoforge;

import com.drinfonty.ragdolls.RagdollsMod;
import com.drinfonty.ragdolls.client.gui.RagdollsConfigScreen;
import com.drinfonty.ragdolls.neoforge.client.RagdollsNeoForgeClient;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@Mod(RagdollsMod.MOD_ID)
public class RagdollsNeoForge {
	public RagdollsNeoForge(ModContainer container, Dist dist) {
		RagdollsMod.init();
		if (dist.isClient()) {
			container.registerExtensionPoint(IConfigScreenFactory.class, (mc, parent) -> new RagdollsConfigScreen(parent));
			RagdollsNeoForgeClient.init();
		}
	}
}
