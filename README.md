# SongGrab

Personal Android app for Ace, private use only. Any audio: songs, Quran recitations, lectures, podcast episodes. Search YouTube by name or paste a link, pick a result, download the m4a audio named "<title> - <uploader>.m4a" to Downloads/songgrab/ by default, with a folder picker to choose any other folder (remembered).

- Kotlin + Jetpack Compose (Material3), NewPipe Extractor v0.27.1 via JitPack
- Every push to main builds a signed debug APK on GitHub Actions and publishes `songgrab-<7charsha>.apk` to the `latest` release
- Fixed signing key `songgrab.p12` is committed so updates install over the top
