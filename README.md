# VRCAT · Android

VRCAT 是一款在安卓手机上运行的 VRChat 钓鱼助手，适配 [ぽこぽこファーム ｜ PokoPoko Farm](https://vrchat.com/home/world/wrld_ebe64485-d8f5-48fd-a21e-6f1df3c064bf)。它在本机识别咬钩音效，通过 OSC 发送右手使用指令。

**[下载 v0.2.0 APK](https://github.com/Akiyy-dev/VRCAT/releases/download/v0.2.0/VRCAT-0.2.0.apk)** · [版本说明和 SHA-256](https://github.com/Akiyy-dev/VRCAT/releases/tag/v0.2.0) · [使用、排查与构建指南](android/README.md)

需要 Android 10 或更高版本和 VRChat 手机版。无需电脑、Root 或无障碍服务。v0.2.0 使用测试签名，支持覆盖安装同签名的 v0.1.0 测试版。

## 开始使用

1. 在 VRChat 开启 OSC，进入 PokoPoko Farm，拿起鱼竿，对准水面，关掉菜单。
2. 在 VRCAT 点「开始自动钓鱼」，允许系统的录音和屏幕共享请求。如果系统要求选择应用，选择 VRChat。
3. 切回游戏，保持亮屏，**手动抛出第一竿**。识别到咬钩音效后，助手会收竿，默认等待 2 秒再抛竿。
4. 可从应用或通知栏暂停、继续和停止。也可按需授权悬浮窗，拖动状态区调整位置。

首次使用建议先试「OSC 测试」和「声音识别」，分别确认右手指令有效、游戏声音可采集。「已发送」只表示指令已发出，实际动作和钓获以游戏为准。

## 功能与设置

| 功能 | 默认行为 |
| --- | --- |
| 声音识别 | 使用本地音效模板，自动模式阈值为 0.68，可调整 |
| 收竿和再抛竿 | 发送到本机 `127.0.0.1:9000`，抛竿延迟可调整 |
| 超时补发 | 默认关闭。开启后从自动抛竿完成开始计时，默认 60 秒，每轮最多补发一次 |
| 暂停和停止 | 取消待发动作。锁屏或采集授权结束会停止运行 |
| 统计与排查 | 分别记录命中次数、已发送的收竿、抛竿和补发次数，可复制运行摘要 |

## 数据与使用范围

应用通过 Android 内部音频采集接口按 VRChat 的 UID 筛选播放音频，仅在内存中分析。不会打开麦克风、读取屏幕画面、保存录音或上传音频。悬浮窗和通知权限均可选。

VRChat 的 [OSC 输入文档](https://docs.vrchat.com/docs/osc-as-input-controller) 将 `/input/UseRight` 标为 VR 专用，手机端效果取决于客户端和世界。请遵守 [VRChat 服务条款](https://hello.vrchat.com/legal) 与世界规则，自动化操作存在账号风险。

## 源码

- [安卓应用](android/src/) 和 [界面资源](android/res/)
- [本地测试](android/tests/) 和 [构建脚本](android/build.ps1)
- [音效模板与权利说明](templates/README.md)

项目沿用 [VRChat-AudioTrigger](https://github.com/Akiyy-dev/VRChat-AudioTrigger) 的音效识别思路与 OSC 时序。源码采用 [MIT 许可](LICENSE)，音效素材的权利归原作者所有。
