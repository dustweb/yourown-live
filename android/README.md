# YourOwn Live Android · Alpha
Independent native Android port; original desktop source is untouched. Adapted algorithms retain the root MIT license.
- Kotlin native Views / Media3. Android 10+, HTTPS only, no root, no extra server.
- Alpha source supports Bilibili/Huya guest H.264 stream extraction, HTTPS direct HLS/FLV, manual line selection, fallback on playback errors, favorites and landscape mode. Live service and device compatibility are unverified.
- Douyu/Douyin currently recognize room links and offer explicit official-browser fallback only. Native extraction, authentication, danmaku, HEVC-FLV, short-link expansion, status polling and split-screen remain unimplemented.
- Build: JDK 17, Android SDK 35, Gradle 8.9: gradle -p android :app:testDebugUnitTest :app:assembleDebug.
- CI uploads a debug artifact, not a stable signed release; debug signing may differ between runners. Set up fixed signing secrets before formal updates. Do not commit keys.
- Review desktop upstream changes separately; never blindly merge resolver changes.
