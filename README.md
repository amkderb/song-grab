# Sonar (com.ace.songgrab)

Personal Android downloader for any audio: songs, Quran recitations, lectures, podcasts, plus video. Kotlin + Jetpack Compose, NewPipe Extractor for YouTube / SoundCloud / MediaCCC / Bandcamp.

Personal use only. Spotify links only read the track name and find it elsewhere; Spotify audio is never downloaded.

## Features

- Search with recent-search suggestions, paste-link button, filter chips (Songs, Videos, Playlists, Long mixes) and an Artist-only filter
- Sources: YouTube (built in, NewPipe), SoundCloud (public api search and stream), MediaCCC, Bandcamp, plus add-ons PeerTube (your own server address), Internet Archive, Jamendo (public search page, client id optional), Audius, Dailymotion, ccMixter, Free Music Archive, Pixabay Music and Vimeo
- 2.9: synced lyrics auto-align to the track length (LRCLIB offset, or the gap a pre-song instrumental intro leaves), a manual lyric offset (+/- 0.5s, saved per track) in the Now Playing lyrics panel, plain lyrics no longer faked as synced, and seek fixes: tapping or dragging to 0 (or anywhere) sticks instead of snapping back, and the old resume point is cleared
- 2.3: share a link straight into Sonar from any app's share sheet; Add-ons gets a Test all sources button and a Test button per source that shows result count, time and the real error; search results show each source's result count (tap a chip to filter to one source) and a Searching N sources line; pasted links that fail now say which source failed and why; SoundCloud playlists load every track; Vimeo links keep their unlisted hash and any vimeo.com/player link works; file name templates in Settings ({title} {artist} {source} {duration} {date}); player errors read in plain words
- 2.2 adds six more legal sources (Audius, Dailymotion, ccMixter, Free Music Archive, Pixabay Music, Vimeo), rewrites SoundCloud on its public api so tracks resolve without NewPipe, lets Jamendo work without a client id via its public search page, and auto-enables the new sources once on upgrade
- Links from all added sources work when pasted (SoundCloud tracks, Audius, Dailymotion, Vimeo, Free Music Archive, Pixabay, Jamendo tracks)
- Streaming preview with progress, live level meter (needs mic permission), speed 0.5x-2x, 4 EQ presets, volume boost, mono switch, sleep timer, auto-play-next, lyrics lookup (lyrics.ovh)
- Audio downloads as 128 kbps mp3 with title/artist/cover tags, video as muxed mp4 up to 720p, HLS support, resume after pause/restart
- Rename before saving, clip start/end (trim), batch rename of queued items, duplicate warning, one-tap video-to-mp3 after saving
- Auto subfolders by source or artist, custom save folder, Wi-Fi-only queue (waits for Wi-Fi, pauses on mobile data)
- Library tab (offline playback, sort newest / largest / by source, last 50 previews), Favorites tab (grabbed twice or more), history of saved files
- Stats & storage screen with clear cache / clear history, Debug screen (version, build sha, prefs, last error, crash report), About screen
- Crash handler (CrashApp writes filesDir/crash.txt, crash screen with Copy / Share / Continue), animated sonar splash, home screen widget with a search bar
- Dark serif bold high-contrast look, accent colour wheel, compact list mode

## Not included

- Song ID from the mic (Shazam-style): every audio-fingerprint API needs an account key, so it is skipped rather than faked.
- Spotify audio: DRM-protected, never downloaded; a Spotify link only reads the track name and searches elsewhere.
- SoundCloud playlists work by pasting a set link (Download all), not as a separate add-on.

## Build

GitHub Actions builds a signed debug APK on every push to `main` and publishes `songgrab.apk` and `songgrab-<7charsha>.apk` to the latest release.
