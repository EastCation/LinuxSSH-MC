# 更新日志 (What's New)

## 版本 1.9.3 (2026-12-09)

### 版本升级
- Minecraft 升级至 26.4
- Fabric Loader 升级至 0.20.1
- Fabric API 升级至 0.169.2+26.4
- Fabric Loom 升级至 1.19.7，Gradle 升级至 9.9.3

### 适配
- 适配 26.4 全新的界面渲染接口 `GuiGraphicsExtractor`：屏幕与控件改用 `extractRenderState` / `extractWidgetRenderState`
- 适配 26.4 重写的 F3 调试屏幕（`DebugScreenEntry`）系统，继续在调试界面显示 SSH 主机状态
- 适配 26.4 的 Toast 管理器位置变更（`Gui.toastManager()`）
- 适配 26.4 选项界面两列布局，LinuxSSH 配置按钮自动放入下一个空位

## 版本 1.9.2 (2026-12-06)

### 修复
- 修复 `/ssh command` 执行带参数命令时错误信息丢失的问题：现在会同时显示 stderr 和命令退出码
- 修复 `sudo` 命令因缺少终端而无法执行的问题：使用密码登录时自动通过 `sudo -S` 提供密码，密钥登录时会提示改用终端窗口
- 修复命令退出状态偶尔显示为 `-1` 的问题

## 版本 1.9.1 (2026-12-03)

### 版本升级
- Minecraft 升级至 26.3
- Fabric Loader 升级至 0.19.5
- Fabric API 升级至 0.160.5+26.3
- Fabric Language Kotlin 升级至 1.14.1+kotlin.2.4.20
- 新增 JSch 0.2.17 依赖，用于 SSH 密钥认证

### 新功能
- **本机 SSH 密钥**：自动扫描 `~/.ssh` 中的 `id_ed25519`、`id_ecdsa`、`id_rsa`、`id_dsa`，并读取 `~/.ssh/config` 中的 `IdentityFile`。仅允许密钥登录的服务器无需输入密码即可连接
- **密钥管理**：新增 `/ssh key import <路径>`、`/ssh key list`、`/ssh key generate`；配置界面新增“管理 SSH 密钥...”和密钥导入界面
- **加密私钥**：连接时在聊天栏提示输入口令，使用 `/ssh passphrase <口令>` 解锁
- **主机状态面板**：新增 `/ssh status`（别名 `/ssh host status`），显示实时 CPU、内存、网络流量、磁盘存储、进程和主机信息；网络接口可点击切换
- **终端窗口**：新增 `/ssh window`（别名 `/ssh windows`），支持命令输入、Enter/Backspace/Tab/Esc/方向键、Ctrl 组合键、剪贴板粘贴和 ANSI 颜色

### 改进
- 连接时始终优先尝试密钥认证，失败后才回退到密码认证
- 移除旧的“优先使用密钥认证”开关，避免旧配置意外禁用密钥功能
- 私钥内容不再输出到聊天栏，仅显示可公开的公钥
- 导入的密钥保存在 `config/linuxssh/keys`，在 POSIX 系统上自动设置 `600` 权限
- 重构配置界面，新增开关组件与密钥管理入口
- 补全中英文语言文件
- README 新增主机状态面板截图和密钥使用说明，重写损坏的中文 README

### 修复
- 修复游戏内界面打开判断，确保终端和状态面板正常显示
- 修复 `~/.ssh/config` 中相对路径 `IdentityFile` 的解析
- 修复旧配置文件缺少新字段时的加载兼容问题

## 版本 1.8-Milestone-1 (2026-05-11)

### 版本升级
- Minecraft 版本升级至 26.2-snapshot-6 (26.2-alpha.6)
- Fabric Loader 升级至 0.19.2
- Fabric API 升级至 0.148.1+26.2
- Gradle 升级至 9.2.1
- Kotlin 保持 2.3.20
- Java 工具链保持 JDK 25

### 新功能
- 新增 `MinecraftBridge` 桥接类：通过纯反射机制访问 Minecraft 26.2-snapshot 中重命名的 API（如 `setScreen`、Toast Manager），避免因 Mojang 重映射导致的编译失败
- 新增 `DebugScreenOverlayMixin`：在 F3 调试屏幕中显示 SSH 连接状态信息
- 标题屏幕（Title Screen）新增 SSH 配置入口按钮，与暂停屏幕按钮位置一致
- `PauseScreenMixin` 在暂停菜单中添加 SSH 配置入口按钮

![新功能演示](docs/img/SSHWindowIngame.png)

### 改进
- SSH 终端屏幕（`LinuxsshTerminalScreen`）增加线程安全锁（`terminalLock`），防止读写操作并发冲突
- SSH 终端写入操作独立为 `writeExecutor`，避免阻塞读取线程
- 终端初始化失败时正确关闭界面（`onClose`），而非直接清除屏幕
- 统一所有界面中的 SSH 按钮风格：使用 `"SSH"` 文字标签，尺寸 45×20，位于屏幕右下角
- 所有界面切换统一通过 `MinecraftBridge.setScreen()` 进行，确保对 API 变更的兼容性
- 清理终端代码中的冗余注释和未使用的导入（`java.lang.reflect.Modifier`）
- 优化构建配置：新增 `foojay-resolver-convention` Gradle 插件以自动管理 JDK 工具链

## 版本 1.8（Release，2026-07-05）

### 版本升级
- Minecraft 版本升级至 26.2 (正式版)
- Fabric Loader 升级至 0.19.3
- Fabric API 升级至 0.154.0+26.2

### 新功能
- 本次版本主要升级 Minecraft 版本至正式版，修复了一些 bug 并优化了一些性能。

## 版本 1.9 (2026-09-17)

### 版本升级
- 升级若干依赖以提升兼容性与安全性（例如 Fabric API 与 Fabric Loader 到最新兼容版本）

### 修复
- 修复在某些内存受限情况下终端渲染导致的崩溃
- 修复暂停菜单中按钮偶发失效的问题

### 改进
- 优化 SSH 终端输入响应，减少延迟
- 改善配置界面可访问性和本地化文本
