# DualTester Android

A native Android USB-host port of [DualTester](https://github.com/ultradense/dualtester), focused on wired Sony DualSense and DualSense Edge controllers.

## Connection

- USB only. Connect the controller to an Android device using a USB-C data cable or a compatible USB-C OTG adapter.
- Android USB host permission is requested when the controller is connected.
- Bluetooth pairing and Android's generic Bluetooth gamepad input path are intentionally not included.
- The app does not request microphone recording permission and does not record audio.

## Current Android port

- Live USB HID report decoding for sticks, triggers, face buttons, D-pad, shoulders, system controls, Fn and Edge rear buttons, with a live controller diagram.
- Touchpad contact IDs and coordinates.
- Gyroscope and accelerometer telemetry, with factory calibration when the calibration feature report is available.
- Battery percentage/state and headset-jack telemetry when the full USB input report provides them.
- Raw USB HID input report viewer.
- Controller firmware, factory/module details, battery sensor readings and lifetime usage feature-report reader, including button and stick-use counters when firmware exposes them.
- USB HID output controls for light bar RGB, steady/breathe/blink/rainbow effects, player LED patterns and brightness, mute LED/microphone state, and adaptive-trigger reset.
- Analog stick center calibration, measured resting-noise analysis, adjustable radial software deadzone, full-range calibration and saved per-device settings. The calibrated deadzone is visualized on the live stick plots.
- Live controller overview, USB report-rate/loss/jitter monitoring, session button counters and usage heatmap.
- Copy or export a JSON controller report with current input, calibration, counters and controller diagnostics.

## Compatibility notes

The app supports Sony USB vendor ID 054C and DualSense product IDs 0CE6 (DualSense) and 0DF2 (DualSense Edge). Stick calibration changes the values displayed by this app only; it does not rewrite the DualSense's internal hardware deadzone or change stick behavior in other games. Some diagnostics and output features are firmware-dependent. Android USB host implementations and USB-C adapters can also differ; a command being accepted by the USB endpoint does not guarantee every firmware exposes the corresponding feature.

The port uses native Android Java and the public USB Host API. It does not use WebHID or a browser wrapper.

## Build

The GitHub Actions workflow builds the debug APK:

- Open the repository's Actions tab.
- Select Build DualTester Android APK.
- Download the DualTester-Android-debug-apk artifact from a successful run.

## Upstream

Original project and protocol reference: https://github.com/ultradense/dualtester

This Android port is maintained separately and does not modify the upstream repository.
