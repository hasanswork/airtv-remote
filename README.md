# Air TV Remote

> **2026-12-21: replaced by [Air](https://github.com/hasanswork/air).**
> Air Receiver (TV) and Air (phone) do remote control *and* file sending in one pair of apps.
> Install Air Receiver on the TV in place of *Air TV Receiver* (it offers to remove the old
> app; the two cannot run side by side, they use the same ports). The phone remote in this
> repository keeps working against Air Receiver: pair once more with the code on the TV.

A phone remote for Android TV boxes that works over Wi-Fi, so there is no Bluetooth link to drop.

Two apps:

- **Air TV Receiver** (`tv/`) runs on the TV box. It starts with the TV and keeps running.
- **Air TV Remote** (`phone/`) runs on an Android phone.

The phone connects the moment the app is on screen (a few milliseconds on a home network) and a button pressed while it is still connecting is kept and sent, so the first press after unlocking the phone is not lost. The remote can also be used from the lock screen.

## What the remote does

- Arrow keys, OK (hold for a long press), Back, Home, Menu, volume, mute, play/pause, rewind, forward, power (hold).
- Touchpad with an on-screen arrow: slow movement is fine 1:1 control (fractions of a pixel are kept), quick swipes are accelerated, and the speed is adjustable. Tap to click, hold for a long click, two fingers to scroll, tap-then-drag to drag.
- Typing with the phone's own keyboard: every letter appears on the TV as you type.
- The phone's volume buttons change the TV volume.
- Finds the TV by itself on the same Wi-Fi; follows it if its address changes.

## Install

1. Install `AirTVReceiver.apk` on the TV box and open it once.
   - The TV needs **ADB / network debugging** turned on (Developer options). The receiver uses the TV's own ADB service, on the TV itself, to be allowed to press keys in other apps.
   - If a box asks "Allow USB debugging?", tick **Always allow** and choose **Allow**.
   - Wait for the green "Ready" line.
2. Install `AirTVRemote.apk` on the phone (same Wi-Fi) and open it.
3. The TV shows a 4-digit code once. Type it on the phone. Done.

## How it works

```
phone app ──TCP 47830──▶ receiver service ──loopback 47832──▶ injector (shell user) ──▶ Android input
          ◀─UDP 47831── discovery
```

A normal app may not send key or touch events to other apps; the `shell` user may. So the receiver connects to the TV's ADB service at `127.0.0.1:5555` and starts a small helper from its own APK with `app_process`. The helper listens on loopback only, takes one client, and requires a secret that only the receiver knows. The on-screen arrow is an overlay window drawn by the receiver; clicks are sent as touches at its tip.

Phones are paired once with a code shown on the TV and then identified by a random token. The link is plain TCP on the local network: use it on a network you trust.

### Phone → TV commands (one per line)

| Line | Meaning |
|---|---|
| `HELLO <name b64> <token or ->` | start; answered by `OK <tv id> <tv name b64> <ready>` or `PAIR` |
| `CODE <digits>` | pairing code; answered by `TOKEN <token>` then `OK …`, or `NO` |
| `K <keycode>` / `H <keycode>` | key press / long press |
| `M <dx> <dy>` | move the arrow (TV pixels, fractions allowed) |
| `C` / `L` | click / long click at the arrow |
| `TD` / `TU` | start / end a drag at the arrow |
| `S <dx> <dy>` | scroll at the arrow |
| `T <text b64>` | type text |
| `P` | keep-alive, answered by `P` |

## Limits

- Typing covers characters on a standard keyboard (Latin letters, digits, symbols).
- The receiver needs ADB debugging on the TV. Without it the phone connects but keys do not work, and the receiver says so.
- Audio is not part of this app: an app cannot change how the box sends sound to Bluetooth headphones.

## Build

JDK 17+ and the Android SDK (platform 35).

```
./gradlew :tv:assembleRelease :phone:assembleRelease
```

Release signing reads `keystore.properties` in the project root (not in the repository); without it the debug key is used.

MIT licence.
