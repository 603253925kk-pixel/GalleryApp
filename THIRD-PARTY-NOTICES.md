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
| Google ML Kit (Translate, Language ID) | ML Kit Terms of Service (proprietary Google SDK; free to use; on-device processing; models downloaded at runtime) | https://developers.google.com/ml-kit/terms |

## Models (downloaded at runtime)

| Model | License | Notes |
|---|---|---|
| OpenAI Whisper (large-v3-turbo, base) | MIT License — OpenAI releases Whisper's code **and model weights** under MIT | https://github.com/openai/whisper |
| SenseVoiceSmall (FunAudioLLM / FunASR, Alibaba Group) | **FunASR Model Open Source License Agreement v1.1** (not MIT/Apache). Commercial use is permitted under that agreement, provided the source and author information are attributed and the model name "SenseVoiceSmall" is retained. The SenseVoice source code is MIT; the weights are under the FunASR Model License | Model card: https://huggingface.co/FunAudioLLM/SenseVoiceSmall · License: https://github.com/modelscope/FunASR/blob/main/MODEL_LICENSE |

Attribution for the SenseVoiceSmall model, as required by its license:
**SenseVoiceSmall by FunAudioLLM / FunASR (Alibaba Group)**.

## Services

- Baidu Netdisk and Google Drive integrations use each provider's official
  APIs and OAuth. Users connect their own accounts; Baidu requires the user's
  own Baidu Open Platform application credentials. Use is subject to each
  provider's terms.
