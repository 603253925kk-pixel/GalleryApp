# 拉画相册 ScrubGallery · 全格式相册

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-10%2B-green.svg)](https://developer.android.com)
[![Latest release](https://img.shields.io/github/v/release/603253925kk-pixel/GalleryApp?include_prereleases&label=release)](https://github.com/603253925kk-pixel/GalleryApp/releases)

**一个什么格式都认、会整理照片、还能自己生成字幕的安卓相册。** 迅雷、百度云下载的 MKV、m3u8 和老格式视频，系统相册看不见的，它能找出来并播放；没有字幕的视频，可以用本地模型生成字幕，也可以连接可选的自托管转写中继获得更高精度的识别与翻译。

[English version below ↓](#english)

## ✨ 功能

| 功能 | 说明 |
|---|---|
| 🎬 **全格式识别与双引擎播放** | MP4 / MKV / MOV / WebM / TS / M2TS / FLV / 3GP / M3U8 / MPD 等由 Media3 播放；AVI / WMV / ASF / RM / RMVB / VOB / MPG / MXF / WTV 等老容器，以及 MKV 里的 DTS / TrueHD 音轨，会自动交给 libmpv 兼容引擎。扩展名缺失或写错时按文件头嗅探，游戏资源等非媒体文件会被过滤 |
| 🔍 **全盘媒体索引** | 结合系统媒体库与文件扫描，找出迅雷、百度云等下载目录里的照片和视频，也可手动添加文件夹；带本地快照、索引缓存和增量刷新，打开时先显示已有结果，再在后台更新 |
| ⏩ **拉画面看视频** | 拖动进度条时画面跟随手指，浮出当前帧预览，松手定位；支持章节跳转与视频书签 |
| 🗂️ **Slidebox 式整理** | 一张一张全屏卡片：右滑保留、左滑进回收站、上滑收藏，也可移入相册；带整理进度、多步撤销和最近移动目标快捷入口 |
| 👥 **人物 / 地点 / 场景** | 在设备本地按人脸、GPS 地点和场景标签自动分组，并提前在后台计算，打开即可查看；照片与人脸数据不离开设备 |
| 🧠 **人物纠正学习** | 重命名、合并、移出、移到其他人物或忽略合并建议，都会成为后续归类的学习信号；界面会显示已根据多少次纠正优化 |
| 🪄 **自动相册** | 自建相册可绑定人物、地点或场景规则，命中的照片会自动成为相册成员；这是虚拟归入，不移动原文件，也可开启新照片通知 |
| 🎨 **照片编辑器** | 接近三星相册的操作流程：增强、滤镜、调整、裁剪、拉直、涂鸦、贴纸和文字，支持撤销与重做 |
| 🔎 **智能搜索** | 可按文件名、图片 OCR 文字、场景标签和视频台词搜索；点台词结果可直接跳到视频中说这句话的位置 |
| ☁️ **云盘与备份** | 支持百度网盘、Google Drive 浏览与播放；Google 相册可通过官方选择器导入，也可把本机照片和视频增量备份到 Google Drive 或 Google 相册 |
| 💬 **自动字幕** | 本地三档模型可选：SenseVoiceSmall「中文优先」、Whisper large-v3-turbo「高质量」、Whisper base「省空间」；生成结果按视频和模型档位缓存。外挂 .srt / .ass / .ssa / .vtt 字幕会自动加载 |
| 🌐 **字幕翻译与点句跳播** | 字幕可切换「原文 / 中文 / 双语」，字号可调；字幕菜单提供列表，点任意一句即可跳到对应画面。生成字幕可删除，之后可用新模型重新生成 |
| ♻️ **查重与智能清理** | 找出完全相同、相似图片和近重复视频，推荐保留分辨率更高的一份，并显示可释放空间；智能清理还会列出大文件、模糊照片、截图、录屏和下载残留，确认后才移入回收站 |
| ✨ **播放增强** | 实时均衡、清晰、强力、动画四档画质增强，带分屏与长按对比；支持 DLNA 投屏 |
| 🗑️ **回收站** | 删除先进入回收站，可恢复；彻底删除只在回收站内进行，并会再次确认 |
| 🎨 **Pixel 风界面** | Material 3 Expressive + 动态取色，深色主题，并适配折叠屏布局 |

## 💬 字幕系统

拉画相册的字幕生成分为本地与联网两条路线：

- **本地模型（默认推荐）**：模型在首次使用时在 App 内下载。SenseVoiceSmall 约 155MB，中文识别快；Whisper large-v3-turbo 约 547MB，质量更高；Whisper base 约 141MB，下载最快。本地生成不上传音频。
- **可选自托管中继**：代码中包含兼容的联网转写客户端。高精度档使用中继端的微调 Cohere 2B 模型，快速档使用中继端 SenseVoice；需要翻译时，中继可使用 NLLB 在服务端翻译。选择联网转写时，App 会把提取出的音频发送到中继服务。公开构建中的中继地址为源码配置项，并非公共云服务；没有自己部署的兼容中继时，请使用本地模型。
- **本地翻译**：未使用中继翻译时，可通过 ML Kit 在设备上识别语言并翻译字幕，翻译模型按需下载。
- **字幕管理**：同一视频可保留不同模型生成的缓存，播放时会自动查找已有字幕；「删除字幕」会清除该视频的全部生成缓存并停止未完成的生成任务，之后可换模型重新生成。

## 🆕 近期更新

- **build-112**：优化网格滑动、删除反馈、后台刷新合并和缩略图预取，并修复从整理卡片点开视频时可能打开错视频的问题。
- **build-110**：字幕菜单新增点句跳播列表和删除生成字幕，旧模型生成的字幕缓存也能被加载。
- **build-108**：修复 XML 文件被误判为 SVG，并加强 MPEG-TS 文件头校验。
- **build-107**：剔除被系统误标为图片或视频的游戏资源文件，避免它们污染媒体库和整理队列。
- **build-106**：增加视频封面兜底、字幕点句跳播和相同内容展示去重。
- **build-104**：限制字幕显示行数和高度，避免异常长句遮挡画面。
- **build-103**：修复移动文件后的列表刷新队列。
- **build-101**：人物识别加入纠正学习，用户的合并、改名和移出操作会影响后续归类。
- **build-100**：新增自动相册，可按人物、地点和场景把照片虚拟归入自建相册。
- **build-99**：新增人物、地点和场景分组，并加入后台预计算。
- **build-96**：重做照片编辑器，修复 EXIF 方向问题，并更新查看器胶片条与浮动操作栏。

## 🚧 开发中

以下功能正在开发和验证，尚未作为正式功能发布：

- 游戏数据识别与残留清理：区分已安装游戏的数据与已卸载游戏的残留，并提供整夹移入回收站的清理入口。
- 重要文件夹保护：受保护文件夹不进入整理队列，移动或删除时需要额外确认。
- 字幕列表交互升级：半透明浮层、上一句 / 下一句按钮，以及把长句按标点拆细以便更准确跳播。

## 📸 截图

> 截图正在准备中。欢迎在 Issues 里分享你的使用截图！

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
3. 想扫到迅雷、百度云等下载目录里的文件：在设置里打开「扫描下载文件夹」，或用「添加文件夹」手动授权目录。
4. 自动字幕模型在**首次使用时在 App 内下载**；中文优先档约 155MB，高质量档约 547MB，建议在 Wi-Fi 下下载。
5. 百度网盘需要填**你自己的**百度开放平台 Client ID / Secret（App 设置里有图文指引）；Google Drive 与 Google 相册登录授权即可。

## 🔨 从源码构建

环境：JDK 17、Android SDK（compileSdk 37，minor API 2）、NDK 27、CMake 3.22.1。Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.5.0 / Compose BOM 2026.12.00（Material3 1.5.0）。

```bash
git clone https://github.com/603253925kk-pixel/GalleryApp.git
cd GalleryApp
gradle assembleDebug
# APK 输出：app/build/outputs/apk/debug/app-debug.apk
```

也可以直接看本仓库的 GitHub Actions：每次 push 到 `main` 都会自动构建，APK 发布在 Releases。

> **签名与版本（覆盖升级保证）**：所有构建使用同一把固定测试签名密钥（`app/keystore.b64`，构建时解码；这是调试级密钥，正式发布密钥不入库），`versionCode = 1000 + CI 运行号`、`versionName = 1.0.<运行号>` 每版自动递增。因此新版 APK 可直接覆盖升级安装，无需卸载。唯一例外：build-19 及更早版本使用临时签名，从 build-19 升到 build-20 需卸载一次，之后永久覆盖升级。后续构建不得退回临时签名。

> 原生库（whisper.cpp / sherpa-onnx / libmpv）按 **16 KB 页对齐**构建，适配 16 KB 页大小的设备。

## 🧩 技术栈

- Kotlin + Jetpack Compose + Material 3 Expressive
- AndroidX Media3 (ExoPlayer)：主流格式播放与 HLS / DASH / RTSP
- libmpv + FFmpeg：老容器与特殊音轨的兼容播放引擎
- whisper.cpp + OpenAI Whisper：本地高质量与省空间字幕模型
- sherpa-onnx + SenseVoiceSmall：本地中文优先字幕模型
- 可选自托管转写中继：微调 Cohere 2B、SenseVoice 与 NLLB 翻译（中继端运行，不随 APK 打包）
- Google ML Kit：本地字幕翻译与语言识别、中文 OCR、场景标签和人脸检测
- LiteRT + FaceNet：设备端人脸特征与人物分组
- Coil：图片加载；OkHttp：云服务与中继通信；WorkManager：后台任务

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

**An Android gallery that recognizes every format, organizes your library, and generates its own subtitles.** Videos downloaded through Thunder or Baidu Netdisk — MKV, m3u8, legacy containers, and more — show up and play here even when the stock gallery cannot see them. Videos without subtitles can be transcribed with on-device models, or through an optional self-hosted transcription relay for higher accuracy and server-side translation.

## ✨ Features

| Feature | Details |
|---|---|
| 🎬 **All-format recognition, dual playback engines** | Media3 plays MP4 / MKV / MOV / WebM / TS / M2TS / FLV / 3GP / M3U8 / MPD and more; AVI / WMV / ASF / RM / RMVB / VOB / MPG / MXF / WTV and MKV files with DTS / TrueHD audio fall back to libmpv automatically. Missing or wrong extensions are detected from file headers, while game resources and other non-media files are filtered out |
| 🔍 **Full-library media index** | Combines the system media library with file scanning to find media in Thunder, Baidu Netdisk, and other download folders; custom folders can be added. A local snapshot, index cache, and incremental refresh show existing results immediately and update in the background |
| ⏩ **Scrub preview** | Drag the seek bar and the frame follows your finger with a preview bubble; release to seek. Chapters and video bookmarks are supported |
| 🗂️ **Slidebox-style organizing** | One full-screen card at a time: swipe right to keep, left to trash, up to favorite, or move it to an album. Includes progress, multi-step undo, and recent move targets |
| 👥 **People, places, and scenes** | Groups media by faces, GPS places, and scene labels entirely on-device, with background precomputation so results are ready when opened. Photos and face data stay on the device |
| 🧠 **Correction learning** | Renaming, merging, removing, reassigning, or dismissing a merge suggestion teaches future people grouping; the UI shows how many corrections have shaped each person |
| 🪄 **Auto albums** | Custom albums can follow people, places, or scenes. Matching photos become virtual members without moving the original files, with optional new-photo notifications |
| 🎨 **Photo editor** | A Samsung Gallery-style workflow with enhance, filters, adjustments, crop, straighten, drawing, stickers, and text, plus undo and redo |
| 🔎 **Smart search** | Search by file name, OCR text in photos, scene labels, or spoken dialogue; dialogue results jump straight to the matching moment in the video |
| ☁️ **Cloud and backup** | Browse and play media from Baidu Netdisk and Google Drive; import from Google Photos through the official picker, and incrementally back up local photos and videos to Google Drive or Google Photos |
| 💬 **Auto subtitles** | Three on-device model tiers: SenseVoiceSmall (Chinese-first), Whisper large-v3-turbo (high quality), and Whisper base (space-saver). Results are cached per video and model tier. External .srt / .ass / .ssa / .vtt subtitles load automatically |
| 🌐 **Translation and tap-to-seek** | Switch between Original, Chinese, and Bilingual subtitles, adjust font size, and tap any line in the subtitle list to jump to that moment. Generated subtitles can be deleted and regenerated with a newer model |
| ♻️ **Duplicates and smart cleanup** | Finds exact duplicates, similar photos, and near-duplicate videos, recommends keeping the higher-resolution copy, and shows reclaimable space. Smart cleanup also lists large files, blurry photos, screenshots, screen recordings, and download leftovers; nothing moves to trash without confirmation |
| ✨ **Playback enhancement** | Real-time Balanced, Sharp, Strong, and Anime enhancement modes with split and press-and-hold comparison; DLNA casting is supported |
| 🗑️ **Trash** | Deletes go to a recoverable trash first. Permanent deletion is only available inside Trash and asks for confirmation |
| 🎨 **Pixel-style interface** | Material 3 Expressive with dynamic color, dark theme, and foldable-aware layouts |

## 💬 Subtitle system

ScrubGallery offers both on-device and relay-based subtitle generation:

- **On-device models (recommended default):** Models download inside the app on first use. SenseVoiceSmall is about 155 MB and is fast for Chinese; Whisper large-v3-turbo is about 547 MB for higher quality; Whisper base is about 141 MB for the fastest download. On-device generation does not upload audio.
- **Optional self-hosted relay:** The code includes a client for a compatible transcription relay. Its high-accuracy tier uses a fine-tuned Cohere 2B model on the relay, its fast tier uses relay-side SenseVoice, and relay translation can use NLLB. When relay transcription is selected, extracted audio is sent to the relay service. The relay address in public builds is a source-level configuration, not a public cloud service; use an on-device model unless you deploy a compatible relay yourself.
- **On-device translation:** When relay translation is not used, ML Kit can identify the subtitle language and translate it on the device after downloading the required model.
- **Subtitle management:** Caches from different model tiers can coexist and are found automatically during playback. “Delete subtitles” clears every generated cache for the video and stops unfinished generation, so subtitles can be regenerated with another model.

## 🆕 Recent updates

- **build-112:** Improved grid scrolling, delete feedback, background refresh merging, and thumbnail prefetch; fixed an anchoring bug that could open the wrong video from an organize card.
- **build-110:** Added the tap-to-seek subtitle list and generated-subtitle deletion to the subtitle menu; caches from older model tiers now load too.
- **build-108:** Fixed XML files being mistaken for SVG and strengthened MPEG-TS header validation.
- **build-107:** Excluded game resource files that the system had mistyped as images or videos, keeping them out of the library and organize queue.
- **build-106:** Added video-cover fallbacks, subtitle tap-to-seek, and display de-duplication for identical content.
- **build-104:** Capped subtitle lines and block height so unusually long cues no longer cover the video.
- **build-103:** Fixed the list-refresh queue after moving files.
- **build-101:** Added correction learning for people grouping; merges, renames, and removals now shape later assignments.
- **build-100:** Added auto albums that virtually collect photos by person, place, or scene.
- **build-99:** Added people, places, and scenes grouping with background precomputation.
- **build-96:** Reworked the photo editor, fixed EXIF orientation handling, and updated the viewer filmstrip and floating action bar.

## 🚧 In development

These features are being developed and validated, and are not yet released as finished features:

- Game-data recognition and residue cleanup: distinguish data from installed games from leftovers of uninstalled games, with whole-folder cleanup through Trash.
- Protected folders: protected folders stay out of the organize queue and require extra confirmation before moves or deletes.
- Subtitle-list interaction upgrade: a translucent overlay, previous/next-line controls, and punctuation-based splitting of long cues for more precise seeking.

## 📸 Screenshots

> Screenshots are being prepared. Feel free to share yours in Issues!

<!--
![Photo grid](docs/screenshots/grid.png)
![Scrub preview](docs/screenshots/scrub.png)
![Auto subtitles](docs/screenshots/subtitles.png)
![Organize mode](docs/screenshots/organize.png)
![Duplicates](docs/screenshots/duplicates.png)
-->

## 📥 Install

1. Download the latest APK from [Releases](https://github.com/603253925kk-pixel/GalleryApp/releases) (Android 10+).
2. Grant the **Photos and videos** permission on first launch.
3. To surface files in Thunder, Baidu Netdisk, and other download folders, enable “Scan download folders” in Settings or add folders manually.
4. Subtitle models download **inside the app on first use**. The Chinese-first model is about 155 MB and the high-quality model about 547 MB; Wi-Fi is recommended.
5. Baidu Netdisk requires **your own** Baidu Open Platform Client ID / Secret (an in-app guide is included); Google Drive and Google Photos only need account authorization.

## 🔨 Build from source

Requires JDK 17, Android SDK (compileSdk 37, minor API 2), NDK 27, and CMake 3.22.1. Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.5.0 / Compose BOM 2026.12.00 (Material3 1.5.0).

```bash
git clone https://github.com/603253925kk-pixel/GalleryApp.git
cd GalleryApp
gradle assembleDebug
# APK output: app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions builds every push to `main` and publishes APKs to Releases.

> **Signing and in-place upgrades:** Every build uses the same fixed test signing key (`app/keystore.b64`, decoded at build time; this is a debug-grade key and the formal release key is not in the repository). `versionCode = 1000 + CI run number` and `versionName = 1.0.<run number>` increase with every build, so new APKs install as upgrades without uninstalling. The only exception is upgrading from build-19 or earlier, which used temporary signing and requires one uninstall before build-20; later builds upgrade in place.

> Native libraries (whisper.cpp / sherpa-onnx / libmpv) are built with **16 KB page alignment** for 16 KB page-size devices.

## 🧩 Tech stack

- Kotlin + Jetpack Compose + Material 3 Expressive
- AndroidX Media3 (ExoPlayer): mainstream playback with HLS / DASH / RTSP
- libmpv + FFmpeg: fallback playback for legacy containers and special audio tracks
- whisper.cpp + OpenAI Whisper: on-device high-quality and space-saver subtitle models
- sherpa-onnx + SenseVoiceSmall: on-device Chinese-first subtitle model
- Optional self-hosted transcription relay: fine-tuned Cohere 2B, SenseVoice, and NLLB translation running relay-side, not bundled in the APK
- Google ML Kit: on-device subtitle translation and language ID, Chinese OCR, scene labels, and face detection
- LiteRT + FaceNet: on-device face embeddings and people grouping
- Coil for image loading, OkHttp for cloud and relay communication, and WorkManager for background jobs

Third-party components and licenses: [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

## 🤝 Contributing

Issues and PRs are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md). If this project helps you, a ⭐ Star means a lot!

## 📮 Feedback & suggestions

Got an idea, hit a bug, or just want to talk about the project? Reach the author:

- 📧 Email: [603253925kk@gmail.com](mailto:603253925kk@gmail.com)
- 💬 [GitHub Issues](https://github.com/603253925kk-pixel/GalleryApp/issues) (please include screenshots and steps to reproduce for bugs)

## 📄 License

[MIT](LICENSE) © 603253925kk-pixel. Third-party components: [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
