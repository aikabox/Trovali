# Trovali

**Trovali** is a peer-to-peer, serverless Android family and device locator. Paired devices communicate directly with each other over **Firebase Cloud Messaging (FCM HTTP v1)**—no custom backend, no third-party servers, and no external location database.

> **Language notice:** The app user interface is currently in **Italian**.

## Key Features

- **Serverless & Private:** Devices exchange encrypted/authenticated control messages directly through your own Firebase project and store data locally (Room + Android Keystore AES-GCM).
- **Minimal Battery Impact:** Completely push-driven—zero background polling or continuous GPS tracking. Location radios only wake up briefly when an authorized request is received.
- **Two-Stage Location & Live Tracking:** Delivers a fast initial fix followed by a high-accuracy GNSS/network fix, plus optional time-limited live tracking sessions and location history on OpenStreetMap.
- **Role-Based Pairing:** Pair devices via QR code or NFC (`Family` mesh group with automatic peer sync, or `Guest` 1-to-1 access) with per-device locate permissions, intrusion alerts, and network ban/removal.
- **Backup & Updates:** Encrypted `.aika` backup/restore of identity, credentials, and paired devices, plus peer-notified in-app APK updates from GitHub Releases.

## Requirements

- **Android:** Android 8.0 (API 26) or higher.
- **Firebase Project (JSON files):** Because Trovali runs without an external server, you need your own free Firebase project with **Firebase Cloud Messaging (HTTP v1)** enabled and two JSON files:
  1. **Android client config** (`google-services.json`) — optional to bundle at build time; can also be imported directly inside the app setup.
  2. **Firebase Admin SDK Service Account** (`*-firebase-adminsdk-*.json`) — imported in-app (or transferred via NFC / `.aika` backup) so devices can send FCM v1 wake-up messages to each other.
- **Device Permissions:** Precise & background location, notifications, and unrestricted battery optimization for reliable background responses.

## Building Signed Releases (GitHub Actions)

The included workflow (`.github/workflows/build-apk.yml`) builds and publishes signed release APKs when the following repository secrets are configured:

- `UPLOAD_KEYSTORE_BASE64` — Base64-encoded release keystore (alias `upload`)
- `STORE_PASSWORD` — Keystore password
- `KEY_PASSWORD` — Key password
- `GOOGLE_SERVICES_JSON` *(optional)* — Raw or Base64 `google-services.json` if you want it bundled at compile time
