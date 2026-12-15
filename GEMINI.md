# 拉画相册 ScrubGallery — 项目记忆

## 项目是什么
原生安卓相册 App（Kotlin + Compose + Media3），招牌交互是三星相册式的底部胶片条拉画面（filmstrip scrubber）。作者：巢嘉阳。开源（MIT），GitHub 仓库 603253925kk-pixel/GalleryApp。applicationId：`com.cjy.gallery`；minSdk 29，targetSdk 37。目标设备：三星 W25 折叠屏（Android 16，16 KB page-size，内屏 1968x2184），原生库必须 16 KB 对齐。

## 铁律（违反任何一条都是事故）
1. **签名与版本**：所有构建用固定签名证书（SHA-256 `999fc257e031a4d5b51b7db8347570ac63202e1a5091af2f601e024ecc095f69`，keystore base64 在 `app/keystore.b64`），versionCode 每版递增（1000+CI 运行号），必须能覆盖升级、单图标。绝不让用户卸载重装。
2. **删除只进回收站**：任何删除入口（整理/查看器/多选/智能清理/查重）都必须走统一回收站引擎；回收站彻底删除/清空是唯一不可逆处，必须弹「彻底删除后无法恢复」确认。失败必须弹提示，绝不静默降级为永久删除。每次回收站操作写 `files/trash-log.txt`。
3. **后台预计算**：查重、智能清理、字幕、媒体扫描等分析类功能必须后台预先算好并持久化结果（按 MediaStore id+大小+mtime 增量），打开页面秒出结果，不许让用户在界面等 spinner。
4. **构建走 GitHub CI**：本地 Gradle 沙箱不可用，不要在本机跑 Gradle 构建；推送后由 GitHub Actions 出包。Muse 的 GitHub App 没有 workflows 权限，workflow 文件改动走网页 UI。
5. **装机走静默快路**：手机侧下载 APK → 复制 `/data/local/tmp/` → `pm install -r`；装完必须清三星双开分身 `pm uninstall --user 95 com.cjy.gallery`。不用 VM 流式 adb install 大包。

## UI 与交互
- Pixel 风 Material 3 Expressive，纯色哑光，**不要玻璃拟态（glassmorphism）**。
- 交互以三星相册为标准：底部胶片条拉画面、整理模式点卡打开大图/视频、智能清理两级返回。
- 折叠屏与小屏两套交互系统（内屏展开/外屏折叠分别适配）。
- 动画要顺滑（对标 Google Photos 的流畅感）；图标与布局和谐，用户对丑零容忍。

## 功能现状与路线
- 已有：全格式视频播放（Media3 + libmpv 兜底）、全盘扫描（缓存优先）、Slidebox 式整理、回收站（含彻底删除）、图片+视频近似查重（抽帧感知指纹）、后台字幕（Whisper/SenseVoice，SenseVoice 权重为阿里 FunASR 协议须署名）、ML Kit 翻译、Google Drive 备份（全量未备份）、Google Photos 导入、实时 AI 增强 v1（经典管线：放大 ≤1440p+去块/降噪/锐化/色彩；动画档 Anime4K 风格；暂无 CNN 超分权重）、折叠屏双 UI、三星相册替换+一键还原、隐藏相册。
- 路线图（用户已批准）：人物/地点/场景分组（端侧人脸聚类、地图相册、那年今日）+ RIFE 补帧；Real-ESRGAN/Real-CUGAN 超分、抠图、消除、SigLIP 2 语义搜图、NAFNet、老照片修复、Depth Anything V2 Small 3D、SSIV、Anime4K GLSL；原创：套娃文件内置解压、店铺宣传素材机、折叠屏双屏放映厅、摄影年报、台词金句卡。
- **不做**：私有云/NAS。瘦身（arm64-only+R8）与正式发布签名等功能完善后再说。APK 体积不是约束，不要为瘦身砍功能。
- AI 增强正确打法：GLSL 实时 + 暂停 CNN 高质量帧 + 照片离线超分；AI 全部端侧。

## Google 后台
- Google Cloud 项目 ScrubGallery（ID `scrubgallery`，账号 cjywdnmd@gmail.com）；Drive API + Photos Picker API 已启用；OAuth 同意屏幕 External/Testing，范围 drive.readonly + drive.file；测试用户只有 cjywdnmd@gmail.com（维持不变，除非作者说改）。
- Android OAuth 客户端：`203777185605-em8bokthtsujvcev4hmpthc7najgitd3.apps.googleusercontent.com`。

## 协作方式
- 作者发想法/截图/视频，AI 实现打包，他在 W25 上实测验收。验收以手机截图/录屏为准，证据不足不宣称「修好了」。
- 改代码前先看相关文件的现有实现；删除路径改动必须审计所有删除入口。
- 构建出包后静默装机自检（能静默就静默，不抢屏幕操作第三方 App），再交付用户复测。
- 回复用简体中文，时间用 12 小时制。反馈邮箱 603253925kk@gmail.com（已公开在 README）。
