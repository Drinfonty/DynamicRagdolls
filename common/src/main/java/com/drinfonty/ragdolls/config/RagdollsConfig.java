package com.drinfonty.ragdolls.config;

import com.drinfonty.ragdolls.RagdollsMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;

public class RagdollsConfig {
	private static final File CONFIG_FILE = new File("config", "ragdolls.json");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public boolean ragdollsEnabled = true;
	public String entityScope = "Humanoids"; // PlayersOnly, Humanoids
	public String jointStiffness = "Natural"; // Loose, Natural, Stiff
	public boolean waterBuoyancy = true;
	public boolean renderArmorAndItems = true;
	public boolean disappearSmokeParticles = true;
	public boolean groundDustParticles = true;
	public boolean collisionSounds = true;
	public int ragdollLifetimeSeconds = 15; // Range: 1 to 60 seconds
	public int maxActiveRagdolls = 32; // Range: 4 to 100
	public float knockbackMultiplier = 0.0f; // Range: 0.0 to 3.0
	public float gravityScale = 1.0f; // Range: 0.2 to 2.0
	public float bounciness = 0.08f; // Range: 0.0 to 0.8
	public float groundFriction = 0.90f; // Range: 0.1 to 1.0

	private static RagdollsConfig instance;

	public static RagdollsConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public static RagdollsConfig load() {
		RagdollsConfig config = null;
		if (CONFIG_FILE.exists()) {
			try (FileReader reader = new FileReader(CONFIG_FILE)) {
				config = GSON.fromJson(reader, RagdollsConfig.class);
			} catch (Exception e) {
				RagdollsMod.LOGGER.error("Failed to load config", e);
			}
		}
		if (config == null) {
			config = new RagdollsConfig();
		}

		config.validate();
		config.save();
		return config;
	}

	public void validate() {
		if (!"PlayersOnly".equals(this.entityScope) && !"Humanoids".equals(this.entityScope)) {
			this.entityScope = "Humanoids";
		}
		if (!"Loose".equals(this.jointStiffness) && !"Natural".equals(this.jointStiffness) && !"Stiff".equals(this.jointStiffness)) {
			this.jointStiffness = "Natural";
		}
		this.ragdollLifetimeSeconds = Math.max(1, Math.min(60, this.ragdollLifetimeSeconds));
		this.maxActiveRagdolls = Math.max(4, Math.min(100, this.maxActiveRagdolls));
		this.knockbackMultiplier = Math.max(0.0f, Math.min(3.0f, this.knockbackMultiplier));
		this.gravityScale = Math.max(0.2f, Math.min(2.0f, this.gravityScale));
		this.bounciness = Math.max(0.0f, Math.min(0.8f, this.bounciness));
		this.groundFriction = Math.max(0.1f, Math.min(1.0f, this.groundFriction));
	}

	public void save() {
		try {
			File parent = CONFIG_FILE.getParentFile();
			if (parent != null && !parent.exists()) {
				parent.mkdirs();
			}
			try (FileWriter writer = new FileWriter(CONFIG_FILE)) {
				GSON.toJson(this, writer);
			}
		} catch (Exception e) {
			RagdollsMod.LOGGER.error("Failed to save config", e);
		}
	}

	public void resetToDefaults() {
		this.ragdollsEnabled = true;
		this.entityScope = "Humanoids";
		this.jointStiffness = "Natural";
		this.waterBuoyancy = true;
		this.renderArmorAndItems = true;
		this.disappearSmokeParticles = true;
		this.groundDustParticles = true;
		this.collisionSounds = true;
		this.ragdollLifetimeSeconds = 15;
		this.maxActiveRagdolls = 32;
		this.knockbackMultiplier = 0.0f;
		this.gravityScale = 1.0f;
		this.bounciness = 0.08f;
		this.groundFriction = 0.90f;
	}

	public boolean isHumanoidsEnabled() {
		return "Humanoids".equalsIgnoreCase(this.entityScope);
	}

	public float getJointConeScale() {
		return switch (this.jointStiffness) {
			case "Loose" -> 1.35f;
			case "Stiff" -> 0.65f;
			default -> 1.0f;
		};
	}

	public int getSolverIterations() {
		return switch (this.jointStiffness) {
			case "Loose" -> 4;
			case "Stiff" -> 8;
			default -> 6;
		};
	}
}
