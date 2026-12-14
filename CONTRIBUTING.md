# Contributing to GalleryApp

Thanks for your interest! Issues and pull requests are welcome.

## Build

Requirements: JDK 17, Android SDK (compileSdk 37), NDK 27, CMake 3.22.1.

```bash
git clone https://github.com/603253925kk-pixel/GalleryApp.git
cd GalleryApp
gradle assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. CI (GitHub
Actions) builds every push to `main` and publishes APKs to Releases; if a
build fails, the log tail is posted to the "Build failure log" issue.

Native libraries must stay **16 KB page aligned** (the CI `verify16k` task
checks this) so the app runs on 16 KB page-size devices.

## Reporting a format that won't play

Format compatibility reports are especially valuable. Please include:

- File extension and container (e.g. `.mkv`, `.ts`, `.m3u8`)
- Video/audio codec if known (e.g. HEVC 10-bit, AC3) — MediaInfo output is perfect
- Where the file came from (Thunder, Baidu Netdisk, camera, …)
- What happens: not listed / listed but won't play / plays without sound / no scrub preview
- Device model + Android version, and the app build number (Settings → About)

Please don't upload copyrighted video files; a short self-recorded sample that
reproduces the problem is welcome if you have one.

## Pull requests

- Keep changes focused; describe what and why.
- Match the existing Kotlin/Compose style.
- If you add a dependency or a downloadable model, add its license to
  [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
- UI text is Chinese-first with English where it makes sense; new strings
  should not hardcode user-facing text in logic code.

## License

By contributing, you agree your contributions are licensed under the
[MIT License](LICENSE).
