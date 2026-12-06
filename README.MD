# LinuxSSH

> A Chinese version can be [found here](docs/zh/README.MD)

A powerful tool that allows you to manage your Linux PC via SSH in Minecraft as a terminal.

## Screenshots

Host status dashboard, available in English and Chinese:

| English | 中文 |
| :---: | :---: |
| ![Host status dashboard in English](docs/img/status-en.png) | ![主机状态仪表盘（中文）](docs/img/status-zh.png) |

The in-game SSH terminal:

![SSH terminal in game](docs/img/SSHWindowIngame.png)

## Requirements

* Fabric Loader 0.19.5
* Fabric API v0.160.5+26.3
* Fabric Language Kotlin v1.14.1+kotlin.2.4.20
* Minecraft 26.3

## Security Warning

Upon entering a world, a security warning will appear as a toast notification. **Do not display SSH credentials in live streams or demo environments.** The author is not responsible for any security risks or consequences arising from such actions.

## Configuration

You can access the mod configuration by clicking the **LinuxSSH Configuration** button in the Minecraft **Options** menu. From there, you can:

* Manage SSH settings.
* Manage host fingerprints.
* Manage SSH keys (Import, Generate, Copy public key, etc.).
* Automatically use private keys from your local `~/.ssh` directory.

## How to Use?

1. Drag the release JAR file into your mods folder.
2. Launch Minecraft using your preferred launcher (Official, MultiMC, etc.).
3. Load a world and enjoy!

## Command Usage

We provide a command `/ssh` to interact with this mod.

1. Connect to a host

   ```text
   /ssh connect <user@hostname>
   ```

   For example:

   ```text
   /ssh connect celestia@192.168.1.129
   ```

2. Confirm the host's fingerprint

   If you connect to the host for the first time, you may need to confirm a fingerprint from the Linux host. Type `/ssh confirm <yes/no>` to accept or reject the fingerprint.

3. Enter the password

   Then, type `/ssh password` to proceed. We do not store your password locally or transmit it over the Internet.

4. Type the Linux command

   You can type `/ssh command [command]` to interact with the Linux PC.

   For example:

   ```text
   /ssh command apt install xfce4 xfce4-goodies fonts-wqy* fastfetch -qq -y
   ```

   Commands with arguments are passed through verbatim. Both stdout and
   stderr are shown, along with the exit status. If the session was opened with
   a password, `sudo` commands automatically use it, for example
   `/ssh command sudo apt update`. With key-only authentication, run sudo
   commands in the terminal window (`/ssh window`) instead. Interactive
   programs such as `top`, `htop` or `nano` should also be started there.

5. Disconnect

   You can type `/ssh disconnect` to disconnect from the Linux PC.

6. Use SSH keys

   By default, the mod automatically loads private keys from your local `~/.ssh`
   directory (`id_ed25519`, `id_ecdsa`, `id_rsa`, `id_dsa`, plus any
   `IdentityFile` entries in `~/.ssh/config`). This lets key-only servers work
   without entering a password.

   You can also import a key into the mod's own key store:

   ```text
   /ssh key import <path>
   ```

   Use `/ssh key list` to see imported keys and the local keys that were found.
   Encrypted keys can be unlocked with `/ssh passphrase <passphrase>` when
   prompted. The option can be disabled in the configuration screen, where an
   **Import SSH Key...** button is also available.

7. Open the terminal window

   ```text
   /ssh window
   ```

   `/ssh windows` is an alias. The window supports command input, clipboard
   paste and ANSI colors.

8. Open the host status dashboard

   ```text
   /ssh status
   ```

   `/ssh host status` is an alias. The dashboard shows live CPU, memory,
   network, storage, process and host information.

## License and Source Code

© Moerain Software Developments and NuanRMxi Lazy Team 2025

This mod is licensed [under GNU GPLv3](LICENSE.txt).

Source code can be found at [GitHub](https://github.com/EastCation/LinuxSSH-MC)
