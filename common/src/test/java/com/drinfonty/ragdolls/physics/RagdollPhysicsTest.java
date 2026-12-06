package com.drinfonty.ragdolls.physics;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class RagdollPhysicsTest {

	private static final RagdollWorld FLAT_FLOOR_WORLD = new RagdollWorld() {
		@Override
		public List<Box> getCollisionBoxes(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
			if (minY <= 0.0 && maxY >= -1.0) {
				return List.of(new Box(-100.0, -1.0, -100.0, 100.0, 0.0, 100.0));
			}
			return List.of();
		}

		@Override
		public boolean isWater(double x, double y, double z) {
			return false;
		}
	};

	private static final RagdollWorld WATER_WORLD = new RagdollWorld() {
		@Override
		public List<Box> getCollisionBoxes(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
			return List.of(new Box(-100.0, -10.0, -100.0, 100.0, -9.0, 100.0));
		}

		@Override
		public boolean isWater(double x, double y, double z) {
			return y <= 5.0;
		}
	};

	@Test
	void testEulerZYXRoundTripAcrossOrientations() {
		double[][] testAngles = {
			{0.0, 0.0, 0.0},
			{0.4, -0.3, 0.7},
			{-1.1, 0.8, -2.2},
			{Math.PI, 0.0, Math.PI},
			{0.0, Math.PI / 2.0, 0.5} // gimbal lock
		};

		for (double[] angles : testAngles) {
			double[] m = RagdollTransform.eulerZYXToMatrix(angles[0], angles[1], angles[2]);
			float[] extracted = RagdollTransform.matrixToEulerZYX(
				m[0], m[1], m[2],
				m[3], m[4], m[5],
				m[6], m[7], m[8]
			);
			double[] reconstructed = RagdollTransform.eulerZYXToMatrix(extracted[0], extracted[1], extracted[2]);
			for (int i = 0; i < 9; i++) {
				assertEquals(m[i], reconstructed[i], 1.0e-4, "Matrix element " + i + " mismatch");
			}
		}
	}

	@Test
	void testTransportFrameProducesOrthonormalRightHandedBasis() {
		double[] torsoEx = {1.0, 0.0, 0.0};
		double[] torsoEy = {0.0, -1.0, 0.0};
		double[] torsoEz = {0.0, 0.0, -1.0};

		double[] limbEy = {0.4, -0.7, 0.5};
		RagdollTransform.normalize(limbEy);

		double[] outEx = new double[3];
		double[] outEz = new double[3];
		RagdollTransform.transportFrame(torsoEx, torsoEy, torsoEz, limbEy, outEx, outEz);

		// Unit lengths
		assertEquals(1.0, Math.hypot(outEx[0], Math.hypot(outEx[1], outEx[2])), 1.0e-6);
		assertEquals(1.0, Math.hypot(outEz[0], Math.hypot(outEz[1], outEz[2])), 1.0e-6);

		// Mutual orthogonality
		double dotXY = outEx[0] * limbEy[0] + outEx[1] * limbEy[1] + outEx[2] * limbEy[2];
		double dotYZ = limbEy[0] * outEz[0] + limbEy[1] * outEz[1] + limbEy[2] * outEz[2];
		double dotXZ = outEx[0] * outEz[0] + outEx[1] * outEz[1] + outEx[2] * outEz[2];
		assertEquals(0.0, dotXY, 1.0e-6);
		assertEquals(0.0, dotYZ, 1.0e-6);
		assertEquals(0.0, dotXZ, 1.0e-6);

		// Right-handed determinant = +1
		double[] cross = new double[3];
		RagdollTransform.cross(outEx, limbEy, cross);
		double det = cross[0] * outEz[0] + cross[1] * outEz[1] + cross[2] * outEz[2];
		assertEquals(1.0, det, 1.0e-6);
	}

	@Test
	void testRagdollFallsTopplesAndSettlesOnFloor() {
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.0, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.0, 0.08, -0.22
		);

		double initialNeckY = skeleton.getParticle(RagdollSkeleton.NECK).y;
		assertTrue(initialNeckY > 1.2, "Initial neck should be standing height");

		for (int tick = 0; tick < 80; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}

		// After toppling onto the Y=0 floor, all physical particles must stay above floor (y >= radius - epsilon)
		for (int i = 0; i < RagdollSkeleton.PARTICLE_COUNT; i++) {
			if (i == RagdollSkeleton.CHEST_FRONT) {
				continue;
			}
			RagdollParticle p = skeleton.getParticle(i);
			assertTrue(p.y >= p.radius - 1.0e-3, "Particle " + i + " penetrated below Y=0 floor: " + p.y);
		}

		// Neck should have fallen down close to the floor (< 0.65m)
		double finalNeckY = skeleton.getParticle(RagdollSkeleton.NECK).y;
		assertTrue(finalNeckY < 0.65, "Expected neck to topple onto ground, got Y=" + finalNeckY);

		// Skeleton should eventually settle
		assertTrue(skeleton.isSettled(), "Expected ragdoll skeleton to settle on flat ground within 80 ticks");

		RagdollPose pose = skeleton.computePose(1.0f);
		assertNotNull(pose.head());
		assertNotNull(pose.body());
		assertNotNull(pose.leftArm());
		assertNotNull(pose.rightArm());
		assertNotNull(pose.leftLeg());
		assertNotNull(pose.rightLeg());
	}

	@Test
	void testLimbsNeverClipThroughTorsoDuringFallOrForcedPenetration() {
		double scale = 0.9375;
		double u = scale / 16.0;
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.0, 0.0,
			35.0f, 0.0f,
			scale,
			0.0, 0.0, 0.0,
			-0.18, 0.06, 0.14
		);

		// Force hands and feet directly into the center of the torso to test ejection
		RagdollParticle neck = skeleton.getParticle(RagdollSkeleton.NECK);
		RagdollParticle pelvis = skeleton.getParticle(RagdollSkeleton.PELVIS);
		double midX = 0.5 * (neck.x + pelvis.x);
		double midY = 0.5 * (neck.y + pelvis.y);
		double midZ = 0.5 * (neck.z + pelvis.z);

		skeleton.getParticle(RagdollSkeleton.LEFT_HAND).x = midX;
		skeleton.getParticle(RagdollSkeleton.LEFT_HAND).y = midY;
		skeleton.getParticle(RagdollSkeleton.LEFT_HAND).z = midZ;
		skeleton.getParticle(RagdollSkeleton.RIGHT_HAND).x = midX;
		skeleton.getParticle(RagdollSkeleton.RIGHT_HAND).y = midY;
		skeleton.getParticle(RagdollSkeleton.RIGHT_HAND).z = midZ;
		skeleton.getParticle(RagdollSkeleton.LEFT_FOOT).x = midX;
		skeleton.getParticle(RagdollSkeleton.LEFT_FOOT).y = midY;
		skeleton.getParticle(RagdollSkeleton.LEFT_FOOT).z = midZ;

		for (int tick = 0; tick < 60; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);

			// Reconstruct torso orthonormal basis (eX, eY, eZ)
			double[] eY = {
				pelvis.x - neck.x,
				pelvis.y - neck.y,
				pelvis.z - neck.z
			};
			RagdollTransform.normalize(eY);
			RagdollParticle ls = skeleton.getParticle(RagdollSkeleton.LEFT_SHOULDER);
			RagdollParticle rs = skeleton.getParticle(RagdollSkeleton.RIGHT_SHOULDER);
			double sx = ls.x - rs.x, sy = ls.y - rs.y, sz = ls.z - rs.z;
			double dot = sx * eY[0] + sy * eY[1] + sz * eY[2];
			double[] eX = {sx - dot * eY[0], sy - dot * eY[1], sz - dot * eY[2]};
			RagdollTransform.normalize(eX);

			double[] eZ = new double[3];
			RagdollTransform.cross(eX, eY, eZ);
			RagdollTransform.normalize(eZ);

			// Verify Left Hand is strictly outside the 3D torso box (either laterally lhx >= 5.2u or in front/back |lhz| >= 3.6u)
			RagdollParticle lh = skeleton.getParticle(RagdollSkeleton.LEFT_HAND);
			double lhx = (lh.x - neck.x) * eX[0] + (lh.y - neck.y) * eX[1] + (lh.z - neck.z) * eX[2];
			double lhz = (lh.x - neck.x) * eZ[0] + (lh.y - neck.y) * eZ[1] + (lh.z - neck.z) * eZ[2];
			assertTrue(
				lhx >= 5.2 * u || Math.abs(lhz) >= 3.6 * u,
				"Left hand clipped into 3D torso box at tick " + tick + ": lhx/u=" + (lhx / u) + ", lhz/u=" + (lhz / u)
			);

			// Verify Right Hand is strictly outside the 3D torso box (either laterally rhx <= -5.2u or in front/back |rhz| >= 3.6u)
			RagdollParticle rh = skeleton.getParticle(RagdollSkeleton.RIGHT_HAND);
			double rhx = (rh.x - neck.x) * eX[0] + (rh.y - neck.y) * eX[1] + (rh.z - neck.z) * eX[2];
			double rhz = (rh.x - neck.x) * eZ[0] + (rh.y - neck.y) * eZ[1] + (rh.z - neck.z) * eZ[2];
			assertTrue(
				rhx <= -5.2 * u || Math.abs(rhz) >= 3.6 * u,
				"Right hand clipped into 3D torso box at tick " + tick + ": rhx/u=" + (rhx / u) + ", rhz/u=" + (rhz / u)
			);

			// Verify Left and Right Feet stay below the torso hip plane (y_t >= 15.0u)
			RagdollParticle lf = skeleton.getParticle(RagdollSkeleton.LEFT_FOOT);
			double lfy = (lf.x - neck.x) * eY[0] + (lf.y - neck.y) * eY[1] + (lf.z - neck.z) * eY[2];
			assertTrue(lfy >= 15.0 * u, "Left foot folded into torso at tick " + tick + ": lfy/u=" + (lfy / u));

			RagdollParticle rf = skeleton.getParticle(RagdollSkeleton.RIGHT_FOOT);
			double rfy = (rf.x - neck.x) * eY[0] + (rf.y - neck.y) * eY[1] + (rf.z - neck.z) * eY[2];
			assertTrue(rfy >= 15.0 * u, "Right foot folded into torso at tick " + tick + ": rfy/u=" + (rfy / u));
		}
	}

	@Test
	void testSelfCollisionDoesNotAmplifyMomentumOrLaunchBody() {
		double scale = 0.9375;
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.0, 0.0,
			0.0f, 0.0f,
			scale,
			0.0, 0.0, 0.0,
			0.0, 0.0, 0.0 // Zero death impulse
		);

		// Forcibly tangle arms and legs inside the torso & overlapping each other with zero initial velocity
		RagdollParticle neck = skeleton.getParticle(RagdollSkeleton.NECK);
		RagdollParticle pelvis = skeleton.getParticle(RagdollSkeleton.PELVIS);
		double midX = 0.5 * (neck.x + pelvis.x);
		double midY = 0.5 * (neck.y + pelvis.y);
		double midZ = 0.5 * (neck.z + pelvis.z);

		int[] limbs = {
			RagdollSkeleton.LEFT_HAND,
			RagdollSkeleton.RIGHT_HAND,
			RagdollSkeleton.LEFT_FOOT,
			RagdollSkeleton.RIGHT_FOOT
		};
		for (int idx : limbs) {
			RagdollParticle p = skeleton.getParticle(idx);
			p.x = midX;
			p.y = midY;
			p.z = midZ;
			p.prevX = midX;
			p.prevY = midY;
			p.prevZ = midZ;
		}

		double initialPelvisY = pelvis.y;
		for (int tick = 0; tick < 40; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);

			// Untangling limbs must never launch the pelvis upward above its starting height
			assertTrue(
				skeleton.getRootY() <= initialPelvisY + 0.05,
				"Self-collision untangling launched pelvis upward at tick " + tick + ": " + skeleton.getRootY()
			);

			// Horizontal drift from untangling with zero external impulse must stay minimal (< 0.45 blocks)
			double horizDist = Math.hypot(skeleton.getRootX(), skeleton.getRootZ());
			assertTrue(
				horizDist < 0.45,
				"Self-collision untangling flung ragdoll horizontally by " + horizDist + " blocks at tick " + tick
			);
		}
	}

	@Test
	void testGroundedRagdollDoesNotCreepOrSlideForever() {
		// Drop a ragdoll that slides horizontally onto flat ground
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.8, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.15, -0.05, 0.05
		);

		// Step until settled (should take well under 60 ticks with proper friction & stiction)
		for (int tick = 0; tick < 60; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}

		assertTrue(skeleton.isSettled(), "Expected ragdoll to come to a complete stop and settle within 60 ticks");

		double settledX = skeleton.getRootX();
		double settledZ = skeleton.getRootZ();

		// Step for 20 more ticks and confirm zero creeping/sliding occurs once settled
		for (int tick = 0; tick < 20; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}

		assertEquals(settledX, skeleton.getRootX(), 1e-6, "Ragdoll crept along X after settling");
		assertEquals(settledZ, skeleton.getRootZ(), 1e-6, "Ragdoll crept along Z after settling");
	}

	@Test
	void testDirectionalKnockbackPushesRagdollAlongImpulse() {
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.5, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.35, 0.15, 0.0 // Strong +X impulse
		);

		for (int tick = 0; tick < 20; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}

		assertTrue(skeleton.getRootX() > 0.3, "Expected ragdoll pelvis to move in +X knockback direction, got " + skeleton.getRootX());
	}

	@Test
	void testWaterBuoyancySlowsDescentComparedToAir() {
		RagdollSkeleton airSkeleton = new RagdollSkeleton(
			0.0, 2.0, 0.0, 0.0f, 0.0f, 0.9375,
			0.0, 0.0, 0.0, 0.0, 0.0, 0.0
		);
		RagdollSkeleton waterSkeleton = new RagdollSkeleton(
			0.0, 2.0, 0.0, 0.0f, 0.0f, 0.9375,
			0.0, 0.0, 0.0, 0.0, 0.0, 0.0
		);

		for (int tick = 0; tick < 15; tick++) {
			airSkeleton.step(WATER_WORLD, 1.0f, 0.25f, 0.80f, false, 1.0f, 6);
			waterSkeleton.step(WATER_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}

		assertTrue(
			waterSkeleton.getRootY() > airSkeleton.getRootY() + 0.5,
			"Expected water buoyancy to keep ragdoll higher than freefall in air"
		);
	}

	@Test
	void testGroundDustParticleEmission() {
		final int[] dustCount = new int[1];
		final float[] maxIntensity = new float[1];

		RagdollWorld dustTrackingWorld = new RagdollWorld() {
			@Override
			public List<Box> getCollisionBoxes(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
				if (minY <= 0.0 && maxY >= -1.0) {
					return List.of(new Box(-100.0, -1.0, -100.0, 100.0, 0.0, 100.0));
				}
				return List.of();
			}

			@Override
			public boolean isWater(double x, double y, double z) {
				return false;
			}

			@Override
			public void spawnGroundDust(double x, double y, double z, double vx, double vy, double vz, float intensity) {
				dustCount[0]++;
				if (intensity > maxIntensity[0]) {
					maxIntensity[0] = intensity;
				}
			}
		};

		// Drop skeleton from 1.5 blocks high to impact the ground
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 1.5, 0.0, 0.0f, 0.0f, 0.9375,
			0.0, 0.0, 0.0, 0.15, -0.2, 0.0
		);

		for (int tick = 0; tick < 25; tick++) {
			skeleton.step(dustTrackingWorld, 1.0f, 0.25f, 0.80f, true, 1.0f, 6, true);
		}

		assertTrue(dustCount[0] > 0, "Expected dust particles to be emitted on ground landing and sliding");
		assertTrue(maxIntensity[0] >= 1.0f, "Expected at least one ground impact bounce with intensity >= 1.0, got " + maxIntensity[0]);
	}

	@Test
	void testGroundImpactSoundEmission() {
		final int[] soundCount = new int[1];
		final double[] maxSpeed = new double[1];

		RagdollWorld soundTrackingWorld = new RagdollWorld() {
			@Override
			public List<Box> getCollisionBoxes(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
				if (minY <= 0.0 && maxY >= -1.0) {
					return List.of(new Box(-100.0, -1.0, -100.0, 100.0, 0.0, 100.0));
				}
				return List.of();
			}

			@Override
			public boolean isWater(double x, double y, double z) {
				return false;
			}

			@Override
			public void playGroundImpactSound(double x, double y, double z, double impactSpeed) {
				soundCount[0]++;
				if (impactSpeed > maxSpeed[0]) {
					maxSpeed[0] = impactSpeed;
				}
			}
		};

		// Drop skeleton from 1.5 blocks high to hit the ground
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 1.5, 0.0, 0.0f, 0.0f, 0.9375,
			0.0, 0.0, 0.0, 0.0, -0.25, 0.0
		);

		for (int tick = 0; tick < 25; tick++) {
			skeleton.step(soundTrackingWorld, 1.0f, 0.25f, 0.80f, true, 1.0f, 6, true, true);
		}

		assertTrue(soundCount[0] > 0, "Expected at least one impact sound on landing");
		assertTrue(maxSpeed[0] >= 0.055, "Expected impact speed >= 0.055, got " + maxSpeed[0]);
	}

	@Test
	void testBreakingBlockUnderSettledLegWakesRagdollAndDropsLeg() {
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.25, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.12, 0.05, 0.08
		);

		for (int tick = 0; tick < 60; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(skeleton.isSettled(), "Expected ragdoll to settle on the flat floor before breaking block");

		RagdollParticle leftFoot = skeleton.getParticle(RagdollSkeleton.LEFT_FOOT);
		RagdollParticle rightFoot = skeleton.getParticle(RagdollSkeleton.RIGHT_FOOT);
		RagdollParticle targetFoot = leftFoot.onGround ? leftFoot : rightFoot;
		assertTrue(targetFoot.onGround, "Expected at least one foot to be resting on the ground");

		double footX = targetFoot.x;
		double footZ = targetFoot.z;
		double settledFootY = targetFoot.y;

		// Create a world where a 0.6 x 0.6 hole has been dug specifically underneath targetFoot,
		// while the rest of the floor supporting the pelvis and upper body remains intact.
		RagdollWorld floorWithHoleUnderFoot = new RagdollWorld() {
			@Override
			public List<Box> getCollisionBoxes(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
				if (minY > 0.0 || maxY < -1.0) {
					return List.of();
				}
				// Hole spans [footX - 0.35, footX + 0.35] x [footZ - 0.35, footZ + 0.35]
				double holeMinX = footX - 0.35;
				double holeMaxX = footX + 0.35;
				double holeMinZ = footZ - 0.35;
				double holeMaxZ = footZ + 0.35;
				if (minX >= holeMinX && maxX <= holeMaxX && minZ >= holeMinZ && maxZ <= holeMaxZ) {
					return List.of();
				}
				return List.of(
					new Box(-100.0, -1.0, -100.0, holeMinX, 0.0, 100.0),
					new Box(holeMaxX, -1.0, -100.0, 100.0, 0.0, 100.0),
					new Box(holeMinX, -1.0, -100.0, holeMaxX, 0.0, holeMinZ),
					new Box(holeMinX, -1.0, holeMaxZ, holeMaxX, 0.0, 100.0)
				);
			}

			@Override
			public boolean isWater(double x, double y, double z) {
				return false;
			}
		};

		// First step after breaking the block under the foot must wake the ragdoll up
		skeleton.step(floorWithHoleUnderFoot, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		assertFalse(skeleton.isSettled(), "Expected ragdoll to wake up when block beneath its grounded foot is removed");

		// Step for 20 ticks and verify the unsupported foot drops down into the hole
		for (int tick = 0; tick < 20; tick++) {
			skeleton.step(floorWithHoleUnderFoot, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(
			targetFoot.y < settledFootY - 0.10,
			"Expected unsupported foot to drop downward into the hole, settledY=" + settledFootY + ", currentY=" + targetFoot.y
		);
	}

	@Test
	void testEntityTouchWakesAndNudgesSettledRagdoll() {
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.25, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.10, 0.05, 0.05
		);

		for (int tick = 0; tick < 60; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(skeleton.isSettled(), "Expected ragdoll to settle on the flat floor before entity touches it");

		double settledRootX = skeleton.getRootX();
		double settledRootZ = skeleton.getRootZ();
		final double[] entityCenterX = new double[]{settledRootX - 0.45};
		final double entityVx = 0.14;

		RagdollWorld entityWalkingWorld = new RagdollWorld() {
			@Override
			public List<Box> getCollisionBoxes(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
				return FLAT_FLOOR_WORLD.getCollisionBoxes(minX, minY, minZ, maxX, maxY, maxZ);
			}

			@Override
			public List<EntityCollider> getEntityColliders(
				double minX, double minY, double minZ,
				double maxX, double maxY, double maxZ,
				int excludeEntityId
			) {
				EntityCollider playerCollider = new EntityCollider(
					entityCenterX[0] - 0.3, 0.0, settledRootZ - 0.3,
					entityCenterX[0] + 0.3, 1.8, settledRootZ + 0.3,
					entityVx, 0.0, 0.0
				);
				if (playerCollider.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
					return List.of(playerCollider);
				}
				return List.of();
			}

			@Override
			public boolean isWater(double x, double y, double z) {
				return false;
			}
		};

		// First step when entity overlaps the settled ragdoll should wake it up
		skeleton.step(entityWalkingWorld, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		assertFalse(skeleton.isSettled(), "Expected settled ragdoll to wake up when touched by an entity");

		// Walk the entity across the ragdoll in +X over 10 ticks
		for (int tick = 0; tick < 10; tick++) {
			entityCenterX[0] += entityVx;
			skeleton.step(entityWalkingWorld, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}

		assertTrue(
			skeleton.getRootX() > settledRootX + 0.15,
			"Expected ragdoll to be nudged forward in +X by the walking entity, settledX=" + settledRootX + ", currentX=" + skeleton.getRootX()
		);

		// Move entity far away and verify ragdoll re-settles cleanly
		entityCenterX[0] = 50.0;
		for (int tick = 0; tick < 40; tick++) {
			skeleton.step(entityWalkingWorld, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(skeleton.isSettled(), "Expected ragdoll to re-settle after entity walks away");
	}

	@Test
	void testBreakingWallBlockSupportingProppedLegWakesAndDropsLeg() {
		// Ragdoll falls backward (-Z) next to a wall at Z >= -0.05 so its torso lands on the floor (y = 0)
		// while its legs are propped steeply upward against the wall.
		RagdollWorld floorAndWallWorld = new RagdollWorld() {
			@Override
			public List<Box> getCollisionBoxes(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
				Box floor = new Box(-100.0, -1.0, -100.0, 100.0, 0.0, 100.0);
				Box wall = new Box(-10.0, 0.0, -0.05, 10.0, 1.0, 1.0);
				boolean hitFloor = floor.intersects(minX, minY, minZ, maxX, maxY, maxZ);
				boolean hitWall = wall.intersects(minX, minY, minZ, maxX, maxY, maxZ);
				if (hitFloor && hitWall) {
					return List.of(floor, wall);
				} else if (hitFloor) {
					return List.of(floor);
				} else if (hitWall) {
					return List.of(wall);
				}
				return List.of();
			}

			@Override
			public boolean isWater(double x, double y, double z) {
				return false;
			}
		};

		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.2, -0.25,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.0, 0.05, -0.22
		);

		// Propped legs against the wall: push feet up against the wall face (z = -0.05) and let the skeleton settle
		skeleton.getParticle(RagdollSkeleton.LEFT_FOOT).y = 0.65;
		skeleton.getParticle(RagdollSkeleton.LEFT_FOOT).prevY = 0.65;
		skeleton.getParticle(RagdollSkeleton.LEFT_FOOT).z = -0.10;
		skeleton.getParticle(RagdollSkeleton.LEFT_FOOT).prevZ = -0.10;
		skeleton.getParticle(RagdollSkeleton.RIGHT_FOOT).y = 0.65;
		skeleton.getParticle(RagdollSkeleton.RIGHT_FOOT).prevY = 0.65;
		skeleton.getParticle(RagdollSkeleton.RIGHT_FOOT).z = -0.10;
		skeleton.getParticle(RagdollSkeleton.RIGHT_FOOT).prevZ = -0.10;

		for (int tick = 0; tick < 60; tick++) {
			skeleton.step(floorAndWallWorld, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(skeleton.isSettled(), "Expected ragdoll next to wall to settle");

		// Even if a foot was held elevated by a wall block right before the wall block is broken,
		// breaking the wall block must wake the ragdoll AND allow the elevated leg to swing all the way down to the floor.
		RagdollParticle leftFoot = skeleton.getParticle(RagdollSkeleton.LEFT_FOOT);
		leftFoot.y = 0.62;
		leftFoot.prevY = 0.62;
		leftFoot.renderPrevY = 0.62;

		// Break the wall block (switch to FLAT_FLOOR_WORLD)
		skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		assertFalse(skeleton.isSettled(), "Expected ragdoll to wake up immediately when adjacent wall block is broken");

		for (int tick = 0; tick < 25; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}

		assertTrue(
			leftFoot.y < 0.20,
			"Expected propped leg to swing down to the floor after wall block was broken, but foot remained at y=" + leftFoot.y
		);
	}

	@Test
	void testCornerCollisionDoesNotEjectRagdoll() {
		// World with a flat floor at y <= 0 and a sharp 0.5-high ledge/corner along x >= 0.0, z in [-10, 10]
		RagdollWorld cornerWorld = new RagdollWorld() {
			@Override
			public List<Box> getCollisionBoxes(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
				java.util.ArrayList<Box> boxes = new java.util.ArrayList<>();
				if (minY <= 0.0 && maxY >= -1.0) {
					boxes.add(new Box(-100.0, -1.0, -100.0, 100.0, 0.0, 100.0));
				}
				if (maxX >= 0.0 && minX <= 10.0 && maxY >= 0.0 && minY <= 0.5) {
					boxes.add(new Box(0.0, 0.0, -10.0, 10.0, 0.5, 10.0));
				}
				return boxes;
			}

			@Override
			public boolean isWater(double x, double y, double z) {
				return false;
			}
		};

		// Spawn ragdoll right over the sharp corner edge (x = -0.05, y = 0.45) so one shoulder/hip
		// clips directly into the corner (x = 0.0, y = 0.5) while the rest of the torso hangs over x < 0.0
		RagdollSkeleton skeleton = new RagdollSkeleton(
			-0.05, 0.45, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.02, -0.05, 0.0,
			0.02, 0.0, 0.0
		);

		double maxDistanceFromCorner = 0.0;
		for (int tick = 0; tick < 60; tick++) {
			skeleton.step(cornerWorld, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
			double dist = Math.hypot(skeleton.getRootX(), skeleton.getRootZ());
			if (dist > maxDistanceFromCorner) {
				maxDistanceFromCorner = dist;
			}
		}

		assertTrue(
			maxDistanceFromCorner < 0.65,
			"Expected ragdoll touching a sharp block corner not to be ejected 1-2 blocks away, maxDist=" + maxDistanceFromCorner
		);
	}

	@Test
	void testGrabAndMoveRagdollPullsAndReleasesSkeleton() {
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.2, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.10, 0.05, 0.05
		);

		for (int tick = 0; tick < 60; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(skeleton.isSettled(), "Expected ragdoll to settle on the floor first");

		// Raycast straight down onto the ragdoll's head
		RagdollParticle head = skeleton.getParticle(RagdollSkeleton.HEAD_TOP);
		RagdollSkeleton.RaycastHit hit = skeleton.raycastParticle(
			head.x, head.y + 2.0, head.z,
			0.0, -1.0, 0.0,
			4.0
		);
		assertNotNull(hit, "Expected raycast aimed at head to hit the ragdoll");

		// Grab the hit particle and lift it to (1.5, 2.0, -1.0)
		skeleton.setGrabTarget(hit.particleIndex(), 1.5, 2.0, -1.0);
		assertFalse(skeleton.isSettled(), "Expected grabbing a settled ragdoll to wake it immediately");
		assertTrue(skeleton.isGrabbed(), "Expected skeleton to report isGrabbed() == true");

		for (int tick = 0; tick < 15; tick++) {
			skeleton.setGrabTarget(hit.particleIndex(), 1.5, 2.0, -1.0);
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}

		RagdollParticle grabbed = skeleton.getParticle(hit.particleIndex());
		assertTrue(grabbed.y > 1.5, "Expected grabbed particle to be lifted up toward y=2.0, got y=" + grabbed.y);
		assertTrue(skeleton.getRootX() > 0.5, "Expected entire skeleton to follow grab target toward x=1.5, got rootX=" + skeleton.getRootX());
		assertFalse(skeleton.isSettled(), "Expected ragdoll not to settle while actively grabbed in midair");

		// Release the grab and let the ragdoll fall back to the floor and settle
		skeleton.clearGrab();
		assertFalse(skeleton.isGrabbed(), "Expected skeleton to report isGrabbed() == false after clearGrab()");

		for (int tick = 0; tick < 80; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(skeleton.getRootY() < 0.6, "Expected released ragdoll to fall back to the floor, got rootY=" + skeleton.getRootY());
		assertTrue(skeleton.isSettled(), "Expected released ragdoll to settle on the floor");

		// Now grab by the arm (LEFT_HAND) and lift high into the air (y = 2.2)
		for (int tick = 0; tick < 30; tick++) {
			skeleton.setGrabTarget(RagdollSkeleton.LEFT_HAND, 0.0, 2.2, 0.0);
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		RagdollParticle leftHand = skeleton.getParticle(RagdollSkeleton.LEFT_HAND);
		RagdollParticle neck = skeleton.getParticle(RagdollSkeleton.NECK);
		assertTrue(leftHand.y > 1.9, "Expected grabbed left hand to reach near y=2.2, got y=" + leftHand.y);
		assertTrue(neck.y > 1.3, "Expected grabbing by arm to lift upper torso (neck) high off the ground, got neck.y=" + neck.y);
		assertTrue(skeleton.getRootY() > 0.85, "Expected grabbing by arm to lift pelvis high off the ground, got rootY=" + skeleton.getRootY());

		// Hold stationary for 30 more ticks and verify the ragdoll does not spin around
		for (int tick = 0; tick < 30; tick++) {
			skeleton.setGrabTarget(RagdollSkeleton.LEFT_HAND, 0.0, 2.2, 0.0);
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		RagdollParticle rightShoulder = skeleton.getParticle(RagdollSkeleton.RIGHT_SHOULDER);
		double rsBeforeX = rightShoulder.x;
		double rsBeforeZ = rightShoulder.z;
		skeleton.setGrabTarget(RagdollSkeleton.LEFT_HAND, 0.0, 2.2, 0.0);
		skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		double spinSpeed = Math.hypot(rightShoulder.x - rsBeforeX, rightShoulder.z - rsBeforeZ);
		assertTrue(spinSpeed < 0.03, "Expected held ragdoll not to spin continuously, got horizontal shoulder speed=" + spinSpeed);

		// Release the grab in midair and verify the first tick of freefall is natural gravity, not a fast downward thrust
		double pelvisYBeforeDrop = skeleton.getRootY();
		skeleton.clearGrab();
		skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		double firstTickDrop = pelvisYBeforeDrop - skeleton.getRootY();
		assertTrue(firstTickDrop < 0.12, "Expected dropped ragdoll not to be thrusted downward faster than gravity, got firstTickDrop=" + firstTickDrop);
	}

	@Test
	void testZeroKnockbackDeathTopplesInPlaceAndPreservesVelocity() {
		// 1. Stationary mob dying with zero extra knockback should stand briefly before falling over in place
		RagdollSkeleton stationary = new RagdollSkeleton(
			0.0, 0.0, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.0, 0.0, 0.0
		);
		for (int tick = 0; tick < 10; tick++) {
			stationary.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(
			stationary.getParticle(RagdollSkeleton.NECK).y > 1.2,
			"Expected ragdoll to stand briefly (~0.5-1s) before falling over, got neck.y=" + stationary.getParticle(RagdollSkeleton.NECK).y
		);
		for (int tick = 10; tick < 100; tick++) {
			stationary.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(
			stationary.getParticle(RagdollSkeleton.NECK).y < 0.65,
			"Expected zero-knockback death to always fall over, got neck.y=" + stationary.getParticle(RagdollSkeleton.NECK).y
		);
		double drift = Math.hypot(stationary.getRootX(), stationary.getRootZ());
		assertTrue(drift < 1.0, "Expected zero-knockback death to topple in place without knockback launch, got drift=" + drift);
		assertTrue(stationary.isSettled(), "Expected fallen ragdoll to settle");

		// 2. Moving mob dying with zero extra knockback should keep its velocity and still fall over
		RagdollSkeleton moving = new RagdollSkeleton(
			0.0, 0.0, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.25, 0.0, 0.0,
			0.0, 0.0, 0.0
		);
		for (int tick = 0; tick < 100; tick++) {
			moving.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(moving.getRootX() > 0.4, "Expected dying mob to preserve its movement velocity, got rootX=" + moving.getRootX());
		assertTrue(
			moving.getParticle(RagdollSkeleton.NECK).y < 0.65,
			"Expected moving dying mob to fall over, got neck.y=" + moving.getParticle(RagdollSkeleton.NECK).y
		);
	}

	@Test
	void testBodyCanRestOnLegsInStandingPositionWhenBalanced() {
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.0, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.0, 0.0, 0.0
		);
		// Gently hold HEAD_TOP upright right above the floor so both feet plant and sway damps out
		double standingHeadY = skeleton.getParticle(RagdollSkeleton.HEAD_TOP).y;
		for (int tick = 0; tick < 25; tick++) {
			skeleton.setGrabTarget(RagdollSkeleton.HEAD_TOP, 0.0, standingHeadY, 0.0);
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		skeleton.clearGrab();

		for (int tick = 0; tick < 60; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(
			skeleton.getParticle(RagdollSkeleton.NECK).y > 1.2,
			"Expected balanced ragdoll to rest on its legs in a standing position, got neck.y="
				+ skeleton.getParticle(RagdollSkeleton.NECK).y
		);
		assertTrue(skeleton.isSettled(), "Expected standing ragdoll to settle steadily on its feet");

		// Nudging the standing ragdoll with a moving entity should knock it off balance so it topples over
		RagdollWorld pushingWorld = new RagdollWorld() {
			@Override
			public List<Box> getCollisionBoxes(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
				return FLAT_FLOOR_WORLD.getCollisionBoxes(minX, minY, minZ, maxX, maxY, maxZ);
			}

			@Override
			public boolean isWater(double x, double y, double z) {
				return false;
			}

			@Override
			public List<EntityCollider> getEntityColliders(
				double minX, double minY, double minZ,
				double maxX, double maxY, double maxZ,
				int excludeEntityId
			) {
				double cx = skeleton.getRootX() - 0.15;
				double cz = skeleton.getRootZ();
				return List.of(new EntityCollider(cx - 0.35, 0.0, cz - 0.35, cx + 0.35, 1.8, cz + 0.35, 0.25, 0.0, 0.0));
			}
		};
		for (int tick = 0; tick < 8; tick++) {
			skeleton.step(pushingWorld, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		for (int tick = 0; tick < 80; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.25f, 0.80f, true, 1.0f, 6);
		}
		assertTrue(
			skeleton.getParticle(RagdollSkeleton.NECK).y < 0.65,
			"Expected nudged standing ragdoll to topple over, got neck.y=" + skeleton.getParticle(RagdollSkeleton.NECK).y
		);
	}

	@Test
	void testRagdollFallingOnHeadStopsAndTipsOverWithoutClippingGround() {
		// Create a ragdoll and invert it upside-down above the Y=0 floor (head at bottom, legs at top)
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 1.0, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.0, 0.0, 0.0
		);
		double pivotY = skeleton.getParticle(RagdollSkeleton.PELVIS).y;
		for (int i = 0; i < RagdollSkeleton.PARTICLE_COUNT; i++) {
			RagdollParticle p = skeleton.getParticle(i);
			double flippedY = pivotY - (p.y - pivotY) + 1.5;
			double slightTiltX = (flippedY - 1.0) * 0.08;
			p.x += slightTiltX;
			p.y = flippedY;
			p.prevX = p.x;
			p.prevY = p.y + 0.06; // falling straight down onto head
			p.prevZ = p.z;
			p.snapshotRenderPosition();
		}

		RagdollParticle head = skeleton.getParticle(RagdollSkeleton.HEAD_TOP);
		for (int tick = 0; tick < 100; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.15f, 0.90f, true, 1.0f, 6);
			assertTrue(
				head.y >= head.radius - 1.0e-3,
				"Head penetrated into ground at tick " + tick + ": head.y=" + head.y + ", radius=" + head.radius
			);
			assertTrue(
				Double.isFinite(head.y) && Math.abs(skeleton.getRootX()) < 5.0,
				"Ragdoll glitched or launched during head impact at tick " + tick
			);
		}
		assertTrue(skeleton.getRootY() < 0.65, "Expected upside-down ragdoll to tip to the side onto the floor, got rootY=" + skeleton.getRootY());
		assertTrue(skeleton.isSettled(), "Expected ragdoll to settle cleanly after landing on head and tipping over");
	}

	@Test
	void testWeightHierarchyTorsoHeaviestThenHeadThenLegsThenArms() {
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.0, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.0, 0.0, 0.0
		);
		double torsoMass = skeleton.getParticle(RagdollSkeleton.NECK).mass
			+ skeleton.getParticle(RagdollSkeleton.PELVIS).mass
			+ skeleton.getParticle(RagdollSkeleton.LEFT_SHOULDER).mass
			+ skeleton.getParticle(RagdollSkeleton.RIGHT_SHOULDER).mass
			+ skeleton.getParticle(RagdollSkeleton.LEFT_HIP).mass
			+ skeleton.getParticle(RagdollSkeleton.RIGHT_HIP).mass
			+ skeleton.getParticle(RagdollSkeleton.CHEST_FRONT).mass;
		double headMass = skeleton.getParticle(RagdollSkeleton.HEAD_TOP).mass;
		double legMass = skeleton.getParticle(RagdollSkeleton.LEFT_FOOT).mass;
		double armMass = skeleton.getParticle(RagdollSkeleton.LEFT_HAND).mass;

		assertTrue(torsoMass > headMass, "Expected torso to be heavier than head");
		assertTrue(skeleton.getParticle(RagdollSkeleton.PELVIS).mass > headMass, "Expected torso spine to be heavier than head");
		assertTrue(headMass > legMass, "Expected head to be heavier than legs");
		assertTrue(legMass > armMass, "Expected legs to be heavier than arms");
	}

	@Test
	void testFallingRagdollMaintainsComposedPostureAndNeutralPull() {
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 12.0, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.0, 0.0, 0.0
		);
		// Push left arm outward ~35 deg from neutral and give the torso a small initial spin
		RagdollParticle ls = skeleton.getParticle(RagdollSkeleton.LEFT_SHOULDER);
		RagdollParticle lh = skeleton.getParticle(RagdollSkeleton.LEFT_HAND);
		double armLen = Math.sqrt(
			(lh.x - ls.x) * (lh.x - ls.x) + (lh.y - ls.y) * (lh.y - ls.y) + (lh.z - ls.z) * (lh.z - ls.z)
		);
		lh.x = ls.x + armLen * 0.80;
		lh.y = ls.y - armLen * 0.60;
		lh.z = ls.z;
		lh.prevX = lh.x;
		lh.prevY = lh.y;
		lh.prevZ = lh.z;

		RagdollParticle neck = skeleton.getParticle(RagdollSkeleton.NECK);
		RagdollParticle pelvis = skeleton.getParticle(RagdollSkeleton.PELVIS);
		neck.prevX = neck.x - 0.03;
		pelvis.prevX = pelvis.x + 0.03;

		double initialOutwardX = lh.x - ls.x;
		for (int tick = 0; tick < 20; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.08f, 0.90f, true, 1.0f, 6);
		}

		// Relative rotational speed between neck and pelvis should have decayed strongly (composed fall)
		double relSpinSpeed = Math.abs((neck.x - neck.prevX) - (pelvis.x - pelvis.prevX));
		assertTrue(relSpinSpeed < 0.015, "Expected torso rotational spin to decay while falling, got relSpinSpeed=" + relSpinSpeed);

		// Airborne neutral-pose pull should have drawn the outstretched arm gently back inward toward neutral
		double finalOutwardX = lh.x - ls.x;
		assertTrue(
			finalOutwardX < initialOutwardX - 0.05,
			"Expected airborne neutral pull to gently tuck outstretched arm inward, initial=" + initialOutwardX + ", final=" + finalOutwardX
		);
	}

	@Test
	void testJointSoftStopSlowsLimbNearMovementLimit() {
		// Direct JointAngleConstraint test: arm at 85% of its maxAngle moving outward should be braked
		double limbLen = 0.6;
		JointAngleConstraint jc = new JointAngleConstraint(0, 1, limbLen, 0.0, 1.0, 0.0, Math.toRadians(68.0));
		double[] eX = {1, 0, 0};
		double[] eY = {0, 1, 0};
		double[] eZ = {0, 0, 1};

		double angleRad = Math.toRadians(58.0); // ~85% of 68 deg (inside soft-stop zone 65%-100%)
		RagdollParticle pivot = new RagdollParticle(0.0, 2.0, 0.0, 0.1, 2.0);
		RagdollParticle tip = new RagdollParticle(
			Math.sin(angleRad) * limbLen,
			2.0 + Math.cos(angleRad) * limbLen,
			0.0,
			0.1,
			0.45
		);
		// Give tip outward tangential velocity toward the 68 deg limit
		double outX = Math.cos(angleRad);
		double outY = -Math.sin(angleRad);
		double initialOutSpeed = 0.08;
		tip.setVelocity(outX * initialOutSpeed, outY * initialOutSpeed, 0.0);

		jc.solve(new RagdollParticle[]{pivot, tip}, eX, eY, eZ, 1.0, true);

		double afterOutSpeed = tip.vx() * outX + tip.vy() * outY;
		assertTrue(
			afterOutSpeed < initialOutSpeed * 0.80,
			"Expected progressive soft-stop zone to brake outward limb velocity, before=" + initialOutSpeed + ", after=" + afterOutSpeed
		);
	}

	@Test
	void testRagdollCanRestOnItsSideWithoutRollingFlat() {
		RagdollSkeleton skeleton = new RagdollSkeleton(
			0.0, 0.0, 0.0,
			0.0f, 0.0f,
			0.9375,
			0.0, 0.0, 0.0,
			0.0, 0.0, 0.0
		);
		// Rotate the standing skeleton 90 deg onto its left side (eX pointing down, spine horizontal along +X)
		// plus a 15 deg roll tilt to verify flat-face side support prevents rolling onto front/back
		double rollRad = Math.toRadians(15.0);
		double cosR = Math.cos(rollRad);
		double sinR = Math.sin(rollRad);
		double originY = 0.55;
		for (int i = 0; i < RagdollSkeleton.PARTICLE_COUNT; i++) {
			RagdollParticle p = skeleton.getParticle(i);
			double sx = p.x;       // original Left (+X)
			double sy = p.y - 1.0; // original Up (+Y)
			double sz = p.z;       // original Forward (+Z)
			// Map original Up -> +X (horizontal spine), original Left -> -Y (left side down)
			double nx = sy;
			double ny0 = -sx;
			double nz0 = sz;
			// Apply 15 deg roll around spine (+X)
			double ny = ny0 * cosR - nz0 * sinR + originY;
			double nz = ny0 * sinR + nz0 * cosR;
			p.x = nx;
			p.y = ny;
			p.z = nz;
			p.prevX = nx;
			p.prevY = ny;
			p.prevZ = nz;
			p.snapshotRenderPosition();
		}
		// Clear spawn topple delay by simulating a brief grab-and-release placement on its side
		RagdollParticle pelvis = skeleton.getParticle(RagdollSkeleton.PELVIS);
		skeleton.setGrabTarget(RagdollSkeleton.PELVIS, pelvis.x, pelvis.y, pelvis.z);
		skeleton.clearGrab();

		for (int tick = 0; tick < 80; tick++) {
			skeleton.step(FLAT_FLOOR_WORLD, 1.0f, 0.08f, 0.90f, true, 1.0f, 6);
		}

		RagdollParticle ls = skeleton.getParticle(RagdollSkeleton.LEFT_SHOULDER);
		RagdollParticle rs = skeleton.getParticle(RagdollSkeleton.RIGHT_SHOULDER);
		double shoulderDx = rs.x - ls.x;
		double shoulderDy = rs.y - ls.y;
		double shoulderDz = rs.z - ls.z;
		double shoulderLen = Math.sqrt(shoulderDx * shoulderDx + shoulderDy * shoulderDy + shoulderDz * shoulderDz);
		double verticality = Math.abs(shoulderDy) / Math.max(1.0e-6, shoulderLen);

		assertTrue(
			verticality > 0.75,
			"Expected ragdoll placed on its side to rest on its side instead of rolling flat, shoulder verticality=" + verticality
		);
		assertTrue(skeleton.isSettled(), "Expected side-lying ragdoll to settle cleanly");
	}
}

