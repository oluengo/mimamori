# Changelog

## 0.12.1

- The first screen, "Privacy" and the code to add somebody say that the phones can connect over Tailscale or Tor, not only Tailscale.
- The camera's screen no longer warns about Citrine or Tailscale when everybody comes through Tor.

## 0.12.0

Update both phones.

- Recordings: with little space left, the camera no longer deletes those of the last 24 hours nor the 20 newest, and none if that would not be enough. It says so on its screen and to the viewers.
- A recording that cannot be saved in the gallery is kept, and tried again.
- Updates: they work again on Android 9 and 10, the file is checked against the SHA-256 on GitHub, and each problem has its own message.
- Browsers are listed apart in "People and permissions", with when they were last used. After 30 days without being used they have to ask for permission again.
- An alert by message that no relay takes is tried again for an hour, or as soon as there is a network.
- Relays without encryption (ws://) are only accepted in private addresses, Tailscale and Tor.
- Web viewer: "Remember this browser", "Update cameras", signing out without losing the permission, and the box of a movement in its place.

## 0.11.2

- Tor: after a minute without use, or when the phone changed network, the app could not get through Tor again until it was closed ("failed to connect to 127.0.0.1"). It happened when linking a camera again, for example.

## 0.11.1

Update both phones.

- Notifications on the phone: the viewer now offers them after linking a camera, and once to those who had them off. "Test the notification", in Settings, "Alerts", brings one from the camera, also with the screen off.
- Messages by Nostr: if the account's message relay is closed or refuses the alert, the camera uses the relays where the account reads, and then public ones. The test says which relay failed.

## 0.11.0

Update both phones, and then choose the master on the camera's phone.

- Master: one person, chosen on the camera's phone, who manages its people from their own: add, change permissions and connection, and remove. The order is camera's phone, master, everybody else. Settings, "People and permissions".
- The master's phone asks for the fingerprint or PIN to enter there. Only the camera's phone can remove the master. A browser cannot be one.
- "Full control" is now everything but managing people.
- The camera's people page shows who is linked first, and the code after "Add somebody".
- Mimamori has the MIT license.

## 0.10.2

- Tor tells what it is doing, step by step, wherever something waits for it: the live view, linking, and the camera's screen. The onion is amber while it connects and purple when it is on; touch it to see the steps.
- The code to add somebody remembers whether it was for Tailscale or Tor, and is for Tor if Tailscale is off. If a viewer scans the Tailscale one and cannot connect, it says so.

## 0.10.1

Update both phones.

- Each person's connection, Tailscale or Tor, can be changed at any time on the camera: Settings, "People and permissions", "Change". Their phone gets the new address by itself; nothing to scan or link again. If the new way does not work there, it goes back to the one it had.
- Low light has its own button on the picture: automatic, always or never, in blue when it is on. Automatic now also notices when the phone barely manages, and it works on phones that do not tell their exposure. The camera's settings say how much light there is.
- Settings pages open at the top, and not where the index was.
- Settings, "Nostr": your account shows its name and picture.

## 0.10.0

Update both phones.

- Tor, as another way to reach the camera: whoever connects this way needs nothing but Mimamori. Choose it on the camera when adding somebody: Settings, "People and permissions", "How will they connect?". Its address leads only to this camera, and Citrine is not needed for it. Live view, clips and notifications work the same; the video takes a little longer and adapts its quality to the connection.
- Tailscale is still there, and is still the fastest. Nothing changes for who is already linked.
- Settings: Mimamori's own block is folded into one line that says what it has. It remembers whether you left it open.
- The app grows by some 17 MB, because Tor is inside.

## 0.9.0

Update both phones.

- Viewer's main screen: smaller icons over the picture, without boxes, and with color when they are on: watching in green, recording in red, flash in yellow. One camera fills the screen from side to side.
- Recordings carry the date and time, with seconds, written on the video. The list is sorted by day, also with seconds.
- Notifications on the viewer's phone when something moves, without any account: Settings, "Alerts". Off by default. The phone keeps listening in the background, for which Android shows a small fixed notice. Tap one to open that camera live.
- Clips: choose several, or all, and save or delete them at once. Touch and hold one, or "Select".

## 0.8.0

Update both phones.

- Settings in the same order as Usus, Wavestr and Tansu: first what is Mimamori's own (cameras, alerts, recordings, people and permissions, web viewer), then General, Nostr, Updates, Privacy and About. Nothing has been removed.
- The viewer's main screen uses only icons, and the picture gets more room.
- Updates: a page of their own, with what is installed, "Look now" and the release notes. New installations ask once whether to tell you about new versions; if you already had updates on, they stay on. It looks once a day at most.
- Privacy: a list of everything the app connects to, and whether it is using it now.
- Language can be chosen by its name, or left to the phone.

## 0.7.1

- "Look now" button for updates, in "This phone". It works even with automatic updates turned off.

## 0.7.0

Update both phones.

- Web viewer: see your cameras from a browser, at oluengo.github.io/mimamori/live. Enter with the same Nostr account; the camera asks to approve each browser once. Off by default: turn it on in each camera's settings.

## 0.6.1

Update both phones.

- Low light: going from "Always" back to "Auto" had no effect; now it does. "Always" also gives a brighter picture.
- Low light on phones that kept their exposure short: the camera now lets them slow down, and if they still do not obey, uses their automatic exposure with more light.
- The settings say whether low light is working right now.
- Flash button on each camera when you see them all.
- The camera's home also says when Tailscale is connected.

## 0.6.0

Update both phones.

- Several cameras at once: all of them together or one by one, and their clips in one list.
- New menus: settings are an index, each part on its own page. The camera phone has a simpler home and can change its own settings.
- Light and dark themes, colors and language.
- Alerts: a private Nostr message when the camera records movement, every 5 minutes at most. Optional; enter with Amber or a bunker.
- Backup of links, people and settings on your own relays, encrypted for you and, if you want, also with a password. No videos and no private keys.
- Copy the settings of one camera to another.
- About: source code, and Bitcoin, Lightning and zaps for the project.

## 0.5.0

Update both phones. Alerts are still to come.

- Share the camera with other people and decide what each one can do: only see, keep watch and pause, low light and flashlight, clips, or full control. Change it or remove them at any time; the camera checks it and it counts at once.
- Viewers can have a name.
- Send the linking code to somebody else from the camera.

The viewers you already had keep full control.

## 0.4.0

Update both phones. Alerts are still to come.

- Low light: when it gets dark, the camera takes fewer pictures per second and gathers more light. Automatic, always or never.
- Turn the camera phone's light on and off from the viewer. It turns off by itself when nobody is watching.
- Fewer false recordings caused by the grain of dark pictures.
- Updates: the app looks for new versions in this repository, checks that they carry the same signature and installs them. The camera waits until it is neither recording nor being watched. You can turn it off.

## 0.3.0

Update both phones. Alerts are still to come.

- Keep watch or pause, from either phone. When something moves, the camera records a clip from 5 seconds before to 15 seconds after.
- Record by hand and save a capture of the live view.
- Clips: see, save and delete the camera's recordings from the viewer. They go straight from phone to phone.
- Settings from the viewer: resolution (480p, 720p or 1080p), sensitivity, the part of the picture that counts and the camera's name.
- Clips are kept in Movies/Mimamori on the camera, and deleted after 7 days or above 10 GB.

## 0.2.1

Update both phones.

- Fixed: the live view never connected through Tailscale, only stayed on "Connecting…".
- If the camera answers but its video does not arrive, the viewer now says so.

## 0.2.0

Live view. Update both phones. There are no recordings or alerts yet.

- Watch the camera live, straight from phone to phone, at 720p and 15 fps, without sound.
- The camera works with the screen off and is only used while somebody watches.
- Camera screen with its status, battery, temperature and Citrine relay.
- After a restart, the camera starts by itself if you allow it, or leaves a notification to tap.
- If Citrine's allow list blocks the camera, the app says so, explains the fix and gives the npub to paste.

## 0.1.0

First beta, to test linking. There is no live view, recording or alerts yet.

- Choose between Camera and Viewer mode.
- Link viewers to a camera by QR or pasted code, with a four-digit check and approval on the camera.
- Catalan, Spanish and English.
