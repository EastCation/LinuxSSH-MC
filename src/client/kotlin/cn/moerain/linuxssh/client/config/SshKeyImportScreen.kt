package cn.moerain.linuxssh.client.config

import cn.moerain.linuxssh.client.MinecraftBridge
import cn.moerain.linuxssh.ssh.SshKeyManager
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import java.util.UUID

/**
 * Small path input screen used by the configuration menu to import a local
 * private key into the mod's key store.
 */
object SshKeyImportScreen {

    @JvmStatic
    fun create(parent: Screen?, playerId: UUID?): Screen = SshKeyImportScreenImpl(parent, playerId)
}

private class SshKeyImportScreenImpl(
    private val parent: Screen?,
    private val playerId: UUID?
) : Screen(Component.translatable("linuxssh.key.import.title")) {

    private var pathValue: String = defaultPath()
    private var message: String? = null
    private var messageColor: Int = 0xFF55FF88.toInt()
    private lateinit var pathField: EditBox

    private fun defaultPath(): String {
        return try {
            SshKeyManager.detectLocalKeys().firstOrNull()?.absolutePath ?: "~/.ssh/id_rsa"
        } catch (_: Exception) {
            "~/.ssh/id_rsa"
        }
    }

    override fun init() {
        super.init()

        val x = this.width / 2 - 150
        pathField = EditBox(
            this.font,
            x,
            56,
            300,
            20,
            Component.translatable("linuxssh.key.import.path")
        )
        pathField.setMaxLength(1024)
        pathField.setValue(pathValue)
        pathField.setHint(Component.translatable("linuxssh.key.import.hint"))
        pathField.setResponder { pathValue = it }
        addRenderableWidget(pathField)
        setInitialFocus(pathField)

        addRenderableWidget(
            Button.builder(Component.translatable("linuxssh.key.import.button")) {
                importCurrentPath()
            }.bounds(x, 84, 147, 20).build()
        )
        addRenderableWidget(
            Button.builder(Component.translatable("linuxssh.key.import.cancel")) {
                MinecraftBridge.setScreen(this.minecraft, parent)
            }.bounds(x + 153, 84, 147, 20).build()
        )
        addRenderableWidget(
            Button.builder(Component.translatable("gui.done")) {
                MinecraftBridge.setScreen(this.minecraft, parent)
            }.bounds(this.width / 2 - 100, this.height - 28, 200, 20).build()
        )
    }

    private fun importCurrentPath() {
        try {
            val imported = SshKeyManager.importKey(playerId, pathValue)
            val name = imported.firstOrNull()?.name ?: pathValue
            message = Component.translatable(
                "linuxssh.config.message.key_imported",
                name
            ).string
            messageColor = 0xFF55FF88.toInt()
        } catch (e: Exception) {
            message = Component.translatable(
                "linuxssh.config.message.key_import_failed",
                e.message ?: ""
            ).string
            messageColor = 0xFFFF5555.toInt()
        }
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
            20,
            0xFFFFFFFF.toInt()
        )
        guiGraphics.centeredText(
            this.font,
            Component.translatable("linuxssh.key.import.path"),
            this.width / 2,
            42,
            0xFFAAAAAA.toInt()
        )
        message?.let {
            guiGraphics.centeredText(this.font, it, this.width / 2, 116, messageColor)
        }
    }

    override fun onClose() {
        MinecraftBridge.setScreen(this.minecraft, parent)
    }
}
