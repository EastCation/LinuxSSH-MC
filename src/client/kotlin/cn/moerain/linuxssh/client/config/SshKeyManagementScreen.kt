package cn.moerain.linuxssh.client.config

import cn.moerain.linuxssh.client.MinecraftBridge
import cn.moerain.linuxssh.config.LinuxsshConfig
import cn.moerain.linuxssh.ssh.SshKeyManager
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Key management sub-screen: import, generate and copy keys without
 * overloading the main configuration screen.
 */
object SshKeyManagementScreen {

    @JvmStatic
    fun create(parent: Screen?, playerId: UUID?): Screen = SshKeyManagementScreenImpl(parent, playerId)
}

private class SshKeyManagementScreenImpl(
    private val parent: Screen?,
    private val playerId: UUID?
) : Screen(Component.translatable("linuxssh.config.title.keys")) {

    private val config = LinuxsshConfig
    private var showMessage: String? = null
    private var messageColor: Int = 0xFF55FF88.toInt()

    private fun keyDir(): File {
        return if (playerId != null) {
            SshKeyManager.playerKeyDir(playerId)
        } else {
            SshKeyManager.sharedKeyDir()
        }
    }

    override fun init() {
        super.init()

        val x = this.width / 2 - 150
        val buttonWidth = 300
        val buttonHeight = 20
        var y = 44

        addRenderableWidget(
            Button.builder(Component.translatable("linuxssh.config.option.import_key")) {
                MinecraftBridge.setScreen(
                    this.minecraft,
                    SshKeyImportScreen.create(this, playerId)
                )
            }.bounds(x, y, buttonWidth, buttonHeight).build()
        )
        y += 24

        val keyDir = keyDir()
        val privateKeyFile = File(keyDir, "id_rsa")
        val publicKeyFile = File(keyDir, "id_rsa.pub")

        if (config.enableKeyGeneration) {
            addRenderableWidget(
                Button.builder(Component.translatable("linuxssh.config.option.generate_keys")) {
                    try {
                        val keyPair = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 2048)
                        FileOutputStream(privateKeyFile).use { fos ->
                            keyPair.writePrivateKey(fos)
                        }
                        FileOutputStream(publicKeyFile).use { fos ->
                            keyPair.writePublicKey(fos, "")
                        }
                        keyPair.dispose()
                        showMessage = Component.translatable(
                            "linuxssh.config.message.keys_generated"
                        ).string
                        messageColor = 0xFF55FF88.toInt()
                        refreshWidgets()
                    } catch (e: Exception) {
                        showMessage = Component.translatable(
                            "linuxssh.config.message.keys_generate_failed",
                            e.message ?: ""
                        ).string
                        messageColor = 0xFFFF5555.toInt()
                        e.printStackTrace()
                    }
                }.bounds(x, y, buttonWidth, buttonHeight).build()
            )
            y += 24
        }

        if (publicKeyFile.exists() && config.showPublicKeyPassword) {
            val content = try {
                publicKeyFile.readText()
            } catch (_: Exception) {
                ""
            }
            addRenderableWidget(
                Button.builder(Component.translatable("linuxssh.config.option.copy_public_key")) {
                    try {
                        val selection = StringSelection(content)
                        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
                        clipboard.setContents(selection, selection)
                        showMessage = Component.translatable(
                            "linuxssh.config.message.public_key_copied"
                        ).string
                        messageColor = 0xFF55FF88.toInt()
                    } catch (e: Exception) {
                        showMessage = Component.translatable(
                            "linuxssh.config.message.copy_failed",
                            e.message ?: ""
                        ).string
                        messageColor = 0xFFFF5555.toInt()
                    }
                }.bounds(x, y, buttonWidth, buttonHeight).build()
            )
            y += 24
        }

        addRenderableWidget(
            Button.builder(Component.translatable("linuxssh.hostfingerprint.clear_all")) {
                try {
                    val knownHostsFile = File("config/linuxssh/known_hosts")
                    if (knownHostsFile.exists()) {
                        knownHostsFile.writeText("")
                    }
                    showMessage = Component.translatable(
                        "linuxssh.config.message.known_hosts_cleared"
                    ).string
                    messageColor = 0xFF55FF88.toInt()
                } catch (e: Exception) {
                    showMessage = Component.translatable(
                        "linuxssh.config.message.clear_failed",
                        e.message ?: ""
                    ).string
                    messageColor = 0xFFFF5555.toInt()
                }
            }.bounds(x, y, buttonWidth, buttonHeight).build()
        )

        addRenderableWidget(
            Button.builder(Component.translatable("gui.done")) {
                MinecraftBridge.setScreen(this.minecraft, parent)
            }.bounds(this.width / 2 - 100, this.height - 28, 200, 20).build()
        )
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
        guiGraphics.centeredText(
            this.font,
            this.title,
            this.width / 2,
            18,
            0xFFFFFFFF.toInt()
        )
        guiGraphics.centeredText(
            this.font,
            Component.translatable("linuxssh.key.manage.hint"),
            this.width / 2,
            32,
            0xFFAAAAAA.toInt()
        )
        showMessage?.let {
            guiGraphics.centeredText(
                this.font,
                it,
                this.width / 2,
                this.height - 46,
                messageColor
            )
        }
    }

    override fun onClose() {
        MinecraftBridge.setScreen(this.minecraft, parent)
    }
}
