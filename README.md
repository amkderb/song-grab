# Sonar

Personal Android app for Ace, private use only. Any audio: songs, Quran recitations, lectures, podcast episodes. Search YouTube by name or paste a YouTube link (single video, playlist or channel; 20 text-only results), or paste a Spotify link (it looks the track up on YouTube with a note, since Spotify audio is DRM-protected and not downloaded). Multi-select results and download them in one go; the queue runs one at a time with progress, pause, resume and cancel; picks the audio stream closest to 128 kbps; saves as "<title> - <uploader>.<ext>" to Downloads/songgrab/ by default or any folder picked in Settings (remembered); plays saved files in the app; keeps download history (title, path, date, size). Settings: theme dark/light/follow phone, accent colour, serif/sans font, bold text, high contrast, Wi-Fi only, save folder.

- Kotlin + Jetpack Compose (Material3), NewPipe Extractor v0.27.1 via JitPack
- Every push to main builds a signed debug APK on GitHub Actions and publishes `songgrab-<7charsha>.apk` to the `latest` release
- Fixed signing key `songgrab.p12` is committed so updates install over the top
