# Security

Please report a security problem privately, under
[Security > Report a vulnerability](https://github.com/utkarsh-exelegent/Tessera/security/advisories/new), and not in an
issue. Only the latest release gets fixes.

## What Tessera protects

- **Your keys.** They are encrypted with a key from the Android Keystore, are never shown again, and are left out of
  backups. A key goes only to the AI provider it was entered for, over HTTPS.
- **You, from what an AI writes.** A widget is a drawing, not code. It can show data and open links, and nothing else.
- **Your calendar, steps and counts.** They are read on the phone and never sent anywhere.

A way around any of these is a security problem, and so is a widget or a response that makes the app crash again and
again.

## Checking a download

Every release is built by [a workflow in this repository](.github/workflows/release.yml). To check that an APK came from
there:

```
gh attestation verify tessera-0.3.0.apk --repo utkarsh-exelegent/Tessera
```

Releases are signed with a certificate that has this SHA-256 fingerprint, which `apksigner verify --print-certs` shows:

```
3fc63adca9da13371a4b90aea36a875f3dfd8d15bf4fe5f7d112a190af5e5a14
```
