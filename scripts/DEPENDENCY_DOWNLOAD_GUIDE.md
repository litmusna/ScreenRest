# ScreenRest 依赖下载说明

## 结论

依赖下载分成三个彼此独立的阶段：

1. 下载并校验 Gradle 8.9；
2. 解析生成 debug APK 所需的 Android、Kotlin 和 Compose 库；
3. 执行 `processDebugResources`，准备 Windows 版 AAPT2 等按操作系统动态选择的构建工具。

默认不会下载单元测试、Android 仪器测试和仅 release 构建需要的配置，也不会编译应用源码。这样可以把“网络或依赖问题”与“应用代码编译问题”分开。

## 国内镜像

- Gradle 压缩包：华为云为首选，阿里云为备用；
- Android/Google Maven 依赖：阿里云 Google 仓库；
- Kotlin、Compose 及其他 Maven Central 依赖：阿里云 Central 仓库；
- Gradle 插件：阿里云 Gradle Plugin 仓库；
- Maven 备用：华为云 Maven 仓库；
- 项目内的 `offline-repo`：只作为已有本地构件的第一优先来源，不联网。

项目没有配置 `google()`、`mavenCentral()` 或 Gradle Plugin Portal 的境外原始地址。

## 第一次或继续下载

在 PowerShell 中执行：

```powershell
Set-Location 'D:\文档\安卓手机端可用app'
.\scripts\download-dependencies.cmd -Attempts 3
```

脚本会保留已完成的 JAR、AAR、POM、Gradle 压缩包和转换缓存，只补充缺失内容。普通失败后直接再次运行下载脚本即可，不要先清空整个 `.gradle-user-home`。

下载时会显示：

- Gradle 压缩包的百分比、已下载大小、速度和预计剩余时间；
- 依赖配置的完成数量、总数量、百分比和预计剩余时间；
- Android 资源处理任务进度；
- 当前阶段、重试次数和日志位置。

成功标志是最后出现：

```text
Dependency download completed successfully.
```

## 什么时候运行清理脚本

只有下载曾被 `Ctrl+C` 中断，或者日志明确提到 `.part`、临时文件或压缩包损坏时，才运行：

```powershell
.\scripts\cleanup-incomplete-downloads.cmd
```

先预览、不实际删除：

```powershell
.\scripts\cleanup-incomplete-downloads.cmd -WhatIf
```

清理脚本只处理项目目录内的未完成下载、临时文件和缓存锁；已完成的依赖和有效缓存会保留。

## 常见提示

以下内容不是依赖下载失败：

```text
Picked up JAVA_TOOL_OPTIONS: -Dfile.encoding=UTF-8
```

这是 Java 确认使用 UTF-8。

```text
Warning: SDK processing. This version only understands SDK XML versions up to 3 ...
```

这是 Android Gradle Plugin 与已安装 SDK 命令行工具之间的兼容性警告。在同一阶段出现 `BUILD SUCCESSFUL` 时可以忽略。

脚本同时读取原生退出码和日志中的 `BUILD SUCCESSFUL` / `BUILD FAILED`，避免把上述警告或 PowerShell 进程状态误判成下载失败。

## 可选参数

强制重新检查远端依赖：

```powershell
.\scripts\download-dependencies.cmd -RefreshDependencies
```

一般不需要使用；它会增加网络请求。

下载后继续尝试生成 debug APK：

```powershell
.\scripts\download-dependencies.cmd -BuildDebug
```

目前建议先不加 `-BuildDebug`。该参数会进入应用源码编译，源码错误与依赖下载无关。完成代码修复后，生成的 APK 位于：

```text
app\build\outputs\apk\debug\app-debug.apk
```

## 日志

详细输出位于项目的 `logs` 文件夹：

- `dependency-download-attempt-*.out.log`：库与编译器依赖；
- `resource-warmup-attempt-*.out.log`：AAPT2 和 Android 资源工具；
- `debug-build.out.log`：仅在使用 `-BuildDebug` 时产生。

新的下载器同步运行 Gradle，不再使用容易丢失退出状态的异步 `Start-Process`。按 `Ctrl+C` 时也不会由脚本额外留下一个独立运行的 Gradle 子进程。
