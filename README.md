<div align="center">
  <img src="images/yaw_logo2.png" width="420" alt="Yaw">
  <h2>偏航 Yaw - 去你的无限信息流</h2>
  Yaw 是一款 AI 赋能的注意力管理软件。

  监督那些包含无限信息流设计，容易“刷过头”的应用。开始使用前说明目的，模型将持续监控是否偏离目的。一旦偏航，就别再刷了！
  
  ![Platform](https://img.shields.io/badge/Platform-Android%2011%2B-3ddc84?style=flat-square&logo=android&logoColor=white)
  ![Language](https://img.shields.io/badge/Language-Kotlin-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
  ![minSdk](https://img.shields.io/badge/minSdk-30-3ddc84?style=flat-square)
  ![targetSdk](https://img.shields.io/badge/targetSdk-36-3ddc84?style=flat-square)
  ![PRs Welcome](https://img.shields.io/badge/PRs-Welcome-brightgreen?style=flat-square)
  [![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square&logo=gnu&logoColor=white)](LICENSE)
  [![LINUX DO](https://img.shields.io/badge/LINUX%20DO-Community-FFB003?style=flat-square)](https://linux.do/)
</div>


---

> [!NOTE]
> 模型需自备 API Key（BYOK）； 
> 软件仅支持 Android 11 及以上。

---

## 功能特性

**使用 DeepSeek-Flash 模型，每天监控 8h，成本约为 0.01 CNY/d，一个月约 0.3 CNY 。**

### 核心功能

- 目的先行：勾选需要监督的应用；每次打开时写下使用目的再开始。
- 智能判定：会话中按设定周期截取一张屏幕截图，压缩后交给视觉模型判断是否仍服务于该目的。
- 偏航警告：第一次偏航显示警告，确认后继续；连续第二次偏航直接回到桌面并进入冷却。
- 拦截与冷却：冷却期内重开被管控应用会被立即请回桌面。
- 监控环：跟随前置摄像头挖孔的指示控件，实时呈现监控、判定、警告、冷却与异常状态。
- 统计：按应用 / 按目的统计监控时长、会话、提醒、拦截与符合目的占比。

### 支持的模型协议

| 类型 | 说明 |
| --- | --- |
| 协议 | OpenAI 兼容 / Gemini 原生 / Anthropic 原生 |
| 预设 | OpenAI、DeepSeek、Bigmodel（智谱）、KIMI、Minimax、阿里云百炼 |
| 自定义 | 地址、密钥、模型名均可自定义 |

### 检测能力

- **截图时机**：仅在存在会话、目标应用在前台、屏幕点亮且解锁时截图。
- **判定结果**：`on_task` / `off_task` / `unclear`；不确定、网络错误、解析失败均不直接惩罚。
- **截图处理**：长边 768px、JPEG 65、不带 EXIF，仅在内存中发送。
- **严格度**：宽松 / 标准 / 严格三档。

### 兼容性

- 操作系统：Android 11 及以上（minSdk 30，targetSdk 36）。
- 使用无障碍服务监听前台应用变化并截取当前屏幕。



## 功能预览

<div align="center">
  <img src="images/yaw_poster_bg.jpg" alt="Yaw">
</div>

---

| 首页 | 模型配置 | 监控环配置 |
| --- | --- | --- |
| ![首页](images/screen_home.png) | ![模型](images/screen_model.png) | ![监控环](images/screen_island.png) |

| 设置 | 统计 |
| --- | --- |
| ![设置](images/screen_settings.png) | ![统计](images/screen_stats.png) |

---

## 使用方法

### 方法一：下载 APK（推荐）

1. 前往 [Releases](https://github.com/Catho168/Yaw/releases) 页面下载最新 APK。
2. 安装后打开应用，按首页状态行依次开启 **无障碍** 与配置 **模型**。
3. 在模型页选择协议或预设，填写地址、密钥与模型名，点击 **测试** 验证可用后保存。
4. 回到首页，勾选需要监督的应用。
5. 开始你的航行！

### 方法二：自行构建

参考下方「开发引导」，使用 Android Studio 或 Gradle 命令构建并安装。

---

## 开发引导

环境要求：JDK 17、Android SDK（compileSdk 36），项目自带 Gradle Wrapper。

| 操作 | 命令 |
| --- | --- |
| 调试构建 | `./gradlew :app:assembleDebug` |
| 单元测试 | `./gradlew :app:testDebugUnitTest` |
| Release 构建 | `./gradlew :app:assembleRelease` |
| Android Studio | 打开项目根目录，同步 Gradle 后运行 `app` 配置 |

---

## 程序原理

应用通过无障碍服务监听前台应用变化，仅在会话进行中每隔一段时间截取一张屏幕，连同用户声明的目的发送给视觉模型，由模型返回是否仍在服务于该目的。

<details>
<summary>详细设计</summary>

### 会话流程

```text
目标应用进入前台
   │
   ├─ 该应用在冷却中 ──▶ 立即 HOME，监控环显示剩余倒计时
   │
   └─ 不在冷却
         │
         ▼
      目的卡
         ├─ 取消 / 45s 超时 ──▶ HOME，无会话
         └─ 提交非空目的
               │
               ▼
            会话开始
               ├─ 首检（默认 90s）
               ├─ 之后每周期一次（默认 180s）
               ├─ 离开目标前台超过宽限（默认 180s），或锁屏超时 ──▶ 静默结束
               └─ 连续两次偏航 ──▶ HOME + 冷却（默认 5 分钟）
```

### 时间参数

| 参数 | 默认值 | 说明 |
| --- | ---: | --- |
| 首检 | 90 秒 | 从会话开始、目标在前台的时间计算。万事开头难。 |
| 判定周期 | 3 分钟 | 首检之后按此周期判定 |
| 退出后停止 | 3 分钟 | 目标不在前台或锁屏累计达到该时长后静默结束 |
| 冷却 | 5 分钟 | 连续第二次偏航后触发 |
| 判定请求超时 | 45 秒 | 单次请求，失败最多重试一次 |
| 后端重试窗口 | 60 秒 | 判定后端连续失败后，进入管控应用被拒的时长 |

### 判定与后果

- `on_task`：重置连续偏航计数，收起警告
- 第一次 `off_task`：警告，确认后计数保持
- 连续第二次 `off_task`：结束会话、返回桌面并进入冷却
- `unclear` 或任何请求 / 截图失败：不增加计数，不触发惩罚
- 判定后端连续 3 次失败（截图失败除外）：进入「判定不可用」，进入管控应用直接返回桌面，重试窗口后自动恢复

### 隐私与安全

放心，安全。

- 尽可能地减少了截图的频率与成本；无会话时不截图。
- 模型的安全请求只包含目的文本与当前截图。
- 没有中心服务器，仅 API 通信。不含遥测、广告或账号体系。
- API Key 使用 Android Keystore 加密保存；截图不进相册、不进日志。

</details>

---

## 开源协议

本项目基于 [GPL-3.0](LICENSE) 许可证开源。
