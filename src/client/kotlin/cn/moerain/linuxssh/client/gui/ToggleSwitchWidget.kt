package cn.moerain.linuxssh.client.gui

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component

/**
 * A small two-segment toggle that renders like:
 *
 *   [i ][ o]
 *
 * The active segment is highlighted. Clicking either segment selects it,
 * clicking the label toggles the current value.
 */
class ToggleSwitchWidget(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
    private val label: Component,
    initialValue: Boolean,
    private val onValueChange: (Boolean) -> Unit
) : AbstractWidget(x, y, width, height, label) {

    var value: Boolean = initialValue
        private set

    init {
        updateMessage()
    }

    private fun updateMessage() {
        this.message = Component.empty()
            .append(label)
            .append(Component.literal(if (value) "  [ o]" else "  [i ]"))
    }

    override fun extractWidgetRenderState(
        guiGraphics: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float
    ) {
        val background = when {
            !active -> 0xFF202020.toInt()
            isHovered() -> 0xFF3A3F4A.toInt()
            else -> 0xFF2B2F36.toInt()
        }
        guiGraphics.fill(x, y, x + width, y + height, background)
        guiGraphics.fill(x, y, x + width, y + 1, 0xFF4A505C.toInt())
        guiGraphics.fill(x, y + height - 1, x + width, y + height, 0xFF15181D.toInt())

        val font = Minecraft.getInstance().font
        val textColor = if (active) 0xFFE6E9EF.toInt() else 0xFF8A8F98.toInt()
        val textY = y + (height - 8) / 2
        guiGraphics.text(font, label, x + 8, textY, textColor)

        val switchWidth = SWITCH_WIDTH
        val segmentWidth = switchWidth / 2
        val switchX = x + width - switchWidth - 8
        val switchY = y + (height - SWITCH_HEIGHT) / 2

        guiGraphics.fill(switchX, switchY, switchX + switchWidth, switchY + SWITCH_HEIGHT, 0xFF14171C.toInt())
        guiGraphics.fill(
            switchX + if (value) segmentWidth else 0,
            switchY,
            switchX + if (value) switchWidth else segmentWidth,
            switchY + SWITCH_HEIGHT,
            if (active) 0xFF1F5F3A.toInt() else 0xFF333333.toInt()
        )
        guiGraphics.fill(switchX, switchY, switchX + switchWidth, switchY + 1, 0xFF000000.toInt())

        val offText = "[i ]"
        val onText = "[ o]"
        val offX = switchX + (segmentWidth - font.width(offText)) / 2
        val onX = switchX + segmentWidth + (segmentWidth - font.width(onText)) / 2
        val offColor = if (!value && active) 0xFF55FF88.toInt() else 0xFF777D87.toInt()
        val onColor = if (value && active) 0xFF55FF88.toInt() else 0xFF777D87.toInt()

        guiGraphics.text(font, offText, offX, switchY + 3, offColor)
        guiGraphics.text(font, onText, onX, switchY + 3, onColor)
    }

    override fun onClick(event: MouseButtonEvent, doubleClick: Boolean) {
        val switchWidth = SWITCH_WIDTH
        val switchX = x + width - switchWidth - 8
        val inSwitch = event.x() >= switchX && event.x() <= switchX + switchWidth
        val newValue = if (inSwitch) {
            event.x() >= switchX + switchWidth / 2
        } else {
            !value
        }
        setValue(newValue)
        playDownSound(Minecraft.getInstance().getSoundManager())
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.isConfirmation()) {
            setValue(!value)
            playDownSound(Minecraft.getInstance().getSoundManager())
            return true
        }
        return super.keyPressed(event)
    }

    private fun setValue(newValue: Boolean) {
        if (value == newValue) {
            return
        }
        value = newValue
        updateMessage()
        onValueChange(value)
    }

    override fun updateWidgetNarration(output: NarrationElementOutput) {
        defaultButtonNarrationText(output)
    }

    companion object {
        private const val SWITCH_WIDTH = 52
        private const val SWITCH_HEIGHT = 14
    }
}
