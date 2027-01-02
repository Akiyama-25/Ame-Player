# AmePlayer


<div align="center">
  <img src="assets/icon.jpg" width="160" height="160" alt="AmePlayer Icon" style="border-radius: 50%" />
  <p>基于 Jetpack Compose 与 Media3 (ExoPlayer) 构建的 Android 音乐播放器，内置纯 Kotlin 网易云音乐加密直连客户端，支持在线流媒体播放、本地音频管理与 NCM 加密文件流式解密。</p>
</div>

<p align="center">
  <img src="assets/Screenshot_2026-11-17-13-05-54-142_Akari.NCM.player.jpg" width="22%" alt="Screenshot 1" />
  <img src="assets/Screenshot_2026-12-01-20-52-03-085_Akari.NCM.player.jpg" width="22%" alt="Screenshot 6" />
  <img src="assets/Screenshot_2026-11-17-13-06-54-447_Akari.NCM.player.jpg" width="22%" alt="Screenshot 3" />
  <img src="assets/Screenshot_2026-11-17-13-10-08-104_Akari.NCM.player.jpg" width="22%" alt="Screenshot 4" />
</p>
<p align="center">
  <img src="assets/Screenshot_2026-11-17-13-10-56-259_lockscreen.jpg" width="22%" alt="Screenshot 5" />
  <img src="assets/Screenshot_2026-11-17-13-06-37-325_Akari.NCM.player.jpg" width="22%" alt="Screenshot 2" />
  <img src="assets/Screenshot_2026-12-02-15-41-50-263_Akari.NCM.player.jpg" width="22%" alt="Screenshot 7" />
  <img src="assets/Screenshot_2026-12-02-15-45-32-548_Akari.NCM.player.jpg" width="22%" alt="Screenshot 8" />
</p>

> [!TIP]
> - 部分截图来自早期版本，以实际版本为准
> - HyperOS 上岛效果不代表实际效果，如需达到，请在设备安装 LSPosed 后，使用 [ReChronoRain/HyperCeiler](https://github.com/ReChronoRain/HyperCeiler) 修改。

---

## 提出建议

你可以在 [issues 页面](https://github.com/Akiyama-25/Ame-Player/issues) 给本项目提建议 / 报告你发现的问题

> [!NOTE]
> GitHub issues 需要登录 GitHub 帐户后才能提交

---

## 目录

- [项目简介](#项目简介)
- [APP功能（兼画饼）](#app功能)
- [功能概览](#功能概览)
- [架构与模块](#架构与模块)
- [环境要求](#环境要求)
- [构建与运行](#构建与运行)
- [核心机制](#核心机制)
- [技术栈](#技术栈)
- [鸣谢](#鸣谢)
- [测试平台](#测试平台)
- [许可声明](#许可声明)

---

## 项目简介

AmePlayer是一款 Android 音乐播放器 / 第三方网易云客户端

- **无后端直连**：内置纯 Kotlin 实现的 WeAPI / EAPI 加解密与传输层，无需自建第三方云端 API 服务即可直连网易云官方接口。
- **高保真音频管线**：支持 NCM 文件直接播放、响度均衡、超高采样率安全降采样与 USB DAC 原生 Bit-Perfect 独占直通。
- **自适应现代 UI**：Material 3 Adaptive 自适应导航、AOSP 预测性返回手势、Material 3 Expressive 设计与自定义可变字体系统。

---

## APP功能

- [x] 解密 NCM 文件并播放
- [x] 从网易云云端获取歌曲元数据
- [x] 双向同步网易云歌单
- [x] USB 独占功能
- [x] 搜索歌曲 / 歌词 / 专辑 / 歌手
- [x] 下载歌曲文件
- [x] 听歌识曲
- [x] 管理歌单
- [x] 修改用户信息
- [ ] 观看歌曲 MV
- [ ] 歌词悬浮窗
- [ ] 内置音效 / 均衡器
- [ ] 网易云音乐云盘播放 / 传输
- [ ] 查看歌曲百科 / 评论

---

## 功能概览

### 核心功能

- APP内嵌Netease API，允许在不借助第三方服务的同时，使用网易云的大部分功能
- 支持NCM 文件直接解密与播放，通过Netease API匹配歌词与封面信息
- 支持自定义不同状态下的默认音质（移动数据 / Wi-Fi）
- 通过云端获取或本地计算的响度均衡功能
- USB 独占
- 借助 Android 实时通知登陆“灵动岛”
- 通过Netease API实现：
  - 歌曲元数据获取，如歌曲封面
  - 音频下载功能
  - 听歌识曲功能
  - 搜索功能
  - 云端歌单双向同步
  - 个人资料编辑
  - 歌单管理

---

## 核心机制

### 1. VIP 凭据识别 / 音质回退链路

- **账号权益判断**：获取用户拥有且有效的 VIP 凭据，匹配可用的权益
- 音质自动回退链路：
  - 一般音质选项：超清母带 -> 高清臻音 -> Hi-Res -> 无损 -> 极高 -> 标准
  - 空间音质选项：杜比全景音 -> 臻音全景音 -> 环绕沉浸音
  - 当空间音质选项不可用时，会回退到用户指定的回退起点，**高清臻音、Hi-Res或无损**。

### 2. 自定义可变字体引擎

- 允许用户自行导入格式为 **.otf .otc .ttf .ttc** 的字体文件
- 自动解析字体文件，判定是否为可变字体

### 3. 包体文件名称说明

> [!TIP]
> 伪装包可用于伪装 APP ，跳出系统登岛白名单

| 包体类型 | 文件名命名格式 | Application ID (包名) |
|---------|--------------|----------------------|
| **标准通用包** | `Ame-Player-<版本号>-signed.apk` | `Akari.NCM.player` |
| **Apple Music 伪装包** | `Ame-Player-<版本号>-Apple_Music-signed.apk` | `com.apple.android.music` |
| **Spotify 伪装包** | `Ame-Player-<版本号>-Spotify-signed.apk` | `com.spotify.music` |
| **网易云音乐 伪装包** | `Ame-Player-<版本号>-Netease_Music-signed.apk` | `com.netease.cloudmusic` |

> [!WARNING]
> 不同包名的 AmePlayer 之间数据不互通，且无法与所伪装的官方应用共存。

---

## 架构与模块

```text
app/src/main/
├── cpp/
│   ├── CMakeLists.txt
│   └── usb-audio-output.h/.cpp        # 原生 USB 等时传输环形缓冲引擎
├── java/com/decent/usbaudio/          # USB Audio Class 直驱与 Media3 AudioSink
└── java/Akari/NCM/player/
    ├── AmeApp.kt / MainActivity.kt    # @HiltAndroidApp 入口与单 Activity 宿主
    ├── core/
    │   ├── Models.kt / NcmModels.kt   # 媒体模型、VipTier / QualityLevel、NcmArtistBrief
    │   ├── PlayerState.kt / Command.kt
    │   ├── font/                      # OpenTypeFontInspector (sfnt/fvar/CFF2 解析)
    │   └── loudness/                  # EBU R128 计算、稀疏 Range 探测与标签解析
    ├── api/
    │   ├── NcmApi.kt                  # 网易云业务 API（直连为主，节点兜底）
    │   ├── NeteaseDirectClient.kt     # WeAPI/EAPI 传输与 Cookie 注入
    │   └── NeteaseCrypto.kt / NeteaseEndpoints.kt
    ├── data/
    │   ├── NcmCrypto.kt / NcmDataSource.kt / NcmFileScanner.kt
    │   ├── CustomFontManager.kt       # 字体扫描、SAF 导入与可变字重 FontFamily 构建
    │   ├── LyricsManager.kt / ttml/   # AMLL TTML / YRC / LRC / 软分词歌词体系
    │   ├── LoudnessManager.kt / LoudnessCacheDatabase.kt
    │   ├── PlaylistManager.kt / LocalFolderManager.kt
    │   └── UserSessionManager.kt / ThemePrefs.kt / UsbAudioManager.kt
    ├── player/
    │   ├── AmePlayerEngine.kt         # Media3 播放引擎、音质缓存键、无限电台
    │   ├── AmePlaybackService.kt      # MediaSession 前台服务
    │   ├── LoudnessAudioProcessor.kt / MaxSampleRateAudioProcessor.kt
    │   └── island/                    # 多厂商实况通知与 Flyme 状态栏歌词
    └── ui/
        ├── theme/                     # AmePlayerTheme (自定义字体注入) 与色彩对比度工具
        ├── component/                 # 逐字歌词、播放队列抽屉、预测性返回、歌曲菜单
        └── screen/                    # MainScreen / PlayerScreen / SearchScreen /
                                       # OnlinePlaylistDetailView / UserHomepageView /
                                       # SettingsScreen / WebViewLoginScreen / LogScreen
```

---

## 环境要求

| 依赖项 | 要求版本 |
|--------|----------|
| **Android Studio** | Ladybug (2024.2) 及以上 |
| **JDK / Gradle** | JDK 21 / Gradle 9.5 |
| **AGP / Kotlin** | AGP 9.1.1 / Kotlin 2.2.10 |
| **Android SDK** | `compileSdk 36` / `minSdk 26` (Android 8.0) / `targetSdk 37` |
| **Native 工具链** | Android NDK + CMake（用于编译 `usb-audio-output`） |

---

## 构建与运行

1. 克隆仓库并进入项目目录：

```bash
git clone https://github.com/Akiyama-25/Ame-Player.git
cd Ame-Player
```

2. 运行单元测试与 Compose UI 测试（使用仓库内 Gradle 9.5）：

```bash
./gradle-9-bin/gradle-9.5.0/bin/gradle.bat testDebugUnitTest
```

3. 构建 Debug 或 Release 通用 APK：

```bash
# 构建 Debug APK
./gradle-9-bin/gradle-9.5.0/bin/gradle.bat assembleDebug

# 构建 Release Universal APK (标准包名 Akari.NCM.player)
./gradle-9-bin/gradle-9.5.0/bin/gradle.bat assembleRelease
```

4. （可选）构建指定伪装包体（用于系统实况通知 / 灵动岛白名单适配）：

```bash
./gradle-9-bin/gradle-9.5.0/bin/gradle.bat assembleRelease -PcustomApplicationId=com.apple.android.music
```

> [!IMPORTANT]
> GitHub Actions 工作流（`.github/workflows/build-signed-apk.yml` 与 `release-signed-apk.yml`）运行在 GitHub Actions 托管环境（`ubuntu-latest`）上，并依赖仓库配置的签名 Secrets。在 Fork 仓库中构建请自行配置签名变量或使用未签名构建。

---

## 技术栈

### UI

- Jetpack Compose (BOM 2024.12.01) + Material 3 + Material 3 Adaptive (`NavigationSuiteScaffold`)
- Coil Compose（图片异步加载与封面取色）
- AOSP Predictive Back（跨层级预测性返回手势）

### 框架与架构

- Hilt (KSP) 依赖注入
- Kotlin Coroutines + StateFlow / SharedFlow
- KotlinX Serialization + SharedPreferences / SQLite

### 音频与原生层

- Media3 1.5.1 (ExoPlayer / MediaSessionService / CacheDataSource)
- 自定义 `AudioProcessor`（EBU R128 响度均衡 + 超高采样率安全降采样）
- Android NDK + CMake (`usb-audio-output.cpp`) + `UsbAudioSink`

### 网络与测试

- OkHttp（`NeteaseDirectClient` WeAPI/EAPI 直连）+ Ktor 3.0.3（自定义节点兜底）
- Robolectric 4.14.1 + Compose UI Test (JUnit4)

---

## 鸣谢

- **[FlClash](https://github.com/chen08209/FlClash)** — 提供自定义字体管理与可变字体（Variable Font）集成思路参考。
- **[InnerTune](https://github.com/z-huang/innertune)** — 独立播放器界面与沉浸式歌词切换交互参考。
- **[Salt Player (椒盐音乐)](https://github.com/moriafly/SaltPlayerSource)** — 全屏歌词流与播放队列视觉动效参考。
- **[NeteaseCloudMusicApi Enhanced](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced)** — 提供网易云音乐 API 结构参考与兼容后端支持。
- **[rinchao0721/Melodia](https://github.com/rinchao0721/Melodia)** — 提供纯 Kotlin 加密直连网易云官方接口的架构与协议参考。
- **[Ma145/decent-player](https://github.com/Ma145/decent-player)** — 提供 USB 独占模式下 192kHz+ 原生输出实现思路参考。
- **[cwuom/NeriPlayer](https://github.com/cwuom/NeriPlayer)** — 提供网易云桌面端 NCBL v3 加密日志听歌上报（`#865`）与设备名称同步实现参考。
- **应用图标来源** — [kanae3792 (Pinterest)](https://jp.pinterest.com/kanae3792/)
- **廉价劳动力（？）**
  - Gemini 3.8 Flash
  - Gemini 4 Neon
  - Gemini 4 Argon
  - Gemini 4 Hydrogen
  - Gemini 4 Helium
  - Claude Opus 5.5
  - Claude Sonnet 5.6

---

## 测试平台
> [!NOTE] 
> 本项目的测试均在 Android 16 / SDK 36 及以上的环境完成，更低的 Android 版本未经验证，可能包含未适配的功能。

**测试使用平台**：
  - Xiaomi 14
    - HyperOS 3 xiaomi.eu
  - iQOO 11
    - OriginOS 6
  - Pixel 10 Pro Fold JVM on Android Studio
    - Android 17

---

## 许可声明

本项目采用 [GPL-3.0 License](LICENSE) 开源，仅供技术学习与交流使用，请勿用于商业用途。
