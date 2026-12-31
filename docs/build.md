# 构建 UVR 分轨

## Windows 本地构建

已测试 PowerShell 7、JDK 21、Android SDK Platform 36、Build Tools 36.0.0、NDK r30 和 ncnn 20261020 Vulkan。使用 PowerShell 脚本直接调用 Android 编译工具。项目内已包含两款基础模型、KISS FFT 和 dr_mp3 源码。

将下面的路径改为实际安装位置，从仓库根目录执行。首次执行 get-ncnn.ps1 会下载并校验 ncnn 的 Android 静态库。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
$env:ANDROID_HOME = 'C:\Android\Sdk'
$env:ANDROID_NDK_HOME = 'C:\Android\android-ndk-r30'
.\tools\get-ncnn.ps1
.\build.ps1
```

2.4.0 只打包 MDX-Net 1 快速权重。tools/get-hexagon.ps1 从 ggml b13758 提取匹配的 ARM64 和 Hexagon 库，使用 NDK 重新编译 NPU 接口。在线下载使用 [v2.3.0](https://github.com/zhangchengye654-dotcom/UVR-Android/releases/tag/v2.3.0) 的 8 个独立文件。Catalog.java 记录文件长度和 SHA-256，偏移量仅用于导入本地 2.1.1 完整包。修改模型需要重新生成并验证这些信息。

`python tools/model_pack.py build/UVR-Android-2.1.1-universal.apk` 可从已校验的 2.1.1 完整包还原 8 个独立模型，核对 Catalog 中的长度和摘要，并生成 `build/models-v1` 和 `app/src/main/assets/model-blocks.json`。旧包现已下架。重新构建应用直接使用仓库内的分块清单和 v2.3.0 的独立文件，无需运行这个提取脚本。

tools/get-runtime.ps1 会从 Maven Central 下载 ExecuTorch、fbjni、NativeLoader 和 Kotlin 标准库，并从上游运行库归档提取许可文件。tools/get-lame.ps1 从 SourceForge 获取未修改的 LAME 3.100，单独编译成 libmp3lame.so。脚本固定源文件 SHA-256，需要 curl.exe 和 tar.exe。要替换 LAME，可在验证解包后用兼容源码替换 build/lame-3.100，重新执行完整构建。安装自签名版本应使用测试设备或独立应用 ID。

默认生成 `build/debug-universal.apk`。仅构建 ARM64 可用 `.\build.ps1 -Abi arm64-v8a`。已经构建过原生库且只改动 Java 或资源时可加 `-SkipNative`。

自行发布时使用自己的签名密钥，将密码通过当前进程的 `UVR_STORE_PASS` 环境变量传入。密钥和密码应放在版本控制之外。

```powershell
.\build.ps1 -KeyStore 'C:\keys\release.p12' -Alias uvr
```

输出 APK 和 SHA-256 文件在 build 目录。签名不同的安装包无法直接覆盖已有版本。

## 模型转换和验证

已测试 Python 3.12。下面的模型转换和数值对比用于验证或更新模型，常规打包可跳过。

```powershell
python -m pip install numpy==2.3.5 onnx==1.19.1 onnxruntime==1.23.2 ncnn==1.0.20261020
python tools/export.py
python tests/compare.py
```

转换脚本从标准的 UVR 安装目录读取模型，也可以用 `--models` 指定目录。缺少的模型从 [UVR 公开发布页](https://github.com/TRvlvr/model_repo/releases/tag/all_public_uvr_models) 获取。脚本只接受校验一致的六份原始 ONNX 权重。原始模型保存在本地构建缓存，仓库包含全部 .param 和两款内置模型的 .bin。其余四份权重生成到 build/offline，供开发测试和制作离线安装包使用。

| 原始文件 | SHA-256 |
| --- | --- |
| UVR-MDX-NET-Inst_HQ_5.onnx | `811cb24095d865763752310848b7ec86aeede0626cb05749ab35350e46897000` |
| UVR-MDX-NET-Voc_FT.onnx | `534b2070fcc7df514b13ef660dc8cbb328679c2374d04354a5c42bb14ecce111` |
| Reverb_HQ_By_FoxJoy.onnx | `233bb5c6aaa365e568659a0a81211746fa881f8f47f82d9e864fce1f7692db80` |
| UVR_MDXNET_KARA.onnx | `e3167c87333a48548413e972a286bf40bf5694001d2853861eb1435953f02d63` |
| UVR_MDXNET_1_9703.onnx | `229ad3bb96a037e89d8ed86732d6d3675856e6a07c3e3f02896eac01ec7ee4be` |
| UVR-MDX-NET-Inst_HQ_3.onnx | `317554b07fe1ea5279a77f2b1520a41ea4b93432560c4ffd08792c30fddf9adc` |

转换时合并卷积、归一化和激活层，将频率投影改为矩阵乘法，内核权重以半精度存储。在原始 256 帧窗口（Reverb HQ 为 512 帧）上对比 ONNX 和 ncnn 的输出，并检查 128 帧和 64 帧动态输入。

## 处理流程

1. Android 系统文件选择器或分享入口提供音频。可随机访问的 MP3 优先使用 dr_mp3，其他格式走系统解码器。
2. MDX 分支中，音频暂存到应用私有缓存。按区段重采样到 44.1 kHz，使用步长 1024 的周期 Hann 窗，逐相位计算重叠归一化因子。默认 FFT 为 6144，Inst HQ 5 用 5120，Voc FT 用 7680。
3. 快速模型预测人声，HQ 3 预测伴奏。保留的频点和增益补偿分别为 2048 / 1.03 和 3072 / 1.022。HQ 5 为 2560 / 1.01，Voc FT 为 3072 / 1.021，KARA 为 2048 / 1.035，Reverb HQ 为 3072 / 1.035。用原混音减去预测结果得到另一条轨道。
4. Standard 和 Ultra 使用独立的频谱编解码路径，按模型定义使用 4096/1024 和 2048/441 的 FFT/步长。按块归一化，恢复为时域后做交叉淡化。CPU 使用 ExecuTorch。NPU 后端在独立进程运行，以 SharedMemory 传递频谱，回退 CPU 时从原始缓存重新处理。
5. 三轨模式先分出人声和伴奏，再以人声为输入运行 KARA，得到主唱和剩余音轨。可选的双模型融合和去混响在拆分主唱之前完成。
6. 按需进行峰值归一化，使用 Android MediaCodec 编码 AAC 或 FLAC，使用 LAME 编码 MP3。最多两个任务并发，输出完成后统一发布到 MediaStore，结束时清理临时文件。

UVR v5.6 提供了 [MDX 参数与分离方法](https://github.com/Anjok07/ultimatevocalremovergui/blob/v5.6/separate.py)。Android 端采用独立的 Java 界面和 C++ 推理实现。

## 如何发布新版本

1. 同步更新 build.ps1 的 versionName、安装包文件名和 Updates.VERSION，递增 versionCode。保持包名和签名不变。
2. 在 [announcement.json](../announcement.json) 中维护公告。每条新公告使用新 id 和当前 UTC 毫秒时间戳 issued，text 最多 280 字，留空可取消展示。compactHome 只影响未手动设置布局的用户。公告不能执行代码或更改下载地址。
3. 在已设置 UVR_STORE_PASS 的本地进程中用同一把 RSA 签名密钥和别名 uvr 生成签名清单。示例中的 notes.txt 是 UTF-8 纯文本更新说明。电脑端更新公告需同步生成清单。手机端独立签发 `mobile`、`timed`、`control`，更新程序时保留这三个字段。更新版本时先同步主分支，保留较新的手机公告。

```powershell
python tools/delta.py build/UVR-Android-2.4.1-universal.apk
& "$env:JAVA_HOME\bin\java.exe" tools/PublishFeed.java C:\keys\release.p12 2.4.1 build/UVR-Android-2.4.1-universal.apk notes.txt build/UVR-Android-2.4.1-delta.zip
```

4. 从下一次发布起，只做上一正式版到新版的增量包。先保留上一版 update.json，差分脚本会检查上一版 APK 的版本与摘要，再输出 .zip 和 .bases。跨版本客户端直接获取完整 APK。上一版缺失或不兼容时只发布完整包，签名命令省略增量包参数。用 tests/CheckDelta.java 验证上一版能逐字节合成新版，避免复用更早的增量文件。

5. 在 GitHub Release 草稿中上传 APK、对应的 .sha256、已生成的差分 ZIP 和 build/lame-3.100.tar.gz。发布伴奏模型包时，用 `python tools/detail-pack.py UVR-Detail-Models.zip` 打包两份已校验的权重与许可文件，附上 SHA-256 和非商业使用说明。核对各文件大小与摘要。发布正式版本并设为 Latest。标签形如 v2.4.0。将签名后的 update.json 提交到 main，供备用线路读取。请勿提交密钥或密码。
6. 客户端并发检查 GitHub 最新正式版和配置的清单源，选择有效结果中的较高版本。清单以 SHA256withRSA 验证，数据含版本、字节数、SHA-256、更新说明及公告。下载地址根据固定仓库与版本生成。更新包根据 SHA-256、包名、版本名、递增版本代码和当前签名证书校验，经只读 ContentProvider 交给系统安装器。第三方缓存有延迟，发布后请测试直连和备用线路。

增量清单单独签名，并绑定目标版本、目标 APK 摘要、适配版本、补丁长度和摘要。旧客户端可忽略增量信息。补丁只能复制已安装 APK 的字节范围或写入字面数据，合成结果再次通过完整 APK 校验。2.1.x 客户端首次升级仍需完整小包，后续补丁只为支持增量功能的版本生成。

手机公告使用独立的 P-256 验签公钥，见 NoticeCodec.java。`timed` 供 2.3.0 起的客户端按时间与目标版本展示。公告内容在提交时即公开。`control` 使用独立的签名消息前缀，只可配置预定义的界面、资源推荐、公开代理和自动下载开关，不能签发软件或模型。应用根签名仍由正式 APK 证书验证。根公告和手机公告取时间较新者。仓库中请勿保存管理端私钥、授权文件、访问令牌或签名密码。
