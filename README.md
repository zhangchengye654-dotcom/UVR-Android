# UVR 分轨 · Android

手机本地分离人声、伴奏，也可以分成主唱、和声、伴奏三轨。**内置快速模型，另外 8 项模型和功能可按需安装**，首次启动即可断网分离。支持 Android 10 或更高版本的 64 位设备（arm64-v8a、x86_64）。

**[下载 v2.4.1 正式版 APK](https://github.com/zhangchengye654-dotcom/UVR-Android/releases/download/v2.4.1/UVR-Android-2.4.1-universal.apk)**　·　[离线模型包 ZIP](https://github.com/zhangchengye654-dotcom/UVR-Android/releases/download/v2.4.0/UVR-Detail-Models.zip)　·　[发布说明和 SHA-256](https://github.com/zhangchengye654-dotcom/UVR-Android/releases/tag/v2.4.1)

安装包约 46.49 MB。**2.4.0 正式版**可以进入「我的 → 软件更新 → 立即检查」，下载约 0.92 MB 的增量包。更早的版本直接下载完整 APK。覆盖安装可保留已安装的兼容模型和原有记录。若补丁合成失败，请在软件更新页选择「改用完整包」。

APK 备用下载　[线路 1](https://gh-proxy.com/https://github.com/zhangchengye654-dotcom/UVR-Android/releases/download/v2.4.1/UVR-Android-2.4.1-universal.apk)　·　[线路 2](https://ghproxy.net/https://github.com/zhangchengye654-dotcom/UVR-Android/releases/download/v2.4.1/UVR-Android-2.4.1-universal.apk)。两条线路均由第三方提供，请核对发布页的 SHA-256。

**旧版模型下载提醒**　2.1.0 和 2.1.1 的全模型安装包已停止提供，历史版本说明仍保留。2.2.0 用户请先升级再下载模型。如果手机里已保存 2.1.1 完整包，仍可离线导入，无需安装旧版。

<p>
  <img src="docs/home.png" width="30%" alt="选择音频">
  <img src="docs/models.png" width="30%" alt="按需安装模型">
  <img src="docs/lines.png" width="30%" alt="线路测速">
</p>

## 从一段副歌开始

1. 选择音频。长按可多选，也可从文件管理器分享一首音频。支持系统能解码的单声道与双声道文件，包括 MP3、WAV、M4A、FLAC。
2. 点击「分离模型」直接切换模型。想要更少串音，建议先试听 Ultra。想节省时间，可以试试极速轻量。
3. 点「对比试听 · 原版与保真」，选 2～4 个方案，指定同一片段（10、15、30 或 60 秒）。播放时点选其他模型的音轨可在相同位置切换。选定后可直接处理全曲。试听结果也会保存。
4. 选好后点「开始分离」。允许通知可以在后台查看进度。批量任务按顺序执行，取消或异常时保留已经完成的文件。
5. 在完成页切换音轨、拖动进度条、变速变调或循环试听。混音可调各轨音量并另存为一个文件。速度和音调仅影响试听。记录保留最近 30 次导出。

## 2.4.1 的下载与更新

- 公开模型、音频分离和应用更新无需激活。受邀设备可以在「我的 → 软件更新 → 个人专线」输入激活码。启用后，自动模式优先从专线获取模型和更新包，连接失败时再尝试公开线路。
- 激活码在设备上验证并加密保存，可在同一页面停用。专线只用于内置模型和签名更新，普通自定义下载不携带专线凭据。
- 每个新版本只给上一正式版制作增量包。应用通过签名清单判断当前版本是否适用。

## 2.4.0 的伴奏细节

分离后如果镲片变薄、吉他拨弦声变轻，或混响尾音过早消失，可以先对比同一段 15 秒的伴奏。选「对比试听 · 原版与保真」，在两个伴奏按钮之间切换，再用更喜欢的方案处理全曲。新功能默认关闭。

- **伴奏保真**　首页「伴奏细节」可配合当前模型使用，包括内置快速模型。简易模式的「智能模式 → 伴奏保真」预设会选用 Ultra。
- **精细融合**　预设使用 Ultra 和 Inst HQ 3。需要两次分离，耗时更长，临时文件约占 10.6 MB/分钟。
- **离线导入**　下载 [Ultra 和 Inst HQ 3 模型包](https://github.com/zhangchengye654-dotcom/UVR-Android/releases/download/v2.4.0/UVR-Detail-Models.zip)（约 143.30 MB），在「模型 → 导入伴奏模型包」直接选 ZIP，无需解压。已装模型会跳过。Ultra 仅限非商业用途，见[模型声明](app/src/main/assets/nvs-p-v5-NOTICE.txt)。

保留更多乐器细节也可能带回少量人声。查看[同段试听界面](docs/detail-preview.png)和[实测结果与限制](docs/detail-testing.md)。

## 2.3.1 的模型加载

选好音频后，应用会提前加载快速、Voc FT、Inst HQ 等 MDX 模型。连续使用相同模型和参数时会复用已加载的模型，空闲约 3 分钟或内存紧张时释放。模型权重没有改变。

首次使用 Vulkan 时，CPU 可以先开始分离。打开「我的 → 性能中心」查看[上次 MDX 分离的耗时](docs/mdx-load.png)，区分解码、模型加载或复用、首段推理与 GPU 准备时间。后台准备与分离可能同时进行。点「清除模型预热记录」可以释放预热模型并重置测速选择，保留音频与下载文件。

## 2.3.0 的分离与个性化

- 点击首页右上角切换「简易模式」和「专家模式」。首页提供人声、伴奏、低功耗等预设，也可以保存一份个人预设。建议先用相同片段对比清晰度和串音，再决定是否开启融合或降噪。
- 单曲全长分离可以暂停。意外中断后从首页继续，保留私有缓存中的解码数据和主模型已处理部分。修改关键参数、融合、去混响或三轨等情况下可能需要重算。主动取消或清除恢复数据会放弃断点。
- 在刚完成的双轨结果页，点「局部重新分离」对指定片段更换模型。新旧片段交界处做短交叉淡化，整曲另存。建议使用无损原轨，有损音频会再次编码。
- 「我的 → 性能中心」用 6 秒测试信号比较本机 CPU、Vulkan 和匹配的 Hexagon 模型。可应用最快组合、启用高温保护或调整充电策略。耗时包括模型加载，长音频速度和分离质量请另行试听。
- 「我的 → 个性化与备份」可选深浅色、主题色、壁纸、波形、桌面图标、首页顺序，导出和恢复主要处理设置。备份不含音频、模型或私人图片。

<p>
  <img src="docs/compare.png" width="30%" alt="多模型同步试听">
  <img src="docs/repair.png" width="30%" alt="局部重新分离">
  <img src="docs/bench.png" width="30%" alt="模拟器性能自测示例">
</p>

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
| 处理长音频 | 极速轻量 | NVS Standard，移动 CPU，低计算量 |
| 比较人声细节 | Ultra | NVS Ultra v5，RoFormer，移动 CPU，限非商业用途 |
| 试用骁龙加速 | 骁龙 NPU | Ultra FP16，自动检测 Hexagon，限非商业用途 |
| 去掉人声 | Inst HQ 5 | 直接预测伴奏，与旧版 HQ 3 比较乐器细节 |
| 提取人声 | Voc FT | 直接预测人声，可尝试降低伴奏串入 |
| 兼容旧版 | 快速、高质量 | MDX-Net 1、Inst HQ 3，保留旧权重 |
| 主唱、和声、伴奏 | 三轨分离 | 先分离人声和伴奏，再用 UVR KARA 拆出主唱和和声 |
| 减少人声拖尾 | 人声去混响 | Reverb HQ，仅处理人声，可能削弱气声 |

- [UVR 6.0.3 目录](https://github.com/Anjok07/ultimatevocalremovergui/blob/v6.0.3/uvr6/data/model_catalog.json)中的六款 MDX 模型使用 ncnn 运行，原始文件来自 [UVR 模型库](https://github.com/TRvlvr/model_repo/releases/tag/all_public_uvr_models)。此应用仅包含表内模型。
- [移动模型](https://github.com/cwuom/NeriPlayer/releases/tag/vocal-separation-v4)来自 cwuom。Ultra 权重遵循 [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/)。Standard、Ultra CPU、Ultra NPU 分别约 27、109、210 MB。安装后可以离线使用，点选已安装的模型可移除。
- 「专业参数」的 Vulkan 仅用于 MDX。自动模式在 GPU 就绪后对比 CPU 和 GPU 的输出与耗时，CPU 更快时记住选择 24 小时。短音频可能全程使用 CPU。移动模型的 CPU 版使用 ExecuTorch。
- 骁龙 NPU 为试验功能。Android 12+ 的 ARM64 骁龙设备可尝试，包括 SM8975 和 iQOO 16。基于 [NVS](https://github.com/cwuom/neri-vocal-separation/tree/main/npu) 和 [ggml b13758](https://github.com/ggml-org/llama.cpp/releases/tag/b13758)，内置 v73、v75、v79、v81、v85。实际可用性由系统驱动决定。独立进程初始化或推理失败后自动用 CPU 重试。请以结果页的「NPU · Hexagon」或实际 CPU 模型名称为准。未在实体手机验证加速。
- 分离有残留时，先试「重叠 25%」，再比较「双模型融合」或「MDX 双向降噪」。它们会增加耗时，并非每首歌都会改善。强混响、叠唱、电音和密集乐器仍可能出现串音、缺损或金属声。

## 下载与续传

- 「下载 → 新建下载」接受有权下载的公网 HTTPS 文件直链，可自定义文件名和 SHA-256。普通文件写入 Download/UVR，按队列依次传输。支持后台通知、Wi-Fi 限制、限速、进度、速度曲线和预计剩余时间。
- 普通链接只访问原站及其跳转地址。自定义 GitHub Release 链接需明确勾选才会走备用线路。登录页、网盘分享页等不属于文件直链。服务器缺少分段能力或可靠版本标识时可能从头下载。请自行核对普通文件来源和校验值。

- 模型管理默认比较 GitHub 直连、gh-proxy.com、ghproxy.net 的响应。自动模式中，失败分块会换线重试。也可固定一条线路。
- 「高速多线程下载」同时控制模型、软件更新和增量包。默认计费网络 2 条、其他网络 4 条，可手动选 1、2、4、6、8 条。小文件会自动减少并行连接。连接越多未必越快，遇到限速可以减少连接。
- 点「暂停下载」，再点对应模型或更新即可续传。即使切换线路或调整连接数，也能保留已完成的部分。完成后校验 SHA-256。清理模型或更新缓存不会删除导出的音频。
- 直接下载 [独立模型文件](https://github.com/zhangchengye654-dotcom/UVR-Android/releases/tag/v2.3.0)，校验分块并尝试只重下受损部分。也可导入相应的模型原文件。

## 联网和更新

音频始终在本机处理。联网用于检查版本、读取公告与设置、测速，以及用户选择的下载和反馈。设置中的「更新线路」可选自动、备用线路、GitHub 直连。自动模式会同时访问 GitHub、jsDelivr、gh-proxy.com 和 ghproxy.net，备用线路优先使用公开备用源。备用源提供的版本清单与公告需要通过本应用的签名校验。后台检查默认开启，约每 12 小时一次，受系统调度和网络影响。自动下载默认关闭，打开后会在非计费 Wi-Fi 上开始下载。当本机为上一正式版且有匹配补丁时，优先下载差异并在本机还原 APK。若不匹配或合成失败，请选「改用完整包」。升级会检查文件 SHA-256、应用包名、版本和签名。前台会调起系统安装器，后台可通过通知或更新页继续。首次需要允许此来源安装应用，每次安装由用户确认。

2.3.0 支持签名公告的分类、定时展示、置顶和版本筛选。签名设置可提供首页横幅、默认主题色、模型推荐与可见性、更新提示、暂停自动下载和额外的公开资源代理前缀。模型和安装包仍须通过应用内置的独立校验。普通用户只需安装 UVR 分轨。

[维护与发布说明](docs/build.md) · [测试记录](docs/testing.md) · [模型与开源许可](app/src/main/assets/credits.txt)

本项目为独立 Android 实现。感谢 [Ultimate Vocal Remover](https://github.com/Anjok07/ultimatevocalremovergui/tree/v5.6)、Anjok07、KUIELab、Woosung Choi、[Neri Vocal Separation](https://github.com/cwuom/neri-vocal-separation) 和各开源项目贡献者。
