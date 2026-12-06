package com.drinfonty.ragdolls.physics;

import java.util.ArrayList;
import java.util.List;

/**
 * Full 12-node articulated 6-limb Verlet ragdoll skeleton with tetrahedral torso truss,
 * anatomical joint-cone limits, world block collision, and water buoyancy.
 */
public final class RagdollSkeleton {
	public static final int NECK = 0;
	public static final int PELVIS = 1;
	public static final int LEFT_SHOULDER = 2;
	public static final int RIGHT_SHOULDER = 3;
	public static final int LEFT_HIP = 4;
	public static final int RIGHT_HIP = 5;
	public static final int CHEST_FRONT = 6;
	public static final int HEAD_TOP = 7;
	public static final int LEFT_HAND = 8;
	public static final int RIGHT_HAND = 9;
	public static final int LEFT_FOOT = 10;
	public static final int RIGHT_FOOT = 11;
	public static final int PARTICLE_COUNT = 12;

	private static final int SUBSTEPS = 4;
	private static final double BASE_GRAVITY_PER_TICK = 0.055;
	private static final double AIR_DAMPING = 0.975;
	private static final double WATER_DAMPING = 0.84;
	private static final double WATER_BUOYANCY_PER_TICK = 0.042;
	private static final double SETTLE_SPEED_SQ_THRESHOLD = 4.0e-5;
	private static final int SETTLE_TICKS_REQUIRED = 10;

	private final RagdollParticle[] particles = new RagdollParticle[PARTICLE_COUNT];
	private final List<DistanceConstraint> distanceConstraints = new ArrayList<>();
	private final List<JointAngleConstraint> jointConstraints = new ArrayList<>();
	private final double renderScale;
	private final double pixelUnit;

	private int settledTicks = 0;
	private boolean settled = false;
	private List<RagdollWorld.Box> settledWorldBoxes = List.of();
	private int soundCooldown = 0;
	private int dustCooldown = 0;

	private int grabbedParticleIndex = -1;
	private double grabTargetX = 0.0;
	private double grabTargetY = 0.0;
	private double grabTargetZ = 0.0;

	private int toppleDelayTicks = 0;
	private double toppleDirX = 0.0;
	private double toppleDirZ = 0.0;

	public record RaycastHit(int particleIndex, double distance) {
	}

	public RagdollSkeleton(
		double originX,
		double originY,
		double originZ,
		float bodyYawDeg,
		float headPitchDeg,
		double renderScale,
		double vx,
		double vy,
		double vz,
		double impulseX,
		double impulseY,
		double impulseZ
	) {
		this.renderScale = renderScale > 0.05 ? renderScale : 1.0;
		this.pixelUnit = this.renderScale / 16.0;
		double u = this.pixelUnit;

		// Entity orientation in world space:
		// In Minecraft, yaw = 0 faces +Z, yaw = 90 faces -X, yaw = 180 faces -Z, yaw = -90 faces +X.
		double yawRad = Math.toRadians(bodyYawDeg);
		double forwardX = -Math.sin(yawRad);
		double forwardZ = Math.cos(yawRad);
		// Left vector when facing (forwardX, 0, forwardZ) with Up = (0, 1, 0):
		// Up x Forward = (0, 1, 0) x (forwardX, 0, forwardZ) = (forwardZ, 0, -forwardX)
		double leftX = forwardZ;
		double leftZ = -forwardX;

		// Construct the 12 particles in world space at standing pose with realistic weight hierarchy:
		// Torso (heaviest, total 16.4) > Head (2.0) > Legs (1.1 each) > Arms (0.45 each)
		this.particles[NECK] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, 0.0, 24.0 * u, 0.0, 2.2 * u, 3.0);
		this.particles[PELVIS] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, 0.0, 12.0 * u, 0.0, 2.2 * u, 3.6);
		this.particles[LEFT_SHOULDER] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, 5.0 * u, 22.0 * u, 0.0, 1.8 * u, 2.0);
		this.particles[RIGHT_SHOULDER] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, -5.0 * u, 22.0 * u, 0.0, 1.8 * u, 2.0);
		this.particles[LEFT_HIP] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, 1.9 * u, 12.0 * u, 0.0, 1.8 * u, 2.2);
		this.particles[RIGHT_HIP] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, -1.9 * u, 12.0 * u, 0.0, 1.8 * u, 2.2);
		this.particles[CHEST_FRONT] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, 0.0, 18.0 * u, 3.5 * u, 1.8 * u, 1.4);

		this.particles[HEAD_TOP] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, 0.0, 31.0 * u, 0.0, 3.6 * u, 2.0);
		this.particles[LEFT_HAND] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, 5.5 * u, 12.0 * u, 0.5 * u, 1.8 * u, 0.45);
		this.particles[RIGHT_HAND] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, -5.5 * u, 12.0 * u, -0.5 * u, 1.8 * u, 0.45);
		this.particles[LEFT_FOOT] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, 2.0 * u, 1.8 * u, 0.3 * u, 1.8 * u, 1.1);
		this.particles[RIGHT_FOOT] = createNode(originX, originY, originZ, leftX, leftZ, forwardX, forwardZ, -2.0 * u, 1.8 * u, -0.3 * u, 1.8 * u, 1.1);

		// 1. Primary limb bone distance constraints (solved first so limb tension flows into torso sockets)
		double headLength = addRestDistance(NECK, HEAD_TOP, 1.0);
		double leftArmLength = addRestDistance(LEFT_SHOULDER, LEFT_HAND, 1.0);
		double rightArmLength = addRestDistance(RIGHT_SHOULDER, RIGHT_HAND, 1.0);
		double leftLegLength = addRestDistance(LEFT_HIP, LEFT_FOOT, 1.0);
		double rightLegLength = addRestDistance(RIGHT_HIP, RIGHT_FOOT, 1.0);

		// 2. Rigid torso truss distance constraints (all pairs of torso cage nodes)
		int[] torsoNodes = {NECK, PELVIS, LEFT_SHOULDER, RIGHT_SHOULDER, LEFT_HIP, RIGHT_HIP, CHEST_FRONT};
		for (int i = 0; i < torsoNodes.length; i++) {
			for (int j = i + 1; j < torsoNodes.length; j++) {
				addRestDistance(torsoNodes[i], torsoNodes[j], 1.0);
			}
		}

		// 3. Anatomical joint angle cone constraints in torso frame (eX = Left, eY = Down, eZ = Back):
		// - Head points UP (-eY), allowed cone ~35 deg so head cube never dips into shoulders/torso
		this.jointConstraints.add(new JointAngleConstraint(NECK, HEAD_TOP, headLength, 0.0, -1.0, -0.05, Math.toRadians(35.0)));
		// - Left arm points Down-OutwardLeft-SlightlyForward (+0.42 eX, +0.87 eY, -0.25 eZ), allowed cone ~68 deg
		this.jointConstraints.add(new JointAngleConstraint(LEFT_SHOULDER, LEFT_HAND, leftArmLength, 0.42, 0.87, -0.25, Math.toRadians(68.0)));
		// - Right arm points Down-OutwardRight-SlightlyForward (-0.42 eX, +0.87 eY, -0.25 eZ), allowed cone ~68 deg
		this.jointConstraints.add(new JointAngleConstraint(RIGHT_SHOULDER, RIGHT_HAND, rightArmLength, -0.42, 0.87, -0.25, Math.toRadians(68.0)));
		// - Left leg points Down-OutwardLeft-Forward (+0.22 eX, +0.92 eY, -0.30 eZ), allowed cone ~55 deg
		this.jointConstraints.add(new JointAngleConstraint(LEFT_HIP, LEFT_FOOT, leftLegLength, 0.22, 0.92, -0.30, Math.toRadians(55.0)));
		// - Right leg points Down-OutwardRight-Forward (-0.22 eX, +0.92 eY, -0.30 eZ), allowed cone ~55 deg
		this.jointConstraints.add(new JointAngleConstraint(RIGHT_HIP, RIGHT_FOOT, rightLegLength, -0.22, 0.92, -0.30, Math.toRadians(55.0)));

		// 4. Apply initial entity velocity + directional death knockback impulse (with upper-body torque so ragdoll topples!)
		boolean zeroKnockback = Math.abs(impulseX) + Math.abs(impulseZ) < 1.0e-4;
		if (zeroKnockback) {
			this.toppleDelayTicks = 18;
			// Deterministic varied fall direction across backward, sideways, and diagonal angles
			int dirBucket = Math.floorMod(Double.hashCode(originX * 73.1 + originZ * 37.7 + bodyYawDeg * 1.7), 8);
			double localAngle = dirBucket * (Math.PI * 0.25) + 0.35;
			double localFwd = -Math.cos(localAngle);
			double localLeft = Math.sin(localAngle);
			double toppleMag = 0.085;
			this.toppleDirX = (forwardX * localFwd + leftX * localLeft) * toppleMag;
			this.toppleDirZ = (forwardZ * localFwd + leftZ * localLeft) * toppleMag;
		}
		for (int i = 0; i < PARTICLE_COUNT; i++) {
			RagdollParticle p = this.particles[i];
			double heightFactor = switch (i) {
				case HEAD_TOP -> 1.45;
				case NECK, LEFT_SHOULDER, RIGHT_SHOULDER, CHEST_FRONT -> 1.25;
				case LEFT_HAND, RIGHT_HAND -> 1.15;
				case PELVIS, LEFT_HIP, RIGHT_HIP -> 0.75;
				default -> 0.35;
			};

			double totalVx = (vx + impulseX * heightFactor) / SUBSTEPS;
			double totalVy = (vy + impulseY * (0.6 + 0.4 * heightFactor)) / SUBSTEPS;
			double totalVz = (vz + impulseZ * heightFactor) / SUBSTEPS;
			p.setVelocity(totalVx, totalVy, totalVz);
		}
	}

	private static RagdollParticle createNode(
		double ox, double oy, double oz,
		double leftX, double leftZ,
		double forwardX, double forwardZ,
		double localLeft, double localUp, double localForward,
		double radius, double mass
	) {
		double wx = ox + leftX * localLeft + forwardX * localForward;
		double wy = oy + localUp;
		double wz = oz + leftZ * localLeft + forwardZ * localForward;
		return new RagdollParticle(wx, wy, wz, radius, mass);
	}

	private double addRestDistance(int indexA, int indexB, double stiffness) {
		RagdollParticle a = this.particles[indexA];
		RagdollParticle b = this.particles[indexB];
		double dx = b.x - a.x;
		double dy = b.y - a.y;
		double dz = b.z - a.z;
		double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
		this.distanceConstraints.add(new DistanceConstraint(indexA, indexB, dist, stiffness));
		return dist;
	}

	/**
	 * Advances the ragdoll physics simulation by one client tick (20 Hz) with ground dust and collision sounds disabled.
	 */
	public void step(
		RagdollWorld world,
		float gravityScale,
		float bounciness,
		float groundFriction,
		boolean waterBuoyancy,
		float jointConeScale,
		int solverIterations
	) {
		step(world, gravityScale, bounciness, groundFriction, waterBuoyancy, jointConeScale, solverIterations, false, false);
	}

	/**
	 * Advances the ragdoll physics simulation by one client tick (20 Hz) with collision sounds disabled.
	 */
	public void step(
		RagdollWorld world,
		float gravityScale,
		float bounciness,
		float groundFriction,
		boolean waterBuoyancy,
		float jointConeScale,
		int solverIterations,
		boolean groundDustParticles
	) {
		step(world, gravityScale, bounciness, groundFriction, waterBuoyancy, jointConeScale, solverIterations, groundDustParticles, false);
	}

	/**
	 * Advances the ragdoll physics simulation by one client tick (20 Hz).
	 */
	public void step(
		RagdollWorld world,
		float gravityScale,
		float bounciness,
		float groundFriction,
		boolean waterBuoyancy,
		float jointConeScale,
		int solverIterations,
		boolean groundDustParticles,
		boolean collisionSounds
	) {
		step(
			world,
			gravityScale,
			bounciness,
			groundFriction,
			waterBuoyancy,
			jointConeScale,
			solverIterations,
			groundDustParticles,
			collisionSounds,
			-1
		);
	}

	public void setGrabTarget(int particleIndex, double targetX, double targetY, double targetZ) {
		if (particleIndex < 0 || particleIndex >= PARTICLE_COUNT || particleIndex == CHEST_FRONT) {
			this.grabbedParticleIndex = -1;
			return;
		}
		this.grabbedParticleIndex = particleIndex;
		this.grabTargetX = targetX;
		this.grabTargetY = targetY;
		this.grabTargetZ = targetZ;
		this.toppleDelayTicks = 0;
		this.settled = false;
		this.settledTicks = 0;
	}

	public void clearGrab() {
		this.grabbedParticleIndex = -1;
	}

	public boolean isGrabbed() {
		return this.grabbedParticleIndex >= 0 && this.grabbedParticleIndex < PARTICLE_COUNT;
	}

	public int getGrabbedParticleIndex() {
		return this.grabbedParticleIndex;
	}

	/**
	 * Raycasts against all skeleton particles and limb midpoints, returning the closest hit along the ray
	 * within {@code maxDistance}, or {@code null} if the ray misses the skeleton.
	 */
	public RaycastHit raycastParticle(
		double originX,
		double originY,
		double originZ,
		double dirX,
		double dirY,
		double dirZ,
		double maxDistance
	) {
		int bestParticle = -1;
		double bestDistance = maxDistance;
		double bestScore = Double.POSITIVE_INFINITY;

		for (int i = 0; i < PARTICLE_COUNT; i++) {
			if (i == CHEST_FRONT) {
				continue;
			}
			RagdollParticle p = this.particles[i];
			double pickRadius = p.radius + 0.22;
			RaycastHit candidate = testSphereRay(originX, originY, originZ, dirX, dirY, dirZ, maxDistance, p.x, p.y, p.z, pickRadius, i);
			if (candidate != null) {
				double score = candidate.distance();
				if (score < bestScore) {
					bestScore = score;
					bestDistance = candidate.distance();
					bestParticle = candidate.particleIndex();
				}
			}
		}

		int[][] bonePairs = {
			{NECK, HEAD_TOP},
			{NECK, PELVIS},
			{LEFT_SHOULDER, LEFT_HAND},
			{RIGHT_SHOULDER, RIGHT_HAND},
			{LEFT_HIP, LEFT_FOOT},
			{RIGHT_HIP, RIGHT_FOOT}
		};
		for (int[] pair : bonePairs) {
			RagdollParticle a = this.particles[pair[0]];
			RagdollParticle b = this.particles[pair[1]];
			double mx = 0.5 * (a.x + b.x);
			double my = 0.5 * (a.y + b.y);
			double mz = 0.5 * (a.z + b.z);
			double pickRadius = 0.5 * (a.radius + b.radius) + 0.22;
			RaycastHit candidate = testSphereRay(originX, originY, originZ, dirX, dirY, dirZ, maxDistance, mx, my, mz, pickRadius, pair[1]);
			if (candidate != null && candidate.distance() < bestScore) {
				bestScore = candidate.distance();
				bestDistance = candidate.distance();
				bestParticle = candidate.particleIndex();
			}
		}

		return bestParticle >= 0 ? new RaycastHit(bestParticle, bestDistance) : null;
	}

	private static RaycastHit testSphereRay(
		double ox,
		double oy,
		double oz,
		double dx,
		double dy,
		double dz,
		double maxDist,
		double cx,
		double cy,
		double cz,
		double radius,
		int particleIndex
	) {
		double vx = cx - ox;
		double vy = cy - oy;
		double vz = cz - oz;
		double t = vx * dx + vy * dy + vz * dz;
		if (t < 0.0 || t > maxDist + radius) {
			return null;
		}
		double tc = Math.max(0.0, Math.min(maxDist, t));
		double qx = ox + dx * tc - cx;
		double qy = oy + dy * tc - cy;
		double qz = oz + dz * tc - cz;
		double distSq = qx * qx + qy * qy + qz * qz;
		if (distSq > radius * radius) {
			return null;
		}
		return new RaycastHit(particleIndex, tc);
	}

	/**
	 * Advances the ragdoll physics simulation by one client tick (20 Hz), excluding {@code excludeEntityId}
	 * from entity nudging queries.
	 */
	public void step(
		RagdollWorld world,
		float gravityScale,
		float bounciness,
		float groundFriction,
		boolean waterBuoyancy,
		float jointConeScale,
		int solverIterations,
		boolean groundDustParticles,
		boolean collisionSounds,
		int excludeEntityId
	) {
		if (this.soundCooldown > 0) {
			this.soundCooldown--;
		}
		if (this.dustCooldown > 0) {
			this.dustCooldown--;
		}
		for (RagdollParticle p : this.particles) {
			p.snapshotRenderPosition();
		}

		double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
		double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
		for (RagdollParticle p : this.particles) {
			if (p.x < minX) minX = p.x;
			if (p.y < minY) minY = p.y;
			if (p.z < minZ) minZ = p.z;
			if (p.x > maxX) maxX = p.x;
			if (p.y > maxY) maxY = p.y;
			if (p.z > maxZ) maxZ = p.z;
		}
		if (isGrabbed()) {
			if (this.grabTargetX < minX) minX = this.grabTargetX;
			if (this.grabTargetY < minY) minY = this.grabTargetY;
			if (this.grabTargetZ < minZ) minZ = this.grabTargetZ;
			if (this.grabTargetX > maxX) maxX = this.grabTargetX;
			if (this.grabTargetY > maxY) maxY = this.grabTargetY;
			if (this.grabTargetZ > maxZ) maxZ = this.grabTargetZ;
		}

		List<RagdollWorld.EntityCollider> entityColliders = isGrabbed()
			? List.of()
			: world.getEntityColliders(
				minX - 0.5, minY - 0.5, minZ - 0.5,
				maxX + 0.5, maxY + 0.5, maxZ + 0.5,
				excludeEntityId
			);

		if (this.settled) {
			if (isGrabbed() || hasEntityContact(entityColliders) || !isStillSupported(world)) {
				this.settled = false;
				this.settledTicks = 0;
			} else {
				return;
			}
		}

		List<RagdollWorld.Box> worldBoxes = world.getCollisionBoxes(
			minX - 1.2, minY - 1.5, minZ - 1.2,
			maxX + 1.2, maxY + 1.2, maxZ + 1.2
		);

		double dtRatio = 1.0 / SUBSTEPS;
		double subGravity = BASE_GRAVITY_PER_TICK * gravityScale * dtRatio * dtRatio;
		double subBuoyancy = WATER_BUOYANCY_PER_TICK * dtRatio * dtRatio;
		double subAirDamping = Math.pow(AIR_DAMPING, dtRatio);
		double subWaterDamping = Math.pow(WATER_DAMPING, dtRatio);
		double subGrabDamping = Math.pow(0.70, dtRatio);

		double[] torsoEx = new double[3];
		double[] torsoEy = new double[3];
		double[] torsoEz = new double[3];

		boolean nudgedByEntity = false;
		int iterations = Math.max(2, solverIterations);
		int activeTorsoNode = getActiveTorsoNode(this.grabbedParticleIndex);
		for (int sub = 0; sub < SUBSTEPS; sub++) {
			boolean ragdollAirborne = true;
			for (RagdollParticle p : this.particles) {
				if (p.onGround) {
					ragdollAirborne = false;
				}
				boolean inWater = waterBuoyancy && world.isWater(p.x, p.y, p.z);
				double damping = inWater ? subWaterDamping : (isGrabbed() ? subGrabDamping : subAirDamping);
				if (p.onGround && !inWater) {
					damping *= Math.max(0.45, 1.0 - groundFriction * 0.55);
				}
				double vx = (p.x - p.prevX) * damping;
				double vy = (p.y - p.prevY) * damping;
				double vz = (p.z - p.prevZ) * damping;
				if (isGrabbed() && vy < -subGravity * 2.5) {
					vy = -subGravity * 2.5;
				}

				p.prevX = p.x;
				p.prevY = p.y;
				p.prevZ = p.z;

				double accelY = inWater ? (subBuoyancy - subGravity * 0.35) : -subGravity;
				p.x += vx;
				p.y += vy + accelY;
				p.z += vz;
				p.onGround = false;
			}

			if (isGrabbed()) {
				applyGrabPull(false);
			}

			if (!entityColliders.isEmpty()) {
				nudgedByEntity |= solveEntityNudges(entityColliders);
			}

			for (int iter = 0; iter < iterations; iter++) {
				boolean positionOnly = iter > 0;
				if (positionOnly && isGrabbed()) {
					applyGrabPull(true);
				}

				for (DistanceConstraint dc : this.distanceConstraints) {
					dc.solve(this.particles, positionOnly, this.grabbedParticleIndex, activeTorsoNode);
				}

				enforceTorsoRigidity(torsoEx, torsoEy, torsoEz, positionOnly);

				for (JointAngleConstraint jc : this.jointConstraints) {
					if (isGrabbed() && jc.tipIndex == this.grabbedParticleIndex) {
						continue;
					}
					jc.solve(this.particles, torsoEx, torsoEy, torsoEz, jointConeScale, !positionOnly, ragdollAirborne);
				}

				solveTorsoLimbCollisions(torsoEx, torsoEy, torsoEz, positionOnly);
				solveLimbCapsuleCollisions();

				boolean spawnDust = groundDustParticles && this.dustCooldown == 0 && sub == 0 && iter == 0;
				boolean canPlaySound = collisionSounds && this.soundCooldown == 0 && iter == 0;
				float effectiveBounciness = iter == 0 ? bounciness : 0.0f;
				for (int i = 0; i < PARTICLE_COUNT; i++) {
					if (i == CHEST_FRONT) {
						continue;
					}
					boolean played = resolveParticleCollision(
						i,
						this.particles[i],
						worldBoxes,
						effectiveBounciness,
						groundFriction,
						world,
						spawnDust,
						canPlaySound
					);
					if (played) {
						this.soundCooldown = 4; // 200ms throttle between impacts
						canPlaySound = false;
					}
					if (spawnDust && this.dustCooldown > 0) {
						spawnDust = false;
					}
				}
			}

			// Stiffer anatomical joint viscosity: slow down limb whipping and prevent midair flailing
			dampRelativeLimbVelocity(NECK, HEAD_TOP, 0.91);
			dampRelativeLimbVelocity(LEFT_SHOULDER, LEFT_HAND, 0.92);
			dampRelativeLimbVelocity(RIGHT_SHOULDER, RIGHT_HAND, 0.92);
			dampRelativeLimbVelocity(LEFT_HIP, LEFT_FOOT, 0.93);
			dampRelativeLimbVelocity(RIGHT_HIP, RIGHT_FOOT, 0.93);

			if (!isGrabbed()) {
				dampTorsoAngularVelocity();
				if (this.toppleDelayTicks == 0 || this.toppleDelayTicks > 6) {
					solveStandingJointSupport(torsoEy);
				}
				solveSideLyingSupport(torsoEx, torsoEy, torsoEz);
			}
		}

		if (this.toppleDelayTicks > 0 && !isGrabbed()) {
			this.toppleDelayTicks--;
			if (this.toppleDelayTicks == 0) {
				// Legs give way: apply gentle upper-body topple so the ragdoll falls over smoothly
				for (int i = 0; i < PARTICLE_COUNT; i++) {
					double heightFactor = switch (i) {
						case HEAD_TOP -> 1.45;
						case NECK, LEFT_SHOULDER, RIGHT_SHOULDER, CHEST_FRONT -> 1.25;
						case LEFT_HAND, RIGHT_HAND -> 1.15;
						case PELVIS, LEFT_HIP, RIGHT_HIP -> 0.75;
						default -> 0.35;
					};
					double toppleWeight = Math.max(0.0, heightFactor - 0.55);
					if (toppleWeight > 0.0) {
						RagdollParticle p = this.particles[i];
						p.prevX -= (this.toppleDirX * toppleWeight) / SUBSTEPS;
						p.prevZ -= (this.toppleDirZ * toppleWeight) / SUBSTEPS;
					}
				}
			} else if (this.toppleDelayTicks <= 6) {
				// Progressive slight sway/lean right before losing balance
				double leanX = (this.toppleDirX * 0.14) / SUBSTEPS;
				double leanZ = (this.toppleDirZ * 0.14) / SUBSTEPS;
				this.particles[HEAD_TOP].prevX -= leanX;
				this.particles[HEAD_TOP].prevZ -= leanZ;
				this.particles[NECK].prevX -= leanX * 0.75;
				this.particles[NECK].prevZ -= leanZ * 0.75;
			}
		}

		// Final polish pass: enforce exact bone lengths, self-collision, and ground-safe world collision
		for (DistanceConstraint dc : this.distanceConstraints) {
			dc.solve(this.particles, true, this.grabbedParticleIndex, activeTorsoNode);
		}
		enforceTorsoRigidity(torsoEx, torsoEy, torsoEz, true);
		for (int i = 0; i < PARTICLE_COUNT; i++) {
			if (i == CHEST_FRONT) {
				continue;
			}
			resolveParticleCollision(i, this.particles[i], worldBoxes, 0.0f, groundFriction, world, false, false);
		}
		solveTorsoLimbCollisions(torsoEx, torsoEy, torsoEz, true);
		solveLimbCapsuleCollisions();
		for (int i = 0; i < PARTICLE_COUNT; i++) {
			if (i == CHEST_FRONT) {
				continue;
			}
			resolveParticleCollision(i, this.particles[i], worldBoxes, 0.0f, groundFriction, world, false, false);
		}

		double maxSpeedSq = 0.0;
		int groundedCount = 0;
		for (int i = 0; i < PARTICLE_COUNT; i++) {
			if (i == CHEST_FRONT) {
				continue;
			}
			RagdollParticle p = this.particles[i];
			double dx = p.x - p.renderPrevX;
			double dy = p.y - p.renderPrevY;
			double dz = p.z - p.renderPrevZ;
			double speedSq = dx * dx + dy * dy + dz * dz;
			if (speedSq > maxSpeedSq) {
				maxSpeedSq = speedSq;
			}
			if (p.onGround) {
				groundedCount++;
			}
		}

		if (!isGrabbed() && !nudgedByEntity && this.toppleDelayTicks == 0 && groundedCount >= 2 && maxSpeedSq < SETTLE_SPEED_SQ_THRESHOLD) {
			this.settledTicks++;
			if (this.settledTicks >= SETTLE_TICKS_REQUIRED) {
				this.settled = true;
				this.settledWorldBoxes = queryNeighborhoodBoxes(world);
				for (RagdollParticle p : this.particles) {
					p.snapshotRenderPosition();
					p.prevX = p.x;
					p.prevY = p.y;
					p.prevZ = p.z;
				}
			}
		} else {
			this.settledTicks = 0;
		}
	}

	private void applyGrabPull(boolean positionOnly) {
		RagdollParticle gp = this.particles[this.grabbedParticleIndex];
		double alpha = positionOnly ? 0.35 : 0.45;
		double maxStep = positionOnly ? 0.12 : 0.22;
		double pullX = (this.grabTargetX - gp.x) * alpha;
		double pullY = (this.grabTargetY - gp.y) * alpha;
		double pullZ = (this.grabTargetZ - gp.z) * alpha;
		double pullDistSq = pullX * pullX + pullY * pullY + pullZ * pullZ;
		if (pullDistSq > maxStep * maxStep) {
			double scale = maxStep / Math.sqrt(pullDistSq);
			pullX *= scale;
			pullY *= scale;
			pullZ *= scale;
		}
		if (!positionOnly && pullY < 0.0) {
			// When lowering a held ragdoll, co-translate the skeleton downward positionally
			// so bone compression never thrusts the ragdoll downward faster than gravity.
			for (int i = 0; i < PARTICLE_COUNT; i++) {
				if (i == this.grabbedParticleIndex) {
					continue;
				}
				RagdollParticle p = this.particles[i];
				p.y += pullY;
				p.prevY += pullY;
			}
		}
		gp.x += pullX;
		gp.y += pullY;
		gp.z += pullZ;
		if (positionOnly) {
			gp.prevX += pullX;
			gp.prevY += pullY;
			gp.prevZ += pullZ;
		} else {
			gp.prevX += pullX * 0.75;
			gp.prevY += (pullY < 0.0) ? pullY : pullY * 0.75;
			gp.prevZ += pullZ * 0.75;
		}
	}

	private static int getActiveTorsoNode(int grabbedIndex) {
		return switch (grabbedIndex) {
			case NECK, HEAD_TOP -> NECK;
			case PELVIS -> PELVIS;
			case LEFT_SHOULDER, LEFT_HAND -> LEFT_SHOULDER;
			case RIGHT_SHOULDER, RIGHT_HAND -> RIGHT_SHOULDER;
			case LEFT_HIP, LEFT_FOOT -> LEFT_HIP;
			case RIGHT_HIP, RIGHT_FOOT -> RIGHT_HIP;
			default -> -1;
		};
	}

	private boolean hasEntityContact(List<RagdollWorld.EntityCollider> entityColliders) {
		if (entityColliders.isEmpty()) {
			return false;
		}
		for (RagdollWorld.EntityCollider e : entityColliders) {
			double cx = 0.5 * (e.minX() + e.maxX());
			double cz = 0.5 * (e.minZ() + e.maxZ());
			double eRadius = 0.25 * ((e.maxX() - e.minX()) + (e.maxZ() - e.minZ()));
			for (int i = 0; i < PARTICLE_COUNT; i++) {
				if (i == CHEST_FRONT) {
					continue;
				}
				RagdollParticle p = this.particles[i];
				if (p.y + p.radius <= e.minY() || p.y - p.radius >= e.maxY()) {
					continue;
				}
				double dx = p.x - cx;
				double dz = p.z - cz;
				double minDist = eRadius + p.radius;
				if (dx * dx + dz * dz < minDist * minDist) {
					return true;
				}
			}
			if (isBoneMidpointOverlappingEntity(NECK, PELVIS, e, cx, cz, eRadius)
				|| isBoneMidpointOverlappingEntity(LEFT_SHOULDER, LEFT_HAND, e, cx, cz, eRadius)
				|| isBoneMidpointOverlappingEntity(RIGHT_SHOULDER, RIGHT_HAND, e, cx, cz, eRadius)
				|| isBoneMidpointOverlappingEntity(LEFT_HIP, LEFT_FOOT, e, cx, cz, eRadius)
				|| isBoneMidpointOverlappingEntity(RIGHT_HIP, RIGHT_FOOT, e, cx, cz, eRadius)) {
				return true;
			}
		}
		return false;
	}

	private boolean isBoneMidpointOverlappingEntity(
		int idxA,
		int idxB,
		RagdollWorld.EntityCollider e,
		double cx,
		double cz,
		double eRadius
	) {
		RagdollParticle pA = this.particles[idxA];
		RagdollParticle pB = this.particles[idxB];
		double mx = 0.5 * (pA.x + pB.x);
		double my = 0.5 * (pA.y + pB.y);
		double mz = 0.5 * (pA.z + pB.z);
		double mRadius = 0.5 * (pA.radius + pB.radius);
		if (my + mRadius <= e.minY() || my - mRadius >= e.maxY()) {
			return false;
		}
		double dx = mx - cx;
		double dz = mz - cz;
		double minDist = eRadius + mRadius;
		return dx * dx + dz * dz < minDist * minDist;
	}

	private boolean solveEntityNudges(List<RagdollWorld.EntityCollider> entityColliders) {
		boolean nudged = false;
		for (RagdollWorld.EntityCollider e : entityColliders) {
			for (int i = 0; i < PARTICLE_COUNT; i++) {
				if (i == CHEST_FRONT) {
					continue;
				}
				RagdollParticle p = this.particles[i];
				nudged |= nudgePairByEntity(p, p, 1.0, 0.0, e);
			}
			nudged |= nudgePairByEntity(this.particles[NECK], this.particles[PELVIS], 0.5, 0.5, e);
			nudged |= nudgePairByEntity(this.particles[LEFT_SHOULDER], this.particles[LEFT_HAND], 0.5, 0.5, e);
			nudged |= nudgePairByEntity(this.particles[RIGHT_SHOULDER], this.particles[RIGHT_HAND], 0.5, 0.5, e);
			nudged |= nudgePairByEntity(this.particles[LEFT_HIP], this.particles[LEFT_FOOT], 0.5, 0.5, e);
			nudged |= nudgePairByEntity(this.particles[RIGHT_HIP], this.particles[RIGHT_FOOT], 0.5, 0.5, e);
		}
		return nudged;
	}

	private static boolean nudgePairByEntity(
		RagdollParticle pA,
		RagdollParticle pB,
		double weightA,
		double weightB,
		RagdollWorld.EntityCollider e
	) {
		double px = weightA * pA.x + weightB * pB.x;
		double py = weightA * pA.y + weightB * pB.y;
		double pz = weightA * pA.z + weightB * pB.z;
		double pRadius = weightA * pA.radius + weightB * pB.radius;

		if (py + pRadius <= e.minY() || py - pRadius >= e.maxY()) {
			return false;
		}

		double cx = 0.5 * (e.minX() + e.maxX());
		double cz = 0.5 * (e.minZ() + e.maxZ());
		double eRadius = 0.25 * ((e.maxX() - e.minX()) + (e.maxZ() - e.minZ()));
		double minDist = eRadius + pRadius;

		double dx = px - cx;
		double dz = pz - cz;
		double distSq = dx * dx + dz * dz;
		if (distSq >= minDist * minDist) {
			return false;
		}

		double dist = Math.sqrt(distSq);
		double subVx = e.vx() / SUBSTEPS;
		double subVz = e.vz() / SUBSTEPS;

		double nx;
		double nz;
		if (dist > 1.0e-5) {
			nx = dx / dist;
			nz = dz / dist;
		} else if (subVx * subVx + subVz * subVz > 1.0e-8) {
			double vLen = Math.sqrt(subVx * subVx + subVz * subVz);
			nx = subVx / vLen;
			nz = subVz / vLen;
		} else {
			nx = 1.0;
			nz = 0.0;
		}

		double penetration = minDist - dist;
		double push = penetration * 0.35;
		double pushX = nx * push;
		double pushZ = nz * push;

		applyWeightedNudge(pA, weightA, pushX, pushZ, subVx, subVz, nx, nz);
		if (weightB > 0.0) {
			applyWeightedNudge(pB, weightB, pushX, pushZ, subVx, subVz, nx, nz);
		}
		return true;
	}

	private static void applyWeightedNudge(
		RagdollParticle p,
		double weight,
		double pushX,
		double pushZ,
		double subVx,
		double subVz,
		double nx,
		double nz
	) {
		double massResp = Math.max(0.55, Math.min(1.45, Math.sqrt(1.5 * p.invMass)));
		double effWeight = weight * massResp;
		p.x += effWeight * pushX;
		p.z += effWeight * pushZ;
		p.prevX += effWeight * pushX * 0.55;
		p.prevZ += effWeight * pushZ * 0.55;

		double approachSpeed = subVx * nx + subVz * nz;
		if (approachSpeed > 0.0) {
			double targetVx = subVx * 0.85 + nx * approachSpeed * 0.35;
			double targetVz = subVz * 0.85 + nz * approachSpeed * 0.35;
			double liftVy = Math.min(0.012, approachSpeed * 0.22);

			double curVx = p.x - p.prevX;
			double curVz = p.z - p.prevZ;
			double curVy = p.y - p.prevY;
			double blend = Math.min(0.85, 0.45 * effWeight);

			p.prevX = p.x - (curVx + (targetVx - curVx) * blend);
			p.prevZ = p.z - (curVz + (targetVz - curVz) * blend);
			if (curVy < liftVy * effWeight) {
				p.prevY = p.y - liftVy * effWeight;
			}
		}
	}

	/**
	 * Checks whether all world collision boxes in the ragdoll's 3D contact neighborhood (floors, walls, ledges)
	 * and underneath grounded particles remain intact. If any supporting floor or wall block is broken,
	 * this returns {@code false} and wakes the ragdoll.
	 */
	private boolean isStillSupported(RagdollWorld world) {
		if (this.settledWorldBoxes.isEmpty() || !this.settledWorldBoxes.equals(queryNeighborhoodBoxes(world))) {
			return false;
		}
		int checkedCount = 0;
		for (int i = 0; i < PARTICLE_COUNT; i++) {
			if (i == CHEST_FRONT) {
				continue;
			}
			RagdollParticle p = this.particles[i];
			if (!p.onGround) {
				continue;
			}
			checkedCount++;
			double r = p.radius * 0.65;
			List<RagdollWorld.Box> support = world.getCollisionBoxes(
				p.x - r, p.y - p.radius - 0.08, p.z - r,
				p.x + r, p.y - p.radius + 0.05, p.z + r
			);
			if (support.isEmpty()) {
				return false;
			}
		}
		return checkedCount >= 2;
	}

	private List<RagdollWorld.Box> queryNeighborhoodBoxes(RagdollWorld world) {
		double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
		double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
		for (int i = 0; i < PARTICLE_COUNT; i++) {
			if (i == CHEST_FRONT) {
				continue;
			}
			RagdollParticle p = this.particles[i];
			double r = p.radius + 0.25;
			if (p.x - r < minX) minX = p.x - r;
			if (p.y - r < minY) minY = p.y - r;
			if (p.z - r < minZ) minZ = p.z - r;
			if (p.x + r > maxX) maxX = p.x + r;
			if (p.y + r > maxY) maxY = p.y + r;
			if (p.z + r > maxZ) maxZ = p.z + r;
		}
		return world.getCollisionBoxes(minX, minY, minZ, maxX, maxY, maxZ);
	}

	private void dampRelativeLimbVelocity(int pivotIdx, int tipIdx, double retention) {
		RagdollParticle pivot = this.particles[pivotIdx];
		RagdollParticle tip = this.particles[tipIdx];
		double pvx = pivot.x - pivot.prevX;
		double pvy = pivot.y - pivot.prevY;
		double pvz = pivot.z - pivot.prevZ;
		double tvx = tip.x - tip.prevX;
		double tvy = tip.y - tip.prevY;
		double tvz = tip.z - tip.prevZ;

		double relVx = tvx - pvx;
		double relVy = tvy - pvy;
		double relVz = tvz - pvz;
		double relSpeedSq = relVx * relVx + relVy * relVy + relVz * relVz;
		// Stronger low-speed static joint friction so limbs rest cleanly against each other at joints
		double effectiveRetention = (relSpeedSq < 0.008 * 0.008) ? (retention * 0.85) : retention;
		double damp = 1.0 - effectiveRetention;

		if (isGrabbed()) {
			if (tipIdx != this.grabbedParticleIndex) {
				tip.prevX = tip.x - (pvx + relVx * retention);
				tip.prevY = tip.y - (pvy + relVy * retention);
				tip.prevZ = tip.z - (pvz + relVz * retention);
			}
			return;
		}

		if (tip.onGround && !pivot.onGround) {
			pivot.prevX = pivot.x - (pvx + relVx * damp);
			pivot.prevY = pivot.y - (pvy + relVy * damp);
			pivot.prevZ = pivot.z - (pvz + relVz * damp);
		} else {
			double totalInvMass = pivot.invMass + tip.invMass;
			if (totalInvMass > 0.0) {
				double sharePivot = pivot.invMass / totalInvMass;
				double shareTip = tip.invMass / totalInvMass;
				pivot.prevX = pivot.x - (pvx + relVx * damp * sharePivot);
				pivot.prevY = pivot.y - (pvy + relVy * damp * sharePivot);
				pivot.prevZ = pivot.z - (pvz + relVz * damp * sharePivot);
				tip.prevX = tip.x - (tvx - relVx * damp * shareTip);
				tip.prevY = tip.y - (tvy - relVy * damp * shareTip);
				tip.prevZ = tip.z - (tvz - relVz * damp * shareTip);
			}
		}
	}

	/**
	 * Allows the torso to rest steadily on the legs in a standing position when both feet
	 * are planted on horizontal ground, the spine is balanced upright over the feet, and
	 * upper-body horizontal speed is below the static joint-friction threshold.
	 */
	private void solveStandingJointSupport(double[] torsoEy) {
		RagdollParticle leftFoot = this.particles[LEFT_FOOT];
		RagdollParticle rightFoot = this.particles[RIGHT_FOOT];
		if (!leftFoot.onGround || !rightFoot.onGround) {
			return;
		}
		// torsoEy points NECK -> PELVIS (downward: y ≈ -1 when upright)
		if (torsoEy[1] > -0.92) {
			return;
		}

		RagdollParticle neck = this.particles[NECK];
		RagdollParticle pelvis = this.particles[PELVIS];
		double footMidX = 0.5 * (leftFoot.x + rightFoot.x);
		double footMidY = 0.5 * (leftFoot.y + rightFoot.y);
		double footMidZ = 0.5 * (leftFoot.z + rightFoot.z);

		double comX = 0.5 * (neck.x + pelvis.x);
		double comZ = 0.5 * (neck.z + pelvis.z);
		double dxCom = comX - footMidX;
		double dzCom = comZ - footMidZ;
		if (dxCom * dxCom + dzCom * dzCom > 0.25 * 0.25) {
			return;
		}

		double neckVx = neck.x - neck.prevX;
		double neckVz = neck.z - neck.prevZ;
		if (neckVx * neckVx + neckVz * neckVz > 0.010 * 0.010) {
			return;
		}

		// Hip/ankle static joint friction: counter compressive leg sag and damp horizontal sway
		double u = this.pixelUnit;
		double targetPelvisY = footMidY + 10.2 * u;
		double liftY = Math.max(0.0, targetPelvisY - pelvis.y) * 0.35;
		double shiftX = (footMidX - comX) * 0.20;
		double shiftZ = (footMidZ - comZ) * 0.20;

		int[] upperNodes = {
			NECK, PELVIS, LEFT_SHOULDER, RIGHT_SHOULDER, LEFT_HIP, RIGHT_HIP, CHEST_FRONT, HEAD_TOP
		};
		for (int idx : upperNodes) {
			RagdollParticle p = this.particles[idx];
			double vx = (p.x - p.prevX) * 0.50;
			double vy = (p.y - p.prevY) * 0.50;
			double vz = (p.z - p.prevZ) * 0.50;
			p.x += shiftX;
			p.y += liftY;
			p.z += shiftZ;
			p.prevX = p.x - vx;
			p.prevY = p.y - vy;
			p.prevZ = p.z - vz;
		}

		// Gently right the upper spine over the pelvis so the head/neck balance directly above the feet
		double rightX = (pelvis.x - neck.x) * 0.15;
		double rightZ = (pelvis.z - neck.z) * 0.15;
		neck.x += rightX;
		neck.z += rightZ;
		neck.prevX += rightX;
		neck.prevZ += rightZ;

		RagdollParticle head = this.particles[HEAD_TOP];
		head.x += rightX;
		head.z += rightZ;
		head.prevX += rightX;
		head.prevZ += rightZ;
	}

	/**
	 * Damps rotational velocity of the rigid torso around its center of mass while preserving
	 * linear center-of-mass velocity (so freefall under gravity is unaffected, while midair
	 * tumbling and flailing are suppressed for a weightier, more composed fall).
	 */
	private void dampTorsoAngularVelocity() {
		int[] torsoNodes = {
			NECK, PELVIS, LEFT_SHOULDER, RIGHT_SHOULDER, LEFT_HIP, RIGHT_HIP, CHEST_FRONT
		};
		double totalMass = 0.0;
		double vComX = 0.0;
		double vComY = 0.0;
		double vComZ = 0.0;
		boolean anyGrounded = false;
		for (int idx : torsoNodes) {
			RagdollParticle p = this.particles[idx];
			double m = p.mass;
			totalMass += m;
			vComX += (p.x - p.prevX) * m;
			vComY += (p.y - p.prevY) * m;
			vComZ += (p.z - p.prevZ) * m;
			if (p.onGround) {
				anyGrounded = true;
			}
		}
		if (totalMass <= 0.0) {
			return;
		}
		vComX /= totalMass;
		vComY /= totalMass;
		vComZ /= totalMass;

		double rotRetention = anyGrounded ? 0.92 : 0.955;
		for (int idx : torsoNodes) {
			RagdollParticle p = this.particles[idx];
			double vx = p.x - p.prevX;
			double vy = p.y - p.prevY;
			double vz = p.z - p.prevZ;
			double newVx = vComX + (vx - vComX) * rotRetention;
			double newVy = vComY + (vy - vComY) * rotRetention;
			double newVz = vComZ + (vz - vComZ) * rotRetention;
			p.prevX = p.x - newVx;
			p.prevY = p.y - newVy;
			p.prevZ = p.z - newVz;
		}
	}

	/**
	 * Models the 4-pixel-thick flat side face of the Minecraft torso/shoulders/hips so a ragdoll
	 * landing on its left or right side can naturally come to rest on its side instead of always
	 * tipping off a zero-thickness knife-edge onto its front or back.
	 */
	private void solveSideLyingSupport(double[] torsoEx, double[] torsoEy, double[] torsoEz) {
		// Spine must be roughly horizontal and lateral shoulder axis roughly vertical (lying on side)
		if (Math.abs(torsoEy[1]) > 0.42 || Math.abs(torsoEx[1]) < 0.65) {
			return;
		}
		boolean onLeftSide = torsoEx[1] < 0.0;
		RagdollParticle lowerShoulder = this.particles[onLeftSide ? LEFT_SHOULDER : RIGHT_SHOULDER];
		RagdollParticle upperShoulder = this.particles[onLeftSide ? RIGHT_SHOULDER : LEFT_SHOULDER];
		RagdollParticle lowerHip = this.particles[onLeftSide ? LEFT_HIP : RIGHT_HIP];
		RagdollParticle upperHip = this.particles[onLeftSide ? RIGHT_HIP : LEFT_HIP];
		RagdollParticle lowerHand = this.particles[onLeftSide ? LEFT_HAND : RIGHT_HAND];

		if (!lowerShoulder.onGround && !lowerHip.onGround && !lowerHand.onGround) {
			return;
		}

		double hLen = Math.hypot(torsoEz[0], torsoEz[2]);
		if (hLen < 1.0e-5) {
			return;
		}
		double hx = torsoEz[0] / hLen;
		double hz = torsoEz[2] / hLen;

		double rollVx = (upperShoulder.x - upperShoulder.prevX) - (lowerShoulder.x - lowerShoulder.prevX);
		double rollVz = (upperShoulder.z - upperShoulder.prevZ) - (lowerShoulder.z - lowerShoulder.prevZ);
		double rollSpeed = Math.abs(rollVx * hx + rollVz * hz);
		if (rollSpeed > 0.04) {
			return;
		}

		// Damp roll velocity around the spine and gently align the upper shoulder/hip vertically
		// over the lower side to represent the 4u-wide flat side face resting on the floor.
		double shoulderRollOffset = (upperShoulder.x - lowerShoulder.x) * hx + (upperShoulder.z - lowerShoulder.z) * hz;
		double hipRollOffset = (upperHip.x - lowerHip.x) * hx + (upperHip.z - lowerHip.z) * hz;

		double sCorrX = -hx * (shoulderRollOffset * 0.35);
		double sCorrZ = -hz * (shoulderRollOffset * 0.35);
		upperShoulder.x += sCorrX;
		upperShoulder.z += sCorrZ;
		upperShoulder.prevX += sCorrX;
		upperShoulder.prevZ += sCorrZ;

		double hCorrX = -hx * (hipRollOffset * 0.35);
		double hCorrZ = -hz * (hipRollOffset * 0.35);
		upperHip.x += hCorrX;
		upperHip.z += hCorrZ;
		upperHip.prevX += hCorrX;
		upperHip.prevZ += hCorrZ;

		// Damp horizontal roll velocity and downward roll sag on the upper torso nodes
		int[] upperSideNodes = {
			onLeftSide ? RIGHT_SHOULDER : LEFT_SHOULDER,
			onLeftSide ? RIGHT_HIP : LEFT_HIP,
			CHEST_FRONT
		};
		for (int idx : upperSideNodes) {
			RagdollParticle p = this.particles[idx];
			double vx = p.x - p.prevX;
			double vy = p.y - p.prevY;
			double vz = p.z - p.prevZ;
			double vRoll = vx * hx + vz * hz;
			vx -= hx * (vRoll * 0.65);
			vz -= hz * (vRoll * 0.65);
			if (vy < 0.0) {
				vy *= 0.40;
			}
			p.prevX = p.x - vx;
			p.prevY = p.y - vy;
			p.prevZ = p.z - vz;
		}
	}

	/**
	 * Extracts the right-handed orthonormal torso frame (eX = Left, eY = Down, eZ = Back)
	 * and shape-matches the 7 torso particles to their exact anatomical rest offsets so the
	 * torso never buckles or collapses its shoulder/hip sockets into the chest.
	 */
	private void enforceTorsoRigidity(double[] eX, double[] eY, double[] eZ, boolean positionOnly) {
		RagdollParticle neck = this.particles[NECK];
		RagdollParticle pelvis = this.particles[PELVIS];
		RagdollParticle leftShoulder = this.particles[LEFT_SHOULDER];
		RagdollParticle rightShoulder = this.particles[RIGHT_SHOULDER];
		RagdollParticle leftHip = this.particles[LEFT_HIP];
		RagdollParticle rightHip = this.particles[RIGHT_HIP];
		RagdollParticle chestFront = this.particles[CHEST_FRONT];

		double u = this.pixelUnit;

		// 1. Primary spine axis eY (Down: neck -> pelvis)
		eY[0] = (pelvis.x - neck.x) + 0.20 * (0.5 * (leftHip.x + rightHip.x) - 0.5 * (leftShoulder.x + rightShoulder.x));
		eY[1] = (pelvis.y - neck.y) + 0.20 * (0.5 * (leftHip.y + rightHip.y) - 0.5 * (leftShoulder.y + rightShoulder.y));
		eY[2] = (pelvis.z - neck.z) + 0.20 * (0.5 * (leftHip.z + rightHip.z) - 0.5 * (leftShoulder.z + rightShoulder.z));
		RagdollTransform.normalize(eY);

		// 2. Lateral axis eX (Left: rightShoulder -> leftShoulder + hip contribution)
		double sx = (leftShoulder.x - rightShoulder.x) + 0.5 * (leftHip.x - rightHip.x);
		double sy = (leftShoulder.y - rightShoulder.y) + 0.5 * (leftHip.y - rightHip.y);
		double sz = (leftShoulder.z - rightShoulder.z) + 0.5 * (leftHip.z - rightHip.z);
		double dot = sx * eY[0] + sy * eY[1] + sz * eY[2];
		eX[0] = sx - dot * eY[0];
		eX[1] = sy - dot * eY[1];
		eX[2] = sz - dot * eY[2];
		RagdollTransform.normalize(eX);

		// 3. Back axis eZ = eX x eY
		RagdollTransform.cross(eX, eY, eZ);
		RagdollTransform.normalize(eZ);

		// 4. Compute torso center from spine, shoulders, and hips
		double spineMidX = 0.5 * (neck.x + pelvis.x);
		double spineMidY = 0.5 * (neck.y + pelvis.y);
		double spineMidZ = 0.5 * (neck.z + pelvis.z);

		double shoulderMidX = 0.5 * (leftShoulder.x + rightShoulder.x) + 4.0 * u * eY[0];
		double shoulderMidY = 0.5 * (leftShoulder.y + rightShoulder.y) + 4.0 * u * eY[1];
		double shoulderMidZ = 0.5 * (leftShoulder.z + rightShoulder.z) + 4.0 * u * eY[2];

		double hipMidX = 0.5 * (leftHip.x + rightHip.x) - 6.0 * u * eY[0];
		double hipMidY = 0.5 * (leftHip.y + rightHip.y) - 6.0 * u * eY[1];
		double hipMidZ = 0.5 * (leftHip.z + rightHip.z) - 6.0 * u * eY[2];

		double midX = 0.50 * spineMidX + 0.25 * shoulderMidX + 0.25 * hipMidX;
		double midY = 0.50 * spineMidY + 0.25 * shoulderMidY + 0.25 * hipMidY;
		double midZ = 0.50 * spineMidZ + 0.25 * shoulderMidZ + 0.25 * hipMidZ;

		int activeTorsoNode = getActiveTorsoNode(this.grabbedParticleIndex);
		if (activeTorsoNode >= 0) {
			double anchorMidX = switch (activeTorsoNode) {
				case NECK -> neck.x + 6.0 * u * eY[0];
				case PELVIS -> pelvis.x - 6.0 * u * eY[0];
				case LEFT_SHOULDER -> leftShoulder.x - 5.0 * u * eX[0] + 4.0 * u * eY[0];
				case RIGHT_SHOULDER -> rightShoulder.x + 5.0 * u * eX[0] + 4.0 * u * eY[0];
				case LEFT_HIP -> leftHip.x - 1.9 * u * eX[0] - 6.0 * u * eY[0];
				case RIGHT_HIP -> rightHip.x + 1.9 * u * eX[0] - 6.0 * u * eY[0];
				default -> midX;
			};
			double anchorMidY = switch (activeTorsoNode) {
				case NECK -> neck.y + 6.0 * u * eY[1];
				case PELVIS -> pelvis.y - 6.0 * u * eY[1];
				case LEFT_SHOULDER -> leftShoulder.y - 5.0 * u * eX[1] + 4.0 * u * eY[1];
				case RIGHT_SHOULDER -> rightShoulder.y + 5.0 * u * eX[1] + 4.0 * u * eY[1];
				case LEFT_HIP -> leftHip.y - 1.9 * u * eX[1] - 6.0 * u * eY[1];
				case RIGHT_HIP -> rightHip.y + 1.9 * u * eX[1] - 6.0 * u * eY[1];
				default -> midY;
			};
			double anchorMidZ = switch (activeTorsoNode) {
				case NECK -> neck.z + 6.0 * u * eY[2];
				case PELVIS -> pelvis.z - 6.0 * u * eY[2];
				case LEFT_SHOULDER -> leftShoulder.z - 5.0 * u * eX[2] + 4.0 * u * eY[2];
				case RIGHT_SHOULDER -> rightShoulder.z + 5.0 * u * eX[2] + 4.0 * u * eY[2];
				case LEFT_HIP -> leftHip.z - 1.9 * u * eX[2] - 6.0 * u * eY[2];
				case RIGHT_HIP -> rightHip.z + 1.9 * u * eX[2] - 6.0 * u * eY[2];
				default -> midZ;
			};
			midX = 0.45 * midX + 0.55 * anchorMidX;
			midY = 0.45 * midY + 0.55 * anchorMidY;
			midZ = 0.45 * midZ + 0.55 * anchorMidZ;
		} else {
			// Propagate upward compressive support from any grounded limb tip (head, hands, feet)
			// into the rigid torso so falling onto a head or arm stops the body and lets it tip to the side
			// instead of crushing the limb into the floor.
			double maxSupportLift = 0.0;
			double baseNeckY = midY - 6.0 * u * eY[1];
			if (this.particles[HEAD_TOP].onGround && neck.y > this.particles[HEAD_TOP].y) {
				maxSupportLift = Math.max(maxSupportLift, neck.y - baseNeckY);
			}
			if (this.particles[LEFT_HAND].onGround && leftShoulder.y > this.particles[LEFT_HAND].y) {
				double baseLeftShoulderY = baseNeckY + 5.0 * u * eX[1] + 2.0 * u * eY[1];
				maxSupportLift = Math.max(maxSupportLift, leftShoulder.y - baseLeftShoulderY);
			}
			if (this.particles[RIGHT_HAND].onGround && rightShoulder.y > this.particles[RIGHT_HAND].y) {
				double baseRightShoulderY = baseNeckY - 5.0 * u * eX[1] + 2.0 * u * eY[1];
				maxSupportLift = Math.max(maxSupportLift, rightShoulder.y - baseRightShoulderY);
			}
			if (this.particles[LEFT_FOOT].onGround && leftHip.y > this.particles[LEFT_FOOT].y) {
				double baseLeftHipY = baseNeckY + 1.9 * u * eX[1] + 12.0 * u * eY[1];
				maxSupportLift = Math.max(maxSupportLift, leftHip.y - baseLeftHipY);
			}
			if (this.particles[RIGHT_FOOT].onGround && rightHip.y > this.particles[RIGHT_FOOT].y) {
				double baseRightHipY = baseNeckY - 1.9 * u * eX[1] + 12.0 * u * eY[1];
				maxSupportLift = Math.max(maxSupportLift, rightHip.y - baseRightHipY);
			}
			if (maxSupportLift > 0.0) {
				midY += maxSupportLift * 0.85;
			}
		}

		// 5. Shape-match all 7 torso nodes to exact rigid coordinates in (eX, eY, eZ)
		boolean grabbed = isGrabbed();
		double targetNeckX = midX - 6.0 * u * eY[0];
		double targetNeckY = midY - 6.0 * u * eY[1];
		double targetNeckZ = midZ - 6.0 * u * eY[2];
		setTorsoNode(neck, targetNeckX, targetNeckY, targetNeckZ, positionOnly, grabbed);

		setTorsoNode(
			pelvis,
			midX + 6.0 * u * eY[0],
			midY + 6.0 * u * eY[1],
			midZ + 6.0 * u * eY[2],
			positionOnly,
			grabbed
		);

		setTorsoNode(
			leftShoulder,
			targetNeckX + 5.0 * u * eX[0] + 2.0 * u * eY[0],
			targetNeckY + 5.0 * u * eX[1] + 2.0 * u * eY[1],
			targetNeckZ + 5.0 * u * eX[2] + 2.0 * u * eY[2],
			positionOnly,
			grabbed
		);

		setTorsoNode(
			rightShoulder,
			targetNeckX - 5.0 * u * eX[0] + 2.0 * u * eY[0],
			targetNeckY - 5.0 * u * eX[1] + 2.0 * u * eY[1],
			targetNeckZ - 5.0 * u * eX[2] + 2.0 * u * eY[2],
			positionOnly,
			grabbed
		);

		setTorsoNode(
			leftHip,
			targetNeckX + 1.9 * u * eX[0] + 12.0 * u * eY[0],
			targetNeckY + 1.9 * u * eX[1] + 12.0 * u * eY[1],
			targetNeckZ + 1.9 * u * eX[2] + 12.0 * u * eY[2],
			positionOnly,
			grabbed
		);

		setTorsoNode(
			rightHip,
			targetNeckX - 1.9 * u * eX[0] + 12.0 * u * eY[0],
			targetNeckY - 1.9 * u * eX[1] + 12.0 * u * eY[1],
			targetNeckZ - 1.9 * u * eX[2] + 12.0 * u * eY[2],
			positionOnly,
			grabbed
		);

		setTorsoNode(
			chestFront,
			midX - 3.5 * u * eZ[0],
			midY - 3.5 * u * eZ[1],
			midZ - 3.5 * u * eZ[2],
			positionOnly,
			grabbed
		);
	}

	private static void setTorsoNode(
		RagdollParticle node,
		double targetX,
		double targetY,
		double targetZ,
		boolean positionOnly,
		boolean grabbed
	) {
		if (positionOnly) {
			node.prevX += targetX - node.x;
			node.prevY += targetY - node.y;
			node.prevZ += targetZ - node.z;
		} else if (grabbed) {
			node.prevX += (targetX - node.x) * 0.70;
			node.prevY += (targetY - node.y) * 0.70;
			node.prevZ += (targetZ - node.z) * 0.70;
		}
		node.x = targetX;
		node.y = targetY;
		node.z = targetZ;
	}

	/**
	 * Prevents all 5 limbs (head, left/right arms, left/right legs) from clipping into the
	 * torso volume [-4u, +4u] x [0, 12u] x [-2u, +2u] or the head volume in torso-local space,
	 * while allowing arms to naturally drape and rest on the chest, back, or sides.
	 */
	private void solveTorsoLimbCollisions(double[] eX, double[] eY, double[] eZ, boolean positionOnly) {
		double u = this.pixelUnit;

		// 1. Left Arm (pivot at +5u, +2u, 0; length 10u)
		clampLimbInTorsoSpace(LEFT_SHOULDER, LEFT_HAND, 10.0 * u, eX, eY, eZ, true, false, positionOnly);

		// 2. Right Arm (pivot at -5u, +2u, 0; length 10u)
		clampLimbInTorsoSpace(RIGHT_SHOULDER, RIGHT_HAND, 10.0 * u, eX, eY, eZ, false, false, positionOnly);

		// 3. Left Leg (pivot at +1.9u, +12u, 0; length 10.2u)
		clampLimbInTorsoSpace(LEFT_HIP, LEFT_FOOT, 10.2 * u, eX, eY, eZ, true, true, positionOnly);

		// 4. Right Leg (pivot at -1.9u, +12u, 0; length 10.2u)
		clampLimbInTorsoSpace(RIGHT_HIP, RIGHT_FOOT, 10.2 * u, eX, eY, eZ, false, true, positionOnly);

		// 5. Head (pivot at 0, 0, 0; length 7u):
		// Ensure HEAD_TOP stays above the neck/shoulder plane (y_t <= -5.2u) so the 8x8x8 head cube never dips into the chest.
		if (isGrabbed() && this.grabbedParticleIndex == HEAD_TOP) {
			return;
		}
		RagdollParticle neck = this.particles[NECK];
		RagdollParticle head = this.particles[HEAD_TOP];
		double hdx = head.x - neck.x;
		double hdy = head.y - neck.y;
		double hdz = head.z - neck.z;
		double hx = hdx * eX[0] + hdy * eX[1] + hdz * eX[2];
		double hy = hdx * eY[0] + hdy * eY[1] + hdz * eY[2];
		double hz = hdx * eZ[0] + hdy * eZ[1] + hdz * eZ[2];
		double minHeadUpY = -5.2 * u;
		if (hy > minHeadUpY) {
			hy = minHeadUpY;
			double maxLat = 4.6 * u;
			double latSq = hx * hx + hz * hz;
			if (latSq > maxLat * maxLat) {
				double scale = maxLat / Math.sqrt(latSq);
				hx *= scale;
				hz *= scale;
			}
			double origHeadY = head.y;
			applyTorsoLocalPosition(neck, head, hx, hy, hz, eX, eY, eZ);
			double len = Math.sqrt(hx * hx + hy * hy + hz * hz);
			if (len > 1.0e-8) {
				double s = (7.0 * u) / len;
				hx *= s;
				hy *= s;
				hz *= s;
				double newX = neck.x + hx * eX[0] + hy * eY[0] + hz * eZ[0];
				double newY = neck.y + hx * eX[1] + hy * eY[1] + hz * eZ[1];
				double newZ = neck.z + hx * eX[2] + hy * eY[2] + hz * eZ[2];
				if (head.onGround && newY < origHeadY) {
					newY = origHeadY;
				}
				head.prevX += newX - head.x;
				head.prevY += newY - head.y;
				head.prevZ += newZ - head.z;
				head.x = newX;
				head.y = newY;
				head.z = newZ;
			}
		}
	}

	private void clampLimbInTorsoSpace(
		int pivotIdx,
		int tipIdx,
		double limbLength,
		double[] eX,
		double[] eY,
		double[] eZ,
		boolean isLeft,
		boolean isLeg,
		boolean positionOnly
	) {
		if (isGrabbed() && tipIdx == this.grabbedParticleIndex) {
			return;
		}
		RagdollParticle neck = this.particles[NECK];
		RagdollParticle pivot = this.particles[pivotIdx];
		RagdollParticle tip = this.particles[tipIdx];
		double u = this.pixelUnit;

		double dx = tip.x - neck.x;
		double dy = tip.y - neck.y;
		double dz = tip.z - neck.z;

		double xt = dx * eX[0] + dy * eX[1] + dz * eX[2];
		double yt = dx * eY[0] + dy * eY[1] + dz * eY[2];
		double zt = dx * eZ[0] + dy * eZ[1] + dz * eZ[2];

		boolean modified = false;
		boolean clampedZ = false;
		if (!isLeg) {
			// Arm vs 3D Torso Box surface contact:
			// Torso box is [-4u, +4u] in X, [0, 12u] in Y, [-2u, +2u] in Z.
			// Including the arm's 2u half-thickness, the surface boundary is |x_t| = 5.4u, |z_t| = 3.8u.
			// If the hand enters the torso box (|z_t| < 3.8u and inward of 5.4u), push it out to the
			// nearest surface (front chest, back, or lateral side) so the arm can naturally rest on the chest or side!
			double sideBound = 5.4 * u;
			double depthBound = 3.8 * u;
			if (Math.abs(zt) < depthBound && yt > -1.0 * u && yt < 13.5 * u) {
				if (isLeft && xt < sideBound) {
					double penSide = sideBound - xt;
					double penFrontBack = depthBound - Math.abs(zt);
					if (penFrontBack < penSide && xt > 0.5 * u && Math.abs(zt) > 0.5 * u) {
						zt = (zt < 0.0) ? -depthBound : depthBound;
						clampedZ = true;
					} else {
						xt = sideBound;
					}
					modified = true;
				} else if (!isLeft && xt > -sideBound) {
					double penSide = xt - (-sideBound);
					double penFrontBack = depthBound - Math.abs(zt);
					if (penFrontBack < penSide && xt < -0.5 * u && Math.abs(zt) > 0.5 * u) {
						zt = (zt < 0.0) ? -depthBound : depthBound;
						clampedZ = true;
					} else {
						xt = -sideBound;
					}
					modified = true;
				}
			}
			// Also prevent resting arm from crossing past the opposite shoulder midline
			if (isLeft && xt < 1.0 * u) {
				xt = 1.0 * u;
				modified = true;
			} else if (!isLeft && xt > -1.0 * u) {
				xt = -1.0 * u;
				modified = true;
			}
			// Prevent resting arm from inverting upside-down above shoulder into the head
			double minArmY = 2.0 * u;
			if (yt < minArmY) {
				yt = minArmY;
				modified = true;
			}
		} else {
			// Leg vs Torso & Contralateral Leg exclusion:
			// Hip pivot is at (+/-1.9u, +12u, 0). Keep foot below y_t >= 15.2u so the leg never folds upward into the torso.
			double minLegY = 15.2 * u;
			if (yt < minLegY) {
				yt = minLegY;
				modified = true;
			}
			// Allow natural downward droop over ledges while preventing extreme backward hyperextension
			double maxBackZ = 7.5 * u;
			if (zt > maxBackZ) {
				zt = maxBackZ;
				modified = true;
			}
			// Keep each leg on its own side of the sagittal plane
			double minOutwardLegX = 1.5 * u;
			if (isLeft) {
				if (xt < minOutwardLegX) {
					xt = minOutwardLegX;
					modified = true;
				}
			} else {
				if (xt > -minOutwardLegX) {
					xt = -minOutwardLegX;
					modified = true;
				}
			}
		}

		if (modified) {
			// 1. Apply inelastic normal projection onto the clamped plane first (shifting prevX/Y/Z only along the plane normal)
			applyTorsoLocalPosition(neck, tip, xt, yt, zt, eX, eY, eZ);

			// 2. Restore exact radial limbLength from the joint pivot (position-only so clamping never injects tangential velocity)
			double pvx = (pivot.x - neck.x) * eX[0] + (pivot.y - neck.y) * eX[1] + (pivot.z - neck.z) * eX[2];
			double pvy = (pivot.x - neck.x) * eY[0] + (pivot.y - neck.y) * eY[1] + (pivot.z - neck.z) * eY[2];
			double pvz = (pivot.x - neck.x) * eZ[0] + (pivot.y - neck.y) * eZ[1] + (pivot.z - neck.z) * eZ[2];

			double relX = xt - pvx;
			double relY = yt - pvy;
			double relZ = zt - pvz;
			if (clampedZ) {
				double remSq = limbLength * limbLength - relZ * relZ;
				double xyLen = Math.hypot(relX, relY);
				if (remSq > 0.0 && xyLen > 1.0e-8) {
					double scale = Math.sqrt(remSq) / xyLen;
					xt = pvx + relX * scale;
					yt = pvy + relY * scale;
				}
			} else {
				double len = Math.sqrt(relX * relX + relY * relY + relZ * relZ);
				if (len > 1.0e-8) {
					double scale = limbLength / len;
					xt = pvx + relX * scale;
					yt = pvy + relY * scale;
					zt = pvz + relZ * scale;
				}
			}
			double newX = neck.x + xt * eX[0] + yt * eY[0] + zt * eZ[0];
			double newY = neck.y + xt * eX[1] + yt * eY[1] + zt * eZ[1];
			double newZ = neck.z + xt * eX[2] + yt * eY[2] + zt * eZ[2];
			tip.prevX += newX - tip.x;
			tip.prevY += newY - tip.y;
			tip.prevZ += newZ - tip.z;
			tip.x = newX;
			tip.y = newY;
			tip.z = newZ;
		}
	}

	private static void applyTorsoLocalPosition(
		RagdollParticle neck,
		RagdollParticle tip,
		double xt,
		double yt,
		double zt,
		double[] eX,
		double[] eY,
		double[] eZ
	) {
		double newX = neck.x + xt * eX[0] + yt * eY[0] + zt * eZ[0];
		double newY = neck.y + xt * eX[1] + yt * eY[1] + zt * eZ[1];
		double newZ = neck.z + xt * eX[2] + yt * eY[2] + zt * eZ[2];

		double corrX = newX - tip.x;
		double corrY = newY - tip.y;
		double corrZ = newZ - tip.z;
		double corrLenSq = corrX * corrX + corrY * corrY + corrZ * corrZ;

		// Capture current velocity BEFORE modifying position
		double vx = tip.x - tip.prevX;
		double vy = tip.y - tip.prevY;
		double vz = tip.z - tip.prevZ;

		tip.x = newX;
		tip.y = newY;
		tip.z = newZ;

		// Remove inward velocity (moving against corr) and carry prevX along with the position shift
		// so that torso surface clamping is 100% inelastic (zero phantom outward bounce!).
		if (corrLenSq > 1.0e-12) {
			double vDotCorr = vx * corrX + vy * corrY + vz * corrZ;
			if (vDotCorr < 0.0) {
				double proj = vDotCorr / corrLenSq;
				vx -= corrX * proj;
				vy -= corrY * proj;
				vz -= corrZ * proj;
			}
		}
		tip.prevX = tip.x - vx;
		tip.prevY = tip.y - vy;
		tip.prevZ = tip.z - vz;
	}

	/**
	 * Resolves 3D capsule-vs-capsule collisions between all limb segments so arms and legs
	 * never clip through each other or the head, and can rest naturally on each other.
	 */
	private void solveLimbCapsuleCollisions() {
		double u = this.pixelUnit;
		double limbDiameter = 4.2 * u;
		double headLimbRadiusSum = 5.6 * u;

		// Arm vs ipsilateral & contralateral Leg capsules
		solveCapsuleSegmentCollision(LEFT_SHOULDER, LEFT_HAND, LEFT_HIP, LEFT_FOOT, limbDiameter);
		solveCapsuleSegmentCollision(RIGHT_SHOULDER, RIGHT_HAND, RIGHT_HIP, RIGHT_FOOT, limbDiameter);
		solveCapsuleSegmentCollision(LEFT_SHOULDER, LEFT_HAND, RIGHT_HIP, RIGHT_FOOT, limbDiameter);
		solveCapsuleSegmentCollision(RIGHT_SHOULDER, RIGHT_HAND, LEFT_HIP, LEFT_FOOT, limbDiameter);

		// Left Arm vs Right Arm & Left Leg vs Right Leg
		solveCapsuleSegmentCollision(LEFT_SHOULDER, LEFT_HAND, RIGHT_SHOULDER, RIGHT_HAND, limbDiameter);
		solveCapsuleSegmentCollision(LEFT_HIP, LEFT_FOOT, RIGHT_HIP, RIGHT_FOOT, 3.8 * u);

		// Arms vs Head
		solveCapsuleSegmentCollision(LEFT_SHOULDER, LEFT_HAND, NECK, HEAD_TOP, headLimbRadiusSum);
		solveCapsuleSegmentCollision(RIGHT_SHOULDER, RIGHT_HAND, NECK, HEAD_TOP, headLimbRadiusSum);
	}

	private void solveCapsuleSegmentCollision(int p0Idx, int p1Idx, int q0Idx, int q1Idx, double minDist) {
		if (isGrabbed() && (p1Idx == this.grabbedParticleIndex || q1Idx == this.grabbedParticleIndex)) {
			return;
		}
		RagdollParticle p0 = this.particles[p0Idx];
		RagdollParticle p1 = this.particles[p1Idx];
		RagdollParticle q0 = this.particles[q0Idx];
		RagdollParticle q1 = this.particles[q1Idx];

		double ux = p1.x - p0.x, uy = p1.y - p0.y, uz = p1.z - p0.z;
		double vx = q1.x - q0.x, vy = q1.y - q0.y, vz = q1.z - q0.z;
		double wx = p0.x - q0.x, wy = p0.y - q0.y, wz = p0.z - q0.z;

		double a = ux * ux + uy * uy + uz * uz;
		double b = ux * vx + uy * vy + uz * vz;
		double c = vx * vx + vy * vy + vz * vz;
		double d = ux * wx + uy * wy + uz * wz;
		double e = vx * wx + vy * wy + vz * wz;
		double denom = a * c - b * b;

		double sN, sD = denom;
		double tN, tD = denom;

		if (denom < 1.0e-9) {
			sN = 0.0;
			sD = 1.0;
			tN = e;
			tD = c;
		} else {
			sN = (b * e - c * d);
			tN = (a * e - b * d);
			if (sN < 0.0) {
				sN = 0.0;
				tN = e;
				tD = c;
			} else if (sN > sD) {
				sN = sD;
				tN = e + b;
				tD = c;
			}
		}

		if (tN < 0.0) {
			tN = 0.0;
			if (-d < 0.0) {
				sN = 0.0;
			} else if (-d > a) {
				sN = sD;
			} else {
				sN = -d;
				sD = a;
			}
		} else if (tN > tD) {
			tN = tD;
			if ((-d + b) < 0.0) {
				sN = 0.0;
			} else if ((-d + b) > a) {
				sN = sD;
			} else {
				sN = (-d + b);
				sD = a;
			}
		}

		double s = Math.abs(sN) < 1.0e-9 ? 0.0 : sN / sD;
		double t = Math.abs(tN) < 1.0e-9 ? 0.0 : tN / tD;

		// Only separate along the movable distal portions of the segments
		if (s < 0.15 && t < 0.15) {
			return;
		}

		double cpx = p0.x + s * ux;
		double cpy = p0.y + s * uy;
		double cpz = p0.z + s * uz;
		double cqx = q0.x + t * vx;
		double cqy = q0.y + t * vy;
		double cqz = q0.z + t * vz;

		double dx = cpx - cqx;
		double dy = cpy - cqy;
		double dz = cpz - cqz;
		double distSq = dx * dx + dy * dy + dz * dz;

		if (distSq < minDist * minDist && distSq > 1.0e-12) {
			double dist = Math.sqrt(distSq);
			double pen = (minDist - dist) * 0.55; // Soft relaxation per iteration
			double nx = dx / dist;
			double ny = dy / dist;
			double nz = dz / dist;

			double wp = Math.max(0.15, s) * p1.invMass;
			double wq = Math.max(0.15, t) * q1.invMass;
			double wSum = wp + wq;
			if (wSum > 1.0e-9) {
				double pushP = pen * (wp / wSum);
				double pushQ = pen * (wq / wSum);
				double dpx = nx * pushP;
				double dpy = ny * pushP;
				double dpz = nz * pushP;
				double dqx = -nx * pushQ;
				double dqy = -ny * pushQ;
				double dqz = -nz * pushQ;

				double pvX = p1.x - p1.prevX, pvY = p1.y - p1.prevY, pvZ = p1.z - p1.prevZ;
				double qvX = q1.x - q1.prevX, qvY = q1.y - q1.prevY, qvZ = q1.z - q1.prevZ;

				p1.x += dpx;
				p1.y += dpy;
				p1.z += dpz;
				q1.x += dqx;
				q1.y += dqy;
				q1.z += dqz;

				// Damp approaching relative normal velocity so limbs rest against each other without bouncing
				double relVn = (pvX - qvX) * nx + (pvY - qvY) * ny + (pvZ - qvZ) * nz;
				if (relVn < 0.0) {
					double shareP = wp / wSum;
					double shareQ = wq / wSum;
					pvX -= nx * relVn * shareP;
					pvY -= ny * relVn * shareP;
					pvZ -= nz * relVn * shareP;
					qvX += nx * relVn * shareQ;
					qvY += ny * relVn * shareQ;
					qvZ += nz * relVn * shareQ;
				}

				p1.prevX = p1.x - pvX;
				p1.prevY = p1.y - pvY;
				p1.prevZ = p1.z - pvZ;
				q1.prevX = q1.x - qvX;
				q1.prevY = q1.y - qvY;
				q1.prevZ = q1.z - qvZ;
			}
		}
	}

	private static boolean isTorsoStructuralNode(int particleIndex) {
		return particleIndex == NECK
			|| particleIndex == PELVIS
			|| particleIndex == LEFT_SHOULDER
			|| particleIndex == RIGHT_SHOULDER
			|| particleIndex == LEFT_HIP
			|| particleIndex == RIGHT_HIP;
	}

	private boolean resolveParticleCollision(
		int particleIndex,
		RagdollParticle p,
		List<RagdollWorld.Box> boxes,
		float bounciness,
		float groundFriction,
		RagdollWorld world,
		boolean spawnDust,
		boolean canPlaySound
	) {
		boolean soundPlayed = false;
		double r = p.radius;
		for (int i = 0, size = boxes.size(); i < size; i++) {
			RagdollWorld.Box box = boxes.get(i);
			if (!box.intersects(p.x - r, p.y - r, p.z - r, p.x + r, p.y + r, p.z + r)) {
				continue;
			}

			double cx = Math.max(box.minX(), Math.min(p.x, box.maxX()));
			double cy = Math.max(box.minY(), Math.min(p.y, box.maxY()));
			double cz = Math.max(box.minZ(), Math.min(p.z, box.maxZ()));

			double dx = p.x - cx;
			double dy = p.y - cy;
			double dz = p.z - cz;
			double distSq = dx * dx + dy * dy + dz * dz;

			double nx = 0.0;
			double ny = 0.0;
			double nz = 0.0;
			double penetration = 0.0;

			if (distSq > 1.0e-10 && distSq < r * r) {
				double dist = Math.sqrt(distSq);
				nx = dx / dist;
				ny = dy / dist;
				nz = dz / dist;
				penetration = r - dist;
			} else if (distSq <= 1.0e-10) {
				double penTop = box.maxY() - p.y + r;
				double penBottom = p.y - box.minY() + r;
				double penWest = p.x - box.minX() + r;
				double penEast = box.maxX() - p.x + r;
				double penNorth = p.z - box.minZ() + r;
				double penSouth = box.maxZ() - p.z + r;

				penetration = penTop;
				nx = 0.0;
				ny = 1.0;
				nz = 0.0;

				if (penWest < penetration) {
					penetration = penWest;
					nx = -1.0; ny = 0.0; nz = 0.0;
				}
				if (penEast < penetration) {
					penetration = penEast;
					nx = 1.0; ny = 0.0; nz = 0.0;
				}
				if (penNorth < penetration) {
					penetration = penNorth;
					nx = 0.0; ny = 0.0; nz = -1.0;
				}
				if (penSouth < penetration) {
					penetration = penSouth;
					nx = 0.0; ny = 0.0; nz = 1.0;
				}
				if (penBottom < penetration) {
					penetration = penBottom;
					nx = 0.0; ny = -1.0; nz = 0.0;
				}
			} else {
				continue;
			}

			if (penetration > 0.0) {
				double vx = p.x - p.prevX;
				double vy = p.y - p.prevY;
				double vz = p.z - p.prevZ;

				double corrX = nx * penetration;
				double corrY = ny * penetration;
				double corrZ = nz * penetration;

				p.x += corrX;
				p.y += corrY;
				p.z += corrZ;

				if (isTorsoStructuralNode(particleIndex)) {
					// Co-translate the rest of the rigid torso frame so a single shoulder/hip
					// hitting a block corner lifts/pushes the whole torso instead of getting
					// pulled 92.5% back into the corner by enforceTorsoRigidity.
					double share = 0.60;
					double tx = corrX * share;
					double ty = corrY * share;
					double tz = corrZ * share;
					int[] torsoNodes = {
						NECK, PELVIS, LEFT_SHOULDER, RIGHT_SHOULDER, LEFT_HIP, RIGHT_HIP, CHEST_FRONT
					};
					for (int torsoIdx : torsoNodes) {
						if (torsoIdx == particleIndex) {
							continue;
						}
						RagdollParticle tp = this.particles[torsoIdx];
						tp.x += tx;
						tp.y += ty;
						tp.z += tz;
						tp.prevX += tx;
						tp.prevY += ty;
						tp.prevZ += tz;
					}
				}

				if (ny > 0.5) {
					p.onGround = true;
				}

				double vn = vx * nx + vy * ny + vz * nz;
				double vtX = vx - vn * nx;
				double vtY = vy - vn * ny;
				double vtZ = vz - vn * nz;

				if (world != null) {
					if (spawnDust && ny > 0.5) {
						if (vn < -0.04) {
							float intensity = (float) Math.min(3.0, (-vn) * 18.0);
							world.spawnGroundDust(p.x, p.y - r, p.z, vx, vy, vz, intensity);
							this.dustCooldown = 4;
						} else {
							double speedVtSq = vtX * vtX + vtZ * vtZ;
							if (speedVtSq > 0.03 * 0.03 && Math.random() < 0.08) {
								world.spawnGroundDust(p.x, p.y - r, p.z, vtX, 0.0, vtZ, 0.5f);
								this.dustCooldown = 4;
							}
						}
					}

					if (canPlaySound && !soundPlayed && vn < -0.055) {
						world.playGroundImpactSound(p.x, p.y - r, p.z, -vn);
						soundPlayed = true;
					}
				}

				if (ny > 0.5) {
					double vtSpeedSq = vtX * vtX + vtY * vtY + vtZ * vtZ;
					// PBD positional grip + static friction threshold (stiction) on horizontal supporting surfaces
					double staticThreshold = 0.025 * groundFriction;
					boolean allowPositionalGrip = !(isGrabbed() && particleIndex == this.grabbedParticleIndex);
					if (vtSpeedSq < staticThreshold * staticThreshold) {
						if (allowPositionalGrip) {
							double grip = Math.min(0.75, groundFriction * 0.75);
							p.x -= vtX * grip;
							p.y -= vtY * grip;
							p.z -= vtZ * grip;
						}
						vtX = 0.0;
						vtY = 0.0;
						vtZ = 0.0;
					} else {
						if (allowPositionalGrip) {
							double kineticGrip = Math.min(0.45, groundFriction * 0.45);
							p.x -= vtX * kineticGrip;
							p.y -= vtY * kineticGrip;
							p.z -= vtZ * kineticGrip;
						}
						double slipScale = Math.max(0.0, 1.0 - groundFriction * 0.92);
						vtX *= slipScale;
						vtY *= slipScale;
						vtZ *= slipScale;
					}
				} else {
					// Vertical walls / steep side faces: strong lateral grip so limbs don't skate sideways,
					// with moderate vertical friction so unsupported limbs still slide down under gravity
					double wallHorizSlip = Math.max(0.15, 1.0 - groundFriction * 0.80);
					double wallVertSlip = Math.max(0.45, 1.0 - groundFriction * 0.45);
					vtX *= wallHorizSlip;
					vtY *= wallVertSlip;
					vtZ *= wallHorizSlip;
				}

				double newVn = vn < -0.015 ? -vn * bounciness : 0.0;
				double newVx = vtX + nx * newVn;
				double newVy = vtY + ny * newVn;
				double newVz = vtZ + nz * newVn;

				p.prevX = p.x - newVx;
				p.prevY = p.y - newVy;
				p.prevZ = p.z - newVz;
			}
		}
		return soundPlayed;
	}

	/**
	 * Computes the interpolated 6-limb {@link RagdollPose} for rendering at {@code partialTick}.
	 */
	public RagdollPose computePose(float partialTick) {
		double[][] pos = new double[PARTICLE_COUNT][3];
		for (int i = 0; i < PARTICLE_COUNT; i++) {
			RagdollParticle p = this.particles[i];
			pos[i][0] = p.lerpX(partialTick);
			pos[i][1] = p.lerpY(partialTick);
			pos[i][2] = p.lerpZ(partialTick);
		}

		double rootX = pos[PELVIS][0];
		double rootY = pos[PELVIS][1];
		double rootZ = pos[PELVIS][2];

		double[] torsoEy = {
			pos[PELVIS][0] - pos[NECK][0],
			pos[PELVIS][1] - pos[NECK][1],
			pos[PELVIS][2] - pos[NECK][2]
		};
		RagdollTransform.normalize(torsoEy);

		double sx = pos[LEFT_SHOULDER][0] - pos[RIGHT_SHOULDER][0];
		double sy = pos[LEFT_SHOULDER][1] - pos[RIGHT_SHOULDER][1];
		double sz = pos[LEFT_SHOULDER][2] - pos[RIGHT_SHOULDER][2];
		double sDotY = sx * torsoEy[0] + sy * torsoEy[1] + sz * torsoEy[2];
		double[] torsoEx = {
			sx - sDotY * torsoEy[0],
			sy - sDotY * torsoEy[1],
			sz - sDotY * torsoEy[2]
		};
		RagdollTransform.normalize(torsoEx);

		double[] torsoEz = new double[3];
		RagdollTransform.cross(torsoEx, torsoEy, torsoEz);
		RagdollTransform.normalize(torsoEz);

		RagdollPose.LimbTransform bodyTransform = RagdollTransform.toLimbTransform(
			pos[NECK][0] - rootX,
			pos[NECK][1] - rootY,
			pos[NECK][2] - rootZ,
			this.renderScale,
			torsoEx, torsoEy, torsoEz
		);

		double[] headEy = {
			pos[NECK][0] - pos[HEAD_TOP][0],
			pos[NECK][1] - pos[HEAD_TOP][1],
			pos[NECK][2] - pos[HEAD_TOP][2]
		};
		RagdollTransform.normalize(headEy);
		double[] headEx = new double[3];
		double[] headEz = new double[3];
		RagdollTransform.transportFrame(torsoEx, torsoEy, torsoEz, headEy, headEx, headEz);
		RagdollPose.LimbTransform headTransform = RagdollTransform.toLimbTransform(
			pos[NECK][0] - rootX,
			pos[NECK][1] - rootY,
			pos[NECK][2] - rootZ,
			this.renderScale,
			headEx, headEy, headEz
		);

		double u = this.pixelUnit;
		double[] leftShoulderSocket = {
			pos[NECK][0] + 5.0 * u * torsoEx[0] + 2.0 * u * torsoEy[0],
			pos[NECK][1] + 5.0 * u * torsoEx[1] + 2.0 * u * torsoEy[1],
			pos[NECK][2] + 5.0 * u * torsoEx[2] + 2.0 * u * torsoEy[2]
		};
		double[] rightShoulderSocket = {
			pos[NECK][0] - 5.0 * u * torsoEx[0] + 2.0 * u * torsoEy[0],
			pos[NECK][1] - 5.0 * u * torsoEx[1] + 2.0 * u * torsoEy[1],
			pos[NECK][2] - 5.0 * u * torsoEx[2] + 2.0 * u * torsoEy[2]
		};
		double[] leftHipSocket = {
			pos[NECK][0] + 1.9 * u * torsoEx[0] + 12.0 * u * torsoEy[0],
			pos[NECK][1] + 1.9 * u * torsoEx[1] + 12.0 * u * torsoEy[1],
			pos[NECK][2] + 1.9 * u * torsoEx[2] + 12.0 * u * torsoEy[2]
		};
		double[] rightHipSocket = {
			pos[NECK][0] - 1.9 * u * torsoEx[0] + 12.0 * u * torsoEy[0],
			pos[NECK][1] - 1.9 * u * torsoEx[1] + 12.0 * u * torsoEy[1],
			pos[NECK][2] - 1.9 * u * torsoEx[2] + 12.0 * u * torsoEy[2]
		};

		RagdollPose.LimbTransform leftArmTransform = computeLimbTransform(
			leftShoulderSocket, pos[LEFT_HAND], rootX, rootY, rootZ, torsoEx, torsoEy, torsoEz
		);
		RagdollPose.LimbTransform rightArmTransform = computeLimbTransform(
			rightShoulderSocket, pos[RIGHT_HAND], rootX, rootY, rootZ, torsoEx, torsoEy, torsoEz
		);
		RagdollPose.LimbTransform leftLegTransform = computeLimbTransform(
			leftHipSocket, pos[LEFT_FOOT], rootX, rootY, rootZ, torsoEx, torsoEy, torsoEz
		);
		RagdollPose.LimbTransform rightLegTransform = computeLimbTransform(
			rightHipSocket, pos[RIGHT_FOOT], rootX, rootY, rootZ, torsoEx, torsoEy, torsoEz
		);

		return new RagdollPose(
			rootX, rootY, rootZ,
			headTransform,
			bodyTransform,
			leftArmTransform,
			rightArmTransform,
			leftLegTransform,
			rightLegTransform
		);
	}

	private RagdollPose.LimbTransform computeLimbTransform(
		double[] pivot,
		double[] tip,
		double rootX,
		double rootY,
		double rootZ,
		double[] torsoEx,
		double[] torsoEy,
		double[] torsoEz
	) {
		double[] limbEy = {
			tip[0] - pivot[0],
			tip[1] - pivot[1],
			tip[2] - pivot[2]
		};
		RagdollTransform.normalize(limbEy);
		double[] limbEx = new double[3];
		double[] limbEz = new double[3];
		RagdollTransform.transportFrame(torsoEx, torsoEy, torsoEz, limbEy, limbEx, limbEz);
		return RagdollTransform.toLimbTransform(
			pivot[0] - rootX,
			pivot[1] - rootY,
			pivot[2] - rootZ,
			this.renderScale,
			limbEx, limbEy, limbEz
		);
	}

	public RagdollParticle getParticle(int index) {
		return this.particles[index];
	}

	public boolean isSettled() {
		return this.settled;
	}

	public double getRootX() {
		return this.particles[PELVIS].x;
	}

	public double getRootY() {
		return this.particles[PELVIS].y;
	}

	public double getRootZ() {
		return this.particles[PELVIS].z;
	}
}
