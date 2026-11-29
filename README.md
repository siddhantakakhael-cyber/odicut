# OdiCut

OdiCut is an **early-stage Android video editor**, not yet the CapCut-level product described in the attached specification. It provides a working foundation rather than pretending that unimplemented features exist.

## Current features

- Import device videos with Android's Storage Access Framework (persistent read access), keeping the originals untouched.
- A saved, single-track ordered clip timeline with selection, duplicate, delete, reorder, undo/redo (undo history is session-only), source-time numeric trim, and split at the selected clip's preview playhead.
- Add one user-provided background audio file via More → Background music. It starts at timeline zero, plays once, and is mixed with clip audio on export; it does not play in the selected-clip preview. The track is truncated to the estimated video duration and can be removed or adjusted in volume. Shorter music is not looped. Only use audio you have rights to. Mixing and device codec limitations can cause export failures; mono/stereo input is recommended.
- Per-clip volume (0–100%) and mute, applied in selected-clip preview and export. Muting preserves the track as silence; source files remain unchanged. Media3 channel mixing requires 16-bit PCM and supports 1–8 channels in this app; unsupported formats may fail export.
- Per-clip constant speed presets (0.5×, 1×, 1.5× and 2×); the video and audio are sped together and audio pitch changes with speed. Times in the preview and trim controls are source times; the displayed clip duration is an estimate of export duration.
- Media3 preview plays the ordered trimmed clips in sequence, with each clip’s speed and volume, seek and playback controls, and a thumbnail of the selected clip where the device can extract one. The main editor uses a fixed screen; clips are selected with previous/next buttons and editing controls open dialogs rather than scrolling the page. The preview does not mix background music or show look/text/subtitle adjustments; those are applied only to export. Playlist changes pause and rebuild the preview.
- Export the ordered sequence to an MP4 using Media3 Transformer, with global rotation, horizontal/vertical flip, brightness, static text overlay, and optional 16:9, 9:16 or square export canvas (fit with black bars). Android asks where to save the output. Render happens while the app remains open; it is not a background job.

Exports depend on the input codecs, available device decoders/encoders, memory, and Android Media3 composition limitations. Some combinations of files (for example different audio/video track layouts) may fail. Error messages are shown; failed exports may leave an empty or partially written destination. There is no promise of lossless rendering. Choose a new file as your export destination; exact matching source URIs are rejected, although providers may expose the same file under different URIs. Test exports on the intended device and keep backups of important material.

## Build / APK

Open in Android Studio (JDK 17, Android SDK 35), or run `./gradlew testDebugUnitTest assembleDebug`. The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions also builds it and uploads `OdiCut-debug-apk` as an artifact. A debug APK is for testing; a production release needs your own signing key and release verification. Minimum Android version is 8.0 (API 26).

## Processing choice

This prototype uses AndroidX Media3 1.5.1 Transformer and device MediaCodec (Apache 2.0), a maintained alternative for the implemented local edits. It does not bundle FFmpegKit (retired) or FFmpeg native binaries; there are no packaged ABI-specific libraries from FFmpeg. Actual hardware codec availability varies by device and codec licenses may apply. Update Media3 with compatibility and device regression testing. Media3 alone does not provide the full rendering/AI feature set requested.

## Not implemented

Multi-track compositing, live multi-track composition/effect preview, transitions, keyframes, speed ramps/reverse/stabilization, advanced audio, subtitle generation/editing, AI, templates, cloud project library, WorkManager exports, Room/DataStore, MCP server and Python client are **not implemented**. No network server, AI service, or arbitrary command execution is exposed. These require substantial additional engineering, security review, licensing evaluation and real-device testing before a production claim is appropriate.

## Subtitles and snapshots

- **More → SRT subtitles** imports UTF-8 SRT (up to 256 KiB / 500 non-overlapping cues, 160 characters per cue). Cues are burned into the export at their timeline times, not shown in the selected-clip preview. It is not speech recognition or editable multi-track captions. Formatting tags are treated as plain text.
- **More → Color adjustments** applies global contrast and saturation during export. These are not visible in the preview.
- **Projects** can save, open and delete up to 30 named local snapshots. The active project autosaves; snapshots are point-in-time copies, not automatically updated. They retain references to the original files, not copies: removing or revoking access to a source may prevent later editing/export. App uninstall deletes the snapshots. Undo history remains session-only.
