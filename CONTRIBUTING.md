# Contributing

Bug reports, ideas, widgets and code are all welcome.

## Publish a widget

The quickest way to give a widget to others is the [community](https://tessera-5hf.pages.dev/community/): in the app, choose **Share** and
**Publish to the community**. That needs no code. The next part is about the widgets that come with the app itself.

## Add a ready-made widget

The widgets under **Ready to use** are in [`app/src/main/assets/motions`](app/src/main/assets/motions).
[The guide for AI models](core/src/main/resources/dev/tessera/core/motion/guide.md) describes the format. To add yours:

1. Put it there as `your-widget.json`, and a line about it into `gallery.json` next to that folder: its name and size, the
   theme that suits it best, others under `more`, and the words people may look for. Add `"live": true` if it needs the
   compass or the tilt of the phone, which only Android 16 has.
2. Give each `rest` source a small `sample` with made-up data, and what the user fills in too, so that the widget looks
   right before anything is there. It also has to look right with nothing at all.
3. Run `./gradlew :app:testDebugUnitTest --tests '*ReadyMadeTest'`, which draws it in several shapes, and look at it on a phone.

A stack is a file with a `name` and the ids of up to eight widgets of the same size, such as
`{ "name": "Watch box", "stack": ["station-clock", "one-hand"] }`.

Quotes need a source that anybody may use, so add them to [the list](docs/quotes.md). Do not include logos, keys, personal data, or addresses that only work for you.

## Change the code

You need Android Studio, or JDK 21 and the Android SDK (platform 37.2).

```
./gradlew test                  # all tests, no phone needed
./gradlew :app:lintDebug :music:lintDebug
./gradlew :app:installDebug     # build and install on a connected phone
./gradlew :music:installDebug   # the same for the add-on that knows what is playing
```

`core` has everything that does not need Android. A new kind of shape, formula or data source belongs there, and needs a line
in the guide, or no AI will ever use it.

### The page

[`site`](site) is the page about Tessera. It draws the widgets itself, from the same files as the app, with invented data. So
what is new in the drawing language also needs a few lines in `site/src/player`. You need Node 22.

```
cd site
npm ci
npm run dev
```

`npm run build` puts the finished page into `dist`. It is at [tessera-5hf.pages.dev](https://tessera-5hf.pages.dev), on Cloudflare
Pages, and changes there only when somebody uploads it.

### Branches

- `main` always works and can be released at any time. Changes get there through a pull request, never directly.
- Branch off `main`, and name the branch after what it does: `feature/lock-screen`, `fix/empty-list`, `docs/colours`.
- Keep a pull request to one subject. It is squashed into one commit, so its title becomes the history: write it as an
  instruction, such as "Show an empty list as empty".
- If users will notice the change, add a line under **Unreleased** in [`CHANGELOG.md`](CHANGELOG.md).

### Versions

Versions are `major.minor.patch`:

- **patch** fixes something,
- **minor** adds something, and every existing widget keeps working,
- **major** changes what an existing widget means. Until 1.0, a minor version may do that too, and the changelog says so.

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

Then run `./gradlew :app:assembleRelease :music:assembleRelease`. The APKs are in `app/build/outputs/apk/release` and
`music/build/outputs/apk/release`.

If you publish your own version of Tessera, sign it with your own key, change `applicationId`, and put the fingerprint of
your certificate into `.github/signing-certificate.sha256`. Also rename `dev.tessera.permission.MUSIC`,
`dev.tessera.action.MUSIC_CHANGED` and `dev.tessera.music` in both apps. Android does not install two apps with different
keys that declare the same permission.

## Look after the community

Widgets that people publish come as issues with the label `widget`. [A workflow](.github/workflows/community.yml) draws each one as the
app would and writes what it found into a comment: its name, what it reads, all addresses and words in it, and a link to see it move.

Two labels have to exist, under **Issues > Labels**: `widget` and `report`, which the forms set.

1. Open the link in the comment and look at the widget. Read its words and addresses, too, because some may only show up later.
   Do not approve logos or characters of others, names of private people, or addresses you would not open yourself.
2. Write the line from that comment as a comment of your own, such as `/approve 1a2b3c4d`. The widget then goes to the branch
   `community`, which the page and the app read, and the issue is closed. Copy it from the page you looked at: every drawing has
   its own code, so if the author changes the widget in the meantime, nothing is published and a comment says so.
3. To take a widget down, write `/remove` on its issue, also when that is closed. The number at the end of its address, such as 12
   in `sleepy-fox-12`, is the number of the issue. Reports come as issues with the label `report`.

Both only work for somebody with write access.

What was removed can still be found in the history of the branch, and phones keep what people have added. If something private was
published, also delete the branch and make it again without that commit, and ask GitHub to clear its copies.

Do not edit the comment with the check. It holds the fingerprint of the drawing that was looked at.

## Licence

What you contribute is published under the [Apache License 2.0](LICENSE), like the rest of the project.
