# LinuxSSH

> [English version](../README.MD)

一款强大的工具，让你在 Minecraft 中通过 SSH 以终端的形式管理 Linux 电脑。

## 截图

英文 / 中文主机状态面板：

| 中文 | English |
| :---: | :---: |
| ![主机状态仪表盘（中文）](../img/status-zh.png) | ![Host status dashboard in English](../img/status-en.png) |

游戏内 SSH 终端：

![游戏内 SSH 终端](../img/SSHWindowIngame.png)

## 系统要求

* Fabric Loader 0.19.5
* Fabric API v0.160.5+26.3
* Fabric Language Kotlin v1.14.1+kotlin.2.4.20
* Minecraft 26.3

## 安全警告

进入世界后，会出现一条安全警告提示。**请勿在直播或演示环境中展示 SSH 凭据。** 作者不对由此产生的任何安全风险或后果负责。

## 配置

你可以通过 Minecraft **选项** 菜单中的 **LinuxSSH 配置** 按钮打开模组配置。在这里可以：

* 管理 SSH 设置。
* 管理主机指纹。
* 管理 SSH 密钥（导入、生成、复制公钥等）。
* 自动使用本机 `~/.ssh` 目录中的私钥。

## 如何使用？

1. 将发行版 JAR 文件放入 `mods` 文件夹。
2. 使用你常用的启动器（官方启动器、Prism Launcher 等）启动 Minecraft。
3. 进入世界，开始使用！

## 命令用法

模组提供 `/ssh` 命令用于交互。

1. 连接主机

   ```text
   /ssh connect <user@hostname>
   ```

   示例：

   ```text
   /ssh connect celestia@192.168.1.129
   ```

2. 确认主机指纹

   首次连接时，需要确认 Linux 主机返回的指纹。输入 `/ssh confirm yes` 接受，或输入 `/ssh confirm no` 拒绝。

3. 输入密码

   输入 `/ssh password <password>` 继续认证。密码不会保存在本地，也不会通过互联网发送。

4. 执行 Linux 命令

   使用 `/ssh command <command>` 与 Linux 电脑交互。

   示例：

   ```text
   /ssh command apt install xfce4 xfce4-goodies fonts-wqy* fastfetch -qq -y
   ```

   带参数的命令会原样传递。模组会同时显示 stdout、stderr 和命令退出码。如果连接时使用了密码登录，`sudo` 命令会自动使用该密码，例如 `/ssh command sudo apt update`；仅使用密钥登录时，请在终端窗口（`/ssh window`）中执行 sudo 命令。`top`、`htop`、`nano` 等交互式程序也应在终端窗口中运行。

5. 断开连接

   输入 `/ssh disconnect` 断开与 Linux 电脑的连接。

6. 使用 SSH 密钥

   默认情况下，模组会自动加载本机 `~/.ssh` 目录中的私钥（`id_ed25519`、`id_ecdsa`、`id_rsa`、`id_dsa`，以及 `~/.ssh/config` 中 `IdentityFile` 指定的文件）。因此，仅允许密钥登录的服务器无需输入密码即可连接。

   也可以将密钥导入模组自己的密钥库：

   ```text
   /ssh key import <路径>
   ```

   使用 `/ssh key list` 查看已导入的密钥和检测到的本机密钥。加密私钥在连接时会提示输入口令，可输入 `/ssh passphrase <口令>` 解锁。该功能可在配置界面中关闭，配置界面还提供 **导入 SSH 密钥...** 按钮。

7. 打开终端窗口

   ```text
   /ssh window
   ```

   `/ssh windows` 是别名。窗口支持命令输入、剪贴板粘贴和 ANSI 颜色。

8. 打开主机状态面板

   ```text
   /ssh status
   ```

   `/ssh host status` 是别名。面板会显示实时 CPU、内存、网络、磁盘存储、进程和主机信息。

## 许可证与源代码

© Moerain Software Developments 与 NuanRMxi Lazy Team 2025

本模组基于 [GNU GPLv3](../../LICENSE.txt) 许可。

源代码可在 [GitHub](https://github.com/EastCation/LinuxSSH-MC) 上找到。
