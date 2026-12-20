# Changelog

## 1.0 (2026-12-20)

First version: TV receiver and phone remote over Wi-Fi.

Tested on an Android TV 14 emulator with both apps on the same device and a scripted client:
receiver starts its injector through local ADB (including the "Allow debugging" prompt and a refused prompt),
discovery, pairing with the on-screen code, wrong code refused, token reconnect (about 5 ms),
key presses (Home, Back, arrows), arrow overlay and fractional moves, click, long click, typing.

Not yet tested: a real TV box, a real phone, two-finger scroll and drag, power key.
