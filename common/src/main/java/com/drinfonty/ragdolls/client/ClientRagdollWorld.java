package com.drinfonty.ragdolls.client;

import com.drinfonty.ragdolls.physics.RagdollWorld;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * ClientLevel-backed implementation of {@link RagdollWorld} for block VoxelShape collision,
 * entity nudging queries, water buoyancy queries, ground dust particles, and impact sounds.
 */
public final class ClientRagdollWorld implements RagdollWorld {
	private final ClientLevel level;

	public ClientRagdollWorld(ClientLevel level) {
		this.level = level;
	}

	@Override
	public List<Box> getCollisionBoxes(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
		List<Box> boxes = new ArrayList<>();
		int x0 = Mth.floor(minX);
		int y0 = Mth.floor(minY);
		int z0 = Mth.floor(minZ);
		int x1 = Mth.floor(maxX);
		int y1 = Mth.floor(maxY);
		int z1 = Mth.floor(maxZ);

		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int bx = x0; bx <= x1; bx++) {
			for (int by = y0; by <= y1; by++) {
				for (int bz = z0; bz <= z1; bz++) {
					pos.set(bx, by, bz);
					if (!this.level.hasChunkAt(pos)) {
						continue;
					}
					BlockState state = this.level.getBlockState(pos);
					if (state.isAir()) {
						continue;
					}
					VoxelShape shape = state.getCollisionShape(this.level, pos);
					if (shape.isEmpty()) {
						continue;
					}
					for (AABB aabb : shape.toAabbs()) {
						double bMinX = bx + aabb.minX;
						double bMinY = by + aabb.minY;
						double bMinZ = bz + aabb.minZ;
						double bMaxX = bx + aabb.maxX;
						double bMaxY = by + aabb.maxY;
						double bMaxZ = bz + aabb.maxZ;
						if (bMaxX > minX && bMinX < maxX
							&& bMaxY > minY && bMinY < maxY
							&& bMaxZ > minZ && bMinZ < maxZ) {
							boxes.add(new Box(bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ));
						}
					}
				}
			}
		}
		return boxes;
	}

	@Override
	public List<EntityCollider> getEntityColliders(
		double minX, double minY, double minZ,
		double maxX, double maxY, double maxZ,
		int excludeEntityId
	) {
		AABB queryBox = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
		List<Entity> entities = this.level.getEntities((Entity) null, queryBox, entity ->
			entity.getId() != excludeEntityId
				&& entity.isAlive()
				&& !entity.isSpectator()
				&& !entity.noPhysics
				&& (entity instanceof LivingEntity || entity instanceof VehicleEntity || entity instanceof Projectile)
		);
		if (entities.isEmpty()) {
			return List.of();
		}

		List<EntityCollider> colliders = new ArrayList<>(entities.size());
		for (Entity entity : entities) {
			AABB box = entity.getBoundingBox();
			if (box.getXsize() <= 1.0e-4 || box.getYsize() <= 1.0e-4 || box.getZsize() <= 1.0e-4) {
				continue;
			}
			double posVx = entity.getX() - entity.xo;
			double posVy = entity.getY() - entity.yo;
			double posVz = entity.getZ() - entity.zo;
			Vec3 delta = entity.getDeltaMovement();

			double posHorizSq = posVx * posVx + posVz * posVz;
			double deltaHorizSq = delta.x * delta.x + delta.z * delta.z;
			double vx = posHorizSq >= deltaHorizSq ? posVx : delta.x;
			double vy = Math.abs(posVy) >= Math.abs(delta.y) ? posVy : delta.y;
			double vz = posHorizSq >= deltaHorizSq ? posVz : delta.z;

			colliders.add(new EntityCollider(
				box.minX, box.minY, box.minZ,
				box.maxX, box.maxY, box.maxZ,
				vx, vy, vz
			));
		}
		return colliders;
	}

	@Override
	public boolean isWater(double x, double y, double z) {
		BlockPos pos = BlockPos.containing(x, y, z);
		if (!this.level.hasChunkAt(pos)) {
			return false;
		}
		FluidState fluid = this.level.getFluidState(pos);
		if (!fluid.is(FluidTags.WATER)) {
			return false;
		}
		double fluidTop = pos.getY() + fluid.getHeight(this.level, pos);
		return y <= fluidTop;
	}

	@Override
	public void spawnGroundDust(double x, double y, double z, double vx, double vy, double vz, float intensity) {
		BlockState state = findSupportingBlock(x, y, z);
		if (state == null) {
			return;
		}

		BlockParticleOption blockParticle = new BlockParticleOption(ParticleTypes.BLOCK, state);
		if (intensity >= 1.0f) {
			int count = Math.min(5, Math.max(2, (int) intensity));
			for (int i = 0; i < count; i++) {
				double spreadAngle = (Math.PI * 2.0 * i) / count + (Math.random() - 0.5) * 0.4;
				double spreadSpeed = 0.05 + Math.random() * 0.08 * intensity;
				double px = x + (Math.random() - 0.5) * 0.25;
				double py = y + 0.02;
				double pz = z + (Math.random() - 0.5) * 0.25;
				double pvx = Math.cos(spreadAngle) * spreadSpeed + vx * 0.2;
				double pvy = 0.08 + Math.random() * 0.12 * Math.min(2.0, intensity);
				double pvz = Math.sin(spreadAngle) * spreadSpeed + vz * 0.2;
				this.level.addParticle(blockParticle, px, py, pz, pvx, pvy, pvz);
			}

			if (intensity >= 2.0f) {
				this.level.addParticle(
					ParticleTypes.DUST_PLUME,
					x, y + 0.05, z,
					0.0, 0.03, 0.0
				);
			}
		} else {
			double px = x + (Math.random() - 0.5) * 0.2;
			double py = y + 0.02;
			double pz = z + (Math.random() - 0.5) * 0.2;
			double pvx = -vx * 0.35 + (Math.random() - 0.5) * 0.04;
			double pvy = 0.03 + Math.random() * 0.03;
			double pvz = -vz * 0.35 + (Math.random() - 0.5) * 0.04;
			this.level.addParticle(blockParticle, px, py, pz, pvx, pvy, pvz);
		}
	}

	@Override
	public void playGroundImpactSound(double x, double y, double z, double impactSpeed) {
		BlockState state = findSupportingBlock(x, y, z);
		if (state == null) {
			return;
		}

		SoundType soundType = state.getSoundType();
		SoundEvent soundEvent;
		float volume;
		float pitch;

		if (impactSpeed >= 0.12) {
			soundEvent = soundType.getFallSound();
			volume = Math.min(1.0f, (float) (impactSpeed * 3.5f)) * soundType.getVolume() * 0.65f;
			pitch = soundType.getPitch() * (0.85f + (float) Math.random() * 0.2f);
		} else {
			soundEvent = soundType.getStepSound();
			volume = Math.min(0.7f, (float) (impactSpeed * 4.0f)) * soundType.getVolume() * 0.5f;
			pitch = soundType.getPitch() * (0.95f + (float) Math.random() * 0.15f);
		}

		this.level.playLocalSound(
			x, y, z,
			soundEvent,
			SoundSource.BLOCKS,
			Math.max(0.1f, volume),
			pitch,
			false
		);
	}

	private BlockState findSupportingBlock(double x, double y, double z) {
		BlockPos groundPos = BlockPos.containing(x, y - 0.2, z);
		if (!this.level.hasChunkAt(groundPos)) {
			return null;
		}
		BlockState state = this.level.getBlockState(groundPos);
		if (!state.isAir()) {
			return state;
		}
		groundPos = groundPos.below();
		if (!this.level.hasChunkAt(groundPos)) {
			return null;
		}
		state = this.level.getBlockState(groundPos);
		return state.isAir() ? null : state;
	}
}
