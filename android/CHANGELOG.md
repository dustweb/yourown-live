# Android 开发变更记录

以下历史段落保留当时的开发状态，旧版本的限制不代表当前版本。

## 1.3.8 candidate

见 [1.3.8 说明](RELEASE_NOTES_1.3.8.md)。合并播放稳定性改进，不单独发布 1.3.7。

## 1.3.6

宽屏双路观看支持点击副屏交换主副画面，保留播放器、线路和静音状态。

## 1.3.5 candidate

选择性参考上游 v0.1.19 / v0.1.20 及 b95316d：宽屏弹幕速度上限、字体适配和缩放安全重排；新增B站、斗鱼、虎牙醒目留言接收端解析与本场有界内存记录（B站删除事件、斗鱼多层 STT、虎牙直推和 V2 批量消息），不新增发言、打赏或登录发送接口。继续保留 1.3.4 搜索优化、固定签名及六项已发布基线的覆盖升级门禁。

## 1.3.4 candidate

维护：上游定时任务改为只读差异报告，排除桌面工作流同步，无需提升权限；安卓业务代码与已通过的候选版本一致，发布仍须通过新提交的完整验收。

搜索与发现专项：独立 12 秒请求客户端与总体 50 秒任务预算、B站直播间/主播两类搜索、抖音访客预热与授权网页凭据范围内复用、嵌套搜索结果及验证状态解析；官方网页桌面 UA、SPA 直播间识别、返回后针对单平台恢复搜索；失败入口前置、数字房间号直达与本地开播筛选。B站/抖音分区从平台返回的目录动态解析 ID，精确匹配后走分区接口，不执行网页脚本；没有映射才回退关键词。新增正式 1.3.3 覆盖升级门禁。

## 1.3.3 candidate

选择性吸收上游 v0.1.17 的小红书场次状态、短链客户端跳转、画质/线路排序与登录态识别；检查中结束场次缓存 6 小时，手动拉流强制刷新，未知状态不长缓存，带签名页面变化及登录切换使旧结果失效。保留既有语音房及收藏主播续接逻辑，不合并桌面、投屏或打包代码。新增正式 1.3.2 覆盖升级门禁。

## 1.3.2 candidate

封面内存压力响应及异步淡入；开播提醒夜间免打扰与非计费网络；更新残留安全清理、待安装包复核和外部下载入口；默认关闭播放技术浮层与结构化脱敏诊断；拆分更新、备份、房间输入、设置及最近观看控制器。沿用完整固定签名及四条升级基线。

## 1.3.1 candidate

CI：根据两份实际失败诊断，仅对 Android 系统 Pixel Launcher 无响应弹窗执行最多两次有限恢复，保留原始 XML/截图及全部业务断言；应用自身 ANR/崩溃仍然失败。

桌面动态及固定主播快捷方式，双屏保留播放器实例交换、双静音、独立重连和比例切换；后台音频耳机断开暂停、上一/下一收藏及定时通知，计费网络保护扩展至双屏和音频。

## 1.3.0 candidate

默认画质与计费网络保护；重复弹幕合并、描边和快捷复制/屏蔽；MediaStore 视频截图；有界退避重连及下播识别。保留旧版签名并增加正式 1.2.0 APK 覆盖升级门禁。

## 1.2.0 candidate

HTTPS WebDAV 手动同步及 Keystore 加密本机凭据；强制重新拉流、按房间缓存失效、软件解码优先及连续解码异常提示。保留固定签名与真机门禁；增加正式 1.0.3 APK 覆盖升级及历史保留门禁、R8 离线新设置和加密配置持久化测试、凭据窗口防截屏保护。

## 1.1.1 candidate

分离 PlayerOverlayController 与 ChatController；增加八类热门分区、独立有界缓存及关键词回退，移除未使用的 stale 字段。升级测试增加竖屏初始化。

## 1.1.0 candidate

睡眠定时器、画面比例、收藏开播筛选和自动刷新、弹幕速度密度及安全正则；保持固定签名与升级门禁。

## 1.0.3 candidate

搜索历史、直播链接和数字房间号直达、按平台缓存和交错排序、热度和未开播主播、访客会话补齐及移动链接识别。独立开发分支，待 CI 与真机验收。

## 1.0.2 candidate

B站 WBI 搜索、抖音签名搜索及响应结构容灾、小红书官方关键词搜索/直播广场联动、通用官方页面房间提取；保留原生查询失败时的网页入口。发布脚本动态读取稳定版本并复用固定签名候选产物。RC08/RC09 升级测试显式进入发现页。现网及真机待验收。

## Alpha 0.2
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

## RC04 performance pass
Reusable FLV packet buffer (bounded to 8 MiB) with validated, direct NAL sample writes; target Media3 allocation budgets 48 MiB for single-screen, 24 MiB per dual-screen player, 12 MiB for background audio (targets, not hard total-memory caps). Event-driven danmaku batches with a 96-entry bounded inbox, 24 latest messages per batch, 6 overlay entries per batch, up to 48 overlay items, ~30 fps drawing and precompiled keyword filtering. Recycled favorite ListView rows, 120 ms filter debounce, batched live-state UI updates; canceled discovery, room-resolution, reminder, update and chat-endpoint HTTP operations are scoped, not global cancellations. Five-second room metadata cache (12 entries), 20-minute WBI key cache, limited response bodies, shared HTTP clients, bounded optional Douyu line probes and cached hardware decoder capability. No idle watch-stat timer or permanent screen-on flag; voice detection samples are bounded. Fixed signing and update source unchanged. These are code-level optimizations, not measured device performance claims; no new R8/minification risk is introduced before device smoke tests.

## RC05 mobile UI
Native dark design system with teal accent and adaptive launcher icon; distinct watch, discovery, favorites and grouped settings pages with bottom navigation; responsive video sizing, empty/loading states, compact now-playing strip and video-track suppression while browsing. Discovery uses a lazily loaded recycled two-column grid with optional actual provider cover art, capped HTTPS-only guest image cache and cancellation. Favorites keep recycled rows and use clear platform and status labels. Existing signed identity, update repository, and feature preferences are preserved. UI/device layout and platform image availability require real-device validation.

## RC06 mobile interaction refinement
Discovery-first startup (configurable), room entry bottom dialog with user-initiated clipboard paste, cover-first 16:9 cards and bookmark affordances, automatic pagination at scroll end plus manual load-more, actionable loading/empty states, locally stored recent room IDs and titles, simplified playback action bar with custom tap-to-show overlay, immersive landscape system bars, portrait video aspect ratio adaptation, grouped settings and unchanged signed app identity. Direct media URLs are excluded from new recent-room storage. UI layout and actual service responses still need device verification.

## RC07: playback and interaction performance
- Douyu starts with its primary playable URL; CDN/quality descriptors are resolved on demand with fresh signatures. Bounded alternatives remain available in single, dual and audio playback.
- Favorite refresh: four concurrent room operations, at most two per platform, five-second absolute network/cache-lock deadline per operation, unknown state on timeout. Bilibili bulk endpoint is not assumed.
- Main player reuses compatible instances but creates per-stream MediaSources and request headers. Balanced default, optional low-latency and stable buffers. A 3-second target offset is only requested for low-latency HLS live media, not FLV or replay. Codec reuse is not guaranteed. Lifecycle remembers active playback intent; no automatic restart after deliberate stop/pause or handoff to audio service. Short foreground return reuses the selected line, longer return resolves again.
- Brightness/volume gesture HUD, overlay animation and lock, cutout-safe fullscreen controls, closeable mini playback bar, compact discovery header, swipe refresh and clear search, transient bottom feedback. Actual display layout must be verified on devices.
- Diagnostics reports real measured room resolution, media first frame, room-to-first-frame and favorite refresh durations for the current process. Record a controlled RC06/RC07 baseline on the same device, room and network before making performance claims.

## RC08: independent page and playback controllers
- DiscoveryController owns request generation, pagination, cover cancellation and RecyclerView/ListAdapter cards. Favorite-only changes use DiffUtil payloads. FavoritesController owns persisted collection, state refresh and backup. SettingsController provides lazy settings and live status summaries. PlayerController owns resolver, player, retry/deferred-line, resume and watch-history state through UI callbacks. MainActivity retains navigation, native playback UI and system lifecycle; no artificial line-count target is enforced.
- Startup builds only the selected page's content. Player controls and room-entry form are lazily constructed. Shared Activity-owned workers keep playback separate from browsing and storage. ComponentActivity Activity Result and OnBackPressedDispatcher replace legacy request codes in MainActivity.
- 24 MiB TTL-bounded on-disk public cover cache, 8 MiB bitmap LRU, guest-only client with shared connection pool but no cookie/interceptor inheritance, HTTPS-only allowlisted redirects and size-based decoding. Recycled cover cards cancel obsolete requests.
- Danmaku uses Choreographer with ~30 fps cap, stroke/fill drawing and equal-speed lane admission to prevent catch-up collision. Shared native bottom panels replace frequent choice dialogs and provide a 4-column playback action grid. Login indicators are asynchronous cached local credential detection, not authenticated-session verification.
- RC07 signing identity, package, source and buffer profiles are unchanged. These are implementation and automated-test claims; five-platform real streams, device frame pacing, cold start and UI lifecycle still need device smoke tests. R8 and targetSdk 35 remain for the next stage.

## RC09 release-candidate verification
- Target SDK 35 and shared edge-to-edge system-bar/IME/display-cutout insets for main, dual and official web windows. Theme selector supports system/dark/light (existing installations retain dark by default); width-dependent 2–4-column discovery and two-column wide-screen watch page. Theme recreation restores selected tab and active public room identity, not temporary direct URL credentials.
- Dual screen records active playback intent, stops both streams on background, and resumes or re-resolves on return. Temporary focus disables the other video track, keeps one audible pane and restores dual view. Reminder batches commit state and cursor once before posting notifications, suppressing repeat transitions if persistence fails. WebView cookie flush uses a worker.
- Five provider playback parser contracts use synthetic, credential-free fixtures and the actual production parse functions; they are not captures proving remote endpoints currently work. Keep the existing signature and updater identity.
- Separate minified build type uses R8/resource shrinking and conservative Rhino/Media3 keep rules. CI compares actual unsigned APK sizes and signs a separate candidate artifact with the pinned certificate on main. The normal Release remains unminified. Before promoting R8 or v1.0.0, verify live streams, Rhino, HEVC-FLV, all chat protocols, updates, theme/insets and dual playback on Android devices. No estimated size reduction is presented as a measured result.

### RC09 R8 desktop-class compatibility
The initial candidate build failed only in R8 because the broad Rhino keep rule retained its desktop debugger and referenced AWT/Swing (not Android APIs). Keep the interpreter/runtime and reflective built-ins, exclude Rhino desktop tools from the broad keep rule, assert the desktop debugger is discarded, and suppress only the known optional desktop API warnings. No sandbox relaxation, signing identity change, or normal Release minification is introduced.

## RC09 runtime verification (android-verify)
The independent Android 15 emulator smoke workflow runs on ordinary and minified builds, each with a temporary runner-local debug signing key (never the distribution key). Instrumentation tests verify offline launch, lazy tab navigation, room-entry dismissal, appearance switching, foreground return and cold restart, Rhino runtime signature and Java package isolation, and HLS factory reflective linkage. The workflow disables emulator network interfaces; no platform account or live token is required. Screenshots, hierarchy and runtime logs are uploaded. This does not verify real provider playback, hardware HEVC, device-specific edge-to-edge or the fixed-certificate updater. The normal RC09 release is not modified by this validation branch; promotion requires successful results and real-device smoke tests.

## v1.0.0 发版前收口（验证分支）
- 房间绑定的弹幕续播状态、主题语义色与深浅色对比度、游客更新客户端复用、运行测试完善。
- RC09 正常版及 R8 试验包继续并行；正式版本 10009 尚未启用，须先完成真机验收。

### 发版前运行验证修复
普通 APK 的 AndroidX Instrumentation 已通过。此前 R8 版测试 APK 逐步暴露 Error Prone 编译期类型和 AndroidJUnitRunner 启动时 androidx.tracing.Trace 缺失；后者发生在测试框架初始化，而非应用页面或直播解析。为避免 AGP 的被测应用依赖剥离与 R8 优化继续相互影响，R8 冒烟改用独立纯系统 Instrumentation APK。CI 安装默认配置构建的原样 R8 APK，仅替换为同一临时测试签名，仍要求完整导航/主题/生命周期及 Rhino/Media3 检查通过。普通版保留已验证的 AndroidX 测试；正式 R8 规则及固定发布签名配置不变。

### 独立运行验证流水线收口
上一轮应用构建及签名通过，但普通 AndroidX 测试依赖下载被 Maven Central HTTP 429 限流，独立 R8 测试器也在构建成功后的签名准备脚本退出。改为一次构建普通/R8 原始 APK 与独立系统测试 APK，读取 AGP output-metadata.json，显式生成一次性 PKCS12 测试密钥并校验全部三个证书；分别在两个独立 Android 15 模拟器安装验证。不使用发布密钥、不依赖 AndroidX 测试库下载、不重复编译两套目标。未删除运行验收项目；两个变体都要求完整成功标记。新增签名准备阶段错误行号和 APK 路径诊断。

### 运行测试分离
00b9b21 已验证普通和 R8 包编译、测试签名准备、安装、Rhino 沙箱与 Media3 反射。两种包都在旧测试器内部启动 Activity 时停留桌面，未通过界面验收。保留已经通过的独立反射测试；将全部界面导航/主题/弹窗/任务前后台/冷启动检查移至宿主 ADB，由真实系统启动应用，并输出 Activity 启动结果、前台任务和 UI 层级。仍要求两种包分别通过全部反射与 UI 检查，不调整业务代码、压缩或发行签名。

### 合并前清理与持久化枚举保护
- 提交 3b563a9 的普通 APK、R8 APK、固定签名构建与 Android 15 独立反射/ADB 界面验证均已通过。
- 删除已被独立运行验证完全替代的 ReleaseSmokeTest.kt、proguard-android-test.pro、4 项 androidTestImplementation 和 AndroidJUnitRunner 声明，仅保留一套设备运行验证入口；原 JVM 回归测试不变。
- R8 明确保留 ThemeMode、Platform、BufferProfile 三个持久化枚举及其成员，防止未来优化、改名、枚举拆箱或删除成员影响配置兼容性。普通发行包、固定证书、版本号与真实设备验收门禁不变。

### v1.0.0 正式候选配置
- 在验证分支准备 versionCode 10009/versionName 1.0.0，release 默认开启经过 RC09 验证的 R8 与资源压缩，移除临时 minified build type。
- 单流水线生成普通 Debug 和正式 R8 Release，独立系统反射/宿主 ADB 冒烟及固定签名升级回归；RC08、RC09 使用真实历史发布包，验证覆盖安装后的收藏、备注、分组、置顶和缓冲配置，RC09 额外核验主题持久化。真实设备与登录凭据不由模拟器替代。
- 稳定版发布单独批准，main 必须与已通过验证的签名候选产物提交完全相同，发布原产物并固定版本文件名，不更换签名、不覆盖历史 Release。
