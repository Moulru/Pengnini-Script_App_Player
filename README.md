# Pengnini · Script App Player
<img width="1021" height="456" alt="image" src="https://github.com/user-attachments/assets/7641cd28-c63b-4295-b824-c5f21e26cd66" />

An Android-only video, comic and audio library app with script playback support.

---

## 📥 Download

### ▶ https://github.com/Moulru/Pengnini-Script_App_Player/releases

**Installation**
1. Download the APK from the link above
2. Android Settings → Security → Allow "Install from unknown sources"
3. Open the downloaded file to install

---

### Video Player
- AndroidX Media3 (ExoPlayer) — `mp4` / `mkv` / `webm`
- Aspect ratio: Fit (default) / Fill / Stretch / 16:9 / 4:3
- Playback speed control (script speed syncs to playback speed)
- Force landscape / portrait orientation toggle
- Pinch-to-zoom video scale, 50% – 400%
- Region-based gestures
  - Left 40% vertical swipe → brightness
  - Right 40% vertical swipe → volume
  - Double-tap left / right → seek N seconds (5 / 10 / 20 / 30 sec, configurable)
- Mute toggle + volume slider
- Auto subtitle matching (`.srt` / `.ass` / `.vtt` / `.ssa`) + CC on/off
- Quick previous / next video navigation
- Video loop, and A-B section repeat
- Resume where you left off, or always start from the beginning
- **Mini player** — keep playing in a small draggable window while browsing or reading,
  or hide it down to a single button

### Comics
- Image folders and `zip` / `cbz` archives, read without extracting
- Page turning (left to right / right to left) or vertical scroll
- Pinch and double-tap zoom, volume-key paging
- Optional online source with search, tag autocomplete, favorite and hidden filters (can be turned off)

### Audio
- Tracks grouped by work folder, with cover art
- Per-track scripts, synced lyrics (`.lrc` / `.srt` / `.vtt`), sleep timer

### Library
- Folder registration via Storage Access Framework (SAF) — one registration finds videos, comics and audio
- **SMB 2/3 network shares** — scan and stream without downloading
- **Folders tab** — one entry per folder that actually holds videos, so registering a
  parent folder splits into its subfolders automatically
- Grid / list view toggle
- Tags, ratings, favorites, custom titles (display name only, files are never renamed)
- Search + filters (script presence · folder · tags · rating · favorites)
- Sort (date added · title · duration · rating · resolution · file size), ascending or descending

### Lab (experimental)
- Sharpening filter with four shaders (CAS · RCAS · LumaSharpen · unsharp mask) and three strengths
- Intensity heatmap above the seek bar

### Security / Misc
- Optional **3×3 pattern lock** on app launch
- Background playback (Foreground Service)
- Tablet layout — side menu in landscape, bottom menu in portrait and on phones
- Automatic device connection at launch (can be turned off)
- Dark theme only
- Korean / English

---

## 📋 Requirements

- Android 8.0 (API 26) or higher, tested up to Android 15
- Storage access permission (SAF)
- Internet connection — only for device sync and the optional online comics. Local playback works offline

---

## 🔒 Privacy

- Device pairing information is encrypted via `EncryptedSharedPreferences`
- Lock pattern is also encrypted via `EncryptedSharedPreferences`
- Video and script files stay entirely on-device; the library index never leaves the app
- Online comics connect to the internet only when used, and can be turned off in settings
- When syncing a script, it is temporarily hosted on the device service (for device download)
- **Viewing history, statistics, and analytics are never stored or transmitted**

## 🙏 Acknowledgments

This app is built on top of these open-source libraries (all under Apache 2.0):

- AndroidX — Jetpack Compose, Media3 (ExoPlayer), Room, Lifecycle, Navigation, DataStore, Security Crypto
- Square — Retrofit, OkHttp
- Coil-kt — Coil
- Hierynomus — SMBJ
- JetBrains — Kotlin, Kotlinx Coroutines, Kotlinx Serialization
