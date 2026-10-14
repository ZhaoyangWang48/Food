# 宴序 Yanxu：项目说明

更新：2026-10-14。本说明依据当前源码与配置重写，文档目录为 `project-docs/`。软件是 **Android 原生客户端 + Spring Boot 后端**，当前服务运行于本机，不是浏览器网页。负责人于2026-10-14最终选择**备份迁移、组员各自运行本地服务和数据库**，取代先前共用远程服务的设想。现有资料与照片完整保留，仅供组员内部使用，不要求负责人的笔记本持续在线。团队仓库为 [https://github.com/ZhaoyangWang48/Food](https://github.com/ZhaoyangWang48/Food)，已确认是私有仓库。

## 1. 阅读顺序

| 文档 | 用途 |
| --- | --- |
| [本文件](README.md) | 项目简介、目录、运行、服务与检查入口。 |
| [开发环境配置指南](开发环境配置指南.md) | 在另一台 Windows 电脑安装工具、从源码启动、配置模拟器、照片服务和隔离测试。 |
| [开发交接说明](开发交接说明.md) | 实现机制、完整代码索引、REST接口、迁移、算法、Agent、测试与当前断点。 |

原根README和 `docs/开发环境配置指南.md` 已集中到本目录。根目录不另维护一份README；在GitHub上请进入 `project-docs` 查看说明。历史交付JSON、安装包与媒体不是当前开发文档，旧版本的通过记录不自动适用于新代码。

## 2. 产品与主要流程

宴序面向家庭聚餐、节庆和小型宴请，围绕一餐组织人员、菜单、采购与烹饪：

1. 资料库维护人员档案、默认厨房、标准食材、菜谱与库存。
2. 新建聚餐时确定场合、人员与目标菜数；可添加没有特殊限制的任意人员。
3. 菜单向导依次设置场景与条件、确定主菜、调整菜单、回顾采用；可以使用确定性规则，也可以主动请求AI建议。
4. 系统按份量、标准单位与已有库存计算待购。点击购买后由后端入库，可撤销尚未被消耗的采购量。
5. 备妥后生成排程提案，审阅并采用；开始本餐时一次扣减整餐所需的非调味料库存。
6. 独立做饭空间显示当前任务、下一任务和并行等待。完成当前主动步骤后可原子推进下一可开始任务。
7. 餐后保存照片、人工确认菜品与食用份数、营养估算和反馈，历史菜单可复用到新餐。

硬限制始终由后端检查。未知过敏映射、缺价、单位不匹配、无法识别照片均保留明确的未知状态。倒计时归零是检查提示，不自动判定食物熟透或任务完成。调味料仍在配方、限制与营养检查中，但不加入本餐采购或开饭扣库存。

## 3. 当前版本和验证状态

| 项目 | 当前事实 |
| --- | --- |
| Android源码 | `versionName=1.5.0`、`versionCode=6`，包名 `com.yanxu.android`。 |
| 后端工程版本 | POM仍为 `0.0.1-SNAPSHOT`，不是由交付JAR文件名推导的API版本。 |
| 最新既有交付目录 | `deliverables/frontend-1.5.0/`，包含Android APK、后端JAR、manifest；需要检查实际哈希及源码是否再次变更。 |
| 数据库迁移 | Flyway V1–V21，43张业务表的建表定义，另有Flyway历史表。 |
| 已有后端报告 | 磁盘上的Surefire报告：110项、108通过、2项真实Kimi跳过，无失败。不是本次文档工作重新执行的结果。 |
| 已有Android单元报告 | 磁盘上的报告：41项通过，无失败。报告不证明后续尚未重测的修改已通过。 |
| 全应用设备回归 | 上一轮36项中3项失败，仍需复现和处理，详见交接文档。 |
| 圆桌三维 | 实时OpenGL ES源码已写入；最后已保存的GPU专项为5项中1项裁边失败，后续视野修正尚缺最终通过证据。交付APK仍是之前的动态圆桌包，不宣称已包含最终三维修正。 |

目前是本地开发和试用项目。已有功能可继续开发，但不是全功能验收完成或可直接公网部署的成品；没有账户、鉴权或多人业务数据隔离。

## 4. 项目目录

```text
Food/
├─ project-docs/                  本说明、环境指南、开发交接
├─ android/                       独立Gradle Android工程
│  ├─ gradle/libs.versions.toml    Android依赖与插件版本
│  ├─ gradle/wrapper/             固定Gradle版本及校验
│  └─ app/src/
│     ├─ main/java/com/yanxu/android/  网络、状态、页面、组件
│     ├─ main/assets/             菜品照片及来源台账
│     ├─ main/res/                插画、图标和Android资源
│     ├─ debug/                   调试专用圆桌预览与HTTP配置
│     ├─ test/                    JVM单元测试
│     └─ androidTest/             模拟器/设备测试
├─ backend/                       独立Maven Spring Boot工程
│  ├─ pom.xml                     后端依赖版本
│  └─ src/
│     ├─ main/kotlin/com/yanxu/api/    领域模块、控制器与服务
│     ├─ main/resources/db/migration/ V1–V21结构/种子迁移
│     ├─ main/resources/catalog/      详细菜谱资料
│     └─ test/kotlin/                单元与数据库集成测试
├─ scripts/                       初始化、构建、测试和本机演示入口
├─ compose.yaml                   MySQL、Redis、可选SeaweedFS
├─ deliverables/                  既有版本包、manifest、截图和历史证据
├─ .local/                        本机密码、缓存、日志和备份，Git忽略
└─ 启动二阶段试用.cmd / 启动圆桌动效预览.cmd
```

Android与后端没有共同的根构建命令。Android Studio打开 `android/`；后端IDE打开 `backend/pom.xml`。Windows脚本大多从自身位置计算项目根目录，但专用演示脚本仍含X盘路径，不能当作跨机器通用启动器。

## 5. 技术栈

| 层 | 工程固定版本/方式 |
| --- | --- |
| Java | JDK 21；Android编译、Gradle daemon和后端均使用21。 |
| Android | compile/target SDK 37，min SDK 26；AGP 9.4.0、Gradle 9.6.0。 |
| Kotlin | Android 2.4.10；后端 2.3.21，两个工程分别维护。 |
| UI | Compose BOM 2026.09.00、Material 3、Navigation 3 1.0.1。 |
| Android网络 | OkHttp 5.3.0，REST和WebSocket地址统一派生。 |
| 后端 | Spring Boot 4.1.1、Spring MVC、JPA与JdbcTemplate、Flyway。 |
| 排程 | OR-Tools 9.15.6755，CP-SAT约束求解。 |
| AI | Spring AI 2.0.1、Kimi OpenAI兼容接口；默认关闭。 |
| 存储 | MySQL 8.4.11；SeaweedFS 4.44的S3接口；AWS SDK 2.55.7。 |
| Redis | 8.2.9，当前为预留的可重建缓存服务，未承担库存/菜单正确性。 |

版本以项目配置为准，不因开发电脑装了新工具而自动升级依赖。详细安装步骤在环境指南中。

## 6. 从源码启动：新组员推荐入口

以下为团队采用的本地开发模式。每位组员初始化自己的凭据和容器；需要现有资料时按环境指南恢复内部迁移包到新库和新照片bucket。命令在Windows PowerShell执行。首次克隆和SDK安装见环境指南。

终端一，初始化本机并启动服务：

```powershell
Set-Location 'D:\Food'             # 替换成你的项目目录
$env:JAVA_HOME='D:\DevTools\JDK21'
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
.\scripts\init-local.ps1
docker compose up -d --wait
docker compose ps
$env:YANXU_AI_PROVIDER='none'
$env:YANXU_RUN_KIMI_LIVE='false'
$env:SERVER_PORT='8080'
.\scripts\run-backend.ps1
```

该后端进程持续占用终端。另一个终端验证：

```powershell
Invoke-RestMethod 'http://127.0.0.1:8080/actuator/health'
Invoke-RestMethod 'http://127.0.0.1:8080/api/status'
Invoke-RestMethod 'http://127.0.0.1:8080/api/v1/recipes'
```

终端二构建与安装Android：

```powershell
Set-Location 'D:\Food'
$env:JAVA_HOME='D:\DevTools\JDK21'
$env:ANDROID_HOME='D:\AndroidSdk'
$env:PATH="$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:PATH"
.\scripts\test-android.ps1 -ApiBaseUrl 'http://10.0.2.2:8080/api/v1'
adb devices
# 仅有一个设备时；多设备请加 -s <设备序列号>
adb install -r .\android\app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.yanxu.android/.MainActivity
```

模拟器须先在Android Studio Device Manager启动。API 37首次使用应允许本地网络权限。完整指南说明权限恢复与USB真机转发。

**地址要成对配置：** 后端源码默认8080，Android源码默认8085，因此上面的构建命令显式覆盖为8080。也可以把后端 `SERVER_PORT` 设为8085并按Android默认地址构建，但不要把已有本机演示服务的8085端口当成新组员服务。

## 7. 服务、端口和数据连接

| 服务 | 电脑上的连接 | 说明 |
| --- | --- | --- |
| Spring源码默认服务 | `127.0.0.1:8080` | REST `/api/v1`，健康 `/actuator/health`，状态 `/api/status`。 |
| 本机演示服务 | `127.0.0.1:8085` | 专用脚本使用已存在的演示库 `yanxu_p5_demo_20261005`。 |
| MySQL | `127.0.0.1:3507` → 容器3306 | 默认库/用户均为 `yanxu`；密码由 `.local` 生成。 |
| Redis | `127.0.0.1:6380` → 容器6379 | 无持久业务数据，重建不恢复MySQL数据。 |
| S3兼容照片服务 | `127.0.0.1:8333` | SeaweedFS仅在 `photos` profile启用。 |
| 模拟器到电脑 | `10.0.2.2:<后端端口>` | 不能用模拟器自身的localhost指代电脑。 |
| USB真机到电脑 | `127.0.0.1:<后端端口>` | 需 `adb reverse`，并构建对应地址。 |
| WebSocket | `ws://<后端>/ws/meals/{mealId}` | 只提示刷新；REST和MySQL保存正式状态。 |

MySQL卷 `mysql_data` 和照片卷 `seaweed_data` 由Docker管理，不在源码仓库中。关闭服务可用 `docker compose stop`；`down -v` 会删除持久数据，不应当作普通关机命令。空库由Flyway建立结构和种子；现有资料使用SQL与S3对象迁移包恢复，保留Flyway历史。内部迁移包放在 `.local`，独立交给组员，不放进GitHub源码提交。

## 8. 本机既有演示

在负责人现有电脑可使用根目录两个CMD：

- `启动二阶段试用.cmd` 调用 `scripts/start-phase2-preview.ps1 -OpenEmulator`：复用已存在的项目容器和演示库、启动8085打包服务、覆盖安装演示APK、打开指定AVD。
- `启动圆桌动效预览.cmd` 调用 `scripts/start-dining-preview.ps1`：只打开debug专用预览，不访问业务后端，不改真实本餐人数。

这些入口依赖X盘JDK/SDK、AVD名称或既有交付包。历史圆桌交付APK与三维源码存在差异；预览启动器优先使用当前源码构建的APK/JAR，缺失时才回退本机历史交付物。新电脑若没有演示库或交付包，使用上一节源码流程，不复制负责人 `.local` 密码或硬套演示脚本。

## 9. 构建与测试入口

| 入口 | 范围/前提 |
| --- | --- |
| `scripts/test-android.ps1` | 构建debug APK、JVM单元测试、设备测试APK；默认不运行设备测试。 |
| `scripts/test-android.ps1 -Connected` | 追加设备测试；部分用例会写资料，须先指定隔离8084测试服务，详见环境指南。 |
| `scripts/test-backend.ps1` | Maven后端测试；需要MySQL。脚本不会自动创建隔离库，应先指定隔离datasource。 |
| `scripts/test-photos.ps1` | 两项真实S3照片存储专项；需要照片服务、本机S3凭据和隔离测试库。 |
| `backend/mvnw.cmd ... package` | 后端打包；输出 `backend/target/yanxu-api-0.0.1-SNAPSHOT.jar`，可用构建参数改名。 |

不把用户演示库作为测试数据库，不因编译成功就声称全UI通过。真实Kimi检查只有显式启用 `YANXU_RUN_KIMI_LIVE=true` 才运行，可能收费；普通开发使用假模型或规则模式。端到端设备测试的服务地址必须与被测APK实际嵌入地址一致。

## 10. 照片与AI的可选开启

照片开发：初始化后 `docker compose --profile photos up -d --wait`，设置 `YANXU_STORAGE_ENABLED=true`，再启动源码后端。脚本从 `.local` 读取S3凭据。存储开关关闭时照片服务Bean/API不可用，不应将404误诊为普通联网失败。

AI开发：后端环境设置 `YANXU_KIMI_API_KEY` 和 `YANXU_AI_PROVIDER=openai`。默认基址 `https://api.moonshot.cn/v1`、模型 `kimi-k2.6` 来自配置，不保证供应商未来不变。密钥不放Android、不写README、不上传Git。详细遮蔽输入与测试方法见环境指南；额度实现与故障恢复见交接文档。

## 11. 当前协作约束

团队已确认**完整资料与照片的内部备份迁移**，每位组员独立开发；数据不会自动互相同步。备份阶段已生成并验证迁移包；本次按负责人要求纳入其私有仓库，未开放公网业务服务。GitHub地址与私有可见性已确认；分支协作规则和下一轮开发优先级仍待沟通。

本仓库提交源码、三份正式文档、必要素材/素材原稿、开发与迁移工具，以及team-data内的内部资料包。`.local`密码/缓存、build/target、node_modules和历史大包排除；只明确保留少量验收证据。组员需自己安装JDK、SDK、Docker等工具，构建产物通过源码生成。[GitHub大文件说明](https://docs.github.com/en/repositories/working-with-files/managing-large-files/about-large-files-on-github)

修改新功能时同步维护这三份文档：本文件保留启动入口，环境指南维护可复现命令，交接文档维护架构/契约/待办。测试结果应记录执行日期、库/服务隔离、通过/跳过/失败，不能累计历史轮次伪装成当前通过数量。

## 12. 已完成的内部资料迁移

2026-10-14已生成 `.local/team-migration-20261014.zip`（约1.67MiB）及同名 `.zip.sha256` 校验文件。包内完整保留13个项目数据库的结构、记录和Flyway历史，各库分开，未混合业务记录。组员收到资料包后按[环境指南第14节](开发环境配置指南.md#14-内部资料包备份与恢复)恢复到自己的新库和新照片bucket；不需要负责人的电脑在线。

验证已在独立Docker容器/数据卷完成：13个库逐表记录数、Flyway历史与重新导出的完整SQL SHA-256一致；损坏包和已有目标库会被拒绝。照片导出/恢复还使用真实JPEG在隔离S3服务完成了字节、类型与对象键验证。此检查属于数据迁移验证，没有重新运行整个应用回归。

现存照片bucket中没有可下载对象，数据库的6条照片记录均为DELETED，已完整保留这些记录；SQL不能还原之前已删除的照片文件。菜品照片、通用步骤图等源码素材仍在Android工程中，未删除。内部资料包不包含本机密码或模型密钥；负责人本次授权将其放入私有GitHub仓库的team-data，与源码分目录维护。后续各人修改的数据不会自动同步。

## 13. GitHub组员交接入口

仓库：**https://github.com/ZhaoyangWang48/Food（私有）**。组员获得仓库访问权限后克隆；全部正式文档仍集中在本目录三份，不要求取得负责人本机的缓存、密码或SDK。

```powershell
git clone https://github.com/ZhaoyangWang48/Food.git 'D:\Food'
Set-Location 'D:\Food'
```

| 仓库内容 | 作用 |
| --- | --- |
| android / backend / compose.yaml | 客户端、服务端、Docker配置，两套Wrapper和资源均在仓库。 |
| project-docs | 这三份文档；新组员先读环境指南，再读开发交接。 |
| scripts | 初始化、构建测试、可指定路径的预览启动、SQL/S3迁移工具。 |
| [team-data迁移包](../team-data/team-migration-20261014.zip) / [SHA-256](../team-data/team-migration-20261014.zip.sha256) | 13库完整内部快照与校验；从环境指南第14节选择库恢复。 |
| tools/catalog | 历史菜谱生成器；默认只输出到.local/catalog-generated，不能改已执行V17来更新数据库。 |
| tools/assets / design-assets | 可选图片编码工具、依赖锁和10张通用烹饪工具原稿；App编译直接使用已编码资源，不需要Node。 |
| 少量历史证据 | 原位置保留gfxinfo、p5-action-audit、全回归失败日志、GPU失败日志，帮助接手排查。 |

安装与构建按环境指南第2–10节。资料恢复从本仓库team-data的ZIP开始，组员各自生成凭据，恢复到自己的新库和新bucket；禁止让测试覆盖保留资料。AI默认none，原电脑密钥不提供。

已从源码构建Android debug APK与后端JAR的交付验证记录见环境指南第15节。这不是全功能验收，交接说明第2节的断点仍需后续开发处理。旧安装包、本机模拟器和依赖缓存未上传，可以重新生成。
