# Security

Please report a security problem privately, under
[Security > Report a vulnerability](https://github.com/asliutkarsh/Tessera/security/advisories/new), and not in an
issue. Only the latest release gets fixes.

## What Tessera protects

- **Your keys.** They are encrypted with a key from the Android Keystore, are never shown again, and are left out of
  backups. A key goes only to the AI provider it was entered for, over HTTPS.
- **You, from what an AI writes.** A widget is a drawing, not code. It shows data, and only a tap of yours makes it do
  anything: count, open an app or a page, or change the torch, the volume and what is playing. It cannot call or send a
  message by itself. It opens the phone or messages app with the number, and you decide there.
- **You, from what strangers make.** Nothing gets into the community before somebody has looked at it, and exactly the
  drawing that was checked is published. A shared widget is a drawing, not code. The page that shows it contacts none of the
  addresses in it. In the app, a widget from somebody else reads nothing from the network until you keep it, and one whose
  taps would pass on something from your phone is not opened.
- **Your calendar, steps, sleep, pulse, sport, counts, notes, photos and people.** What a widget shows of them stays on the
  phone, is never sent anywhere, and is left out of Android's own backups. Only a file that you save yourself, with "Save all
  widgets to a file", has your counts and what you filled in. It is not encrypted, so keep it where only you can open it.
  Sleep, pulse and sport are only read, and only with your permission. A widget on the lock screen can be seen by anybody who
  holds the phone. Tessera says so before it puts something private there. You pick each photo and each number yourself, so Tessera does not get to see the
  others. Only a picture that you add to a description goes to the AI you chose, without the place where it was taken.
- **Your notifications.** Tessera has no access to them. The add-on Tessera Now Playing needs that access to learn what is
  playing, but it does not read notifications, and from Android 12 the system does not hand it any. It has no internet
  permission, and answers only apps signed with the same key as Tessera.

A way around any of these is a security problem, and so is a widget or a response that makes the app crash again and
again.

## Checking a download

Every release is built by [a workflow in this repository](.github/workflows/release.yml). To check that an APK came from
there:

```
gh attestation verify tessera-0.4.2.apk --repo asliutkarsh/Tessera
```

Releases are signed with a certificate that has this SHA-256 fingerprint, which `apksigner verify --print-certs` shows:

```
3fc63adca9da13371a4b90aea36a875f3dfd8d15bf4fe5f7d112a190af5e5a14
```

The add-on is checked the same way, with `tessera-now-playing-<version>.apk`, and has the same fingerprint.
