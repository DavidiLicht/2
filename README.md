# NIGUN 🎵

A Hebrew RTL, offline-first Android music player for audio files already stored on the device.

## Current features
- Scans local audio using Android MediaStore.
- Search by song title or artist.
- Play, pause, previous and next.
- Favorites are saved between sessions.
- Refresh library.
- No Internet permission and no streaming/backend.

## Build
Requires JDK 17, Android SDK Platform 35 and Gradle 8.9.
Run: `gradle assembleDebug`

APK: `app/build/outputs/apk/debug/app-debug.apk`

This is an initial MVP. Background playback/notification controls, playlists, album artwork and advanced queue management are not implemented yet.
