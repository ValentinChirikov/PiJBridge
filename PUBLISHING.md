# Publishing PiJBridge to JetBrains Marketplace

PiJBridge is a **free, MIT-licensed** plugin. Free plugins are signed by the Marketplace
itself on upload — no local signing or publish tokens are needed for the manual flow below.

## First upload (creates the listing)

1. Sign in at https://plugins.jetbrains.com with a JetBrains account.
2. **Upload plugin** → choose `ide-plugin/build/distributions/PiJBridge-<version>.zip`.
3. Fill the listing:
   - **License:** MIT (the repo's `LICENSE` file).
   - **Vendor:** Valiantsin Chyrykau (already in `plugin.xml`, with email + GitHub link).
   - **Source/issue links:** https://github.com/ValentinChirikov/PiJBridge
   - **Visibility:** Public.
   - **Tags:** select at least one in the upload form (required by Marketplace guidelines);
     `Tools Integration` fits. Tags can be changed later under General Information.
   - Description and change-notes come from `plugin.xml` automatically.
4. Add **screenshots** under the Media section (strongly recommended — it is the first
   thing users see on the plugin page):
   - Minimum 1200 × 760 px, consistent aspect ratio, legible text.
   - Use a non-default IDE theme; crop to the IDE window (no desktop/browser chrome).
   - Show the real features: the diff-review Apply/Reject flow, pi in the IDE terminal,
     Settings › Tools › PiJBridge.
5. Add a **Getting started** section in the admin panel (inline steps, not just a link):
   1. Install the pi CLI (`npm install -g @earendil-works/pi-coding-agent`) and configure a model provider.
   2. Open a project in the IDE — the bundled pi extension auto-installs on first open.
   3. Press Ctrl+Esc (or the toolbar button) to launch pi in the IDE terminal.
   4. When pi edits a file, review the diff in the IDE — Apply approves, Reject blocks.
6. Submit. The JetBrains Marketplace team **manually reviews** new plugins and may ask for
   adjustments — respond to keep the review moving.

## Shipping an update

1. Bump the version in **both** `ide-plugin/build.gradle.kts` and `pi-extension/package.json`
   (SemVer; see the release rule in `CHANGELOG.md`), then
   `cd pi-extension && npm install --package-lock-only`.
2. Add a `CHANGELOG.md` section and update `changeNotes` in `build.gradle.kts`.
3. Verify and build (Java 21):
   ```bash
   cd pi-extension && npm test && npm run check
   cd ../ide-plugin
   ./gradlew test buildPlugin verifyPlugin            # verifier: IC 2024.2 floor
   # REQUIRED: also verify against a newer local IDE — Marketplace verifies against recent
   # IDEs, and deprecations added after 242 are invisible to the floor verifier:
   ./gradlew verifyPlugin -Ppijbridge.idePath="C:/Program Files/JetBrains/IntelliJ IDEA 2025.3.4"
   ```
   The verifier must report **Compatible**; fix compatibility problems before uploading
   (deprecated-API warnings are acceptable but worth cleaning up over time).
4. Upload the new zip on the plugin's Marketplace page → **Versions** → upload.
5. Push the repo so the listing's source link matches the released code.

## Listing guidelines

Keep the listing compliant with JetBrains' [best practices for listing](https://plugins.jetbrains.com/docs/marketplace/best-practices-for-listing.html):

- No third-party brand references in the name/description (the description intentionally
  avoids naming third-party brands or JetBrains products).
- The first 40 characters of the description become the Marketplace preview card — keep
  the opening sentence a short English summary.
- No marketing adjectives ("simple", "lightweight", "professional"), no donation links
  inside the description.
- The source repository must stay publicly reachable.

## Notes

- `runLocalIde` and the optional local-IDE verification read `pijbridge.idePath` from
  `~/.gradle/gradle.properties` (or `-Ppijbridge.idePath=...`, or `PIJBRIDGE_IDE_PATH`).
- Compatibility range: `sinceBuild 242` (2024.2) → `untilBuild 262.*` (2026.2.x, incl. 2026.2.5.1).
  Raise the cap only after verifying against a newer IDE.
- The bundled pi extension is built from `pi-extension/` into the zip automatically
  (`bundleExtension` task) — never edit `build/bundled-extension` by hand.