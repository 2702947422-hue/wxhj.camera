# AI构图大师

取景时用语音教你构图的专业相机：“退后一点，把脚拍进来”“低一点”“镜头往左一点”。iOS 和安卓各有一个原生版本，构图规则完全一致。

- 11 种拍摄模式，每种的语音提示都不一样：
  - 自动、全身、半身、特写、风景、美食
  - 夜景：连拍 5 张合成一张，减少噪点、提亮暗部
  - 合影：3 秒或 10 秒倒计时，连拍 3 张，会提醒大家靠拢
  - 抓拍：快门优先保持在 1/500 秒，连拍 5 张
  - 建筑：提醒把手机端平，楼不会往后倒
  - 俯拍：提醒把手机放平，适合拍文件和摆盘
- 专业参数：ISO、快门、对焦、白平衡、曝光补偿、RAW、直方图、水平线
- 识别在手机本地完成，画面不上传

| 目录 | 技术 | 系统要求 |
|---|---|---|
| `ios/` | Swift、SwiftUI、AVFoundation、Vision | iOS 17 以上 |
| `android/` | Kotlin、Jetpack Compose、CameraX、ML Kit | 安卓 10 以上 |

## 打包安卓版

需要 JDK 17 以上和安卓 SDK 36。用 Android Studio 打开 `android` 文件夹直接运行，或者在 `android` 文件夹里执行：

```
./gradlew assembleRelease
```

安装包在 `android/app/build/outputs/apk/release/app-release.apk`。它用的是调试签名，只适合自己安装试用；上架前要在 `app/build.gradle.kts` 里换成自己的签名。

跑自动测试：`./gradlew testDebugUnitTest`，界面截图会存在 `android/app/build/screenshots`。

## 打包 iOS 版

需要 Mac、Xcode 16 以上和一台 iPhone。模拟器没有摄像头，只能跑测试。

1. 双击 `ios/WXHJCamera.xcodeproj`。
2. 选中目标 `WXHJCamera` → Signing & Capabilities，在 Team 里选你的 Apple 账号。如果提示 `com.wxhj.camera` 已被占用，就把 Bundle Identifier 改成自己的。
3. 连上 iPhone，按 `Cmd + R` 运行。第一次需要在 iPhone 上打开“开发者模式”并信任证书。
4. 上架或发 TestFlight：Product → Archive → Distribute App，需要付费的开发者账号。

跑自动测试：选任意模拟器，按 `Cmd + U`。

每次把 `ios` 文件夹的改动推送到 GitHub，云端 Mac 都会自动编译并跑测试，结果在仓库的 Actions 页面。它不签名，也不会生成能装到手机上的安装包。

## 调整提示

| 想改什么 | 安卓 | iOS |
|---|---|---|
| 提示内容和触发条件 | `composition/CompositionEngine.kt` | `Composition/CompositionEngine.swift` |
| 模式清单和说明 | `composition/SceneObservation.kt` | `Composition/SceneObservation.swift` |
| 夜景合成 | `night/NightMerger.kt` | `Night/NightMerger.swift` |
| 说话频率 | `composition/AdviceStabilizer.kt` | `Composition/AdviceStabilizer.swift` |
| 语速 | `voice/VoiceCoach.kt` | `Voice/VoiceCoach.swift` |

改规则时两边要一起改，两边的测试用的是同一批场景。

## 隐私

安卓版使用谷歌 ML Kit。识别在本机完成，但 ML Kit 会向谷歌发送性能和使用统计，上架时要写进隐私说明。iOS 版只用苹果自带的框架。
