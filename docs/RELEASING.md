# Releasing Leaf Office

How to build a signed release and put it on Google Play. You do the signing and the upload;
nothing here needs a network connection from the build.

## 1. Create your upload key (once)

Do this yourself, on your own machine. Keep the key **outside the repository** and keep its
passwords in your password manager. If you lose it, Play can reset an upload key, but it takes days.

```powershell
keytool -genkeypair -v -keystore "$env:USERPROFILE\keys\leaf-upload.jks" -alias leaf-upload -keyalg RSA -keysize 4096 -validity 10000
```

Then create a properties file next to it, e.g. `%USERPROFILE%\keys\leaf-signing.properties`:

```properties
storeFile=C:/Users/<you>/keys/leaf-upload.jks
storePassword=<from your password manager>
keyAlias=leaf-upload
keyPassword=<from your password manager>
```

`.gitignore` already refuses `*.jks`, `*.keystore` and `*signing*.properties`, but keep them out of the
project folder anyway.

## 2. Build

Point the build at the properties file, then build the bundle Play wants (and an APK to try first):

```powershell
$env:LEAF_SIGNING_PROPERTIES = "$env:USERPROFILE\keys\leaf-signing.properties"
.\gradlew.bat :feature:workspace:testDebugUnitTest :feature:home:testDebugUnitTest :app:bundleRelease :app:assembleRelease
```

Outputs:

- `app/build/outputs/bundle/release/app-release.aab`: upload this to Play.
- `app/build/outputs/apk/release/app-release.apk`: install it on your own device first.
- `app/build/outputs/mapping/release/mapping.txt`: R8 mapping. Play picks it up from the bundle;
  keep a copy with each release so crash traces stay readable.

Without `LEAF_SIGNING_PROPERTIES` the release build still works but is unsigned
(`app-release-unsigned.apk`), which is useful for checking that R8 didn't break anything.

## 3. Before every release

1. Bump `versionCode` (always up) and `versionName` in `app/build.gradle.kts`.
2. Run the unit tests (the command above does).
3. Install the release APK and try: open a PDF, a Word file, an Excel file and a CSV from the Files
   app; edit and save the Excel file; export PDF pages as PNG; minimize and restore; close a tab.
   Settings → About must show the document engine version (that proves the Rust core loaded under R8).
4. Check the manifest still has no `INTERNET` permission:
   `aapt2 dump permissions app/build/outputs/apk/release/app-release.apk`

## 4. Play Console

First release on a new personal account:

1. Create the app: name *Leaf Office*, free, app (not game).
2. Fill the store listing from `docs/store/listing.md`, privacy policy from `docs/store/privacy.md`
   (host it as a public page, e.g. the repository's GitHub Pages, and paste the URL), data safety from
   `docs/store/data-safety.md`.
3. **All files access** (MANAGE_EXTERNAL_STORAGE) needs the permissions declaration form; the answers
   are in `docs/store/all-files-declaration.md`. Expect review to take longer for this. If it is
   refused, the app still works through the system file picker and linked folders.
4. New personal accounts must run a **closed test with at least 12 testers for 14 days** before
   production access; see `docs/store/testers.md`.
5. Upload `app-release.aab` to the closed testing track, opt in to Play App Signing (Play keeps the
   app signing key; your key above is only the upload key), roll out.
