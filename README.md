# DualTester Android

Native Android USB Host starter port of ultradense/dualtester. Java, no Kotlin.

## Build

Requires JDK 17 and Gradle 8.9:

```bash
gradle assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

## USB testing

Connect a Sony DualSense (VID `054c`, PID `0ce6`) or DualSense Edge (PID `0df2`) using a USB-C data cable. Open the app, tap Connect Controller, and grant Android USB access.

This initial port implements live USB HID input reports: buttons, sticks, triggers, raw input bytes, and raw stick-center offsets. It does not yet implement the original browser app's feature-report diagnostics, lifetime usage memory, firmware details, or controller lighting output. USB host behavior and report parsing should be validated on physical hardware.
