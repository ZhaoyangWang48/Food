# 宴序

宴序是以聚餐为中心的 Android 应用，涵盖人员饮食要求、菜谱与统一食材库、菜单制定、采购、烹饪计划、做饭、餐后记录和像素饭票。服务端使用 Kotlin 与 Spring Boot，数据保存在 MySQL。

- [完整项目说明](project-docs/完整项目说明.md)：技术栈、架构、安装、示例数据与功能。
- [文件与资源中文索引](project-docs/文件与资源索引.md)：逐文件中文名称和用途；源文件保留原名以确保构建和引用有效。
- [统一食材库设计](project-docs/统一食材库-设计方案.md)：食材关系、别名及复合成分设计。

项目中的 `database/示例数据.sql` 是已整理的独立演示库，仅供本地开发使用；导入会覆盖目标库中的同名表。导入方法及前置条件见完整项目说明。

## 组员首次启动（Windows PowerShell）

克隆仓库的 `main` 分支，安装 JDK 21 并将 `JAVA_HOME` 指向 JDK 目录，启动 Docker Desktop。在仓库根目录运行以下命令。首次运行需能下载 Compose 镜像和 Maven 依赖。

```powershell
.\scripts\init-local.ps1
docker compose --profile photos up -d --wait
.\scripts\run-backend.ps1 -Photos
```

初始化脚本在本机生成数据库和照片存储凭据，重复执行会保留已有凭据。后端首次启动会用 Flyway 初始化空库；在 App 注册自己的账号即可使用。MySQL、Redis、照片存储和 API 的本机端口分别为 3507、6380、8333、8080。另开终端运行 `(Invoke-RestMethod 'http://127.0.0.1:8080/actuator/health').status`，应返回 `UP`。按 Ctrl+C 停止前台后端，用 `docker compose --profile photos stop` 停止配套服务并保留数据。

**按需开启 Kimi**。全新环境默认关闭 AI，上传照片可独立使用。需要菜单建议及识图时，停止后端，从同一目录运行 `.\scripts\run-backend.ps1 -Photos -EnableAi`。脚本会隐藏输入，读取你自己的 Kimi API Key，也可从当前进程的 `YANXU_KIMI_API_KEY` 读取。模型名默认 `kimi-k3`，可通过 `YANXU_KIMI_MODEL` 指定账号可用且支持相应功能的模型。用 `.\scripts\run-backend.ps1 -Photos -EnableAi:$false` 重启即可关闭。

Android Studio 打开 `android/`，安装 Android SDK Platform 37 并选择 JDK 21。也可在 `android/` 中执行 `.\gradlew.bat :app:assembleDebug`，APK 位于仓库的 `android/app/build/outputs/apk/debug/app-debug.apk`。启动 App 后，在连接设置填入模拟器使用的 `http://10.0.2.2:8080`，保存后重新打开 App。USB 真机连接步骤见下方「Android 模拟器」。

## 做饭与双人厨房

在「我的 → 资料 → 我的厨房」保存厨具数量。已备妥的聚餐会按当前厨房生成排程。调整厨具后，打开本餐重新安排，再开始做饭。

在已备妥的聚餐首页点「邀请搭档做饭」，填写称呼并生成六位邀请码。搭档用自己的账号登录同一服务，在「加入双人厨房」输入邀请码。邀请码有效期为 15 分钟，房主重新生成后旧码立即失效。

## Android 模拟器

在 Android Studio 的 Device Manager 中编辑 AVD，在高级设置将后置摄像头选为 **Webcam0**，冷启动后打开宴序并允许相机权限。在 Windows 的「设置 → 隐私和安全性 → 相机」中允许桌面应用访问摄像头，并关闭正在独占摄像头的应用。没有摄像头时可以选 **VirtualScene** 来测试拍摄。

把 JPG 或 PNG 拖进模拟器窗口，将文件放入模拟器的 Download 目录。也可以运行 `adb -s emulator-5554 push "E:\照片\菜品.jpg" /sdcard/Download/`。然后打开「照片记录 → 从相册选择」，在系统选择器的侧栏选择「下载内容」或「图片」。预览后确认上传，识图在上传后单独开启。照片存储服务需在后端启用。

真机可通过 USB 调试使用同一 Debug APK。手机确认调试授权后，用 `adb devices` 查到手机序列号，再运行 `adb -s <手机序列号> install -r android/app/build/outputs/apk/debug/app-debug.apk` 和 `adb -s <手机序列号> reverse tcp:8080 tcp:8080`。在应用「连接设置」填写 `http://127.0.0.1:8080`。

USB 真机验收也可使用 `.\scripts\start-daily.ps1`。在新克隆中，此脚本会初始化本地凭据、启动带照片服务的 Compose，再在当前终端运行后端，默认关闭文字和识图。取得模型调用授权后，加 `-EnableAi` 可启用限额测试，每个工作区当天的文字、餐后识图和采购看品相次数上限分别为 1、1、0。停止后端并重新运行不带参数的入口即可关闭 AI。

已启动的模拟器可从仓库根目录运行下列命令，启用实体键盘连接时的屏幕输入法，并切换简体中文。设备编号见 `adb devices`。

```powershell
.\scripts\prepare-emulator.ps1 -Serial emulator-5554
```

如果键盘仍只显示英文，在键盘的齿轮菜单中打开「Languages」，点「Add keyboard → 简体中文 → 拼音 → Done」。回到输入框，点键盘地球图标切换到拼音，输入 `nihao` 并选中「你好」即可确认中文输入可用。
