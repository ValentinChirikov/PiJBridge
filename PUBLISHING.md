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
   - Description and change-notes come from `plugin.xml` automatically; polish the listing
     page (screenshots, tags) afterwards if desired.
4. Submit. The JetBrains Marketplace team **manually reviews** new plugins and may ask for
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
   # optionally also against your local IDE:
   ./gradlew verifyPlugin -Ppijbridge.idePath="C:/Program Files/JetBrains/IntelliJ IDEA 2025.3.4"
   ```
   The verifier must report **Compatible**; fix compatibility problems before uploading
   (deprecated-API warnings are acceptable but worth cleaning up over time).
4. Upload the new zip on the plugin's Marketplace page → **Versions** → upload.
5. Push the repo so the listing's source link matches the released code.

## Notes

- `runLocalIde` and the optional local-IDE verification read `pijbridge.idePath` from
  `~/.gradle/gradle.properties` (or `-Ppijbridge.idePath=...`, or `PIJBRIDGE_IDE_PATH`).
- Compatibility range: `sinceBuild 242` (2024.2), no upper bound.
- The bundled pi extension is built from `pi-extension/` into the zip automatically
  (`bundleExtension` task) — never edit `build/bundled-extension` by hand.