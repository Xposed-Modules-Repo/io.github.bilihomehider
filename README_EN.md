# Bili Home Hider

[简体中文](README.md) | **English**

An LSPosed / Xposed self-discipline module for Bilibili (`tv.danmaku.bili`). Blocks passive home feeds to stop endless scrolling, while keeping active search, video playback with danmaku, dynamics, messages, collections, and your profile unaffected.

<p align="center">
  <img src="docs/screenshots/shield-en.png" width="240" alt="Daylight paper-white shield" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/shield-dark-en.png" width="240" alt="AMOLED pure-black shield" />
</p>

## Features

- **Adaptive Shield, Search Cleanup & Mute**: Locally shields Live, Recommended, Hot, Anime, Film, and Event home tabs matching Bilibili light/dark themes (or forced AMOLED black), clears trending and creator-update prompts in search bars by default, and mutes home previews while restoring audio immediately in video details.
- **Timed Breaks / Permanent Block**: Default 15 min break (30 min custom cap) + 2h cooldown with one-tap early lock, or enable Permanent Block Mode to remove break access completely.
- **Optional Limits**: Daily quota cap, scheduled curfew, and bottom-bar cleanup (hide Mall / `+` Publish / Dynamics, all off by default while always keeping Home and Me).
- **Native Experience**: Material 3 UI, EN/ZH switching, and instant live hot-sync with zero restarts.

## Usage

1. Download and install the APK from [Releases](../../releases).
2. Enable the module in LSPosed and select **Bilibili** only.
3. Force-stop and relaunch Bilibili.

## Build

Requires JDK 17+ and Android SDK (API 35):

```bash
./gradlew testDebugUnitTest assembleDebug
```

## Notes & License

- Supports Android 8.1 to 17 and LSPosed v1.9 to v2.x; verified on Bilibili `9.21.0`.
- Unofficial third-party project unaffiliated with Bilibili. Zero network access or telemetry; for personal digital wellbeing only.
- Licensed under [GPL-3.0](LICENSE).
