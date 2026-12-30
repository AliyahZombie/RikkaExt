---
name: upstream-sync
description: Use this skill when checking for a new upstream RikkaHub release tag or syncing upstream fixes, features, and chores into RikkaExt via functional review and reference-based re-implementation.
---

# Upstream Sync Workflow

Track upstream RikkaHub (`rikkahub/rikkahub`) by **release tag** and bring desired changes into **RikkaExt** through functional review and reference-based implementation—never by directly merging upstream Git history.

- **Tracker file**: `.agents/skills/upstream-sync/tracker.json`
- **Git remote rule**: Do **not** add or keep a default `rikkahub/rikkahub` (`upstream`) remote in this working directory. Only `origin` (`AliyahZombie/RikkaExt`) should exist as a configured remote.

---

## Phase I: Functional-Based Codebase Check

1. **Read the tracker**:
   - Read `.agents/skills/upstream-sync/tracker.json` to get `upstream_repo` and `last_synced_tag`.
2. **Check for newer upstream release tags**:
   - Query upstream releases via `gh` without adding a git remote:
     ```bash
     gh release list -R rikkahub/rikkahub --exclude-drafts --exclude-pre-releases --limit 10
     ```
   - Pick the latest stable semver release tag (e.g. `3.5.1`, `3.6.0`), ignoring `nightly` or non-release tags unless the user specifies a particular tag.
   - If there is no newer tag than `last_synced_tag`, inform the user and stop.
3. **Fetch upstream changes without polluting this repo**:
   - Use GitHub API to compare `last_synced_tag` against the target tag:
     ```bash
     gh api "repos/rikkahub/rikkahub/compare/<last_synced_tag>...<target_tag>" --paginate
     ```
   - To inspect full commit patches or file contents when evaluating details, use `gh api repos/rikkahub/rikkahub/commits/<sha>` / `gh api repos/rikkahub/rikkahub/contents/<path>?ref=<target_tag>`, or clone shallowly into an isolated temporary directory outside the workspace (`mktemp -d`) and delete it when finished.
   - Never run `git remote add upstream ...`, `git fetch upstream`, `git merge`, `git cherry-pick`, or `git rebase` against upstream in this workdir.
4. **Examine against RikkaExt and group by type**:
   - Read the actual upstream code changes and compare them against RikkaExt's current codebase and fork rules in `AGENTS.md` (no sponsored providers, no Firebase, keep package/applicationId, RikkaExt branding, Room DB v37+ custom schema, custom features).
   - Group every change into three sections (consolidate closely related commits that belong to one logical change into a single functional entry):
     - **`Fix`**: Check whether the underlying bug exists in RikkaExt and whether the fix is suitable for the current project.
     - **`Feat`**: Consider how the feature fits RikkaExt and whether it conflicts with existing fork features, UI, settings, or DB schema.
     - **`Chore / Other`**: **Keep all items in the review list** (dependency upgrades, build/CI adjustments, refactors, docs, sponsor/provider preset tweaks, etc.). Do not silently drop them—evaluate each and let the user make the final decision.
5. **Present the review report and wait for approval**:
   - **Strict output rule**: **Do NOT include upstream commit hashes, raw git log lines, or SHAs** in the report shown to the user. Describe the concrete `Fix`, `Feat`, and `Chore / Other` content in plain, functional language instead.
   - Number each item clearly across the three groups (`Fix`, `Feat`, `Chore / Other`) so the user can approve/reject by number or group.
   - For every item, provide:
     - **Content**: What it fixes, adds, or changes functionally.
     - **Assessment & Opinion**: Suitability / conflict check against RikkaExt and a clear recommendation (e.g. 建议采纳 / 建议适配后采纳 / 建议跳过, with concise rationale).
   - **Stop here and wait for the user's explicit decision** on which items to implement. Never modify project code before approval.

---

## Phase II: Implement (After User Approval)

1. **Reference-based implementation only**:
   - Implement **only** the items approved by the user.
   - **Do NOT attempt to merge or cherry-pick upstream commits directly.** Study upstream's code as a reference and re-implement each approved item cleanly in RikkaExt's codebase so it aligns with RikkaExt's architecture, customizations, and conventions.
2. **Respect RikkaExt invariants**:
   - Keep `namespace` (`me.rerere.rikkahub`) and `applicationId` (`me.rerere.rikkahub.aliyah`) unchanged.
   - Keep `RikkaExt` branding (and upstream attribution in `SettingAboutPage` / `README*`).
   - Never re-introduce Firebase or sponsored providers/recommendations unless explicitly requested.
   - Handle Room `AppDatabase` schema versions and migrations carefully (never overwrite or break RikkaExt's existing migrations).
3. **Verify**:
   - Run relevant unit tests (and build checks if UI/resources/Gradle changed).
   - Ensure no temporary clone directories remain and `git remote -v` still contains only `origin` (`AliyahZombie/RikkaExt`).

---

## Phase III: Post-Implement

1. **Update the tracker**:
   - Update `.agents/skills/upstream-sync/tracker.json`:
     - Set `"last_synced_tag"` to the reviewed/synced upstream release tag.
     - Set `"updated_at"` to the current date (`YYYY-MM-DD`).
2. **Report back**:
   - Summarize implemented items, skipped items, test/build verification results, and confirm the tracker tag has been updated to the latest upstream release tag.
