# YourOwn Live Android 1.0.0

首个安卓稳定发行版，基于 RC09 的架构、性能和 Android 15 适配收口。

- 五平台直播入口，四平台原生只读弹幕；直播发现、收藏分组、备注、置顶及备份。
- 优化播放器复用、缓冲策略、斗鱼按需线路和前后台恢复；恢复同一直播间时按需恢复弹幕。
- 全屏、双屏、画中画、后台纯音频；深色、浅色与跟随系统。
- Android 15 系统栏、挖孔适配及宽屏布局；主题、平台与缓冲策略枚举兼容保护。
- R8 与资源缩减；固定签名和本 fork 更新源不变。旧固定签名版本可覆盖安装。
- 单元测试、Android 15 离线运行测试及旧版本覆盖安装是自动化验收项目；现网播放、账号联动和硬件解码能力依平台及设备而异。H.265、抖音弹幕和登录联动为实验功能。小红书原生发现与原生弹幕不等同于其他平台。

安装：下载 **YourOwn-Live-Android-1.0.0.apk**。校验文件为 SHA256SUMS.txt。建议升级前导出收藏备份。Android 10 及以上，无需 Root。

[使用说明](https://github.com/dustweb/yourown-live/blob/main/android/README.md) · [变更记录](https://github.com/dustweb/yourown-live/blob/main/android/CHANGELOG.md)
