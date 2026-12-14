# NFC Sweep

Android app (Samsung / any NFC phone, Android 5.0+) that holds the NFC reader open and alarms the moment any 13.56 MHz NFC chip answers. Built for security sweeps of surfaces and objects.

**Download:** [releases/NFC-Sweep-1.0.apk](releases/NFC-Sweep-1.0.apk) (SHA-256 in `releases/NFC-Sweep-1.0.apk.sha256`; signer cert SHA-256 `b94f8fe37ff6ac10878fe396fd6bb49bb738bed726904f7726836e23b1a90161`).

## Use
1. Tap **Start sweep**. The screen stays on and shows green **CLEAR**.
2. Move the *back* of the phone slowly, ~1–2 cm from each surface.
3. Detection: red **CHIP DETECTED**, plus vibration and an alarm. The log records UID, chip type (NTAG / MIFARE / ISO-DEP), and any NDEF payload (e.g. a URL).
4. **Export** shares the full timestamped report as text.

## Limits
- Range is about 1–4 cm. It clears only the surfaces you actually pass over.
- It does not detect 125 kHz RFID, UHF RFID, Bluetooth trackers, or passive bugs.
- Your own cards and NFC phone cases trigger it, so keep them away while sweeping.
- Read-only: it never writes to a chip. While open, reader mode stops other apps from acting on a tag.

## Build
`./build.sh` (no Gradle). The signing keystore is kept out of the repo.

Hue & Logic Creative Labs LLC
