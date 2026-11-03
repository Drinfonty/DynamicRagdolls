package com.drinfonty.ragdolls.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class RagdollsConfigTest {
	@Test
	void testDefaultsAndReset() {
		RagdollsConfig config = new RagdollsConfig();
		assertTrue(config.ragdollsEnabled);
		assertEquals("Humanoids", config.entityScope);
		assertTrue(config.isHumanoidsEnabled());
		assertEquals("Natural", config.jointStiffness);
		assertEquals(15, config.ragdollLifetimeSeconds);

		config.entityScope = "PlayersOnly";
		config.jointStiffness = "Loose";
		config.ragdollLifetimeSeconds = 45;
		assertFalse(config.isHumanoidsEnabled());
		assertTrue(config.getJointConeScale() > 1.0f);

		config.resetToDefaults();
		assertEquals("Humanoids", config.entityScope);
		assertEquals("Natural", config.jointStiffness);
		assertEquals(15, config.ragdollLifetimeSeconds);
	}

	@Test
	void testValidationClampsOutOfRangeValues() {
		RagdollsConfig config = new RagdollsConfig();
		config.entityScope = "InvalidScope";
		config.jointStiffness = "InvalidStiffness";
		config.ragdollLifetimeSeconds = -5;
		config.maxActiveRagdolls = 500;
		config.knockbackMultiplier = 99.0f;
		config.gravityScale = 0.01f;
		config.bounciness = 2.0f;
		config.groundFriction = -1.0f;

		config.validate();

		assertEquals("Humanoids", config.entityScope);
		assertEquals("Natural", config.jointStiffness);
		assertEquals(1, config.ragdollLifetimeSeconds);
		assertEquals(100, config.maxActiveRagdolls);
		assertEquals(3.0f, config.knockbackMultiplier, 1e-4f);
		assertEquals(0.2f, config.gravityScale, 1e-4f);
		assertEquals(0.8f, config.bounciness, 1e-4f);
		assertEquals(0.1f, config.groundFriction, 1e-4f);
	}
}
