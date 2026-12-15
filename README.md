# 拉画相册 ScrubGallery · 全格式相册

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-10%2B-green.svg)](https://developer.android.com)
[![Latest release](https://img.shields.io/github/v/release/603253925kk-pixel/GalleryApp?include_prereleases&label=release)](https://github.com/603253925kk-pixel/GalleryApp/releases)

**一个什么格式都认、会自己生成字幕的安卓相册。** 迅雷、百度云下下来的 MKV、m3u8 视频，系统相册看不见的，它都看得见、播得了；看外语视频没字幕，它在本地给你生成字幕并翻译。

[English version below ↓](#english)

## ✨ 功能

| 功能 | 说明 |
|---|---|
| 🎬 **全格式识别** | 视频：MP4 / MKV / AVI / MOV / WebM / TS / M2TS / FLV / 3GP / F4V / M3U8 可直接播放；WMV / RMVB 等也会列出并标注。图片：JPG / PNG / WebP / GIF / HEIC / AVIF 等 |
| 🔍 **每次打开全盘扫描** | 打开 App 自动扫描全部文件找视频和图片，包括迅雷、百度云的下载目录，也可手动添加任意文件夹；带索引缓存，秒开不卡 |
| ⏩ **拉画面看视频** | 三星相册式拖动预览：拖进度条时画面跟手指走，浮出当前帧大图，松手定位 |
| 🗂️ **Slidebox 式整理** | 一张一张全屏卡片：右滑保留、左滑进回收站、上滑收藏，还能移相册、撤销，带整理进度 |
| ☁️ **云盘接入** | 百度网盘 + Google Drive：授权后直接在相册里翻云盘的照片视频（看视频同样能拉画面），也能把本地照片备份上去 |
| 💬 **自动字幕** | 本地离线识别：Whisper large-v3-turbo（默认，质量最好）、SenseVoiceSmall「中文优先」、Whisper base「省空间」三档模型可选；生成一次自动缓存。外挂 .srt / .ass / .vtt 字幕自动加载 |
| 🌐 **自动翻译** | 字幕可切换「原文 / 中文 / 双语」，离线翻译（ML Kit），自动识别源语言，目标语言可选；字号、背景可调 |
| ♻️ **查重合并** | 苹果相册式重复项检测：完全相同的文件 + 长得像的照片/视频都找出来，一键合并保留最清晰的，其余进回收站（可恢复），并告诉你能省多少空间 |
| 🎨 **最新 Pixel 风** | Material 3 Expressive + 动态取色，深色主题 |
| 🗑️ **回收站** | 删除先入回收站，可恢复，不怕误删 |

## 📸 截图

> 截图即将补充。欢迎在 Issues 里分享你的使用截图！

<!--
![照片网格](docs/screenshots/grid.png)
![拉画面看视频](docs/screenshots/scrub.png)
![自动字幕](docs/screenshots/subtitles.png)
![整理模式](docs/screenshots/organize.png)
![重复项](docs/screenshots/duplicates.png)
-->

## 📥 安装

1. 到 [Releases](https://github.com/603253925kk-pixel/GalleryApp/releases) 下载最新 APK 安装（Android 10 及以上）。
2. 首次打开授予**照片和视频**权限。
3. 想扫到迅雷/百度云下载目录里的文件：在设置里打开「扫描下载文件夹」，或用「添加文件夹」手动授权目录。
4. 自动字幕的模型在**首次使用时在 App 内下载**（默认模型约 550MB，建议 Wi-Fi 下下载）。
5. 百度网盘需要填**你自己的**百度开放平台 Client ID / Secret（App 设置里有图文指引，几分钟搞定）；Google Drive 登录授权即可。

## 🔨 从源码构建

环境：JDK 17、Android SDK（compileSdk 37）、NDK 27、CMake 3.22.1。Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.5.0 / Compose BOM 2026.12.00（Material3 1.5.0）。

```bash
git clone https://github.com/603253925kk-pixel/GalleryApp.git
cd GalleryApp
gradle assembleDebug
# APK 输出：app/build/outputs/apk/debug/app-debug.apk
```

也可以直接看本仓库的 GitHub Actions：每次 push 到 `main` 都会自动构建，APK 发布在 Releases。

> **签名与版本（覆盖升级保证）**：所有构建使用同一把固定测试签名密钥（`app/keystore.b64`，构建时解码；这是调试级密钥，正式发布密钥不入库），`versionCode = 1000 + CI 运行号`、`versionName = 1.0.<运行号>` 每版自动递增。因此新版 APK 可直接覆盖升级安装，无需卸载。唯一例外：build-19 及更早版本使用临时签名，从 build-19 升到 build-20 需卸载一次，之后永久覆盖升级。后续构建不得退回临时签名。

> 原生库（whisper.cpp / sherpa-onnx）按 **16 KB 页对齐**构建，适配 16 KB 页大小的设备（如 Samsung W25）。

## 🧩 技术栈

- Kotlin + Jetpack Compose + Material 3 Expressive
- AndroidX Media3 (ExoPlayer)：播放与 HLS (m3u8)
- whisper.cpp + OpenAI Whisper large-v3-turbo：本地字幕生成
- sherpa-onnx + SenseVoiceSmall：中文优先识别
- Google ML Kit：离线翻译与语言识别
- Coil：图片加载

第三方组件及许可证见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。

## 🤝 参与

欢迎提 Issue 和 PR！格式播不了、字幕不准、想加功能，都可以开 Issue。参与方式见 [CONTRIBUTING.md](CONTRIBUTING.md)。

如果这个项目帮到了你，点个 ⭐ Star 就是最大的支持！

## 📮 反馈与建议

有好提议、遇到 bug、或者想聊聊这个项目，欢迎联系作者：

- 📧 邮箱：[603253925kk@gmail.com](mailto:603253925kk@gmail.com)
- 💬 [GitHub Issues](https://github.com/603253925kk-pixel/GalleryApp/issues)（报 bug 请附截图和复现步骤）

## 📄 许可证

[MIT](LICENSE) © 603253925kk-pixel

---

<a id="english"></a>

# 拉画相册 ScrubGallery · All-Format Gallery (English)

**An Android gallery that recognizes every format and generates its own subtitles.** Videos downloaded via Thunder or Baidu Netdisk — MKV, m3u8, you name it — show up and play here even when the stock gallery pretends they don't exist. No subtitles on a foreign-language video? It transcribes and translates them on-device.

## ✨ Features

| Feature | Details |
|---|---|
| 🎬 **All-format recognition** | Video: MP4 / MKV / AVI / MOV / WebM / TS / M2TS / FLV / 3GP / F4V / M3U8 play directly; WMV / RMVB etc. are listed with a badge. Images: JPG / PNG / WebP / GIF / HEIC / AVIF and more |
| 🔍 **Full scan on every launch** | Automatically scans all files for videos and images on open — including Thunder / Baidu Netdisk download folders, plus any folder you add. Index cache keeps startup instant |
| ⏩ **Samsung-style scrub preview** | Drag the seek bar and the frame follows your finger with a large preview bubble; release to seek |
| 🗂️ **Slidebox-style organizing** | One full-screen card at a time: swipe right to keep, left to trash, up to favorite; move to album, undo, progress counter |
| ☁️ **Cloud sources** | Baidu Netdisk + Google Drive: browse and play cloud media in the gallery (scrub preview included), back up local photos to the cloud |
| 💬 **Auto subtitles** | Fully on-device: Whisper large-v3-turbo (default, best quality), SenseVoiceSmall (Chinese-first), Whisper base (space-saver); results cached per video. External .srt / .ass / .vtt auto-loaded |
| 🌐 **Auto translation** | Subtitle modes: Original / Chinese / Bilingual. Offline translation via ML Kit with automatic language detection; adjustable size and background |
| ♻️ **Duplicates merge** | Apple Photos-style duplicate detection (exact + similar photos/videos), one-tap merge keeping the sharpest copy, rest goes to trash (recoverable), with reclaimable-space summary |
| 🎨 **Latest Pixel look** | Material 3 Expressive with dynamic color, dark theme |
| 🗑️ **Trash** | Deletes go to a recoverable trash first |

## 📸 Screenshots

> Coming soon. Feel free to share yours in Issues!

## 📥 Install

1. Download the latest APK from [Releases](https://github.com/603253925kk-pixel/GalleryApp/releases) (Android 10+).
2. Grant the **Photos and videos** permission on first launch.
3. To surface files in Thunder / Baidu download folders, enable "Scan download folders" in Settings or add folders manually.
4. Subtitle models download **inside the app on first use** (default model ≈ 550 MB; Wi-Fi recommended).
5. Baidu Netdisk requires **your own** Baidu Open Platform Client ID / Secret (in-app guide included); Google Drive just needs sign-in.

## 🔨 Build from source

Requires JDK 17, Android SDK (compileSdk 37), NDK 27, CMake 3.22.1. Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.5.0 / Compose BOM 2026.12.00 (Material3 1.5.0).

```bash
git clone https://github.com/603253925kk-pixel/GalleryApp.git
cd GalleryApp
gradle assembleDebug
```

GitHub Actions builds every push to `main` and publishes APKs to Releases. Native libraries are built with **16 KB page alignment** for 16 KB page-size devices.

## 🤝 Contributing

Issues and PRs welcome — see [CONTRIBUTING.md](CONTRIBUTING.md). If this project helps you, a ⭐ Star means a lot!

## 📮 Feedback & suggestions

Got an idea, hit a bug, or just want to talk about the project? Reach the author:

- 📧 Email: [603253925kk@gmail.com](mailto:603253925kk@gmail.com)
- 💬 [GitHub Issues](https://github.com/603253925kk-pixel/GalleryApp/issues) (please include screenshots and steps to reproduce for bugs)

## 📄 License

[MIT](LICENSE) © 603253925kk-pixel. Third-party components: [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
