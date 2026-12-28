# 构建 UVR 分轨

## Windows 本地构建

已测试 PowerShell 7、JDK 21、Android SDK Platform 36、Build Tools 36.0.0、NDK r28c 和 ncnn 20261020。使用 PowerShell 脚本直接调用 Android 编译工具。项目内已包含转换后的模型、KISS FFT 和 dr_mp3 源码。

将下面的路径改为实际安装位置，从仓库根目录执行。首次执行 get-ncnn.ps1 会下载并校验 ncnn 的 Android 静态库。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
$env:ANDROID_HOME = 'C:\Android\Sdk'
$env:ANDROID_NDK_HOME = Join-Path $env:ANDROID_HOME 'ndk\28.2.13676358'
.\tools\get-ncnn.ps1
.\build.ps1
```

默认生成 `build/debug-universal.apk`。仅构建 ARM64 可用 `.\build.ps1 -Abi arm64-v8a`。已经构建过原生库且只改动 Java 或资源时可加 `-SkipNative`。

自行发布时使用自己的签名密钥，将密码通过当前进程的 `UVR_STORE_PASS` 环境变量传入。密钥和密码应放在版本控制之外。

```powershell
.\build.ps1 -KeyStore 'C:\keys\release.p12' -Alias uvr
```

输出 APK 和 SHA-256 文件在 build 目录。签名不同的安装包无法直接覆盖已有版本。

## 模型转换和验证

这一步仅用于复现模型转换。已测试 Python 3.12。

```powershell
python -m pip install numpy onnx==1.19.1 onnxruntime==1.23.2 ncnn==1.0.20261020
python tools/export.py
python tests/compare.py
```

转换脚本从标准的 UVR 安装目录读取模型，也可以用 `--models` 指定目录。缺少的模型从 [UVR 公开发布页](https://github.com/TRvlvr/model_repo/releases/tag/all_public_uvr_models) 获取。脚本只接受校验一致的两份原始 ONNX 权重。原始模型保存在本地构建缓存，仓库包含转换后的 .param 和 .bin。

| 原始文件 | SHA-256 |
| --- | --- |
| UVR_MDXNET_1_9703.onnx | `229ad3bb96a037e89d8ed86732d6d3675856e6a07c3e3f02896eac01ec7ee4be` |
| UVR-MDX-NET-Inst_HQ_3.onnx | `317554b07fe1ea5279a77f2b1520a41ea4b93432560c4ffd08792c30fddf9adc` |

转换时合并卷积、归一化和激活层，将频率投影改为矩阵乘法，内核权重以半精度存储。在原始 256 帧窗口上对比 ONNX 和 ncnn 的输出，并检查 128 帧和 64 帧动态输入。

## 处理流程

1. Android 系统文件选择器或分享入口提供音频。可随机访问的 MP3 优先使用 dr_mp3，其他格式走系统解码器。
2. 音频暂存到应用私有缓存。按区段重采样到 44.1 kHz，使用长度 6144、步长 1024 的周期 Hann 窗做短时傅里叶变换。
3. 快速模型预测人声，HQ 3 预测伴奏。保留的频点和增益补偿分别为 2048 / 1.03 和 3072 / 1.022。用原混音减去预测结果得到另一条轨道。
4. 根据内存情况缩短窗口。相邻区段交叉淡化，写入两个 WAV 文件，完成后通过 MediaStore 发布。临时文件在任务结束时清理。

UVR v5.6 提供了 [MDX 参数与分离方法](https://github.com/Anjok07/ultimatevocalremovergui/blob/v5.6/separate.py)。Android 端采用独立的 Java 界面和 C++ 推理实现。
