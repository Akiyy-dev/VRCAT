# 上钩音效模板

`diaoyu.wav` 是 [PokoPoko Farm](https://vrchat.com/home/world/wrld_ebe64485-d8f5-48fd-a21e-6f1df3c064bf) 世界的上钩音效，沿用 [VRChat-AudioTrigger 的模板](https://github.com/Akiyy-dev/VRChat-AudioTrigger/tree/main/templates)。音效版权归原世界作者所有，不适用本仓库的 MIT 源码许可。再次分发前请自行确认授权。

构建脚本将该文件作为 `assets/diaoyu.wav` 打入 APK。当前实现读取 48 kHz、单声道、16 位 PCM WAV。自动化测试包含该样本的预期命中帧和分数，更换模板时需要重新校准并更新测试基准。
