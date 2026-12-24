# Security

Please report a security problem privately, under
[Security > Report a vulnerability](https://github.com/utkarsh-exelegent/Tessera/security/advisories/new), and not in an
issue. Only the latest release gets fixes.

## What Tessera protects

- **Your keys.** They are encrypted with a key from the Android Keystore, are never shown again, and are left out of
  backups and of everything you share. A saved key goes only to the host it was saved for, over HTTPS, whatever a template
  says.
- **You, from templates by other people.** A template is data, not code. Importing one contacts nobody until you press
  **Fetch**, save it or add it to the home screen, and the editor shows which hosts it uses.
- **Your calendar and steps.** They are read on the phone. A template cannot put them into the address of a picture.

A way around any of these is a security problem, and so is a template or a response that makes the app crash again and
again.

## Checking a download

Every release is built by [a workflow in this repository](.github/workflows/release.yml). To check that an APK came from
there:

```
gh attestation verify tessera-0.2.0.apk --repo utkarsh-exelegent/Tessera
```

Releases are signed with a certificate that has this SHA-256 fingerprint, which `apksigner verify --print-certs` shows:

```
3fc63adca9da13371a4b90aea36a875f3dfd8d15bf4fe5f7d112a190af5e5a14
```
