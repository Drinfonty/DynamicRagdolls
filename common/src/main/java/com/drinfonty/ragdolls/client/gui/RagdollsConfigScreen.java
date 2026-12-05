package com.drinfonty.ragdolls.client.gui;

import com.drinfonty.ragdolls.config.RagdollsConfig;
import java.util.function.DoubleConsumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class RagdollsConfigScreen extends Screen {
	private final Screen parent;

	public RagdollsConfigScreen(Screen parent) {
		super(Component.literal("Ragdolls Configuration"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		RagdollsConfig config = RagdollsConfig.get();

		int buttonWidth = 230;
		int buttonHeight = 20;
		int x = (this.width - buttonWidth) / 2;
		int startY = this.height / 2 - 102;
		int colWidth = 112;
		int leftX = x;
		int rightX = x + 118;

		// Row 0 Left: Toggle Ragdolls Enabled
		this.addRenderableWidget(Button.builder(
			getEnabledMessage(config),
			btn -> {
				config.ragdollsEnabled = !config.ragdollsEnabled;
				btn.setMessage(getEnabledMessage(config));
			}
		).bounds(leftX, startY, colWidth, buttonHeight).build());

		// Row 0 Right: Toggle Entity Scope (PlayersOnly vs Humanoids)
		this.addRenderableWidget(Button.builder(
			getScopeMessage(config),
			btn -> {
				config.entityScope = config.isHumanoidsEnabled() ? "PlayersOnly" : "Humanoids";
				btn.setMessage(getScopeMessage(config));
			}
		).bounds(rightX, startY, colWidth, buttonHeight).build());

		// Row 1 Left: Toggle Joint Stiffness
		this.addRenderableWidget(Button.builder(
			getStiffnessMessage(config),
			btn -> {
				config.jointStiffness = switch (config.jointStiffness) {
					case "Loose" -> "Natural";
					case "Natural" -> "Stiff";
					default -> "Loose";
				};
				btn.setMessage(getStiffnessMessage(config));
			}
		).bounds(leftX, startY + 24, colWidth, buttonHeight).build());

		// Row 1 Right: Toggle Water Buoyancy
		this.addRenderableWidget(Button.builder(
			getBuoyancyMessage(config),
			btn -> {
				config.waterBuoyancy = !config.waterBuoyancy;
				btn.setMessage(getBuoyancyMessage(config));
			}
		).bounds(rightX, startY + 24, colWidth, buttonHeight).build());

		// Row 2 Left: Toggle Armor & Items
		this.addRenderableWidget(Button.builder(
			getArmorMessage(config),
			btn -> {
				config.renderArmorAndItems = !config.renderArmorAndItems;
				btn.setMessage(getArmorMessage(config));
			}
		).bounds(leftX, startY + 48, colWidth, buttonHeight).build());

		// Row 2 Right: Toggle Disappear Smoke
		this.addRenderableWidget(Button.builder(
			getSmokeMessage(config),
			btn -> {
				config.disappearSmokeParticles = !config.disappearSmokeParticles;
				btn.setMessage(getSmokeMessage(config));
			}
		).bounds(rightX, startY + 48, colWidth, buttonHeight).build());

		// Row 3 Left: Toggle Ground Dust Particles
		this.addRenderableWidget(Button.builder(
			getDustMessage(config),
			btn -> {
				config.groundDustParticles = !config.groundDustParticles;
				btn.setMessage(getDustMessage(config));
			}
		).bounds(leftX, startY + 72, colWidth, buttonHeight).build());

		// Row 3 Right: Toggle Collision Sounds
		this.addRenderableWidget(Button.builder(
			getSoundsMessage(config),
			btn -> {
				config.collisionSounds = !config.collisionSounds;
				btn.setMessage(getSoundsMessage(config));
			}
		).bounds(rightX, startY + 72, colWidth, buttonHeight).build());

		// Row 4 Left: Slider for Ragdoll Lifetime (1s - 60s)
		this.addRenderableWidget(new ConfigSlider(
			leftX, startY + 96, colWidth, buttonHeight,
			(config.ragdollLifetimeSeconds - 1) / 59.0,
			val -> config.ragdollLifetimeSeconds = 1 + (int) Math.round(val * 59.0),
			() -> Component.literal("Lifetime: " + config.ragdollLifetimeSeconds + "s")
		));

		// Row 4 Right: Slider for Knockback Force (0.2x - 3.0x)
		this.addRenderableWidget(new ConfigSlider(
			rightX, startY + 96, colWidth, buttonHeight,
			(config.knockbackMultiplier - 0.2f) / 2.8f,
			val -> config.knockbackMultiplier = 0.2f + (float) (val * 2.8f),
			() -> Component.literal("Knockback: " + (Math.round(config.knockbackMultiplier * 10.0f) / 10.0f) + "x")
		));

		// Row 5 Left: Slider for Gravity Scale (0.2x - 2.0x)
		this.addRenderableWidget(new ConfigSlider(
			leftX, startY + 120, colWidth, buttonHeight,
			(config.gravityScale - 0.2f) / 1.8f,
			val -> config.gravityScale = 0.2f + (float) (val * 1.8f),
			() -> Component.literal("Gravity: " + (Math.round(config.gravityScale * 10.0f) / 10.0f) + "x")
		));

		// Row 5 Right: Slider for Bounciness (0.0 - 0.8)
		this.addRenderableWidget(new ConfigSlider(
			rightX, startY + 120, colWidth, buttonHeight,
			config.bounciness / 0.8f,
			val -> config.bounciness = (float) (val * 0.8f),
			() -> Component.literal("Bounce: " + Math.round(config.bounciness * 100.0f) + "%")
		));

		// Row 6 Left: Slider for Ground Friction (0.1 - 1.0)
		this.addRenderableWidget(new ConfigSlider(
			leftX, startY + 144, colWidth, buttonHeight,
			(config.groundFriction - 0.1f) / 0.9f,
			val -> config.groundFriction = 0.1f + (float) (val * 0.9f),
			() -> Component.literal("Friction: " + Math.round(config.groundFriction * 100.0f) + "%")
		));

		// Row 6 Right: Slider for Max Active Ragdolls (4 - 100)
		this.addRenderableWidget(new ConfigSlider(
			rightX, startY + 144, colWidth, buttonHeight,
			(config.maxActiveRagdolls - 4) / 96.0,
			val -> config.maxActiveRagdolls = 4 + (int) Math.round(val * 96.0),
			() -> Component.literal("Max: " + config.maxActiveRagdolls)
		));

		// Row 7 Left: Reset
		this.addRenderableWidget(Button.builder(
			Component.literal("Reset"),
			btn -> {
				config.resetToDefaults();
				this.rebuildWidgets();
			}
		).bounds(leftX, startY + 170, colWidth, buttonHeight).build());

		// Row 7 Right: Done
		this.addRenderableWidget(Button.builder(
			Component.literal("Done"),
			btn -> {
				config.save();
				this.onClose();
			}
		).bounds(rightX, startY + 170, colWidth, buttonHeight).build());
	}

	private static final class ConfigSlider extends AbstractSliderButton {
		private final DoubleConsumer onApply;
		private final Supplier<Component> labelSupplier;

		ConfigSlider(
			int x,
			int y,
			int width,
			int height,
			double initialValue,
			DoubleConsumer onApply,
			Supplier<Component> labelSupplier
		) {
			super(x, y, width, height, Component.empty(), Math.max(0.0, Math.min(1.0, initialValue)));
			this.onApply = onApply;
			this.labelSupplier = labelSupplier;
			this.updateMessage();
		}

		@Override
		protected void updateMessage() {
			this.setMessage(this.labelSupplier.get());
		}

		@Override
		protected void applyValue() {
			this.onApply.accept(this.value);
		}
	}

	private static Component getEnabledMessage(RagdollsConfig config) {
		return Component.literal("Ragdolls: " + (config.ragdollsEnabled ? "ON" : "OFF"));
	}

	private static Component getScopeMessage(RagdollsConfig config) {
		return Component.literal("Targets: " + (config.isHumanoidsEnabled() ? "Humanoids" : "Players"));
	}

	private static Component getStiffnessMessage(RagdollsConfig config) {
		return Component.literal("Joints: " + config.jointStiffness);
	}

	private static Component getBuoyancyMessage(RagdollsConfig config) {
		return Component.literal("Buoyancy: " + (config.waterBuoyancy ? "ON" : "OFF"));
	}

	private static Component getArmorMessage(RagdollsConfig config) {
		return Component.literal("Equipment: " + (config.renderArmorAndItems ? "ON" : "OFF"));
	}

	private static Component getSmokeMessage(RagdollsConfig config) {
		return Component.literal("Death Smoke: " + (config.disappearSmokeParticles ? "ON" : "OFF"));
	}

	private static Component getDustMessage(RagdollsConfig config) {
		return Component.literal("Ground Dust: " + (config.groundDustParticles ? "ON" : "OFF"));
	}

	private static Component getSoundsMessage(RagdollsConfig config) {
		return Component.literal("Hit Sounds: " + (config.collisionSounds ? "ON" : "OFF"));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor extractor, int mouseX, int mouseY, float partialTick) {
		this.extractTransparentBackground(extractor);
		extractor.centeredText(this.font, this.title, this.width / 2, 16, 0xFFFFFF);
		super.extractRenderState(extractor, mouseX, mouseY, partialTick);
	}

	@Override
	public void onClose() {
		RagdollsConfig.get().save();
		if (this.minecraft != null) {
			this.minecraft.setScreenAndShow(this.parent);
		}
	}
}
