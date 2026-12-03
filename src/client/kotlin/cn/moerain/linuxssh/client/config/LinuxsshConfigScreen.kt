package cn.moerain.linuxssh.client.config

import cn.moerain.linuxssh.client.MinecraftBridge
import cn.moerain.linuxssh.client.gui.ToggleSwitchWidget
import cn.moerain.linuxssh.config.LinuxsshConfig
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.toasts.SystemToast
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

/**
 * Simple custom configuration screen for LinuxSSH without Cloth Config.
 *
 * All boolean options use the compact [i ][ o] switch widget.
 *
 * @author Celesita
 */
object LinuxsshConfigScreen {
    @JvmStatic
    fun create(parent: Screen?): Screen {
        return object : Screen(Component.translatable("linuxssh.config.title")) {
            private val config = LinuxsshConfig
            private val parentScreen: Screen? = parent
            private var showMessage: String? = null

            override fun init() {
                super.init()
                this.clearWidgets()

                var y = 32
                val x = this.width / 2 - 150
                val buttonWidth = 300
                val buttonHeight = 20

                fun addToggle(
                    key: String,
                    current: Boolean,
                    onChange: (Boolean) -> Unit
                ) {
                    addRenderableWidget(
                        ToggleSwitchWidget(
                            x,
                            y,
                            buttonWidth,
                            buttonHeight,
                            Component.translatable(key),
                            current,
                            onChange
                        )
                    )
                    y += 24
                }

                addToggle("linuxssh.config.option.use_local_ssh_keys", config.useLocalSshKeys) {
                    config.useLocalSshKeys = it
                }
                addToggle("linuxssh.config.option.enable_key_generation", config.enableKeyGeneration) {
                    config.enableKeyGeneration = it
                    this.refreshWidgets()
                }
                addToggle("linuxssh.config.option.show_public_key_password", config.showPublicKeyPassword) {
                    config.showPublicKeyPassword = it
                    this.refreshWidgets()
                }
                addToggle("linuxssh.config.option.delete_host_fingerprint", config.deleteHostFingerprint) {
                    config.deleteHostFingerprint = it
                }

                y += 4

                val client = Minecraft.getInstance()
                addRenderableWidget(Button.builder(
                    Component.translatable("linuxssh.config.option.manage_keys")
                ) {
                    MinecraftBridge.setScreen(
                        this.minecraft,
                        SshKeyManagementScreen.create(this, client.player?.uuid)
                    )
                }.bounds(x, y, buttonWidth, buttonHeight).build())

                addRenderableWidget(Button.builder(Component.translatable("gui.done")) {
                    LinuxsshConfig.save()
                    showSaveToast()
                    MinecraftBridge.setScreen(this.minecraft, parentScreen)
                }.bounds(this.width / 2 - 100, this.height - 28, 200, 20).build())
            }

            private fun refreshWidgets() {
                this.clearWidgets()
                this.init()
            }

            override fun extractRenderState(
                guiGraphics: GuiGraphicsExtractor,
                mouseX: Int,
                mouseY: Int,
                partialTick: Float
            ) {
                super.extractRenderState(guiGraphics, mouseX, mouseY, partialTick)
                guiGraphics.centeredText(this.font, this.title, this.width / 2, 14, 0xFFFFFFFF.toInt())
                showMessage?.let {
                    guiGraphics.centeredText(this.font, it, this.width / 2, this.height - 44, 0xFF55FF88.toInt())
                }
            }

            override fun removed() {
                LinuxsshConfig.save()
            }

            override fun onClose() {
                MinecraftBridge.setScreen(this.minecraft, parentScreen)
            }

            private fun showSaveToast() {
                val client = Minecraft.getInstance()
                MinecraftBridge.addSystemToast(
                    client,
                    SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                    Component.translatable("linuxssh.config.saved.title"),
                    Component.translatable("linuxssh.config.saved.message")
                )
            }
        }
    }
}
