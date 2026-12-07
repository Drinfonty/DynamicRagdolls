package com.drinfonty.ragdolls.client;

import com.drinfonty.ragdolls.RagdollsMod;
import com.drinfonty.ragdolls.config.RagdollsConfig;
import com.drinfonty.ragdolls.physics.RagdollParticle;
import com.drinfonty.ragdolls.physics.RagdollSkeleton;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Manages active client-side ragdolls, death impulse computation, physics ticking, and expiration.
 */
public final class ClientRagdollManager {
	private static final ClientRagdollManager INSTANCE = new ClientRagdollManager();
	private static final double MAX_GRAB_REACH = 4.0;

	private final Map<Integer, RagdollInstance> ragdollsByEntityId = new LinkedHashMap<>();
	private int grabbedEntityId = -1;
	private int grabbedParticleIndex = -1;
	private double grabDistance = 2.0;
	private boolean wasGrabKeyDown = false;

	private ClientRagdollManager() {
	}

	public static ClientRagdollManager get() {
		return INSTANCE;
	}

	public synchronized boolean hasActiveRagdollForEntity(int entityId) {
		return this.ragdollsByEntityId.containsKey(entityId);
	}

	public synchronized Collection<RagdollInstance> getActiveRagdolls() {
		return List.copyOf(this.ragdollsByEntityId.values());
	}

	public synchronized int getActiveCount() {
		return this.ragdollsByEntityId.size();
	}

	public synchronized boolean isGrabbing() {
		return this.grabbedEntityId != -1 && this.ragdollsByEntityId.containsKey(this.grabbedEntityId);
	}

	public synchronized void releaseGrab() {
		if (this.grabbedEntityId != -1) {
			RagdollInstance instance = this.ragdollsByEntityId.get(this.grabbedEntityId);
			if (instance != null) {
				instance.getSkeleton().clearGrab();
			}
			this.grabbedEntityId = -1;
			this.grabbedParticleIndex = -1;
		}
	}

	public synchronized void handleGrabInput(Minecraft mc) {
		while (RagdollKeybinds.GRAB_RAGDOLL.consumeClick()) {
			// Drain click counter; hold state is tracked via isDown()
		}

		if (mc == null
			|| mc.player == null
			|| mc.level == null
			|| mc.mouseHandler == null
			|| !mc.mouseHandler.isMouseGrabbed()
			|| !mc.player.isAlive()
			|| mc.player.isSpectator()
			|| !RagdollsConfig.get().ragdollsEnabled) {
			releaseGrab();
			this.wasGrabKeyDown = false;
			return;
		}

		boolean keyDown = RagdollKeybinds.GRAB_RAGDOLL.isDown();
		if (!keyDown) {
			releaseGrab();
			this.wasGrabKeyDown = false;
			return;
		}

		if (!this.wasGrabKeyDown) {
			this.wasGrabKeyDown = true;
			if (!mc.player.isUsingItem() && !this.ragdollsByEntityId.isEmpty()) {
				Vec3 eyePos = mc.player.getEyePosition(1.0f);
				Vec3 lookVec = mc.player.getViewVector(1.0f);
				Vec3 rayEnd = eyePos.add(lookVec.scale(MAX_GRAB_REACH));
				BlockHitResult blockHit = mc.level.clip(new ClipContext(
					eyePos, rayEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player
				));
				double maxRayDist = MAX_GRAB_REACH;
				if (blockHit != null && blockHit.getType() != HitResult.Type.MISS) {
					maxRayDist = Math.min(MAX_GRAB_REACH, eyePos.distanceTo(blockHit.getLocation()) + 0.15);
				}

				RagdollInstance bestInstance = null;
				RagdollSkeleton.RaycastHit bestHit = null;
				for (RagdollInstance instance : this.ragdollsByEntityId.values()) {
					RagdollSkeleton.RaycastHit hit = instance.getSkeleton().raycastParticle(
						eyePos.x, eyePos.y, eyePos.z,
						lookVec.x, lookVec.y, lookVec.z,
						maxRayDist
					);
					if (hit != null && (bestHit == null || hit.distance() < bestHit.distance())) {
						bestHit = hit;
						bestInstance = instance;
					}
				}

				if (bestInstance != null && bestHit != null) {
					this.grabbedEntityId = bestInstance.getEntityId();
					this.grabbedParticleIndex = bestHit.particleIndex();
					this.grabDistance = Mth.clamp(bestHit.distance(), 1.1, 3.5);
					updateGrabTargetForPlayer(mc.player, mc.level, bestInstance, System.currentTimeMillis());
					mc.player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
				}
			}
		}

		if (isGrabbing() && mc.options != null && mc.options.keyUse.same(RagdollKeybinds.GRAB_RAGDOLL)) {
			while (mc.options.keyUse.consumeClick()) {
				// Prevent right-click item use while actively grabbing a ragdoll
			}
		}
	}

	private void updateGrabTargetForPlayer(Player player, ClientLevel level, RagdollInstance instance, long nowMs) {
		Vec3 eyePos = player.getEyePosition(1.0f);
		Vec3 lookVec = player.getViewVector(1.0f);
		Vec3 desiredTarget = eyePos.add(lookVec.scale(this.grabDistance));
		BlockHitResult blockHit = level.clip(new ClipContext(
			eyePos, desiredTarget, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player
		));
		double effectiveDist = this.grabDistance;
		if (blockHit != null && blockHit.getType() != HitResult.Type.MISS) {
			effectiveDist = Math.max(0.5, Math.min(this.grabDistance, eyePos.distanceTo(blockHit.getLocation()) - 0.20));
		}
		Vec3 target = eyePos.add(lookVec.scale(effectiveDist));
		instance.getSkeleton().setGrabTarget(this.grabbedParticleIndex, target.x, target.y, target.z);
		instance.keepAlive(nowMs + 5000L);
	}

	public synchronized void clearAll() {
		releaseGrab();
		this.ragdollsByEntityId.clear();
	}

	public synchronized void clearChunk(int chunkX, int chunkZ) {
		Iterator<Map.Entry<Integer, RagdollInstance>> it = this.ragdollsByEntityId.entrySet().iterator();
		while (it.hasNext()) {
			RagdollInstance instance = it.next().getValue();
			int rx = Mth.floor(instance.getSkeleton().getRootX()) >> 4;
			int rz = Mth.floor(instance.getSkeleton().getRootZ()) >> 4;
			if (rx == chunkX && rz == chunkZ) {
				if (instance.getEntityId() == this.grabbedEntityId) {
					this.grabbedEntityId = -1;
					this.grabbedParticleIndex = -1;
				}
				it.remove();
			}
		}
	}

	/**
	 * Attempts to spawn a physics ragdoll for the given dying entity on the client.
	 */
	public synchronized void onEntityDeath(LivingEntity entity, DamageSource damageSource) {
		RagdollsConfig config = RagdollsConfig.get();
		if (!config.ragdollsEnabled || entity == null || !entity.level().isClientSide() || entity instanceof ArmorStand) {
			return;
		}
		if (this.ragdollsByEntityId.containsKey(entity.getId())) {
			return;
		}

		boolean isPlayerOrAvatar = (entity instanceof Player) || (entity instanceof Avatar);
		if (!isPlayerOrAvatar && !config.isHumanoidsEnabled()) {
			return;
		}

		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.getEntityRenderDispatcher() == null) {
			return;
		}

		EntityRenderState extracted;
		try {
			extracted = mc.getEntityRenderDispatcher().extractEntity(entity, 1.0f);
		} catch (Throwable t) {
			if (RagdollsMod.DEBUG) {
				RagdollsMod.LOGGER.warn("Failed to extract render state for ragdoll on entity {}", entity, t);
			}
			return;
		}

		if (!(extracted instanceof HumanoidRenderState humanoidState)) {
			return;
		}

		double baseModelScale = (humanoidState instanceof AvatarRenderState) ? 0.9375 : 1.0;
		double totalRenderScale = baseModelScale * humanoidState.scale * (humanoidState.isBaby ? 0.5 : 1.0);

		Vec3 vel = entity.getDeltaMovement();
		double[] impulse = computeDeathImpulse(entity, damageSource, config.knockbackMultiplier);

		RagdollSkeleton skeleton = new RagdollSkeleton(
			entity.getX(),
			entity.getY(),
			entity.getZ(),
			entity.yBodyRot,
			entity.getXRot(),
			totalRenderScale,
			vel.x,
			vel.y,
			vel.z,
			impulse[0],
			impulse[1],
			impulse[2]
		);

		long now = System.currentTimeMillis();
		long lifetimeMs = Math.max(1, config.ragdollLifetimeSeconds) * 1000L;
		RagdollInstance instance = new RagdollInstance(
			entity.getId(),
			skeleton,
			humanoidState,
			now,
			now + lifetimeMs
		);

		// Enforce maxActiveRagdolls cap (evict oldest first)
		ClientLevel clientLevel = entity.level() instanceof ClientLevel cl ? cl : mc.level;
		while (this.ragdollsByEntityId.size() >= config.maxActiveRagdolls && !this.ragdollsByEntityId.isEmpty()) {
			Iterator<Map.Entry<Integer, RagdollInstance>> it = this.ragdollsByEntityId.entrySet().iterator();
			if (it.hasNext()) {
				RagdollInstance evicted = it.next().getValue();
				if (evicted.getEntityId() == this.grabbedEntityId) {
					this.grabbedEntityId = -1;
					this.grabbedParticleIndex = -1;
				}
				it.remove();
				spawnDisappearSmoke(clientLevel, evicted.getSkeleton());
			}
		}

		this.ragdollsByEntityId.put(entity.getId(), instance);
		if (RagdollsMod.DEBUG) {
			RagdollsMod.LOGGER.info(
				"Spawned ragdoll for entity {} (id={}, scale={}, impulse=[{}, {}, {}])",
				entity.getType().getDescriptionId(), entity.getId(), totalRenderScale,
				impulse[0], impulse[1], impulse[2]
			);
		}
	}

	public synchronized void tick(ClientLevel level, long nowMs) {
		if (level == null) {
			return;
		}
		RagdollsConfig config = RagdollsConfig.get();
		if (!config.ragdollsEnabled) {
			releaseGrab();
			this.ragdollsByEntityId.clear();
			return;
		}

		Minecraft mc = Minecraft.getInstance();
		if (isGrabbing()) {
			if (mc != null
				&& mc.player != null
				&& mc.mouseHandler != null
				&& mc.mouseHandler.isMouseGrabbed()
				&& mc.player.isAlive()
				&& !mc.player.isSpectator()
				&& RagdollKeybinds.GRAB_RAGDOLL.isDown()) {
				RagdollInstance grabbed = this.ragdollsByEntityId.get(this.grabbedEntityId);
				if (grabbed != null) {
					updateGrabTargetForPlayer(mc.player, level, grabbed, nowMs);
				} else {
					releaseGrab();
				}
			} else {
				releaseGrab();
			}
		}

		ClientRagdollWorld ragdollWorld = new ClientRagdollWorld(level);
		float gravity = config.gravityScale;
		float bounciness = config.bounciness;
		float friction = config.groundFriction;
		boolean buoyancy = config.waterBuoyancy;
		float coneScale = config.getJointConeScale();
		int solverIterations = config.getSolverIterations();
		boolean groundDust = config.groundDustParticles;
		boolean hitSounds = config.collisionSounds;

		Iterator<Map.Entry<Integer, RagdollInstance>> it = this.ragdollsByEntityId.entrySet().iterator();
		while (it.hasNext()) {
			RagdollInstance instance = it.next().getValue();
			if (instance.isExpired(nowMs)) {
				if (instance.getEntityId() == this.grabbedEntityId) {
					this.grabbedEntityId = -1;
					this.grabbedParticleIndex = -1;
				}
				it.remove();
				spawnDisappearSmoke(level, instance.getSkeleton());
				continue;
			}
			instance.getSkeleton().step(
				ragdollWorld,
				gravity,
				bounciness,
				friction,
				buoyancy,
				coneScale,
				solverIterations,
				groundDust,
				hitSounds,
				instance.getEntityId()
			);
		}
	}

	private static void spawnDisappearSmoke(ClientLevel level, RagdollSkeleton skeleton) {
		if (level == null || skeleton == null || !RagdollsConfig.get().disappearSmokeParticles) {
			return;
		}
		RandomSource random = level.getRandom();
		for (int i = 0; i < RagdollSkeleton.PARTICLE_COUNT; i++) {
			RagdollParticle p = skeleton.getParticle(i);
			for (int j = 0; j < 2; j++) {
				double px = p.x + (random.nextDouble() - 0.5) * 0.35;
				double py = p.y + p.radius * 0.5 + (random.nextDouble() - 0.5) * 0.25;
				double pz = p.z + (random.nextDouble() - 0.5) * 0.35;
				double vx = random.nextGaussian() * 0.02;
				double vy = random.nextGaussian() * 0.02;
				double vz = random.nextGaussian() * 0.02;
				level.addParticle(ParticleTypes.POOF, px, py, pz, vx, vy, vz);
			}
		}
	}

	private static double[] computeDeathImpulse(LivingEntity entity, DamageSource damageSource, float configMultiplier) {
		if (configMultiplier <= 1.0e-4f) {
			return new double[]{0.0, 0.0, 0.0};
		}
		boolean isExplosion = damageSource != null && damageSource.is(DamageTypeTags.IS_EXPLOSION);
		LivingEntity attacker = resolveAttacker(entity, damageSource);

		Vec3 attackerPos = null;
		if (damageSource != null) {
			if (damageSource.getDirectEntity() != null) {
				attackerPos = damageSource.getDirectEntity().position();
			} else if (damageSource.getEntity() != null) {
				attackerPos = damageSource.getEntity().position();
			} else {
				attackerPos = damageSource.getSourcePosition();
			}
		}
		if (attackerPos == null && attacker != null) {
			attackerPos = attacker.position();
		}

		float weaponScale = getWeaponScale(attacker, isExplosion);
		double totalScale = configMultiplier * weaponScale;

		double dirX = 0.0;
		double dirZ = 0.0;
		if (attackerPos != null) {
			double dx = entity.getX() - attackerPos.x();
			double dz = entity.getZ() - attackerPos.z();
			double lenSq = dx * dx + dz * dz;
			if (lenSq > 1.0e-5) {
				double len = Math.sqrt(lenSq);
				dirX = dx / len;
				dirZ = dz / len;
			}
		}

		if (dirX == 0.0 && dirZ == 0.0) {
			// Fall backward relative to entity's facing direction
			double yawRad = Math.toRadians(entity.yBodyRot);
			dirX = Math.sin(yawRad);
			dirZ = -Math.cos(yawRad);
		}

		double horizontalSpeed = (isExplosion ? 0.42 : 0.22) * totalScale;
		double upwardSpeed = (isExplosion ? 0.28 : 0.10) * totalScale;
		return new double[]{
			dirX * horizontalSpeed,
			upwardSpeed,
			dirZ * horizontalSpeed
		};
	}

	private static LivingEntity resolveAttacker(LivingEntity entity, DamageSource damageSource) {
		if (damageSource != null && damageSource.getEntity() instanceof LivingEntity livingAttacker) {
			return livingAttacker;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.player != null && mc.player != entity && mc.player.distanceToSqr(entity) <= 36.0) {
			return mc.player;
		}
		return null;
	}

	private static float getWeaponScale(LivingEntity attacker, boolean isExplosion) {
		if (isExplosion) {
			return 2.2f;
		}
		if (attacker == null) {
			return 1.0f;
		}

		ItemStack stack = attacker.getMainHandItem();
		if (stack.isEmpty()) {
			return 0.7f;
		}
		if (stack.getItem() instanceof MaceItem) {
			return 2.0f;
		}
		if (stack.is(ItemTags.AXES)) {
			return 1.5f;
		}
		if (stack.is(ItemTags.SWORDS)) {
			return 1.15f;
		}
		if (stack.getItem() instanceof ProjectileWeaponItem) {
			return 0.9f;
		}
		return 1.0f;
	}
}
