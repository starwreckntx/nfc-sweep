# NFC Sweep

Android app (Samsung / any NFC phone, Android 5.0+) that holds the NFC reader open and alarms the moment any 13.56 MHz NFC chip answers. Built for security sweeps of surfaces and objects.

**Download (latest):** [releases/NFC-Sweep-1.1.apk](releases/NFC-Sweep-1.1.apk). SHA-256 in `releases/NFC-Sweep-1.1.apk.sha256`; signer cert SHA-256 `b94f8fe37ff6ac10878fe396fd6bb49bb738bed726904f7726836e23b1a90161`. v1.1 installs over v1.0.

## Use
1. Tap **Start sweep**. The screen stays on and shows green **CLEAR**.
2. Move the *back* of the phone slowly, ~1–2 cm from each surface.
3. Detection: red **CHIP DETECTED**, plus vibration and an alarm. The log records UID, chip type (NTAG / MIFARE / ISO-DEP), and any NDEF payload (e.g. a URL).
4. **Export** shares the full timestamped report as text.

## v1.1: Bluetooth sweep
- Lists every Bluetooth LE device in range, with trackers sorted to the top.
- Recognizes Apple Find My (AirTag, separated mode), Samsung SmartTag, Tile, Google Find Hub, and DULT unwanted-tracking beacons.
- Alarms on each new tracker. Escalates to **TRACKER STAYING WITH YOU** if a tracker stays in range 10+ minutes.
- Hot/cold finder: tap the list to lock onto a device. The beep speeds up as you get closer.

## v1.1: Cell watch
Watches *this phone's own* cell link for signs of a fake tower (IMSI catcher):
- A forced drop to 2G (red alarm), or a drop from 4G/5G to 3G.
- A serving cell that reports no neighbor cells.
- A change in the location or tracking area code.
- Signal jumping 25+ dB within seconds.

It can't hear other devices' 2G/3G transmissions. Android doesn't give apps access to raw radio data.

## Limits
- Range is about 1–4 cm. It clears only the surfaces you actually pass over.
- NFC does not detect 125 kHz RFID, UHF RFID, or passive bugs.
- GPS-only trackers give off no signal a phone can detect, unless they also broadcast over Bluetooth (the Bluetooth sweep covers those).
- Permissions: NFC, Bluetooth, Location (required by Android for Bluetooth and cell scans), Phone state. There is no Internet permission, so nothing leaves the phone.
- Your own cards and NFC phone cases trigger it, so keep them away while sweeping.
- Read-only: it never writes to a chip. While open, reader mode stops other apps from acting on a tag.

## Build
`./build.sh` (no Gradle). The signing keystore is kept out of the repo.

Hue & Logic Creative Labs LLC
