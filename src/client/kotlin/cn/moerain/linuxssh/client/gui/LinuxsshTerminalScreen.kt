package cn.moerain.linuxssh.client.gui

import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.Session
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.PreeditEvent
import net.minecraft.network.chat.Component
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors

/**
 * Terminal screen for interactive SSH session
 */
class LinuxsshTerminalScreen(private val session: Session) : Screen(Component.translatable("linuxssh.terminal.title")) {
    private val columns = 80
    private val rows = 24
    private val terminalLines = Array(rows) { StringBuilder(" ".repeat(columns)) }
    private val terminalColors = Array(rows) { IntArray(columns) { 0xAAAAAA } }
    private val terminalBackgrounds = Array(rows) { IntArray(columns) { 0x000000 } }
    
    private var cursorX = 0
    private var cursorY = 0
    private var currentColor = 0xAAAAAA
    private var currentBackground = 0x000000
    private var isBold = false
    private var isReverse = false
    
    // 添加锁以确保线程安全
    private val terminalLock = Any()
    // Holds an escape sequence that was split across two network reads.
    private val pendingInput = StringBuilder()

    private var channel: ChannelShell? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private val readExecutor = Executors.newSingleThreadExecutor()
    private val writeExecutor = Executors.newSingleThreadExecutor()

    override fun init() {
        super.init()
        // Enable SDL text input so printable key presses reach charTyped().
        this.minecraft.textInputManager().startTextInput(this)
        this.minecraft.textInputManager().setTextInputArea(0, 0, this.width, this.height)
        if (channel == null) {
            try {
                channel = session.openChannel("shell") as ChannelShell
                channel?.setPtyType("vt100", columns, rows, 640, 480)
                inputStream = channel?.inputStream
                outputStream = channel?.outputStream
                channel?.connect()

                startReading()
                
                readExecutor.execute {
                    try {
                        Thread.sleep(500)
                        sendToSsh("\r\n")
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                this.onClose()
            }
        }
    }

    private fun startReading() {
        readExecutor.execute {
            val buffer = ByteArray(4096)
            try {
                while (channel?.isConnected == true) {
                    val read = inputStream?.read(buffer) ?: -1
                    if (read == -1) {
                        break
                    }
                    if (read > 0) {
                        synchronized(terminalLock) {
                            processInput(String(buffer, 0, read))
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun processInput(input: String) {
        if (input.isEmpty()) {
            return
        }
        val data = if (pendingInput.isEmpty()) input else pendingInput.toString() + input
        pendingInput.setLength(0)

        var i = 0
        while (i < data.length) {
            val char = data[i]
            if (char == '\u001B') {
                if (i + 1 >= data.length) {
                    pendingInput.append(data, i, data.length)
                    return
                }
                when (data[i + 1]) {
                    '[' -> {
                        val csiEnd = findCsiEnd(data, i + 2)
                        if (csiEnd == -1) {
                            pendingInput.append(data, i, data.length)
                            return
                        }
                        val params = data.substring(i + 2, csiEnd)
                        val finalChar = data[csiEnd]
                        if (finalChar == 'm') {
                            handleSgr(params)
                        } else {
                            handleCursor(params, finalChar)
                        }
                        i = csiEnd + 1
                    }
                    ']' -> {
                        // OSC sequence terminated by BEL or ST (ESC \).
                        var end = -1
                        var j = i + 2
                        while (j < data.length) {
                            if (data[j] == '\u0007') {
                                end = j
                                break
                            }
                            if (data[j] == '\u001B' && j + 1 < data.length && data[j + 1] == '\\') {
                                end = j + 1
                                break
                            }
                            j++
                        }
                        if (end == -1) {
                            pendingInput.append(data, i, data.length)
                            return
                        }
                        i = end + 1
                    }
                    else -> i += 2
                }
                continue
            }

            when (char) {
                '\r' -> cursorX = 0
                '\n' -> {
                    cursorY++
                    if (cursorY >= rows) {
                        scrollUp()
                        cursorY = rows - 1
                    }
                }
                '\b' -> {
                    cursorX = (cursorX - 1).coerceAtLeast(0)
                }
                '\u0007' -> { /* Bell */ }
                '\t' -> {
                    val spaces = 8 - (cursorX % 8)
                    repeat(spaces) {
                        if (cursorX < columns) {
                            terminalLines[cursorY].setCharAt(cursorX, ' ')
                            terminalColors[cursorY][cursorX] = effectiveForeground()
                            terminalBackgrounds[cursorY][cursorX] = effectiveBackground()
                            cursorX++
                        }
                    }
                }
                else -> {
                    if (char.code in 32..126 || char.code >= 160) {
                        if (cursorX < columns && cursorY < rows) {
                            terminalLines[cursorY].setCharAt(cursorX, char)
                            terminalColors[cursorY][cursorX] = effectiveForeground()
                            terminalBackgrounds[cursorY][cursorX] = effectiveBackground()
                            cursorX++
                            if (cursorX >= columns) {
                                cursorX = 0
                                cursorY++
                                if (cursorY >= rows) {
                                    scrollUp()
                                    cursorY = rows - 1
                                }
                            }
                        }
                    }
                }
            }
            i++
        }
    }

    private fun findCsiEnd(data: String, start: Int): Int {
        for (idx in start until data.length) {
            val code = data[idx].code
            // CSI final byte is in the range 0x40..0x7E ('m', 'H', 'J', 'K', ...).
            if (code in 0x40..0x7E) return idx
        }
        return -1
    }

    private fun handleSgr(params: String) {
        val codes = if (params.isEmpty()) listOf("0") else params.split(';')
        var index = 0
        while (index < codes.size) {
            val code = codes[index].toIntOrNull() ?: 0
            when (code) {
                0 -> {
                    currentColor = DEFAULT_FOREGROUND
                    currentBackground = DEFAULT_BACKGROUND
                    isBold = false
                    isReverse = false
                }
                1 -> isBold = true
                7 -> isReverse = true
                22 -> isBold = false
                27 -> isReverse = false
                39 -> currentColor = DEFAULT_FOREGROUND
                49 -> currentBackground = DEFAULT_BACKGROUND
                in 30..37 -> currentColor = ANSI_COLORS[code - 30]
                in 90..97 -> currentColor = ANSI_COLORS[8 + code - 90]
                in 40..47 -> currentBackground = ANSI_COLORS[code - 40]
                in 100..107 -> currentBackground = ANSI_COLORS[8 + code - 100]
                38, 48 -> {
                    val targetForeground = code == 38
                    when (codes.getOrNull(index + 1)?.toIntOrNull()) {
                        5 -> {
                            val n = codes.getOrNull(index + 2)?.toIntOrNull()
                            if (n != null) {
                                val color = color256(n)
                                if (targetForeground) currentColor = color else currentBackground = color
                            }
                            index += 2
                        }
                        2 -> {
                            val r = codes.getOrNull(index + 2)?.toIntOrNull() ?: 0
                            val g = codes.getOrNull(index + 3)?.toIntOrNull() ?: 0
                            val b = codes.getOrNull(index + 4)?.toIntOrNull() ?: 0
                            val color = ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
                            if (targetForeground) currentColor = color else currentBackground = color
                            index += 4
                        }
                    }
                }
            }
            index++
        }
    }

    private fun color256(n: Int): Int {
        if (n in 0..15) {
            return ANSI_COLORS[n]
        }
        if (n in 16..231) {
            val value = n - 16
            val r = value / 36
            val g = (value % 36) / 6
            val b = value % 6
            return (cubeLevel(r) shl 16) or (cubeLevel(g) shl 8) or cubeLevel(b)
        }
        if (n in 232..255) {
            val level = 8 + (n - 232) * 10
            return (level shl 16) or (level shl 8) or level
        }
        return DEFAULT_FOREGROUND
    }

    private fun cubeLevel(index: Int): Int = if (index == 0) 0 else 55 + index * 40

    private fun effectiveForeground(): Int {
        val base = if (isReverse) currentBackground else currentColor
        return if (isBold && !isReverse) brighten(base) else base
    }

    private fun effectiveBackground(): Int {
        return if (isReverse) currentColor else currentBackground
    }

    private fun brighten(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (Math.min(r + 0x55, 0xFF) shl 16) or (Math.min(g + 0x55, 0xFF) shl 8) or Math.min(b + 0x55, 0xFF)
    }

    private fun handleCursor(params: String, command: Char) {
        when (command) {
            'H', 'f' -> {
                val parts = params.split(';')
                cursorY = (parts.getOrNull(0)?.toIntOrNull()?.minus(1) ?: 0).coerceIn(0, rows - 1)
                cursorX = (parts.getOrNull(1)?.toIntOrNull()?.minus(1) ?: 0).coerceIn(0, columns - 1)
            }
            'A' -> cursorY = (cursorY - (params.toIntOrNull() ?: 1)).coerceAtLeast(0)
            'B' -> cursorY = (cursorY + (params.toIntOrNull() ?: 1)).coerceAtMost(rows - 1)
            'C' -> cursorX = (cursorX + (params.toIntOrNull() ?: 1)).coerceAtMost(columns - 1)
            'D' -> cursorX = (cursorX - (params.toIntOrNull() ?: 1)).coerceAtLeast(0)
            'K' -> {
                val mode = params.toIntOrNull() ?: 0
                when (mode) {
                    0 -> {
                        for (x in cursorX until columns) {
                            terminalLines[cursorY].setCharAt(x, ' ')
                            terminalColors[cursorY][x] = 0xAAAAAA
                            terminalBackgrounds[cursorY][x] = 0x000000
                        }
                    }
                    1 -> {
                        for (x in 0..cursorX.coerceAtMost(columns - 1)) {
                            terminalLines[cursorY].setCharAt(x, ' ')
                            terminalColors[cursorY][x] = 0xAAAAAA
                            terminalBackgrounds[cursorY][x] = 0x000000
                        }
                    }
                    2 -> {
                        terminalLines[cursorY].setLength(0)
                        terminalLines[cursorY].append(" ".repeat(columns))
                        for (x in 0 until columns) {
                            terminalColors[cursorY][x] = 0xAAAAAA
                            terminalBackgrounds[cursorY][x] = 0x000000
                        }
                    }
                }
            }
            'J' -> {
                val mode = params.toIntOrNull() ?: 0
                when (mode) {
                    0 -> {
                        for (x in cursorX until columns) {
                            terminalLines[cursorY].setCharAt(x, ' ')
                            terminalColors[cursorY][x] = 0xAAAAAA
                            terminalBackgrounds[cursorY][x] = 0x000000
                        }
                        for (y in cursorY + 1 until rows) {
                            terminalLines[y].setLength(0)
                            terminalLines[y].append(" ".repeat(columns))
                            for (x in 0 until columns) {
                                terminalColors[y][x] = 0xAAAAAA
                                terminalBackgrounds[y][x] = 0x000000
                            }
                        }
                    }
                    1 -> {
                        for (y in 0 until cursorY) {
                            terminalLines[y].setLength(0)
                            terminalLines[y].append(" ".repeat(columns))
                            for (x in 0 until columns) {
                                terminalColors[y][x] = 0xAAAAAA
                                terminalBackgrounds[y][x] = 0x000000
                            }
                        }
                        for (x in 0..cursorX.coerceAtMost(columns - 1)) {
                            terminalLines[cursorY].setCharAt(x, ' ')
                            terminalColors[cursorY][x] = 0xAAAAAA
                            terminalBackgrounds[cursorY][x] = 0x000000
                        }
                    }
                    2, 3 -> {
                        for (y in 0 until rows) {
                            terminalLines[y].setLength(0)
                            terminalLines[y].append(" ".repeat(columns))
                            for (x in 0 until columns) {
                                terminalColors[y][x] = 0xAAAAAA
                                terminalBackgrounds[y][x] = 0x000000
                            }
                        }
                        cursorX = 0
                        cursorY = 0
                    }
                }
            }
        }
    }

    private fun scrollUp() {
        for (y in 0 until rows - 1) {
            terminalLines[y].setLength(0)
            terminalLines[y].append(terminalLines[y + 1])
            System.arraycopy(terminalColors[y + 1], 0, terminalColors[y], 0, columns)
            System.arraycopy(terminalBackgrounds[y + 1], 0, terminalBackgrounds[y], 0, columns)
        }
        terminalLines[rows - 1].setLength(0)
        terminalLines[rows - 1].append(" ".repeat(columns))
        for (x in 0 until columns) {
            terminalColors[rows - 1][x] = 0xAAAAAA
            terminalBackgrounds[rows - 1][x] = 0x000000
        }
    }

    // 使用正确的渲染方法 render 而不是 extractRenderState
    override fun extractRenderState(guiGraphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        super.extractRenderState(guiGraphics, mouseX, mouseY, partialTick)
        handleTerminalRender(guiGraphics, mouseX, mouseY, partialTick)
    }

    override fun shouldCloseOnEsc(): Boolean = true

    override fun removed() {
        this.minecraft.textInputManager().stopTextInput(this)
        try {
            channel?.disconnect()
            readExecutor.shutdownNow()
            writeExecutor.shutdownNow()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        super.removed()
    }

    override fun onClose() {
        super.onClose()
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        this.minecraft.framerateLimitTracker.onInputReceived()

        if (event.hasControlDown()) {
            when (event.input()) {
                InputConstants.KEY_V -> {
                    val content = this.minecraft.keyboardHandler.clipboard
                    if (content.isNotEmpty()) {
                        sendToSsh(content)
                    }
                    return true
                }
                InputConstants.KEY_C -> {
                    sendToSsh("\u0003")
                    return true
                }
                InputConstants.KEY_D -> {
                    sendToSsh("\u0004")
                    return true
                }
                InputConstants.KEY_Z -> {
                    sendToSsh("\u001A")
                    return true
                }
            }
        }

        if (handleTerminalKeyPressed(event)) return true
        if (event.input() == InputConstants.KEY_F3) return true

        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        this.minecraft.framerateLimitTracker.onInputReceived()
        // Control shortcuts are handled in keyPressed; don't also send the raw
        // control codepoint as text.
        if (this.minecraft.hasControlDown()) {
            return true
        }
        val codepoint = event.codepoint()

        // Printable characters only; control keys are handled by keyPressed().
        if (codepoint >= 32 && codepoint != 127) {
            handleTerminalCharTyped(codepoint)
            return true
        }
        return super.charTyped(event)
    }

    override fun preeditUpdated(event: PreeditEvent?): Boolean {
        return super.preeditUpdated(event)
    }

    private fun handleTerminalRender(guiGraphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        val titleBarHeight = 15
        val padding = 10

        // Default Minecraft font advances about 6px per character. Shrink the
        // cell size further only when the GUI is too small for the window.
        val maxCellWidth = ((this.width - 20 - padding * 2) / columns).coerceAtLeast(3)
        val maxCellHeight = ((this.height - 20 - padding - titleBarHeight - 5) / rows).coerceAtLeast(6)
        val charWidth = minOf(BASE_CELL_WIDTH, maxCellWidth)
        val charHeight = minOf(BASE_CELL_HEIGHT, maxCellHeight)

        val windowWidth = columns * charWidth + padding * 2
        val windowHeight = rows * charHeight + padding + titleBarHeight + 5

        val x1 = (this.width - windowWidth) / 2
        val x2 = x1 + windowWidth
        val y1 = (this.height - windowHeight) / 2
        val y2 = y1 + windowHeight

        // 绘制背景遮罩
        guiGraphics.fill(0, 0, this.width, this.height, 0x80000000.toInt())
        
        // 绘制终端窗口背景
        guiGraphics.fill(x1, y1, x2, y2, 0xFF121212.toInt())
        
        // 绘制边框
        guiGraphics.fill(x1 - 1, y1 - 1, x2 + 1, y1, 0xFF707070.toInt())
        guiGraphics.fill(x1 - 1, y2, x2 + 1, y2 + 1, 0xFF707070.toInt())
        guiGraphics.fill(x1 - 1, y1, x1, y2, 0xFF707070.toInt())
        guiGraphics.fill(x2, y1, x2 + 1, y2, 0xFF707070.toInt())
        
        // 绘制标题栏
        guiGraphics.fill(x1, y1, x2, y1 + titleBarHeight, 0xFF353535.toInt())

        val startX = x1 + padding
        val startY = y1 + titleBarHeight + 5

        synchronized(terminalLock) {
            // 绘制标题
            guiGraphics.text(this.minecraft.font, "SSH Terminal: ${session.host}", x1 + 5, y1 + 3, 0xFFFFFFFF.toInt())
            guiGraphics.text(this.minecraft.font, "X", x2 - 12, y1 + 3, 0xFFFF5555.toInt())

            // 绘制终端内容
            for (y in 0 until rows) {
                val line = terminalLines[y].toString()
                val backgrounds = terminalBackgrounds[y]
                val colors = terminalColors[y]

                // 绘制背景
                var startX_bg = 0
                while (startX_bg < columns) {
                    val currentBg = backgrounds[startX_bg]
                    var endX_bg = startX_bg + 1
                    while (endX_bg < columns && backgrounds[endX_bg] == currentBg) {
                        endX_bg++
                    }

                    val px1 = startX + startX_bg * charWidth
                    val py1 = startY + y * charHeight
                    val px2 = startX + endX_bg * charWidth
                    val py2 = py1 + charHeight

                    guiGraphics.fill(px1, py1, px2, py2, 0xFF000000.toInt() or currentBg)
                    startX_bg = endX_bg
                }

                // 绘制文本：逐字符定位，保证等宽对齐
                for (x in 0 until columns) {
                    val currentChar = line[x]
                    if (currentChar == ' ') {
                        continue
                    }

                    val px = startX + x * charWidth
                    val py = startY + y * charHeight
                    guiGraphics.text(
                        this.minecraft.font,
                        currentChar.toString(),
                        px,
                        py,
                        0xFF000000.toInt() or colors[x]
                    )
                }
            }

            // 绘制光标
            if ((System.currentTimeMillis() / 500) % 2 == 0L) {
                val cursorColor = -2004318209 // 半透明白色
                guiGraphics.fill(
                    startX + cursorX * charWidth,
                    startY + cursorY * charHeight,
                    startX + (cursorX + 1) * charWidth,
                    startY + (cursorY + 1) * charHeight,
                    cursorColor
                )
            }
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mouseX = event.x()
        val mouseY = event.y()

        val titleBarHeight = 15
        val padding = 10

        val maxCellWidth = ((this.width - 20 - padding * 2) / columns).coerceAtLeast(3)
        val maxCellHeight = ((this.height - 20 - padding - titleBarHeight - 5) / rows).coerceAtLeast(6)
        val charWidth = minOf(BASE_CELL_WIDTH, maxCellWidth)
        val charHeight = minOf(BASE_CELL_HEIGHT, maxCellHeight)

        val windowWidth = columns * charWidth + padding * 2
        val windowHeight = rows * charHeight + padding + titleBarHeight + 5

        val x1 = (this.width - windowWidth) / 2
        val x2 = x1 + windowWidth
        val y1 = (this.height - windowHeight) / 2
        val y2 = y1 + windowHeight

        if (mouseX < x1 || mouseX > x2 || mouseY < y1 || mouseY > y2) {
            this.onClose()
            return true
        }

        if (mouseX >= x2 - 15 && mouseX <= x2 && mouseY >= y1 && mouseY <= y1 + 15) {
            this.onClose()
            return true
        }

        return super.mouseClicked(event, doubleClick)
    }

    private fun handleTerminalKeyPressed(event: KeyEvent): Boolean {
        when (event.input()) {
            InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> sendToSsh("\r")
            InputConstants.KEY_BACKSPACE -> sendToSsh("\b")
            InputConstants.KEY_TAB -> sendToSsh("\t")
            InputConstants.KEY_ESCAPE -> {
                this.onClose()
                return true
            }
            InputConstants.KEY_UP -> sendToSsh("\u001B[A")
            InputConstants.KEY_DOWN -> sendToSsh("\u001B[B")
            InputConstants.KEY_RIGHT -> sendToSsh("\u001B[C")
            InputConstants.KEY_LEFT -> sendToSsh("\u001B[D")
            else -> return false
        }
        return true
    }

    private fun handleTerminalCharTyped(codePoint: Int) {
        sendToSsh(String(Character.toChars(codePoint)))
    }

    private fun sendToSsh(data: String) {
        writeExecutor.execute {
            try {
                outputStream?.write(data.toByteArray())
                outputStream?.flush()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    override fun isPauseScreen(): Boolean = false

    override fun isInGameUi(): Boolean = true

    private companion object {
        private const val DEFAULT_FOREGROUND = 0xAAAAAA
        private const val DEFAULT_BACKGROUND = 0x000000
        private const val BASE_CELL_WIDTH = 6
        private const val BASE_CELL_HEIGHT = 9

        private val ANSI_COLORS = intArrayOf(
            0x000000, 0xAA0000, 0x00AA00, 0xAA5500,
            0x0000AA, 0xAA00AA, 0x00AAAA, 0xAAAAAA,
            0x555555, 0xFF5555, 0x55FF55, 0xFFFF55,
            0x5555FF, 0xFF55FF, 0x55FFFF, 0xFFFFFF
        )
    }
}
