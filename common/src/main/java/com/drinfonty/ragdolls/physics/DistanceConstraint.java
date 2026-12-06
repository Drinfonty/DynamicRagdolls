package com.drinfonty.ragdolls.physics;

/**
 * Distance constraint keeping two ragdoll particles at a target rest length.
 */
public final class DistanceConstraint {
	public final int indexA;
	public final int indexB;
	public final double restLength;
	public final double stiffness;

	public DistanceConstraint(int indexA, int indexB, double restLength, double stiffness) {
		this.indexA = indexA;
		this.indexB = indexB;
		this.restLength = restLength;
		this.stiffness = stiffness;
	}

	public void solve(RagdollParticle[] particles) {
		solve(particles, false, -1);
	}

	public void solve(RagdollParticle[] particles, boolean positionOnly) {
		solve(particles, positionOnly, -1);
	}

	public void solve(RagdollParticle[] particles, boolean positionOnly, int anchoredIndex) {
		solve(particles, positionOnly, anchoredIndex, -1);
	}

	public void solve(RagdollParticle[] particles, boolean positionOnly, int anchoredIndex, int secondaryAnchorIndex) {
		RagdollParticle a = particles[this.indexA];
		RagdollParticle b = particles[this.indexB];

		double dx = b.x - a.x;
		double dy = b.y - a.y;
		double dz = b.z - a.z;
		double distSq = dx * dx + dy * dy + dz * dz;
		if (distSq < 1.0e-12) {
			dy = 1.0e-4;
			distSq = dy * dy;
		}
		double dist = Math.sqrt(distSq);
		double invMassA = a.invMass;
		double invMassB = b.invMass;
		if (this.indexA == anchoredIndex) {
			invMassA *= 0.05;
		} else if (this.indexB == anchoredIndex) {
			invMassB *= 0.05;
		} else if (secondaryAnchorIndex >= 0) {
			if (this.indexA == secondaryAnchorIndex) {
				invMassA *= 0.10;
			} else if (this.indexB == secondaryAnchorIndex) {
				invMassB *= 0.10;
			}
		} else {
			double stretch = dist - this.restLength;
			if (b.onGround && !a.onGround && (-dy * stretch) < 0.0) {
				invMassB *= 0.05;
			} else if (a.onGround && !b.onGround && (dy * stretch) < 0.0) {
				invMassA *= 0.05;
			}
		}
		double totalInvMass = invMassA + invMassB;
		if (totalInvMass <= 0.0) {
			return;
		}

		double diff = (dist - this.restLength) / (dist * totalInvMass) * this.stiffness;
		double dax = dx * invMassA * diff;
		double day = dy * invMassA * diff;
		double daz = dz * invMassA * diff;
		double dbx = -dx * invMassB * diff;
		double dby = -dy * invMassB * diff;
		double dbz = -dz * invMassB * diff;

		a.x += dax;
		a.y += day;
		a.z += daz;

		b.x += dbx;
		b.y += dby;
		b.z += dbz;

		if (positionOnly) {
			a.prevX += dax;
			a.prevY += day;
			a.prevZ += daz;
			b.prevX += dbx;
			b.prevY += dby;
			b.prevZ += dbz;
		}
	}
}
