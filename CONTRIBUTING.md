# Contributing

Bug reports, ideas, widgets and code are all welcome.

## Share a widget

The community gallery in the app shows what is in [`gallery/widgets`](gallery/widgets). To add yours:

1. In the editor, choose **More > Share JSON**. That leaves your keys out.
2. Add a file to `gallery/widgets` with your name and the template:

   ```json
   {
     "author": "Your name",
     "template": { "schema": 1, "name": "…" }
   }
   ```

   Give the template a `description`, and each `rest` source a small `sample` with made-up data, so that the gallery can
   show the widget without contacting anyone.
3. Run `./gradlew galleryIndex :core:test`. The first puts your widget into `gallery/index.json`, which the app downloads.
4. Open a pull request. Once it is merged, everyone sees the widget.

Do not include keys, personal data, or addresses that only work for you.

## Change the code

You need Android Studio, or JDK 21 and the Android SDK (platform 36).

```
./gradlew test                  # all tests, no phone needed
./gradlew :app:lintDebug
./gradlew :app:installDebug     # build and install on a connected phone
```

`core` has everything that does not need Android, and most changes to the template language belong there. A new field or
source needs a line in the [README](README.md) and, if an AI model should use it, in the prompt in
`core/src/main/kotlin/dev/tessera/core/ai/Prompt.kt`.

### Branches

- `main` always works and can be released at any time. Changes get there through a pull request, never directly.
- Branch off `main`, and name the branch after what it does: `feature/lock-screen`, `fix/empty-list`, `docs/filters`.
- Keep a pull request to one subject. It is squashed into one commit, so its title becomes the history: write it as an
  instruction, such as "Show an empty list as empty".
- If users will notice the change, add a line under **Unreleased** in [`CHANGELOG.md`](CHANGELOG.md).

### Versions

Versions are `major.minor.patch`:

- **patch** fixes something,
- **minor** adds something, and every existing template keeps working,
- **major** changes what an existing template means. Until 1.0, a minor version may do that too, and the changelog says so.

## Make a release

1. In a pull request, raise `appVersion` in `app/build.gradle.kts` and give the changes in `CHANGELOG.md` a heading with
   the version and date. Merge it.
2. Under **Actions > Release**, press **Run workflow** on `main`. Pushing the tag `v1.2.3` does the same.

The workflow runs the tests, builds and signs the APK, checks that the signature is the one phones already know, and
publishes it under **Releases** with the text from the changelog.

### The signing key

Android only installs an update that is signed with the same key as the version before it. The key is therefore not in this
repository, and losing it means that everyone has to uninstall the app to get the next version. Keep a copy somewhere safe.

The workflow reads it from two repository secrets, under **Settings > Secrets and variables > Actions**:

| Secret | What it is |
|---|---|
| `SIGNING_KEY_BASE64` | The key file, as text: `base64 -w0 tessera-release.p12` |
| `SIGNING_PASSWORD` | Its password |

To sign on your own computer instead, create `keystore.properties` in the project folder. Git ignores it.

```
storeFile=/path/to/tessera-release.p12
storePassword=…
keyAlias=tessera
keyPassword=…
```

Then run `./gradlew :app:assembleRelease`. The APK is in `app/build/outputs/apk/release`.

If you publish your own version of Tessera, sign it with your own key, change `applicationId`, and put the fingerprint of
your certificate into `.github/signing-certificate.sha256`.

## Licence

What you contribute is published under the [Apache License 2.0](LICENSE), like the rest of the project.
