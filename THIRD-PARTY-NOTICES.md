# Third-Party Notices

GalleryApp itself is licensed under the [MIT License](LICENSE). It uses the
third-party components below, each under its own license. Speech models are
**not bundled in the APK** — the app downloads them on first use from their
upstream sources, and their licenses apply to those downloads.

## Libraries

| Component | License | Upstream |
|---|---|---|
| AndroidX / Jetpack Compose / Material 3 | Apache License 2.0 | https://github.com/androidx/androidx |
| AndroidX Media3 (ExoPlayer) | Apache License 2.0 | https://github.com/androidx/media |
| Coil | Apache License 2.0 | https://github.com/coil-kt/coil |
| Kotlin / kotlinx.coroutines | Apache License 2.0 | https://github.com/JetBrains/kotlin |
| whisper.cpp (incl. ggml) | MIT License | https://github.com/ggml-org/whisper.cpp |
| sherpa-onnx | Apache License 2.0 | https://github.com/k2-fsa/sherpa-onnx |
| Google ML Kit (Translate, Language ID, Text Recognition, Image Labeling, Face Detection) | ML Kit Terms of Service (proprietary Google SDK; free to use; on-device processing; models downloaded at runtime) | https://developers.google.com/ml-kit/terms |

## Fallback playback engine (libmpv / FFmpeg)

Exotic containers (WMV/ASF, RM/RMVB, VOB, AVI, MXF, DTS/TrueHD audio, …)
are played by a bundled libmpv build, used as an unmodified shared
library (`libmpv.so` plus its FFmpeg companion libraries):

| Component | License | Source |
|---|---|---|
| mpv / libmpv | GNU Lesser General Public License v2.1 or later (LGPLv2.1+) | https://github.com/mpv-player/mpv |
| FFmpeg (libavcodec, libavformat, libavfilter, libavutil, libavdevice, libswresample, libswscale) | LGPLv2.1+ (the mpv-android build is configured without GPL-only components) | https://ffmpeg.org |
| mpv-android (Android build of the above) | GPLv3 for the app code; the bundled native libraries retain their LGPL licensing as above | https://github.com/mpv-android/mpv-android |

The native libraries are taken unmodified from the mpv-android project's
official release APK (arm64-v8a). Corresponding source for the exact
build is available from the mpv-android, mpv, and FFmpeg projects at the
URLs above. The app's own JNI bridge (`mpv_jni.c`) is original code
written for this project and is MIT-licensed like the rest of the app.
libmpv is dynamically linked; users may replace `libmpv.so` with a
modified LGPL build by rebuilding the app from source.

## Models (downloaded at runtime)

| Model | License | Notes |
|---|---|---|
| OpenAI Whisper (large-v3-turbo, base) | MIT License — OpenAI releases Whisper's code **and model weights** under MIT | https://github.com/openai/whisper |
| SenseVoiceSmall (FunAudioLLM / FunASR, Alibaba Group) | **FunASR Model Open Source License Agreement v1.1** (not MIT/Apache). Commercial use is permitted under that agreement, provided the source and author information are attributed and the model name "SenseVoiceSmall" is retained. The SenseVoice source code is MIT; the weights are under the FunASR Model License | Model card: https://huggingface.co/FunAudioLLM/SenseVoiceSmall · License: https://github.com/modelscope/FunASR/blob/main/MODEL_LICENSE |

Attribution for the SenseVoiceSmall model, as required by its license:
**SenseVoiceSmall by FunAudioLLM / FunASR (Alibaba Group)**.

## Playback enhancement

The realtime playback enhancement （均衡/清晰/动画） is an original GLSL
pipeline written for this app (bilateral-style smoothing, unsharp masking,
vibrance/S-curve color, Sobel line darkening for animation), built on
AndroidX Media3's effect framework (Apache License 2.0, listed above).
The animation mode follows the general approach popularized by Anime4K
(https://github.com/bloc97/Anime4K, MIT License); no Anime4K shader code
or CNN weights are bundled — the shader here is an independent
implementation. No third-party super-resolution weights ship in this
build.

## People / places grouping

On-device face grouping uses Google ML Kit Face Detection and Image
Labeling (Google ML Kit Terms), TensorFlow Lite 2.16.1 (Apache License
2.0), and a FaceNet embedding model (facenet.tflite, 128-d) from
FaceRecognition_With_FaceNet_Android by Shubham Panchal
(https://github.com/shubham0204/FaceRecognition_With_FaceNet_Android,
Apache License 2.0), downloaded on first use. All face processing runs
locally on the device; no photo or face data leaves the phone.

## Services

- Baidu Netdisk and Google Drive integrations use each provider's official
  APIs and OAuth. Users connect their own accounts; Baidu requires the user's
  own Baidu Open Platform application credentials. Use is subject to each
  provider's terms.

## AI enhance (super-resolution / frame interpolation)

Offline AI enhance uses ncnn (Tencent, BSD 3-Clause) with Vulkan compute,
linked into the app's own native library. Model weights are downloaded on
first use, not bundled: Real-ESRGAN ncnn weights (realesr-animevideov3
x2/x3/x4, realesrgan-x4plus; Xintao Wang et al., BSD 3-Clause) from the
official Real-ESRGAN v0.2.5.0 release, and RIFE v4.6 flownet weights
(HZwer et al., MIT; ncnn conversion by nihui) from the rife-ncnn-vulkan
repository. The integration code is original to this project.
