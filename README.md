# 学习休息提醒

按实际使用的 App 提醒你开始学习或休息。需要 Android 8.0 或更新版本。可以从 [GitHub Releases](https://github.com/huangjingxin19-afk/Learning-Assistant/releases) 下载已签名 APK。

- 给小说、短视频、游戏和学习 App 单独设规则，支持批量添加和批量修改跳转。
- 到点可仅发通知、直接跳转，或等你点「这局结束，去学习」再跳转。可以配置多个学习 App，并在跳转时选择。
- 小说、短视频和游戏可以共用当天的娱乐计时。切到组外、锁屏或手动学习时暂停，回到娱乐组继续累计。后台监测中断的时段不会补算。
- 用悬浮按钮或常驻通知启动学习计时。看网课前可以手动开启学习模式，在学习和休息期间暂停娱乐提醒。
- 学习中可暂停并保留剩余时间。在首页、专注详情或悬浮快捷入口继续本轮。暂停时恢复娱乐提醒，学习 App 仍可按规则自动记录时长。退出再打开应用可以继续暂停的本轮。
- 「调整时长」可选正计时、25/5、50/10、90/15 或自定义倒计时。正计时从零开始，暂停时保留已计时间，手动结束本轮。通知栏的「打开计时」和悬浮按钮使用同一套设置。
- 把学习悬浮按钮往屏幕左侧或右侧拖，靠近边缘时松手即可收成小把手。轻点把手展开，再点「开始学习」启动计时。收起后也可以沿屏幕边缘上下移动。
- 「星空」默认打开本年的银河，可切换年份，点星域或月份列表逐级查看月、周、日。只有有学习时长的月份会发光，列表会区分 0 学习、无记录和尚未到达。日视图每累计 30 分钟学习点亮一颗整星。
- 从年度银河上方进入「累计学习」，查看本机累计学习时长、学习天数和历年时长。点年份可进入对应的年度银河。手动与自动学习合计大于 0 的日期计为一个学习日。
- 「星空 → 日」的活动时间轴显示手动学习、自动学习、休息和娱乐的起止时间。2.3 开始保存这些时段，旧记录仍可查看每日汇总。自动记录沿用现有后台提醒和使用情况访问设置。
- 「星空 → 日／周 → App 使用统计」可以按学习、娱乐筛选前台 App 使用时长和次数。点 App 查看截至所选日期的 7 天或 30 天趋势。App 来源从 2.5 开始记录，依赖使用情况访问和后台提醒。新备份包含 App 使用数据，2.5 仍可恢复旧备份。
- 在「星空 → 星座图鉴」从 16 座星座中选择一座培养。首次选择时，已有学习时长会一次性计入该星座。之后可随时切换，结算后的新学习时长计入当时培养的星座。累计 1 小时苏醒、5 小时觉醒、15 小时升华，详情图会随阶段变化。

## 开始使用

- 在「首页」查看学习与休息时长，点「调整时长」修改，或直接点「开始学习」。
- 在「规则」中添加 App、修改跳转目标和设置娱乐组。
- 如果同时用某个娱乐 App 上网课，可在它的规则中开启「手动学习时计为学习」。直接打开它仍计为娱乐。手动学习期间打开其它已识别的娱乐 App 时，这段时间记为娱乐，原有娱乐提醒仍暂停。
- 「星空」会显示学习、娱乐、休息时长和前台观测覆盖。自动统计依赖使用情况访问和后台提醒；缺失时仍可保留有可信起止时间的手动学休记录。历史从开始记录后积累，保存在本机，卸载或清除应用数据会移除记录。
- 首页可设置每日学习目标，按当天手动和自动学习的合计显示进度。
- 在「设置 → 本地备份」导出 JSON 文件，可在另一台设备上恢复统计、活动时间轴、星座进度、提醒规则、娱乐组和计时目标设置。2.3 可以恢复旧备份。带活动明细的新备份需使用 2.3 或支持该格式的后续版本恢复。恢复前会显示内容摘要，经确认后替换本机这些数据。进行中的计时需先结束，恢复后可重新开启后台提醒和悬浮按钮。
- 在「设置」允许通知和使用情况访问，再开启后台提醒。悬浮按钮和直接跳转需要允许「显示在其他应用上层」。

## 从源码构建

在 Windows 上安装 JDK 17、Android SDK Platform 35 和 Android SDK Build-Tools 35.0.0，并把 JDK 的 `bin` 目录加入 PATH。在仓库根目录运行 PowerShell 脚本：

```powershell
.\build.ps1 -Sdk 'C:\path\to\Android\Sdk'
```

也可以设置 `ANDROID_SDK_ROOT` 或 `ANDROID_HOME` 后直接运行脚本。输出为 `build/study-reminder-unsigned.apk`。要安装自行构建的版本，请使用 SDK 的 `apksigner` 和你自己的密钥签名。

用 JDK 17 可单独运行统计分类、跨天切分、星点换算、成长门槛和年度汇总测试。

```powershell
New-Item -ItemType Directory -Force build/tests | Out-Null
javac -encoding UTF-8 --release 8 -d build/tests src/cn/local/studyreminder/StatsTimeline.java src/cn/local/studyreminder/GrowthRules.java src/cn/local/studyreminder/AnnualStudy.java tests/StatsTimelineTest.java tests/GrowthRulesTest.java tests/AnnualStudyTest.java
java -cp build/tests cn.local.studyreminder.StatsTimelineTest
java -cp build/tests cn.local.studyreminder.GrowthRulesTest
java -cp build/tests cn.local.studyreminder.AnnualStudyTest
```

## 许可证

[MIT](LICENSE)
