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
- **Your calendar, steps, counts, notes, photos and people.** They stay on the phone, are never sent anywhere, and are left
  out of backups. You pick each photo and each number yourself, so Tessera does not get to see the others.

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
