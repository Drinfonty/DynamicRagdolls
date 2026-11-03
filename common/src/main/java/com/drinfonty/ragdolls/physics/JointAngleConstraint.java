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
	 * Projects the tip particle back inside the allowed cone around the torso-relative axis
	 * without injecting outward velocity or pulling the torso center of mass.
	 */
	public void solve(
		RagdollParticle[] particles,
		double[] torsoEx,
		double[] torsoEy,
		double[] torsoEz,
		double coneScale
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
		double minCos = Math.cos(maxAngle);
		double dot = dirX * refX + dirY * refY + dirZ * refZ;

		if (dot < minCos) {
			// Decompose dir into component along ref and perpendicular to ref
			double perpX = dirX - dot * refX;
			double perpY = dirY - dot * refY;
			double perpZ = dirZ - dot * refZ;
			double perpLen = Math.sqrt(perpX * perpX + perpY * perpY + perpZ * perpZ);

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

			double targetX = pivot.x + clampedX * this.limbLength;
			double targetY = pivot.y + clampedY * this.limbLength;
			double targetZ = pivot.z + clampedZ * this.limbLength;

			// Apply soft inelastic projection to the limb tip without kicking the torso socket
			double corrX = (targetX - tip.x) * 0.55;
			double corrY = (targetY - tip.y) * 0.55;
			double corrZ = (targetZ - tip.z) * 0.55;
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
		}
	}
}
