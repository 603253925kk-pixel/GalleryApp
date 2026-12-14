# GalleryApp

原生安卓相册（Kotlin + Jetpack Compose + Material 3 Expressive / Pixel 风）。

功能：
- 照片/视频全格式扫描（mp4/mkv/avi/mov/webm/ts/m2ts/flv/3gp/f4v/m3u8 可播，wmv/rmvb 等列出并标注；图片含 heic/avif/gif），每次打开自动扫描（含迅雷/百度云下载目录与 SAF 添加的文件夹）
- 视频播放：三星式拖动帧预览（拉画面）、外挂字幕（srt/ass/vtt）、自动字幕（whisper.cpp / SenseVoice 本地识别）+ ML Kit 离线翻译（原文/中文/双语）
- Slidebox 式滑动整理（保留/回收站/收藏/移相册/撤销）
- 云盘：百度网盘 + Google Drive（浏览、播放、备份）
- 重复项检测与合并（精确哈希 + 感知哈希 + 视频帧指纹）
- 回收站（可恢复删除）

构建：GitHub Actions 在 push 到 main 时自动构建 debug APK，产物见 Releases 与 Artifacts；构建失败时会自动把日志尾部写进 “Build failure log” issue。

注意：
- 百度网盘需要在设置里填自己的百度开放平台 Client ID/Secret（App 内有指引）。
- 自动字幕模型首次使用时在 App 内下载（large-v3-turbo q5_0 约 550MB / SenseVoiceSmall int8 约 230MB / base 约 140MB）。
- 原生库按 16 KB 页对齐构建（适配 16 KB 设备，如 Samsung W25）。
