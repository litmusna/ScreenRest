# ScreenRest · 睡眠记录

Android 息屏记录与人工睡眠分类应用，当前版本为 **0.5.0**，最低支持 Android 15（API 35）。

## 功能

- 从系统使用情况事件导入息屏与亮屏记录
- 待确认记录支持按时间顺序展示，或按息屏开始日期分组展示；没有待确认记录的日期不出现在分组列表中。
- 手动将息屏段计入休息或忽略，显示每日夜间睡眠、小睡及亮屏/息屏统计。
- 展示最近 7 天、30 天的休息时长、夜间睡眠时长和入睡时间趋势。
- 支持本地 JSON 备份与恢复，以及 CSV / JSON 导出。



## 构建

使用 Android Studio 打开项目，安装 Android SDK 35，使用兼容 Android Gradle Plugin 的 JDK（项目 Java/Kotlin 编译目标为 17）。Gradle Wrapper 为 8.9，依赖仓库配置包含国内镜像。

在 PowerShell 中运行：

```powershell
.\gradlew.bat :app:assembleDebug
```

生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。

`scripts` 中的依赖下载与构建安装脚本适用于 Windows，部分路径按原开发环境配置；使用前请检查 SDK/JDK 路径和设备参数。构建脚本包含针对原开发环境 Java 本机通信故障的兼容处理，它不会进入 APK。

## 数据保存

主数据库保存在应用私有存储。相同包名、相同签名的覆盖升级通常保留数据，卸载会删除私有数据。卸载前请在“设置 → 创建本地备份”中将文件保存到手机共享文档目录，并确认最近备份时间；重装兼容版本后手动恢复。历史 0.4.0 APK 没有备份恢复入口。

本仓库不包含用户数据库、个人备份、APK、签名密钥或本地依赖缓存。
