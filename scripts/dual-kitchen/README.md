# 双人厨房局域网启动工具

这套入口使用各机器自己的 Android SDK 和已创建的 AVD。A 使用本机已有的双人厨房专用数据库、凭据和 `stage2-backend/yanxu-api.jar`；入口核对数据库容器挂载及后端哈希，运行 JAR 的当前校验值为 `B37F344FAAEB9A28D066FAB884E652BD5CEAAEB716CFAB21FE79E300E375EFD2`。运行目录中配套 APK 的 SHA-256 为 `746C175F1E26749CDC09F5F968221B856B8E119CCB00D2F6CCC14714711F32F6`；该版本包含服务器设置和同名菜条目修复。阶段构建、离线样板和单机演示脚本保留在本地；源码构建见[开发指南](../../project-docs/开发指南.md)。

A 端先启动 Docker Desktop，并准备好已有专用容器、数据库目录、原凭据、Java 和后端 JAR；不要复制数据库凭据到 B。SDK、AVD 和系统镜像自行准备，本机将 `-AvdHome` 指向 D 盘；入口把 Android 用户目录和临时目录放在该 AVD 目录的 `.yanxu-runtime` 下。两个入口均要求指定 SDK、AVD 名称和偶数模拟器端口；选择独立 ADB 端口，避免操作其他设备。以下路径是**每台电脑自行填写的示例**，不是盘符映射要求：

```powershell
# A：启动或复用专用数据库和局域网后端，再启动或复用指定模拟器。
.\scripts\dual-kitchen\start-lan-a.ps1 -SdkRoot '<Android SDK 路径>' -AvdHome '<AVD 目录>' -AvdName '<A 的 AVD 名称>' -Port 5576 -AdbPort 5042
# B：只启动或复用 B 自己的模拟器，不启动后端或数据库。
.\scripts\dual-kitchen\start-lan-b.ps1 -SdkRoot '<Android SDK 路径>' -AvdHome '<AVD 目录>' -AvdName '<B 的 AVD 名称>' -Port 5578 -AdbPort 5042
```

首次安装应用时在对应命令末尾添加 `-Apk '<已核对的 APK 路径>'`；默认不替换现有版本，但会核对设备内 APK 的 SHA-256，不匹配时拒绝启动并要求指定配套 APK。B 只需 `lan-device.ps1`、`start-lan-b.ps1`、`stop-lan-b.ps1`、配套 APK 以及 Windows、支持虚拟化的 Android SDK Platform Tools、Emulator、兼容 Android 系统镜像和事先创建的 AVD；不需要 A 的源码、数据库、盘符映射或凭据。脚本目录结构保持 `scripts/dual-kitchen/` 即可。已有 AVD 若记录了其他机器的绝对路径，应在 B 本机重新创建，而非复制 A 的 AVD 配置。

2026-11-08 本机无转发 WLAN 连接失败，原因待定位；真实跨电脑验证尚未执行。已验证范围和后续检查见[测试指南](../../project-docs/测试指南.md)。

A 会列出网络配置类别、网卡名称及候选 IPv4 地址；选择与 B 在同一局域网的实际 Wi-Fi 或以太网地址，忽略虚拟网卡、VPN 和 Docker 网卡。两台应用都进入“我的 → 连接与版本”，输入 A 显示的 `http://<A的局域网IP>:8087`，点“检测填写的地址”，再点“保存并退出”，重新打开应用。HTTP 和实时同步共享这一个地址；不同地址的本地餐次、成员身份与待确认操作独立保存，切回原地址可恢复。仅调试包支持 HTTP；正式发布包要求 HTTPS。更换 IP 需要重新设置；该地址下身份按新环境隔离。已有厨房的两个席位若已占用，如何在新地址恢复原成员尚未实测，应列入现场验证，演示可先使用新餐次。

A 以 `0.0.0.0` 监听 TCP 8087，会向可达网络暴露演示服务，部分旧接口不要求身份验证。仅在可信的私人局域网使用，演示结束及时停止。不要关闭整个 Windows 防火墙。先在 Windows 网络设置中核实可信局域网的网络类别；若仍为“公用”，下方私人网络规则不会生效。不要擅自切换网络类别。管理员可查看并仅在需要时为私人网络、本地子网增加单端口规则：

```powershell
Get-NetFirewallRule -DisplayName 'Yanxu dual kitchen 8087' -ErrorAction SilentlyContinue | Get-NetFirewallPortFilter
New-NetFirewallRule -DisplayName 'Yanxu dual kitchen 8087' -Direction Inbound -Action Allow -Protocol TCP -LocalPort 8087 -Profile Private -RemoteAddress LocalSubnet
# 演示结束如需撤销该规则：
Remove-NetFirewallRule -DisplayName 'Yanxu dual kitchen 8087'
```

使用与启动相同的 SDK、AVD、端口参数停止：

```powershell
.\scripts\dual-kitchen\stop-lan-b.ps1 -SdkRoot '<Android SDK 路径>' -AvdHome '<AVD 目录>' -AvdName '<B 的 AVD 名称>' -Port 5578 -AdbPort 5042
.\scripts\dual-kitchen\stop-lan-a.ps1 -SdkRoot '<Android SDK 路径>' -AvdHome '<AVD 目录>' -AvdName '<A 的 AVD 名称>' -Port 5576 -AdbPort 5042
```

A 停止入口只关闭经身份校验的 A 模拟器、LAN 后端与专用数据库容器，不删除数据，也不关闭 Docker Desktop。若另有用途需要保留数据库运行，可加 `-KeepDatabase`。占用 8087 的已有非 LAN 后端不会被替换：先按已有入口安全停止，再启动 A。脚本不会配置 `adb reverse`。若曾手工添加 reverse，应在**确认目标设备后**用 `adb -P <ADB端口> -s emulator-<端口> reverse --list` 检查并按需移除；不要对其他设备操作。


## 运行依赖

A 端脚本复用当前专用演示环境：项目内 JDK 21、`.local/dual-kitchen/backend` 中既有容器配置与凭据，以及 `.local/dual-kitchen/stage2-backend/yanxu-api.jar`。它不创建新数据库。新工作区按开发指南配置自己的后端；B 端可独立使用三个设备脚本。

脚本固定校验本地 2026-11-08 交付版本，APK/JAR 不随源码提交。自行构建后核对配套产物，更新 `lan-device.ps1` 的 APK 校验值及 A 端后端校验参数，再启动。
