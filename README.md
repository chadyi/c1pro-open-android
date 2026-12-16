# C1Pro Open (Android)

面向已停服的**搜狗 AI 录音笔 C1 Pro（型号 C19N）**的开源纯原生 Android 配套客户端（Kotlin + Jetpack Compose + Material 3），无需官方服务器与账号登录，支持自带 API Key 实现**蓝牙实时流式转写、物理音量键息屏标记重点、重点加权 AI 会议纪要、U 盘 / Wi-Fi / 蓝牙全通路音频同步**。

## 核心能力

1. **C1 Pro 全通路硬件接管**
   - **BLE 低功耗蓝牙直连**：实现两步本地握手与固定 Token 绑定（无需官方云端），支持实时电量（含充电状态）、剩余容量、固件版本读取、时间校准、录音指示灯 / 拾音场景 / 高清模式控制。
   - **实时 Opus 音频流解码**：内置纯 JVM/Android 的 RFC 6716 Opus 解码器（`Concentus`），实时将 C1 Pro 推送的 16kHz 双麦立体声 160B 帧解为标准 WAV（支持混音 / 仅左麦 / 仅右麦）。
   - **历史录音同步**：支持 BLE 蓝牙直接拉取并解码笔内录音、USB-C OTG / SAF 一键导入 U 盘 `RECORD/` 目录中的 `.WAV` / `.AVO` 文件，以及内置端口 `8081` 的 Wi-Fi 快传服务。
   - **手机麦克风备用**：未携带录音笔时可直接切换至手机麦克风，获得完整实时转写与纪要体验。

2. **云端 + 本地离线双轨转写（App 内按需下载模型，不预装）**
   - **本地离线引擎（基于 `sherpa-onnx v2.0.4`，零 API 费用）**：APK 仅包含轻量运行时，模型全部在 App 内「设置 -> 离线模型下载中心」按需下载（支持 `gh-proxy.org` 国内加速与 GitHub 直连切换）：
     - 语音断句：**Silero VAD (int8, <1MB)**
     - 中文首选：**SenseVoice 多语种 int8 (158MB)**、**Paraformer 中文会议版 int8 (217MB)**
     - Spokenly 同款：**NVIDIA Parakeet TDT 0.6B v3 int8 (465MB)**、**Whisper Tiny (110MB) / Base (197MB)**
   - **云端流式 & 离线引擎（全套主流预设，自带 API Key）**：
     - 阿里云 DashScope 实时流式（`paraformer-realtime-v2` / `fun-asr-realtime`，WebSocket）
     - Deepgram 实时流式（`nova-3` / `nova-2`，WebSocket + 实时说话人区分）
     - OpenAI / 硅基流动 SenseVoiceSmall / Groq Whisper / 自建 Faster-Whisper 分片流式与大文件自动切片离线转写

3. **一键标记重点（含息屏物理音量键盲按）**
   - 经实机抓包验证，C1 Pro 录音期间机身物理按键不会向外吐出 BLE 事件；因此本应用采用**手机端实体音量键盲按**（前台 `onKeyDown` + 息屏后台 `MediaSession` 音量拦截 + 短震动反馈）配合 **App 内 / 通知栏常驻一键打点**。
   - 生成 AI 纪要时，系统自动抽取每个重点标记前后可配置秒数（默认前 15 秒～后 30 秒）的上下文与手动备注，以最高优先级锚点注入 Prompt，让大模型针对性展开并保留 `[MM:SS]` 时间戳。

4. **Chatbox 级全量可配置设置中心**
   - **大模型供应商**：预设 OpenAI、DeepSeek、硅基流动、阿里云百炼 Qwen、Anthropic Claude、Google Gemini、OpenRouter、自定义 OpenAI 兼容站；支持新增/删除、Base URL、API Key、Model ID、拉取模型列表、连通性测试、Temperature、Top-P、Max Tokens、超时、SSE 流式开关、Custom Headers。
   - **提示词与纪要模板**：可自由编辑全局 System Prompt、重点加权指令及多套总结模板，支持 `{{title}}`、`{{date}}`、`{{duration}}`、`{{speakers}}`、`{{highlight_instruction}}`、`{{highlights}}`、`{{transcript}}` 变量占位符。
   - **配置 JSON 一键备份与恢复**。

5. **本地声纹识别（v0.2.0 已落地）**
   - 按需下载 **3D-Speaker CAM++ 中英双语增强版 (28MB)** 或 **ERes2NetV2 中文高精度声纹模型 (40MB)**。
   - 支持两种录入方式：**在设置页录音 5 秒录入声纹**，或**在任意录音转写详情里点一句某人的发言直接设为声纹样本**。
   - 支持离线实时录音自动标注真实人名、对任意历史录音一键执行本地声纹识别，以及对未录入说话人自动余弦聚类区分（说话人 1、说话人 2...）。

## 云端自动打包（GitHub Actions）

每次推送至 `main` 分支或创建 `v*` 标签后，GitHub Actions（`.github/workflows/android-build.yml`）会自动运行单元测试并产出可直接安装的 APK：
- 在仓库 **Actions** 页面最新成功记录的 **Artifacts** 中下载 `c1pro-open-apks`（包含 `c1pro-open-release.apk` 与 `c1pro-open-debug.apk`）。
- 推送 `v*` 标签（如 `v0.1.0`）时会自动发布 GitHub Release 并附带 APK 下载链接。

## 首次绑定 C1 Pro 步骤

1. 将搜狗 C1 Pro 关机，长按电源键约 5 秒直至蓝灯闪烁（进入配对模式）。
2. 打开本 App 的「设备」页点击「扫描设备」，选择 `搜狗AI录音笔C1 Pro` 连接。
3. 看到提示确认绑定时，短按一下录音笔电源键完成永久绑定；此后自动重连，无需再按键。
