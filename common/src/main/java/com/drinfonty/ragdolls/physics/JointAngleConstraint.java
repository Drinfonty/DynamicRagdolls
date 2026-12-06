package com.drinfonty.ragdolls.physics;

/**
 * Anatomical cone angle constraint restricting a limb's direction relative to a reference axis
 * defined in the torso's orthonormal coordinate frame (eX = Left, eY = Down, eZ = Back).
 */
public final class JointAngleConstraint {
	public final int pivotIndex;
	public final int tipIndex;
	public final double limbLength;
	public final double localAxisX;
	public final double localAxisY;
	public final double localAxisZ;
	public final double baseMaxAngleRad;

	public JointAngleConstraint(
		int pivotIndex,
		int tipIndex,
		double limbLength,
		double localAxisX,
		double localAxisY,
		double localAxisZ,
		double baseMaxAngleRad
	) {
		this.pivotIndex = pivotIndex;
		this.tipIndex = tipIndex;
		this.limbLength = limbLength;
		double len = Math.sqrt(localAxisX * localAxisX + localAxisY * localAxisY + localAxisZ * localAxisZ);
		this.localAxisX = len > 1.0e-8 ? localAxisX / len : 0.0;
		this.localAxisY = len > 1.0e-8 ? localAxisY / len : 1.0;
		this.localAxisZ = len > 1.0e-8 ? localAxisZ / len : 0.0;
		this.baseMaxAngleRad = baseMaxAngleRad;
	}

	/**
	 * Applies progressive joint-limit braking, airborne neutral-pose restoring pull, and hard cone
	 * clamping without injecting outward velocity or shoving grounded limbs into the floor.
	 */
	public void solve(
		RagdollParticle[] particles,
		double[] torsoEx,
		double[] torsoEy,
		double[] torsoEz,
		double coneScale
	) {
		solve(particles, torsoEx, torsoEy, torsoEz, coneScale, true);
	}

	public void solve(
		RagdollParticle[] particles,
		double[] torsoEx,
		double[] torsoEy,
		double[] torsoEz,
		double coneScale,
		boolean firstIter
	) {
		solve(particles, torsoEx, torsoEy, torsoEz, coneScale, firstIter, true);
	}

	public void solve(
		RagdollParticle[] particles,
		double[] torsoEx,
		double[] torsoEy,
		double[] torsoEz,
		double coneScale,
		boolean firstIter,
		boolean airborne
	) {
		RagdollParticle pivot = particles[this.pivotIndex];
		RagdollParticle tip = particles[this.tipIndex];

		// Transform local preferred axis into world space using torso basis
		double refX = this.localAxisX * torsoEx[0] + this.localAxisY * torsoEy[0] + this.localAxisZ * torsoEz[0];
		double refY = this.localAxisX * torsoEx[1] + this.localAxisY * torsoEy[1] + this.localAxisZ * torsoEz[1];
		double refZ = this.localAxisX * torsoEx[2] + this.localAxisY * torsoEy[2] + this.localAxisZ * torsoEz[2];

		double dx = tip.x - pivot.x;
		double dy = tip.y - pivot.y;
		double dz = tip.z - pivot.z;
		double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
		if (dist < 1.0e-7) {
			double corrX = (pivot.x + refX * this.limbLength) - tip.x;
			double corrY = (pivot.y + refY * this.limbLength) - tip.y;
			double corrZ = (pivot.z + refZ * this.limbLength) - tip.z;
			tip.x += corrX;
			tip.y += corrY;
			tip.z += corrZ;
			tip.prevX += corrX;
			tip.prevY += corrY;
			tip.prevZ += corrZ;
			return;
		}

		double dirX = dx / dist;
		double dirY = dy / dist;
		double dirZ = dz / dist;

		double maxAngle = Math.min(Math.PI * 0.85, this.baseMaxAngleRad * coneScale);
		double softStart = maxAngle * 0.65;
		double dot = Math.max(-1.0, Math.min(1.0, dirX * refX + dirY * refY + dirZ * refZ));
		double angle = Math.acos(dot);

		if (angle >= maxAngle) {
			// Zone 3: Hard anatomical movement limit
			double perpX = dirX - dot * refX;
			double perpY = dirY - dot * refY;
			double perpZ = dirZ - dot * refZ;
			double perpLen = Math.sqrt(perpX * perpX + perpY * perpY + perpZ * perpZ);

			double minCos = Math.cos(maxAngle);
			double sinMax = Math.sin(maxAngle);
			double clampedX;
			double clampedY;
			double clampedZ;
			if (perpLen > 1.0e-7) {
				clampedX = refX * minCos + (perpX / perpLen) * sinMax;
				clampedY = refY * minCos + (perpY / perpLen) * sinMax;
				clampedZ = refZ * minCos + (perpZ / perpLen) * sinMax;
			} else {
				clampedX = refX;
				clampedY = refY;
				clampedZ = refZ;
			}

			double targetX = pivot.x + clampedX * dist;
			double targetY = pivot.y + clampedY * dist;
			double targetZ = pivot.z + clampedZ * dist;

			// Apply soft inelastic angular projection to the limb tip without shoving grounded limbs into the floor
			double corrX = (targetX - tip.x) * 0.55;
			double corrY = (targetY - tip.y) * 0.55;
			double corrZ = (targetZ - tip.z) * 0.55;
			if (tip.onGround && corrY < 0.0) {
				corrY = 0.0;
			}
			double corrLenSq = corrX * corrX + corrY * corrY + corrZ * corrZ;

			double vx = tip.x - tip.prevX;
			double vy = tip.y - tip.prevY;
			double vz = tip.z - tip.prevZ;

			tip.x += corrX;
			tip.y += corrY;
			tip.z += corrZ;

			// Carry prevX along with the position projection so clamping does not create phantom velocity,
			// and damp any velocity component that was pushing out of the cone.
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
		} else if (firstIter && angle > softStart) {
			// Zone 2: Progressive soft-stop braking near movement limit
			double t = (angle - softStart) / Math.max(1.0e-5, maxAngle - softStart);
			// Pure tangential outward unit vector perpendicular to dir and pointing away from ref
			double outX = dirX * dot - refX;
			double outY = dirY * dot - refY;
			double outZ = dirZ * dot - refZ;
			double outLen = Math.sqrt(outX * outX + outY * outY + outZ * outZ);
			if (outLen > 1.0e-7) {
				outX /= outLen;
				outY /= outLen;
				outZ /= outLen;

				double relVx = (tip.x - tip.prevX) - (pivot.x - pivot.prevX);
				double relVy = (tip.y - tip.prevY) - (pivot.y - pivot.prevY);
				double relVz = (tip.z - tip.prevZ) - (pivot.z - pivot.prevZ);
				double vOut = relVx * outX + relVy * outY + relVz * outZ;
				if (vOut > 0.0) {
					double brake = t * t * 0.75;
					double dvx = outX * (vOut * brake);
					double dvy = outY * (vOut * brake);
					double dvz = outZ * (vOut * brake);
					tip.prevX += dvx;
					tip.prevY += dvy;
					tip.prevZ += dvz;
				}
			}

			// Subtle inward cushion toward neutral so limb decelerates smoothly near limit
			double cushion = t * t * 0.04;
			double targetDirX = dirX + (refX - dirX) * cushion;
			double targetDirY = dirY + (refY - dirY) * cushion;
			double targetDirZ = dirZ + (refZ - dirZ) * cushion;
			double tLen = Math.sqrt(targetDirX * targetDirX + targetDirY * targetDirY + targetDirZ * targetDirZ);
			if (tLen > 1.0e-7) {
				double corrX = (pivot.x + (targetDirX / tLen) * dist) - tip.x;
				double corrY = (pivot.y + (targetDirY / tLen) * dist) - tip.y;
				double corrZ = (pivot.z + (targetDirZ / tLen) * dist) - tip.z;
				if (tip.onGround && corrY < 0.0) {
					corrY = 0.0;
				}
				tip.x += corrX;
				tip.y += corrY;
				tip.z += corrZ;
				tip.prevX += corrX;
				tip.prevY += corrY;
				tip.prevZ += corrZ;
			}
		} else if (firstIter && airborne && !tip.onGround && !pivot.onGround && angle > 0.03) {
			// Zone 1 (Airborne only): Gentle restoring force toward neutral pose,
			// weak enough that it is only noticeable while falling to prevent flailing.
			double neutralPull = 0.015;
			double targetDirX = dirX + (refX - dirX) * neutralPull;
			double targetDirY = dirY + (refY - dirY) * neutralPull;
			double targetDirZ = dirZ + (refZ - dirZ) * neutralPull;
			double tLen = Math.sqrt(targetDirX * targetDirX + targetDirY * targetDirY + targetDirZ * targetDirZ);
			if (tLen > 1.0e-7) {
				double corrX = (pivot.x + (targetDirX / tLen) * dist) - tip.x;
				double corrY = (pivot.y + (targetDirY / tLen) * dist) - tip.y;
				double corrZ = (pivot.z + (targetDirZ / tLen) * dist) - tip.z;
				tip.x += corrX;
				tip.y += corrY;
				tip.z += corrZ;
				tip.prevX += corrX;
				tip.prevY += corrY;
				tip.prevZ += corrZ;
			}
		}
	}
}
