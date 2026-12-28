# UVR 分轨 · Android

手机本地分离人声、伴奏，也可以分成主唱、和声、伴奏三轨。**模型和推理运行库全部内置**，首次启动即可断网分离。支持 Android 10 或更高版本的 64 位设备（arm64-v8a、x86_64）。

**[下载 v2.1.1 安装包](https://github.com/zhangchengye654-dotcom/UVR-Android/releases/download/v2.1.1/UVR-Android-2.1.1-universal.apk)**　·　[发布说明和 SHA-256](https://github.com/zhangchengye654-dotcom/UVR-Android/releases/tag/v2.1.1)

安装包约 538 MB。已装旧版的用户可直接覆盖安装，保留原有记录。手机网络访问 GitHub 困难时，可在电脑上下载后用 USB 传到手机。使用 Android 10 且已安装 v2.1.0 时，请先手动覆盖安装 v2.1.1 以修复签名读取问题。后续可在「设置 → 软件更新」检查新版本。

<p>
  <img src="docs/home.png" width="30%" alt="选择音频">
  <img src="docs/models.png" width="30%" alt="内置模型">
  <img src="docs/result.png" width="30%" alt="三轨导出结果">
</p>

## 从一段副歌开始

1. 选择音频。长按可多选，也可从文件管理器分享一首音频。支持系统能解码的单声道与双声道文件，包括 MP3、WAV、M4A、FLAC。
2. 点击「分离模型」直接切换模型。想要更少串音，建议先试听 Ultra。想节省时间，可以试试极速轻量。
3. 选择「选一段试听」，拖到副歌起点，选 10、15 或 30 秒。返回原曲换一个模型，用相同起点和时长再试一次，完成页会显示上次同名音频的对应试听轨。试听片段也会保存。
4. 选好后点「开始分离」。允许通知可以在后台查看进度。批量任务按顺序执行，取消或异常时保留已经完成的文件。
5. 在完成页切换音轨、拖动进度条、变速变调或循环试听。混音可调各轨音量并另存为一个文件。速度和音调仅影响试听。记录保留最近 30 次导出。

## 如何节省空间

默认在 **Music/UVR** 保存两条 M4A。打开「导出设置」可以选择音轨、码率、文件夹和时间戳。只保存伴奏或只保存人声约占双轨的一半。选 M4A 或 MP3 时，**同时保留无损 WAV** 默认关闭。开启后每轨多存一个 WAV 文件。旧版 WAV 可从「记录 → 转码」生成压缩副本，原件保留。

| 20 分钟双轨 | 预计成品总大小（十进制） |
| --- | ---: |
| M4A 或 MP3，128 kbps | 约 38 MB |
| M4A 或 MP3，192 kbps | 约 58 MB |
| M4A 或 MP3，256 kbps | 约 77 MB |
| WAV，44.1 kHz 双声道 PCM16 | 约 423 MB |
| FLAC，无损 | 随内容变化 |

压缩在分离后进行。处理时会临时使用解码缓存和 WAV，结束后清理。普通 20 分钟双轨建议预留 1 GB，三轨或双模型融合需要更多空间。无损指保存分离结果时没有再做有损编码，无法恢复原录音中已经丢失的细节。

## 模型和硬件

| 需求 | 模型或功能 | 使用提示 |
| --- | --- | --- |
| 处理长音频 | 极速轻量（默认） | NVS Standard，移动 CPU，低计算量 |
| 比较人声细节 | Ultra | NVS Ultra v5，RoFormer，移动 CPU，限非商业用途 |
| 试用骁龙加速 | 骁龙 NPU | Ultra FP16，自动检测 Hexagon，限非商业用途 |
| 去掉人声 | Inst HQ 5 | 直接预测伴奏，与旧版 HQ 3 比较乐器细节 |
| 提取人声 | Voc FT | 直接预测人声，可尝试降低伴奏串入 |
| 兼容旧版 | 快速、高质量 | MDX-Net 1、Inst HQ 3，保留旧权重 |
| 主唱、和声、伴奏 | 三轨分离 | 先分离人声和伴奏，再用 UVR KARA 拆出主唱和和声 |
| 减少人声拖尾 | 人声去混响 | Reverb HQ，仅处理人声，可能削弱气声 |

- [UVR 6.0.3 目录](https://github.com/Anjok07/ultimatevocalremovergui/blob/v6.0.3/uvr6/data/model_catalog.json)中的六款 MDX 模型使用 ncnn 运行，原始文件来自 [UVR 模型库](https://github.com/TRvlvr/model_repo/releases/tag/all_public_uvr_models)。此应用仅包含表内模型。
- [移动模型](https://github.com/cwuom/NeriPlayer/releases/tag/vocal-separation-v4)来自 cwuom。Ultra 权重遵循 [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/)。首次使用手机模型会从 APK 展开并校验，Standard、Ultra CPU、Ultra NPU 分别额外占用约 27、109、210 MB。无需联网。
- 「专业参数」的 Vulkan 仅用于 MDX。自动测速会在第一段对比 CPU 和 GPU 的输出与耗时。短音频可能受 GPU 启动开销影响。移动模型的 CPU 版使用 ExecuTorch。
- 骁龙 NPU 为试验功能。Android 12+ 的 ARM64 骁龙设备可尝试，包括 SM8975 和 iQOO 16。基于 [NVS](https://github.com/cwuom/neri-vocal-separation/tree/main/npu) 和 [ggml b13758](https://github.com/ggml-org/llama.cpp/releases/tag/b13758)，内置 v73、v75、v79、v81、v85。实际可用性由系统驱动决定。独立进程初始化或推理失败后自动用 CPU 重试。请以结果页的「NPU · Hexagon」或「Ultra（回退）」为准。未在实体手机验证加速。
- 分离有残留时，先试「重叠 25%」，再比较「双模型融合」或「MDX 双向降噪」。它们会增加耗时，并非每首歌都会改善。强混响、叠唱、电音和密集乐器仍可能出现串音、缺损或金属声。

## 联网和更新

音频始终在本机处理。联网仅用于检查版本、读取公告和下载安装包。设置中的「更新线路」可选自动、备用线路、GitHub 直连。自动模式会同时访问 GitHub、jsDelivr、gh-proxy.com 和 ghproxy.net，备用线路只使用后三者。备用源提供的版本清单与公告需要通过本应用的签名校验。后台检查默认开启，约每 12 小时一次，受系统调度和网络影响。自动下载默认关闭，打开后会在非计费 Wi-Fi 上开始下载。更新会检查文件 SHA-256、应用包名、版本和签名。前台会调起系统安装器，后台可通过通知或更新页继续。首次需要允许此来源安装应用，每次安装由用户确认。

[维护与发布说明](docs/build.md) · [测试记录](docs/testing.md) · [模型与开源许可](app/src/main/assets/credits.txt)

本项目为独立 Android 实现。感谢 [Ultimate Vocal Remover](https://github.com/Anjok07/ultimatevocalremovergui/tree/v5.6)、Anjok07、KUIELab、Woosung Choi、[Neri Vocal Separation](https://github.com/cwuom/neri-vocal-separation) 和各开源项目贡献者。
