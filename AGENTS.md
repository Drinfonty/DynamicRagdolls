# Ragdolls Agent & Development Guidelines

## Multi-Version Branch & Development Workflow
Always follow this strict workflow for any feature, refactor, bugfix, or test:

1. **Prototype on `mc-26.3`**:
   - Always implement, iterate, and verify changes on `mc-26.3` first.
   - Run in-game testing or smoke test on `mc-26.3` to confirm behavior.

2. **Commit to `main`**:
   - `main` is the shared, canonical trunk containing version-agnostic code.
   - Never commit version-divergent files to `main`.
   - Commit the verified shared changes directly to `main`.

3. **Merge `main` to ALL Version Branches**:
   - **NEVER cherry-pick** commits from `main` to version branches. Always use `git merge main`.
   - **Always execute the merge and check via a single loop command** so the user only has to approve once:
     ```bash
     for branch in mc-26.3 mc-26.2; do echo "=== Merging and verifying $branch ===" && git checkout "$branch" && git merge main -m "Merge main into $branch" && ./gradlew check || exit 1; done && git checkout mc-26.3
     ```
   - The active version branches are:
     - `mc-26.3` (primary development branch)
     - `mc-26.2`
     - Additional version branches (`mc-26.1`, `mc-1.21.11`, `mc-1.21.10`, `mc-1.21.8`, `mc-1.21.4`, `mc-1.21.1`) follow the same merge workflow as they are added.
   - When merging `main` into a version branch:
     - Retain branch-specific adaptations (`gradle.properties`, Loom configurations, version-specific model renderers, and GUI text drawing methods).
     - Integrate all shared feature changes from `main`.

4. **Verify**:
   - Run `./gradlew check` across all branches to ensure clean builds and test passes.
