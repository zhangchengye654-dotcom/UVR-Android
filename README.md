# UVR 分轨 · Android

在安卓手机上把一首歌拆成人声和伴奏，分别试听、保存和分享。两款 UVR MDX-Net 模型随安装包提供，首次使用也可以离线运行。应用没有联网权限。

**[下载 v1.0.0 安装包](https://github.com/zhangchengye654-dotcom/UVR-Android/releases/download/v1.0.0/UVR-Android-1.0.0-universal.apk)**　·　[版本说明和 SHA-256 校验文件](https://github.com/zhangchengye654-dotcom/UVR-Android/releases/tag/v1.0.0)

支持 Android 10 及以上的 64 位系统，包含 `arm64-v8a` 和 `x86_64`。本项目是基于 [Ultimate Vocal Remover](https://github.com/Anjok07/ultimatevocalremovergui/tree/v5.6) 的独立 Android 实现，专注于两轨分离。

<p>
  <img src="docs/home.png" width="30%" alt="选择音频与分离模式">
  <img src="docs/progress.png" width="30%" alt="后台分离进度">
  <img src="docs/result.png" width="30%" alt="查看实际用时并试听两条音轨">
</p>

## 怎么用

1. 在手机上打开 APK，按系统提示安装。启动 **UVR 分轨**，选择手机中的音频，也可以从其他应用分享音频到这里。
2. 先用默认的 **快速** 模式。想对比细节时，选 **高质量** 重新分离，同名文件会分别保存。
3. 点击 **开始分离**。允许通知即可在通知栏查看进度和取消任务，拒绝通知也可以继续。
4. 处理完成后，点击人声或伴奏旁的播放按钮。拖动进度条可以定位到同一段，切换音轨会保留播放位置。点右侧分享图标可单独导出其中一条。

两条文件保存在内部存储的 **Music/UVR** 目录，格式为 44.1 kHz、16 位、双声道 PCM WAV。原文件保持不变。首页的 **记录** 可查看最近 30 次分离。

## 模式与空间

| 模式 | 内置模型 | 适用情形 |
| --- | --- | --- |
| 快速 | UVR_MDXNET_1_9703 | 优先考虑速度和内存占用，先提取人声 |
| 高质量 | UVR-MDX-NET-Inst_HQ_3 | 优先提取伴奏，计算量更高，可对比两种模式的实际效果 |

- 可读取常见的 MP3、WAV、FLAC 和 M4A 单声道或双声道音频。具体编码支持取决于系统解码器。
- 两条成品合计约 21 MB/分钟，处理时还需要解码缓存。3 分钟的常见立体声文件建议预留约 150 MB。
- 分离效果会受到录音、混响和伴唱影响。高质量模式也可能有残余人声或乐器。
- 支持切到后台处理。系统的省电策略可能中断长任务。中途取消会清理本次未完成的文件。
- 速度随处理器、温度和其他应用负载变化。完成页显示本次实际用时和处理倍速。详见[测试记录](docs/testing.md)。

## 开发

- [Windows 构建与模型转换](docs/build.md)
- [模型来源、致谢和第三方许可](app/src/main/assets/credits.txt)
- [UVR v5.6 项目说明](https://github.com/Anjok07/ultimatevocalremovergui/blob/v5.6/README.md) 与 [UVR 公开模型库](https://github.com/TRvlvr/model_repo/releases/tag/all_public_uvr_models)

感谢 Ultimate Vocal Remover、Anjok07、KUIELab、Woosung Choi 和各项目贡献者。推理使用 [ncnn](https://github.com/Tencent/ncnn)，频谱变换使用 [KISS FFT](https://github.com/mborgerding/kissfft)，MP3 快速解码使用 [dr_mp3](https://github.com/mackron/dr_libs)。
