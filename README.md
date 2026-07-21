# UPIPOS - Android Merchant POS with 100% Embedded WhatsApp Gateway

UPIPOS is a single-unit, offline-first Android Point-of-Sale (POS) and merchant connectivity application with an **embedded Node.js Baileys engine (`libnode.so`)** running directly on the phone processor. 

It allows merchants to generate UPI payment QR codes, manage transactions, share hotspot connectivity, and run a **full local WhatsApp Web Gateway** directly inside the Android APK with **ZERO external PC, Termux, or third-party servers required**.

---

## 🌟 Key Features

- **📱 100% Standalone APK**: Node.js v18 runtime (`libnode.so`) and `@whiskeysockets/baileys` gateway are bundled natively inside the Android APK package.
- **💬 Local WhatsApp Web Gateway**: Runs locally on `http://127.0.0.1:4445`. Generates authentic WhatsApp pairing QR codes directly on your phone screen.
- **🔄 Session Management**: Pair, disconnect, and reset WhatsApp web sessions on device.
- **⚡ Process Isolation**: Node.js engine executes inside an isolated Android background process (`android:process=":node"`), preventing UI crashes and maintaining 60fps Compose UI performance.
- **🛡️ Embedded Polyfills**: Includes native `TextDecoder` (ICU-free) and `globalThis.crypto` (WebCrypto SubtleCrypto) polyfills for Android ARM64 hardware compatibility.
- **📊 Real-time Diagnostics**: On-device log viewer and console output capturing (`node_console.log`).
- **🌐 Hotspot & Connectivity Manager**: Integrated WiFi hotspot sharing and VPN proxy features for local merchant terminals.

---

## 🏗️ Tech Stack & Architecture

- **UI Framework**: Android Jetpack Compose (Kotlin)
- **Native Engine**: C++ JNI (`native-lib.cpp`) + `libnode.so` (Node.js v18 ARM64) + `libc++_shared.so`
- **WhatsApp Gateway**: `@whiskeysockets/baileys` compiled into CommonJS bundle (`server.cjs` + `runner.cjs`)
- **Build System**: Gradle 8.x + CMake 3.22+ + Android NDK

---

## 🚀 Building from Source

### Prerequisites
1. Android Studio Jellyfish / Ladybug or command-line SDK tools.
2. JDK 17 (`JAVA_HOME` set).
3. Android NDK (version `26.x` or `28.x`).

### Build Command
To build the standalone debug APK:

```bash
./gradlew assembleDebug
```

The compiled APK will be generated at:
`app/build/outputs/apk/debug/app-debug.apk`

---

## 📱 Usage Guide

1. **Install APK**: Download and install `app-debug.apk` on your Android device.
2. **Open WhatsApp Gateway**: Navigate to the **Local WhatsApp Gateway** screen.
3. **Scan QR Code**: The embedded Node.js engine initializes automatically, starts the local server on `http://127.0.0.1:4445`, and displays the live WhatsApp Web pair QR code.
4. **Pair Device**: Open WhatsApp on your primary phone > **Linked Devices** > **Link a Device** and scan the QR code displayed on the POS app screen.
5. **Send Messages**: Use the built-in testing form or local HTTP POST API to send WhatsApp messages directly from the POS terminal!

---

## 📜 License

MIT License. Built for merchants and open-source POS innovation.
