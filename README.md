# 学习休息提醒

按实际使用的 App 提醒你开始学习或休息。需要 Android 8.0 或更新版本。可以从 [GitHub Releases](https://github.com/huangjingxin19-afk/Learning-Assistant/releases) 下载已签名 APK。

- 给小说、短视频、游戏和学习 App 单独设规则，支持批量添加和批量修改跳转。
- 到点可仅发通知、直接跳转，或等你点「这局结束，去学习」再跳转。可以配置多个学习 App，并在跳转时选择。
- 小说、短视频和游戏可以共用当天的娱乐计时。切到组外、锁屏或手动学习时暂停，回到娱乐组继续累计。
- 用悬浮按钮或常驻通知启动学习计时。看网课前可以手动开启学习模式，在学习和休息期间暂停娱乐提醒。

打开 App 后，开启「使用情况访问」以识别前台 App，并允许通知。悬浮按钮和直接跳转需要开启「显示在其他应用上层」。

## 从源码构建

在 Windows 上安装 JDK 17、Android SDK Platform 35 和 Android SDK Build-Tools 35.0.0，并把 JDK 的 `bin` 目录加入 PATH。在仓库根目录运行 PowerShell 脚本：

```powershell
.\build.ps1 -Sdk 'C:\path\to\Android\Sdk'
```

也可以设置 `ANDROID_SDK_ROOT` 或 `ANDROID_HOME` 后直接运行脚本。输出为 `build/study-reminder-unsigned.apk`。要安装自行构建的版本，请使用 SDK 的 `apksigner` 和你自己的密钥签名。

## 许可证

[MIT](LICENSE)
