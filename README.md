# 切割mp3

轻量的本地 MP3 剪辑工具。打开音频后可试听、标记区间、删除选区、分割文件，并在保存时添加淡入淡出。所有处理都在设备本地完成，音频不会上传到服务器。

当前版本：v1.06

## 功能

- 打开本地 `audio/*` 文件并试听
- 拖动进度条，前后 5 秒快速跳转
- 标记起点 A、终点 B，点击标记时间跳转播放
- 删除 A-B 选区，或按播放位置分割并保留前半段/后半段
- 多次编辑后可将文件还原到最初载入状态
- 保存前对剪切边界应用淡入淡出，减少爆音
- 全程离线处理，不申请网络权限

## 环境要求

- Android 7.0（API 24）及以上
- 构建需要 JDK 17 和 Android SDK 34（`compileSdk = 34`）

## 本地构建

确认 `local.properties` 中的 `sdk.dir` 指向本机 Android SDK，然后执行：

```bash
./gradlew assembleDebug
```

生成的 APK 位于：

```text
app/build/outputs/apk/debug/app-debug.apk
```

安装到已连接的设备：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## 自动构建与发布

工作流文件：`.github/workflows/build-apk.yml`

推送 `v` 开头的标签会自动触发构建，并创建（或更新）对应的 GitHub Release：

```bash
git tag v1.06
git push origin v1.06
```

构建出的 APK 会重命名为：

```text
切割mp3_v1.06.apk
```

即 `切割mp3_v<版本号>.apk`，版本号取自标签名去掉前缀 `v`。发布前请同步修改 `app/build.gradle.kts` 中的 `versionCode`、`versionName` 以及 `app/src/main/res/values/strings.xml` 中的版本显示，保持标签、代码和 APK 文件名一致。

也可以在 GitHub 的 Actions 页面手动下载工作流上传的构建产物。

## 项目结构

```text
app/src/main/java/com/example/splitmp3/
├── MainActivity.kt   # 界面交互、播放控制、文件读写
├── Mp3Editor.kt      # MP3 帧复制、区间删除与淡入淡出
└── Mp3Parser.kt      # MP3 帧解析与时长计算

app/src/main/res/     # 布局、颜色、文本与图标资源
dist/                 # 已构建的调试 APK 存档
.github/workflows/    # GitHub Actions 自动构建工作流
```

## 版本历史

- v1.06：支持 A-B 标记、选区删除、分割、还原及淡入淡出保存

## 开发者

zhihonwa
