# Mimamori (beta)

> [!WARNING]
> **Mimamori is in beta.** For now it only links the two phones: there is no live view, recording or alerts yet. Things may break or change between versions, so do not rely on it for security.

Turn an old Android phone into a home camera and watch it from your everyday phone. No cloud: the two phones talk directly over [Tailscale](https://tailscale.com), and use a Nostr relay running on the camera phone ([Citrine](https://github.com/greenart7c3/Citrine)) only to find each other.

One app, two modes:

- **Camera** stays at home.
- **Viewer** is the phone you carry.

## Status

Beta, in development.

- [x] Choose a mode and link phones by QR, with approval on the camera
- [ ] Live view (WebRTC)
- [ ] Motion detection and clips
- [ ] Alerts (NIP-17) and arm/pause from both sides

## Requirements

- Android 8.0 or later on both phones
- Both phones on the same Tailscale network
- Citrine running on the camera phone, on its default port (4869), and reachable from the Tailscale network

## Install

Install the same APK on both phones from [Releases](https://github.com/oluengo/mimamori/releases). Betas are marked as pre-releases; in Obtainium, turn on pre-releases to receive them.

## How linking works

1. The camera shows a QR with its public key and the Tailscale address of its relay (`nprofile`).
2. The viewer scans it and sends a request, encrypted for the camera (NIP-44, ephemeral kind 25050).
3. Both phones show the same four digits. Approve on the camera if they match.

Each mode has its own Nostr key, created on the phone and encrypted with the Android Keystore. The camera only listens for new viewers while the linking screen is open, and you can remove a viewer at any time.

## Build

```
./gradlew testReleaseUnitTest assembleRelease
```

GitHub Actions builds an APK on every push. Signing uses the secrets `MIMAMORI_KEYSTORE_BASE64`, `MIMAMORI_STORE_PASSWORD`, `MIMAMORI_KEY_ALIAS` and `MIMAMORI_KEY_PASSWORD`; without them, a throwaway debug key is used.

## Privacy

Point the camera only at your own space, not at the street or shared areas, and tell the people who live with you or visit.
