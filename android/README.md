# YourOwn Live Android · Alpha 0.2
Native independent Android client. Root MIT license and attribution retained. Android 10+, HTTPS only, Kotlin / Media3, no server or root.

Current code: guest native resolvers for Bilibili, Huya, Douyu and Douyin; direct HTTPS HLS/FLV; line selection and fallback; favorites; landscape. Platform compatibility and device playback remain unverified. No login, danmaku, PiP, or split-screen yet. Douyu scripts execute in a bounded Rhino context without Java class access. Douyin signing is a Kotlin port of the upstream algorithm; SM3 vector and sandbox tests run in CI.

## Builds
JDK 17, Android SDK 35, Gradle 8.9. Run gradle -p android :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease.
CI uploads a debug APK and unsigned release after tests. Signed publishing is restricted to dustweb/yourown-live main, uses ANDROID_SINGING_BUNDLE (JSON containing keystore, password, alias) and verifies the pinned certificate. Never commit or print the bundle. Back up the bundle privately. Debug APKs do not use the release identity; uninstall debug before switching if necessary. Every new release must increment versionCode and versionName. Alpha versions are prereleases and not Latest; stable releases use Latest.

## Upstream
Sync upstream reference mirrors Gyf0402/yourown-live main into upstream-main daily and reports changed core files. It never runs upstream code or merges it automatically into signed Android main. Review and port upstream changes before releasing.

## In-app updates
The check-update button queries only dustweb/yourown-live Android release tags and matching APK assets. Preview builds include prereleases; stable builds exclude them. Updates open this fork's release page for installation. No upstream desktop assets are offered.

## 0.3 development
Mobile share intent, platform-owned short-link redirects, explicit picture-in-picture playback and share-room action. Short links that do not resolve to a supported live room fail with an explanation. PiP requires Android system support and user permission. No signed release from android-dev.

## 0.4 development
Read-only guest Bilibili/Douyu/Huya chat with bounded decoding, heartbeat, reconnect and eight-message mobile chat panel. Douyin chat is not supported yet. Manual favorites status refresh supports four platforms, unknown is distinct from offline. Chat is stopped on background/room exit; PiP continues the video. Protocol and real-device verification pending.

## 1.0.0-rc01 candidate
Independent mobile milestone; not declared stable before device verification. In addition to 0.4: favorite alias/group/pin/search/live filter, JSON backup and merge with legacy migration, cumulative actual-playing statistics, double-tap landscape and vertical brightness/player-volume gestures, bounded playback timeout and re-resolution, Bilibili guest quality fallback. Update checks still target dustweb/yourown-live only. Three-provider read-only chat is experimental; Douyin chat, global provider search, account login, true background-audio service and HEVC-FLV remain outside this candidate. CI unit tests cannot replace live-platform/device verification.
Release job now fails explicitly if the repository signing secret is unavailable. Never publish an unsigned APK as a release. Do not replace the signing identity.

## 1.0.0-rc02 development
Native discover/search adapter for four public live-room listing endpoints with bounded pagination, separate errors and official web fallback; room search is guest-only and service-dependent, not verified against current live responses. Scrolling chat overlay, persisted literal keyword blocking, size/opacity/area controls. Experimental H.265 HLS only for supported hardware on Bilibili/Douyin; enhanced HEVC-FLV is not claimed. Endpoint schemas independently implemented from public API examples; no GPL source code is copied.

RC02: explicit foreground audio-only service, media-session notification pause/stop and screen-off playback (muxed streams may still transfer video data); user-triggered in-app APK download with bounded size, release checksum, package, version and pinned certificate checks, followed by system installer consent. Not yet device tested.

RC02 additional: experimental Douyin guest WebSocket and bounded Protobuf/gzip decoding with ack/heartbeat, official SDK runs in an isolated blank WebView with network/file access disabled and no Java bridge; current SDK/live service compatibility must be tested. Dual-room playback with manual line selection and one audible source. Four-platform official WebView browsing/login; optional Bilibili/Douyu first-party API cookie use only, no native Huya/Douyin authenticated playback or sending chat. No credentials exported. User must confirm any official page login and Android install consent.

## Xiaohongshu (upstream v0.1.17)
Adds a fifth live platform: Xiaohongshu official SSR data parser (no remote JS evaluation), H.264 FLV/HLS primary and backup lines, official confirmed-live FLV fallback probe, bounded response/redirect handling, room status and replay distinction, xhslink short links, room ID, official web plaza/login, favorites, audio/PiP/dual-room integration via the shared player. Full signed share URLs remain only in bounded process memory; backups contain room IDs and public host identifiers, not tokens. When a newly opened live room is verified to belong to exactly one already-favorited Xiaohongshu host, that favorite follows the new room ID while preserving its alias/group/pin. No automatic discovery of a host's next room, native Xiaohongshu search/recommend API, native chat or special voice-stage layout is claimed. Official live plaza is the fallback. Live-service compatibility requires device validation.

## RC03 development
Opt-in per-favorite live notifications using a persisted Android JobScheduler job (30-minute requested period, system may defer; six rooms per rotating batch, no immediate/live guarantees). Initial observation establishes a baseline; failed/unknown status never creates a false offline transition. Notification permission and global opt-in are required. Xiaohongshu's next-session ID still requires a newly opened verified link. Adds manually selected audio-stage/voice mode with video track disabled and a return-to-video control; no automatic placeholder detector or voice participant roster. True bandwidth savings depend on whether the provider offers separate audio. Both additions need real-device testing.

## RC04 development
Optional live-only HEVC-FLV extractor: legacy video codec 12 and single-track enhanced hvc1/hev1 video tags, hvcC, signed composition timestamps, Annex B NAL conversion, AAC/MP3, bounded parsing. Uses MediaCodec hardware decoding. Enabled only by explicit H.265 FLV preference and hardware capability; Bilibili/Douyin eligible stream selection, direct .flv, shared video/audio/dual-player factory. Ordinary AVC/HLS retain Media3 path. Enhanced multi-track, AV1, Opus and DRM are not supported by this extractor. Protocol fixtures are unit tests, real stream/device validation remains required.

RC04 additional: five-platform local login-cookie indicators (not server verification) and opt-in first-party request cookie reuse with exact HTTPS host/path scope, Bilibili Brotli and UID-aware auth, stable-duration WebSocket retry and ping, Douyin allowlisted official SDK discovery/fallback in isolated WebView. HEVC failure switches to AVC on re-resolution; decoder fallback, bounded playback buffer, compact mobile controls and non-secret diagnostics. Xiaohongshu three-sample dark-frame heuristic can suggest or optionally switch to audio mode; a dark scene may be misclassified and can be restored manually. Official-page tools allow user-triggered extraction/filtering of visible room links, chat-area text snapshots, and navigation to the actual official multi-mic stage. These do not implement private native Xiaohongshu chat, global search or participant protocols. All network/real-device behaviors remain to be verified.
