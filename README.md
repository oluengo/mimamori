# Mimamori (beta)

> [!WARNING]
> **Mimamori is in beta.** Alerts depend on both phones being connected, and those by message on public relays. Things may break or change between versions, so do not rely on it for security.

Turn an old Android phone into a home camera and watch it from your everyday phone. No cloud: the two phones talk directly, in one of two ways that you choose for each person:

- **[Tailscale](https://tailscale.com):** faster. They find each other through a Nostr relay on the camera phone ([Citrine](https://github.com/greenart7c3/Citrine)).
- **[Tor](https://www.torproject.org):** nothing else to install. It is inside the app.

One app, two modes:

- **Camera** stays at home.
- **Viewer** is the phone you carry.

## Status

Beta, in development.

- [x] Choose a mode and link phones by QR, with approval on the camera
- [x] Live view (WebRTC), with the camera phone's screen off
- [x] Motion detection, clips and arm/pause from both sides
- [x] Several cameras in one viewer
- [x] Web viewer
- [x] Notifications on the viewer
- [x] Alerts (NIP-17) and encrypted backup, with a Nostr account

## Requirements

- Android 8.0 or later on both phones
- With Tor, nothing else (see [Tor](#tor))
- With Tailscale, both phones on the same Tailscale network, and Citrine running on the camera phone, on its default port (4869), and reachable from that network

## Install

Install the same app on both phones, from any of these:

- [Zapstore](https://zapstore.dev/apps/io.github.oluengo.mimamori), the Nostr app store.
- [Obtainium](https://github.com/ImranR98/Obtainium): add `https://github.com/oluengo/mimamori` and turn on pre-releases, because betas are marked that way.
- The APK from [Releases](https://github.com/oluengo/mimamori/releases).

APK certificate SHA-256 fingerprint: `C5:23:A9:16:CB:4B:19:1C:00:36:D0:37:85:88:AE:72:82:B0:E4:6A:8B:BB:AE:17:FA:8A:CA:F7:BA:A3:7D:39`

## How linking works

1. The camera shows a QR with its public key and how to reach it: the Tailscale address of its relay (`nprofile`), or its Tor address.
2. The viewer scans it and sends a request, encrypted for the camera (NIP-44, ephemeral kind 25050).
3. Both phones show the same four digits. Approve on the camera if they match.

Each mode has its own Nostr key, created on the phone and encrypted with the Android Keystore. The camera only listens for new viewers while the linking screen is open, and you can remove a viewer at any time.

## Sharing the camera

1. In Tailscale's admin console, share the camera phone with the other person. They need Tailscale and an account of their own.
2. On the camera, open Settings, "People and permissions" and send them the code. They paste it in Mimamori, in Viewer mode.
3. Approve them on the camera, checking the four digits, and choose what they can do. New viewers can only see the live view unless you allow more.

The camera checks each order it receives, whatever the viewer's app shows. Sharing a phone in Tailscale lets that person reach everything that listens on it, not only Mimamori: that includes Citrine, unless you limit it in Tailscale's access rules.

## Live view

Video goes straight from one phone to the other (WebRTC, always encrypted), over Tailscale or your local network. The relay only carries the encrypted messages that set up the call, and only approved viewers get an answer. The camera is closed while nobody is watching, unless it keeps watch.

## Tor

When adding somebody, the camera asks how they will connect:

- **Tailscale:** faster, straight from phone to phone.
- **Tor:** nothing else to install or share, and it needs neither Tailscale nor Citrine. Tor is inside the app ([tor-android](https://github.com/guardianproject/tor-android)) and only runs while somebody needs it.

With Tor, the camera has an address of its own (`….onion`) that leads to Mimamori and to nothing else on that phone. Whoever connects has to sign a challenge with their key; the camera then only answers those it has approved. WebRTC cannot go through Tor, so the video is H.264 over that same connection, up to 720p. The camera looks at how long each picture takes to arrive and lowers the quality before it falls behind. Neither phone learns where the other one is.

To change somebody already linked, touch "Change" next to their name: their phone gets the new address the next time it connects, and keeps the old one until the new one works.

## Notifications

Settings, "Alerts" on the viewer. If you turn them on, the viewer keeps a connection to the camera's relay with the app closed, and shows a notification when the camera records movement. There is no push server: Android shows a small fixed notice while the app listens, and it uses a little more battery. The camera repeats each one until the phone answers, so one missed without coverage arrives later, within an hour. Seeing them needs the permission to see clips. They are off until you turn them on, on each phone.

## Clips

While keeping watch, the camera compares pictures on the phone itself and records from 5 seconds before a movement to 15 seconds after. Clips are normal videos in `Movies/Mimamori` on the camera phone; the viewer gets them over the same direct connection. The date and time are written on the video. They are deleted after 7 days, above 10 GB, or when the phone has less than 1 GB free.

Android does not let an app start using the camera in the background. To have the camera back after a restart without touching the phone, allow Mimamori to display over other apps: it is only used to open the app by itself.

## Updates

If you turn it on, Mimamori looks for new versions, betas included, in this repository's releases: once a day at most, when it opens (the camera, also while it runs). "Look now", in Settings, "Updates", works in any case. It only installs a version with the same signature. Android asks for permission the first time; from Android 12 the camera can then update by itself, if it is also allowed to open after a restart. It is off in new installations, which ask once, and is chosen on each phone. Settings, "Privacy" lists everything the app connects to. Apart from this and your own relay, Mimamori only uses the internet if you enter with a Nostr account, turn on the web viewer or send a zap.

## Account, alerts and backup

All optional, in the viewer's settings. Enter with [Amber](https://github.com/greenart7c3/Amber) (NIP-55) or a bunker (NIP-46): Mimamori never sees your private key.

- **Alerts by message** are private messages (NIP-17) from the camera's own key to your account, sent to the relays where you receive private messages (if they do not take them, to your read relays, and then to a few public ones). They say the camera's name and the time.
- **Backup** is one app-data event (kind 30078, `mimamori-backup`) on your write relays, encrypted for yourself with NIP-44. It holds your linked cameras, their settings and their people. A password adds a second layer (PBKDF2-SHA256, 600,000 rounds, and AES-256-GCM); without it the copy cannot be recovered. On a new phone, the cameras still have to approve it.

## Web viewer

[oluengo.github.io/mimamori/live](https://oluengo.github.io/mimamori/live/) shows the cameras in a browser: live view, clips, keep watch, record, flash and capture. It reads the list of cameras from your Nostr backup, so enter with the same account (extension, Amber or bunker) and turn it on for each camera in Settings, "Web viewer".

- A web page cannot reach a relay inside Tailscale, so the camera then also listens on public relays (`relay.damus.io`, `nos.lol`, `relay.primal.net`). Messages are encrypted; those relays can see that the two keys talk, when, and from which addresses.
- Video, orders and clips go straight from the camera to the browser. The computer needs Tailscale, or to be on the camera's network.
- Each browser has its own key and has to be approved on the camera, like any other viewer. "Sign out" deletes it.
- It is a static page without cookies, trackers or third-party code loaded at run time. The code is in [`web`](web).

## If Citrine only accepts some keys

Add the camera's npub to both lists in Citrine's access control settings: "Accept events signed by" and "Accept events that refer to". The app shows the npub when this is needed. Paste the npub, not the pairing code: Citrine 3.4.1 and earlier store an `nprofile` as is, and it never matches.

## Build

```
./gradlew testReleaseUnitTest assembleRelease
```

GitHub Actions builds an APK on every push. Signing uses the secrets `MIMAMORI_KEYSTORE_BASE64`, `MIMAMORI_STORE_PASSWORD`, `MIMAMORI_KEY_ALIAS` and `MIMAMORI_KEY_PASSWORD`; without them, a throwaway debug key is used.

## Privacy

Point the camera only at your own space, not at the street or shared areas, and tell the people who live with you or visit.

## People

The camera's phone is above everybody. There, one linked phone can be chosen as the **master**: it then manages the camera's people from afar (add, change, remove), after its own fingerprint or PIN. Only the camera's phone can choose or remove the master, and a browser cannot be one. Everybody else has the permissions they were given; "Full control" is everything but managing people. The camera checks all this by itself on every order.

## License

[MIT](LICENSE)
