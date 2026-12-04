# 构建说明

## 工具链

| 组件 | 版本 | 说明 |
|---|---|---|
| JDK | 17 | 编译目标为 Java 17，更高版本的 JDK 未经测试 |
| Android SDK | Platform 34、Build-Tools 34.0.0、Platform-Tools | AGP 8.5.2 会自动下载缺少的 Build-Tools |
| Gradle | 8.7 | **不需要单独安装**，由仓库里的 Gradle Wrapper 自动下载 |
| Android Gradle Plugin | 8.5.2 | 版本声明在根目录 `build.gradle` |

### 安装工具链

任选一种方式：

**方式一：Android Studio（最简单）**

安装 Android Studio，用「Open」打开仓库根目录，在 SDK Manager 中勾选 Android SDK Platform 34，然后直接 Build。Android Studio 会自动生成 `local.properties`（已加入 `.gitignore`）。

**方式二：命令行**

1. 安装 JDK 17，并设置环境变量 `JAVA_HOME` 指向 JDK 目录。
2. 下载 [Android 命令行工具](https://developer.android.com/studio#command-line-tools-only)，解压到不含中文和空格的路径，例如 `C:\android-sdk`。
3. 安装 SDK 组件：

   ```bash
   sdkmanager "platforms;android-34" "build-tools;34.0.0" "platform-tools"
   ```

4. 设置环境变量 `ANDROID_HOME`（或 `ANDROID_SDK_ROOT`）指向 SDK 目录；Gradle 会自动使用它。

### 国内网络

- 依赖仓库已配置阿里云镜像优先、官方仓库兜底（见 `settings.gradle`），无需额外设置。
- 首次运行时 Wrapper 需要从 `services.gradle.org` 下载 Gradle 8.7（约 120 MB）。如果下载很慢或失败，可以把 `gradle/wrapper/gradle-wrapper.properties` 里的 `distributionUrl` 改为国内镜像的同一文件地址。

## 构建

在仓库根目录执行：

```bash
./gradlew assembleRelease              # Windows: gradlew.bat assembleRelease
./gradlew assembleDebug                # 调试包
./gradlew lint                         # 静态检查
```

产物位于 `app/build/outputs/apk/release/app-release.apk`。

**路径要求**：把仓库和 Android SDK 放在不含中文的路径下。资源编译工具 aapt2 对非 ASCII 路径支持不好，项目路径含中文时构建会失败。

## 签名

仓库**不包含**签名密钥，也不应该包含。

| 情况 | 签名 | 用途 |
|---|---|---|
| 根目录没有 `keystore.properties` | debug 密钥 | 本地测试、CI 验证可编译 |
| 根目录有 `keystore.properties` | 你指定的密钥 | 正式发布 |

配置正式签名：

1. 生成密钥（只需一次，妥善备份，丢失后无法再覆盖升级）：

   ```bash
   keytool -genkeypair -v -keystore keystore/release.jks -alias milocal -keyalg RSA -keysize 2048 -validity 10000
   ```

2. 复制 `keystore.properties.example` 为 `keystore.properties`，填入口令。

3. 正常执行 `./gradlew assembleRelease`。

`keystore.properties`、`*.jks` 和 `keystore/` 已在 `.gitignore` 中，不会被提交。

注意：签名不同的包不能覆盖安装。用 debug 密钥构建的包要装到已有正式版的电视上，需要先卸载旧版本。

## 安装到电视

开启电视的 ADB 调试（小米电视：设置 → 账号与安全 → ADB 调试），然后：

```bash
adb connect <电视IP>:5555
adb install -r app/build/outputs/apk/release/app-release.apk
adb logcat | grep wubage          # 查看日志
```

## 发布新版本

1. 在 `app/build.gradle` 中同时递增 `versionCode`（整数，必须比上一版大）和 `versionName`。
2. 配置好正式签名后构建。
3. 把 APK 重命名为 `MiLocalPlayer-<versionName>.apk` 放入 `releases/`，更新校验值：

   ```bash
   cd releases
   sha256sum MiLocalPlayer-<versionName>.apk > SHA256SUMS
   ```

4. 在 GitHub 上创建 Release 并上传同一个 APK。`releases/` 目录只保留最新版本，旧版本由 GitHub Releases 保存。

## CI

`.github/workflows/build.yml` 定义了自动构建：推送到 `main` 或提交 Pull Request 时，在 GitHub 的 Ubuntu 机器上用 JDK 17 + SDK 34 执行 `assembleRelease`，并上传 APK 作为构建产物。CI 环境没有签名密钥，产物为 debug 签名，仅用于确认代码可编译，不能作为正式发布包。

## 常见问题

**`SDK location not found`**
没有找到 SDK。设置 `ANDROID_HOME` 环境变量，或在仓库根目录创建 `local.properties`，写入 `sdk.dir=<SDK 路径>`。

**`Failed to download Gradle`**
Wrapper 下载 Gradle 发行版失败。检查网络，或按上文改用国内镜像地址。

**构建成功但安装时提示签名冲突（`INSTALL_FAILED_UPDATE_INCOMPATIBLE`）**
电视上已安装的版本使用了另一个签名。用同一把密钥构建，或先卸载旧版本。

**aapt2 报错且提示里出现乱码路径**
项目或 SDK 所在路径含中文。移动到纯英文路径后重新构建。
