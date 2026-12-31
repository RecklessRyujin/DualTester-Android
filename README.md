# DualTester Android

Native Android controller tester for Sony DualSense and DualSense Edge. The app is written in Java and uses Android's USB Host and gamepad input APIs.

## Features

- Live USB HID input for buttons, D-pad, analog sticks, and analog triggers.
- Bluetooth gamepad input through Android's standard input framework.
- Separate overview, analog-stick, button-tester, diagnostics, and settings screens.
- Stick position samples, average positions, and resting-offset display.
- USB raw input report preview.
- USB HID feature-report requests for firmware and controller-reported usage counters.
- Explicit, user-initiated USB permission request with automatic connection after approval.
- USB detach and Bluetooth input-device removal handling.

## Bluetooth limitations

Bluetooth support depends on the input events exposed by the Android device and controller firmware. The app can show the buttons, D-pad, sticks, and triggers that Android reports. The generic Android gamepad API does not expose raw DualSense Bluetooth HID reports, controller lifetime feature reports, touch contact coordinates, gyro telemetry, adaptive-trigger output, or haptic output.

A control that Android does not report cannot be tested by this app through the generic Bluetooth input path. USB is required for the raw HID report and firmware/lifetime diagnostics currently implemented.

## USB testing

Connect a DualSense (VID `054c`, PID `0ce6`) or DualSense Edge (PID `0df2`) using a USB-C data cable. Open the app and tap **Connect via USB**. Approve Android's USB access prompt; the app should open the controller automatically.

DualSense exposes audio interfaces as part of its composite USB device. Android may show a system USB audio/privacy warning even though this app does not request `RECORD_AUDIO` or record microphone audio.

## Build

Requires JDK 17 and Gradle 8.9:

```bash
gradle assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

The GitHub Actions workflow builds the debug APK on pushes to `main`, `master`, and `feature/native-diagnostics`, and on manual dispatch.
