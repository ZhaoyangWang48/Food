# 宴序原生登录与个人工作区实施计划

> **执行流程：** 使用 executing-plans 按任务实施，或按用户选择使用 subagent-driven-development。个人接口尚未全部隔离前，不把中间版本作为新预览发布。

**目标：** 用户在宴序 App 内登录后直接进入首页，每个账号只能操作自己拥有或被明确授权访问的数据。

**架构：** 用现有 app_accounts 和 app_account_sessions 校验身份，由服务端确定个人工作区。给个人根记录加工作区归属，子记录通过受限的父记录关联，数据库约束保护跨工作区引用。Android 在进入主导航前恢复并验证会话，以服务器和账号作为本地数据分区。

**技术栈：** Spring Boot、Kotlin、JdbcTemplate、Flyway/MySQL、Jetpack Compose、Android Keystore、OkHttp。

**设计：** docs/superpowers/specs/2026-11-19-native-login-personal-workspace-design.md。本计划额外落实主界面配色要求。

## 约束

- 登录页直接复用 FarmhouseTheme、FarmHeader、FarmPanel、FarmButton。背景 Paper #FFF8E9，标题 Honey #ECC28A，主按钮 Olive #4B601F，正文 Ink #3B2719；沿用现有圆角、字号和间距。首屏仅展示「宴序」「账号」「密码」「登录」，「有邀请码？」为次要入口。
- 现有演示业务数据留在独立演示工作区；不归到 yanec。新普通账号从空业务数据开始，可以读取官方目录和参考行情。
- 未登录不得读取个人数据；普通账号没有运营权限，运营角色也不能越过个人数据权限。
- 仅使用 E 盘已有工具、容器、缓存与本地预览库；不调用模型、不推送、不处理生产库。升级与切回均使用对应的 APK、JAR 和各自的预览库。

## 审查重点

- 列表、按 ID 路由、跨对象请求体及文件读取必须使用同一条授权规则。
- 正在执行的菜单、拍照、采购和烹饪操作不能在切换账号后出现在另一人的界面。
- 人员、厨房、库存等原来依赖全局默认值的地方不能读取演示数据。
- 双人厨房的成员凭据不能替代普通会话；成员被移除后立即失去共享记录访问权。
- 旧 APK、浏览器收藏 URL 和未登记的新业务入口不能留下绕过路径。

## 任务 1：工作区模型与路由清点

涉及 backend/src/main/resources/db/migration、backend/src/main/kotlin/com/yanxu/api/ops/OperationsAccounts.kt 以及所有业务 Controller。

- [ ] 列出 Spring MVC 映射及外部入口：记录 HTTP 方法、路径、归属根表、读写类型、是否为协作例外。将清单与运行时已注册映射逐条对照，列出包括下载、票据、行情、AI 用量、学习统计、旧版接口及商用目录管理在内的分类。未分类的业务路由默认拒绝。
- [ ] 新增 Flyway 迁移：建立 workspaces(id, account_id, kind)，account_id 唯一且引用账号；预留唯一的 DEMO 行；根表按工作区回填再添加约束和索引。全局 ID 继续用现有主键，跨根引用需要匹配工作区；原来的全局唯一业务键改成在工作区内唯一。
- [ ] 把全局目录条目与演示用户创建的条目按种子或官方目录来源区分。只有能证明来源属于官方目录的条目保留共享；无法确认来源的旧条目留在演示工作区。
- [ ] 提供 WorkspaceIdentity(accountId: Long, workspaceId: Long) 和 requireWorkspace(sessionToken: String?): WorkspaceIdentity；已开通的普通账号首次登录自动获得唯一空工作区。演示工作区不绑定普通账号，不允许从请求自行选择。
- [ ] 验收：同一账号并发首次登录仍只产生一个工作区，yanec 没有演示记录，已有演示数据条数和父子关系保持一致。使用 E 盘隔离库执行迁移和回退演练。

## 任务 2：后端请求和业务数据隔离

涉及 phasetwo/MealService.kt、phaseone/PhaseOneApi.kt、phasethree/、phasefour/、phasefive/、menusession/、market/、catalogenhancement/ 和 foodcatalog/。

- [ ] 在个人 API 用 Authorization: Bearer <account session>；双人厨房凭据改用 X-Yanxu-Kitchen-Secret，并与工作区身份分别验证。公共入口仅按方法和路径逐项放行；运营使用独立角色检查。
- [ ] 逐组修改个人列表、新建、详情、写入及跨表引用：聚餐派生对象跟聚餐；库存结余、台账、人员、厨房、个人目录和偏好按工作区。官方引用可读，个人引用必须属于调用者，聚合与搜索沿用相同限制。
- [ ] 更新异步菜单和照片任务、图片存储读取、导出和票据：持久化授权所需的工作区 ID；后台处理和访问时重新检查父记录及当前权限。限制历史共享票据仅访问其明确授予的内容。
- [ ] 双人协作只对授权聚餐开放所需视图；禁止加入成员操作所有者的其他记录或直接访问私人库存。成员作用域与普通工作区的变更权限分别校验。
- [ ] 验收：匿名访问返回 401；用 B 的会话读写 A 的可猜编号、图片、手工拼接的父子引用时被拒绝；两个账号的库存合计和 AI 用量互不计入；普通角色访问运营端点返回 403。核对新增路由未分类时默认拒绝。

## 任务 3：原生登录与会话

新增 android/app/src/main/java/com/yanxu/android/data/AccountSession.kt、ui/account/AccountGate.kt；修改 MainActivity.kt、data/LocalApi.kt 和 ui/settings/SettingsScreen.kt。

- [ ] AccountApi 使用 POST /api/v1/accounts/login、GET /api/v1/accounts/me、POST /api/v1/accounts/logout；次级开通入口使用 POST /api/v1/accounts/redeem。登录成功只接受服务端返回的身份与会话，不从输入推断归属。
- [ ] AccountSessionStore 负责以 Android Keystore 保护、按服务器地址绑定会话。恢复时先调用 me；401 清除会话并回到登录；网络临时失败提供重试，不进入旧缓存。退出始终清除本机会话并尝试服务端注销。
- [ ] LocalNetworkGate 通过后进入 AccountGate；会话校验成功才构建 MainNavigation。「我的」提供当前用户名和「退出登录」。保留连接设置入口用于调整本地预览地址；换服务器时重新登录。
- [ ] 复用主界面主题完成登录屏，以现有蜂蜜色抬头和橄榄绿登录按钮承接餐桌风格。密码默认隐藏，键盘提交触发同一个登录动作，避免重复点击提交。错误提示紧邻表单。
- [ ] 验收：首次启动、错误密码、正确登录、停用、返回切换、重启恢复、切换服务器以及小窗口键盘遮挡。逐项确认不跳 Chrome，且不把密码写到日志、草稿或恢复状态。

## 任务 4：账号切换与本地残留

涉及 FoodViewModel、ApiEndpoint、KitchenSecrets、ShoppingPurchaseStorage、CookingOperationController、FoodLabelEditor、MealCameraCapture、MealTicketActivity、RehearsalScreen 和 AiReviewScreen。

- [ ] 封装 AccountScope(serverKey, accountId)，所有个人缓存、草稿、日志、选中聚餐、双人厨房凭据和临时照片使用这两个值命名；迁移前无账号数据不导入任何普通账号。
- [ ] 当会话被替换、关闭或失效，取消旧请求与页面作用域，重建 MainNavigation 和 FoodViewModel；给请求绑定启动时的账号和服务器，拒收迟到结果。独立票据 Activity 也需校验当前会话；已校验的公共目录缓存单独复用。
- [ ] 验收：A 正在上传或提交采购时退出后登录 B，B 看不到 A 的结果；回到 A 时可恢复仍归 A 的操作日志。A、B 和另一后端的数据分区互不覆盖。

## 任务 5：本机交付

- [ ] 在隔离库用两组普通账号走完登录、创建、退出、账号切换、停用、跨账号拒绝、邀请协作和退出协作的流程；记录接口结果和模拟器页面。检查数据库迁移前后的隔离和演示记录。
- [ ] 用现有 E 盘缓存离线打包 Spring Boot 和 Android；在 Yanxu_API_37 上比对登录页与当前聚餐的配色、按钮和标题，确认三键导航仍可用。
- [ ] 在隔离的 8087 预览库启动整套新版，保留可切回的旧 APK/JAR 与旧库；确认 yanec 从空白开始，并给出简短操作步骤。开发期间不把部分接入登录的版本当作已完成隔离。
