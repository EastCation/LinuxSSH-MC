package cn.moerain.linuxssh.client.gui

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component

/**
 * Grafana-like dashboard for the currently connected SSH host.
 *
 * Data is sampled asynchronously every two seconds. Uptime, CPU, memory,
 * storage and network are rendered as line/area charts; the process table is
 * rendered as a list.
 */
class LinuxsshHostStatusScreen(private val session: Session) :
    Screen(Component.translatable("linuxssh.status.title")) {

    private val sampler = HostStatusSampler(session)

    private var networkUpRect: Rect? = null
    private var networkDownRect: Rect? = null

    override fun init() {
        super.init()
        sampler.start()
    }

    override fun removed() {
        sampler.stop()
        super.removed()
    }

    override fun onClose() {
        sampler.stop()
        super.onClose()
    }

    override fun isPauseScreen(): Boolean = false

    override fun isInGameUi(): Boolean = true

    override fun shouldCloseOnEsc(): Boolean = true

    override fun extractRenderState(
        guiGraphics: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float
    ) {
        super.extractRenderState(guiGraphics, mouseX, mouseY, partialTick)

        val rect = windowRect()
        drawWindow(guiGraphics, rect, mouseX, mouseY)

        val snapshot = sampler.current()
        val contentX = rect.x1 + 10
        val contentY = rect.y1 + TITLE_HEIGHT + 8
        val contentW = rect.x2 - rect.x1 - 20
        val contentH = rect.y2 - rect.y1 - TITLE_HEIGHT - 30

        val large = contentW >= 440 && contentH >= 230
        if (large) {
            drawLargeDashboard(guiGraphics, contentX, contentY, contentW, contentH, snapshot)
        } else {
            drawCompactDashboard(guiGraphics, contentX, contentY, contentW, contentH, snapshot)
        }

        drawFooter(guiGraphics, rect, snapshot)
    }

    private fun drawLargeDashboard(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        snapshot: HostStatusSnapshot
    ) {
        val gap = 8
        val infoH = 108
        val rowH = ((h - infoH - gap * 2) / 2).coerceAtLeast(40)
        val colW = (w - gap * 2) / 3

        drawHostInfo(g, x, y, w, infoH, snapshot)

        val chartsY = y + infoH + gap
        drawCpu(g, x, chartsY, colW, rowH, snapshot)
        drawMemory(g, x + colW + gap, chartsY, colW, rowH, snapshot)
        drawNetwork(g, x + 2 * (colW + gap), chartsY, w - 2 * (colW + gap), rowH, snapshot)

        val secondRowY = chartsY + rowH + gap
        drawStorage(g, x, secondRowY, colW, rowH, snapshot.disks)
        drawProcesses(g, x + colW + gap, secondRowY, w - colW - gap, rowH, snapshot.processes)
    }

    private fun drawHostInfo(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        snapshot: HostStatusSnapshot
    ) {
        g.fill(x, y, x + w, y + h, PANEL_BACKGROUND)
        g.fill(x, y, x + w, y + 1, PANEL_BORDER)
        g.fill(x, y + h - 1, x + w, y + h, 0xFF11141A.toInt())

        g.text(font, tr("linuxssh.status.system"), x + 6, y + 4, TEXT_MUTED)

        var rowY = y + 16
        g.text(
            font,
            fitText(
                tr("linuxssh.status.running", formatUptimeCompact(snapshot.uptimeSeconds)),
                w - 12
            ),
            x + 6,
            rowY,
            TEXT_PRIMARY
        )
        rowY += 10

        val threads = snapshot.hostInfo?.threads ?: 0
        drawLoadRow(g, x + 6, rowY, w - 12, "1", snapshot.load1, threads)
        rowY += 10
        drawLoadRow(g, x + 6, rowY, w - 12, "5", snapshot.load5, threads)
        rowY += 10
        drawLoadRow(g, x + 6, rowY, w - 12, "15", snapshot.load15, threads)
        rowY += 10

        val info = snapshot.hostInfo
        if (info == null) {
            g.text(font, tr("linuxssh.status.collecting"), x + 6, rowY, TEXT_MUTED)
            return
        }

        g.text(
            font,
            fitText(tr("linuxssh.status.server") + info.host, w - 12),
            x + 6,
            rowY,
            TEXT_PRIMARY
        )
        rowY += 10
        g.text(
            font,
            fitText(tr("linuxssh.status.kernel") + info.kernel, w - 12),
            x + 6,
            rowY,
            TEXT_PRIMARY
        )
        rowY += 10
        g.text(
            font,
            fitText(tr("linuxssh.status.processor") + formatProcessor(info), w - 12),
            x + 6,
            rowY,
            TEXT_PRIMARY
        )
        rowY += 10
        g.text(
            font,
            fitText(tr("linuxssh.status.other") + formatFeatures(info), w - 12),
            x + 6,
            rowY,
            TEXT_PRIMARY
        )
    }

    private fun drawLoadRow(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        label: String,
        load: Float,
        threads: Int
    ) {
        val valueText = String.format(Locale.ROOT, "%.2f", load)
        val valueWidth = font.width(valueText)
        g.text(font, label, x, y, TEXT_MUTED)
        g.text(font, valueText, x + w - valueWidth, y, TEXT_MUTED)

        val barX1 = x + 18
        val barX2 = (x + w - valueWidth - 6).coerceAtLeast(barX1 + 1)
        val barY = y + 2
        val barWidth = (barX2 - barX1).coerceAtLeast(1)
        g.fill(barX1, barY, barX2, barY + BAR_HEIGHT, 0xFF232833.toInt())
        val ratio = if (threads > 0) {
            (load / threads.toFloat()).coerceIn(0f, 1f)
        } else {
            load.coerceIn(0f, 1f)
        }
        val filledWidth = (barWidth * ratio).toInt()
        if (filledWidth > 0) {
            val color = when {
                ratio >= 0.9f -> 0xFFFF5555.toInt()
                ratio >= 0.75f -> 0xFFFFB74D.toInt()
                else -> 0xFF55FF88.toInt()
            }
            g.fill(barX1, barY, barX1 + filledWidth, barY + BAR_HEIGHT, color)
        }
    }

    private fun formatProcessor(info: HostInfo): String {
        val threads = if (info.threads > 0) info.threads else info.cores
        val cores = if (info.cores > 0) info.cores else threads
        val base = if (cores > 0 && threads > 0) {
            "${info.cpu} ${cores}C${threads}T"
        } else {
            info.cpu
        }
        val freq = if (info.mhz > 0) {
            "@${String.format(Locale.ROOT, "%.1f", info.mhz / 1000.0)} GHz"
        } else {
            ""
        }
        val chipset = if (info.chipset.isNotBlank()) " [${info.chipset}]" else ""
        return "$base$freq$chipset"
    }

    private fun formatFeatures(info: HostInfo): String {
        fun mark(value: Boolean): String = if (value) "[√]" else "[x]"
        return "USB${mark(info.usb)} WLAN${mark(info.wlan)} DVD${mark(info.dvd)} Cam${mark(info.cam)}"
    }

    private fun drawCompactDashboard(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        snapshot: HostStatusSnapshot
    ) {
        val gap = 6
        val leftW = (w * 0.62f).toInt().coerceAtLeast(180)
        val rightW = (w - leftW - gap).coerceAtLeast(90)
        val chartH = ((h - gap * 4) / 5).coerceAtLeast(12)

        drawUptime(g, x, y, leftW, chartH, snapshot)
        drawCpu(g, x, y + (chartH + gap), leftW, chartH, snapshot)
        drawMemory(g, x, y + 2 * (chartH + gap), leftW, chartH, snapshot)
        drawStorage(g, x, y + 3 * (chartH + gap), leftW, chartH, snapshot.disks)
        drawNetwork(g, x, y + 4 * (chartH + gap), leftW, chartH, snapshot)

        drawProcesses(g, x + leftW + gap, y, rightW, h, snapshot.processes)
    }

    private fun drawUptime(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        snapshot: HostStatusSnapshot
    ) {
        drawChart(
            g, x, y, w, h,
            tr("linuxssh.status.uptime"),
            formatUptime(snapshot.uptimeSeconds),
            listOf(Series(snapshot.uptimeHistory, 0xFF4FC3F7.toInt(), 0x554FC3F7)),
            null
        )
    }

    private fun drawCpu(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        snapshot: HostStatusSnapshot
    ) {
        drawChart(
            g, x, y, w, h,
            tr("linuxssh.status.cpu"),
            formatPercent(snapshot.cpuPercent),
            listOf(Series(snapshot.cpuHistory, 0xFF55FF88.toInt(), 0x5555FF88)),
            100f
        )
    }

    private fun drawMemory(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        snapshot: HostStatusSnapshot
    ) {
        drawChart(
            g, x, y, w, h,
            tr("linuxssh.status.memory"),
            formatUsage(snapshot.memUsedBytes, snapshot.memTotalBytes),
            listOf(Series(snapshot.memHistory, 0xFFFFB74D.toInt(), 0x55FFB74D)),
            100f
        )
    }

    private fun drawStorage(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        disks: List<DiskRow>
    ) {
        g.fill(x, y, x + w, y + h, PANEL_BACKGROUND)
        g.fill(x, y, x + w, y + 1, PANEL_BORDER)
        g.fill(x, y + h - 1, x + w, y + h, 0xFF11141A.toInt())

        val compact = h < 48
        g.text(font, tr("linuxssh.status.storage"), x + 6, y + if (compact) 1 else 5, TEXT_MUTED)

        if (disks.isEmpty()) {
            g.text(font, tr("linuxssh.status.collecting"), x + 6, y + if (compact) 11 else 20, TEXT_MUTED)
            return
        }

        val bottom = y + h - if (compact) 1 else 4
        var rowY = y + if (compact) 11 else 20
        val entryHeight = if (compact) 9 else ENTRY_HEIGHT
        for (disk in disks) {
            if (rowY + entryHeight > bottom) {
                break
            }

            val sizeText = "${formatDiskSize(disk.usedKb)}/${formatDiskSize(disk.totalKb)}"
            val nameWidth = (w - 12 - font.width(sizeText) - 6).coerceAtLeast(20)
            g.text(font, fitText(disk.device, nameWidth), x + 6, rowY, TEXT_PRIMARY)
            g.text(font, sizeText, x + w - 6 - font.width(sizeText), rowY, TEXT_MUTED)

            if (!compact) {
                val ratio = if (disk.totalKb > 0L) {
                    (disk.usedKb.toDouble() / disk.totalKb.toDouble()).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                val barX1 = x + 6
                val barX2 = (x + w - 6).coerceAtLeast(barX1 + 1)
                val barY = rowY + 10
                val barWidth = (barX2 - barX1).coerceAtLeast(1)
                g.fill(barX1, barY, barX2, barY + BAR_HEIGHT, 0xFF232833.toInt())
                val filledWidth = (barWidth * ratio).toInt()
                if (filledWidth > 0) {
                    val color = when {
                        ratio >= 0.9 -> 0xFFFF5555.toInt()
                        ratio >= 0.75 -> 0xFFFFB74D.toInt()
                        else -> 0xFFBA68C8.toInt()
                    }
                    g.fill(barX1, barY, barX1 + filledWidth, barY + BAR_HEIGHT, color)
                }
            }

            rowY += entryHeight
        }
    }

    private fun drawNetwork(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        snapshot: HostStatusSnapshot
    ) {
        val available = snapshot.networkAvailable
        val up = "\u2191"
        val down = "\u2193"
        val maxIfaceWidth = (max(8, w / 2) - font.width(up) - font.width(down) - 12)
            .coerceAtLeast(12)
        val ifaceText = fitText(snapshot.interfaceName.ifBlank { "?" }, maxIfaceWidth)
        val selector = "$up $ifaceText $down"

        drawChart(
            g, x, y, w, h,
            tr("linuxssh.status.network"),
            selector,
            if (available) {
                listOf(
                    Series(snapshot.rxHistory, 0xFF35C46A.toInt(), 0x5535C46A),
                    Series(snapshot.txHistory, 0xFF4C9AFF.toInt(), 0x554C9AFF)
                )
            } else {
                emptyList()
            },
            null,
            if (available) null else if (snapshot.updatedAtMs == 0L) null else "n/a (restricted)"
        )

        // Remember where the arrows were drawn so they can be clicked.
        val headerY = if (h < 40) y + 2 else y + 5
        val valueText = fitText(selector, max(8, w / 2))
        val valueX = x + w - 6 - font.width(valueText)
        networkUpRect = Rect(valueX - 2, headerY - 2, valueX + font.width(up) + 2, headerY + 11)
        networkDownRect = Rect(
            valueX + font.width(valueText) - font.width(down) - 2,
            headerY - 2,
            valueX + font.width(valueText) + 2,
            headerY + 11
        )
    }

    private fun drawChart(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        title: String,
        value: String,
        series: List<Series>,
        maxValue: Float?,
        emptyMessage: String? = null
    ) {
        g.fill(x, y, x + w, y + h, PANEL_BACKGROUND)
        g.fill(x, y, x + w, y + 1, PANEL_BORDER)
        g.fill(x, y + h - 1, x + w, y + h, 0xFF11141A.toInt())

        val compact = h < 40
        val headerY = if (compact) y + 2 else y + 5
        val valueText = fitText(value, max(8, w / 2))
        val titleWidth = (w - 12 - font.width(valueText) - 8).coerceAtLeast(20)
        g.text(font, fitText(title, titleWidth), x + 6, headerY, TEXT_MUTED)
        g.text(font, valueText, x + w - 6 - font.width(valueText), headerY, TEXT_PRIMARY)

        val chartX1 = x + 6
        val chartY1 = if (compact) y + 12 else y + 20
        val chartX2 = x + w - 6
        val chartY2 = y + h - if (compact) 4 else 6
        if (chartX2 - chartX1 < 12 || chartY2 - chartY1 < 8) {
            return
        }

        for (i in 1..3) {
            val gy = chartY1 + (chartY2 - chartY1) * i / 4
            g.fill(chartX1, gy, chartX2, gy + 1, 0xFF232833.toInt())
        }

        val hasData = series.any { it.values.size >= 2 }
        if (!hasData) {
            g.text(
                font,
                emptyMessage ?: tr("linuxssh.status.collecting"),
                chartX1 + 4,
                chartY1 + 4,
                TEXT_MUTED
            )
            return
        }

        val computedMax = maxValue ?: series
            .flatMap { it.values }
            .maxOrNull()
            ?.coerceAtLeast(1f) ?: 1f
        val safeMax = computedMax.coerceAtLeast(0.0001f)

        for (item in series) {
            drawSeries(g, item, chartX1, chartY1, chartX2, chartY2, safeMax)
        }
    }

    private fun drawSeries(
        g: GuiGraphicsExtractor,
        series: Series,
        chartX1: Int,
        chartY1: Int,
        chartX2: Int,
        chartY2: Int,
        maxValue: Float
    ) {
        val values = series.values
        if (values.size < 2) {
            return
        }

        val width = (chartX2 - chartX1 - 1).coerceAtLeast(1)
        val height = (chartY2 - chartY1).coerceAtLeast(1)
        for (px in chartX1 until chartX2) {
            val t = (px - chartX1).toFloat() / width
            val indexF = t * (values.size - 1)
            val index0 = indexF.toInt().coerceIn(0, values.size - 1)
            val index1 = (index0 + 1).coerceAtMost(values.size - 1)
            val fraction = indexF - index0
            val value = values[index0] * (1f - fraction) + values[index1] * fraction
            val normalized = (value / maxValue).coerceIn(0f, 1f)
            val py = (chartY2 - normalized * height).toInt().coerceIn(chartY1, chartY2 - 1)

            g.fill(px, py, px + 1, chartY2, series.areaColor)
            g.fill(px, py, px + 1, py + 1, series.lineColor)
        }
    }

    private fun drawProcesses(
        g: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        processes: List<ProcRow>
    ) {
        g.fill(x, y, x + w, y + h, PANEL_BACKGROUND)
        g.fill(x, y, x + w, y + 1, PANEL_BORDER)
        g.fill(x, y + h - 1, x + w, y + h, 0xFF11141A.toInt())

        g.text(font, tr("linuxssh.status.processes"), x + 6, y + 5, TEXT_MUTED)

        val headerY = y + 20
        val showMetrics = w >= 190
        g.text(font, tr("linuxssh.status.pid"), x + 6, headerY, TEXT_MUTED)
        g.text(font, tr("linuxssh.status.name"), x + 46, headerY, TEXT_MUTED)
        if (showMetrics) {
            g.text(font, tr("linuxssh.status.cpu_short"), x + w - 78, headerY, TEXT_MUTED)
            g.text(font, tr("linuxssh.status.mem_short"), x + w - 36, headerY, TEXT_MUTED)
        }

        if (processes.isEmpty()) {
            g.text(font, tr("linuxssh.status.collecting"), x + 6, headerY + 12, TEXT_MUTED)
            return
        }

        val rowStart = headerY + 12
        val maxRows = ((y + h - 4 - rowStart) / 9).coerceAtLeast(0)
        val nameWidth = if (showMetrics) w - 112 else w - 54
        processes.take(maxRows).forEachIndexed { index, process ->
            val rowY = rowStart + index * 9
            g.text(font, process.pid, x + 6, rowY, 0xFF9EA7B8.toInt())
            g.text(font, fitText(process.name, nameWidth), x + 46, rowY, TEXT_PRIMARY)
            if (showMetrics) {
                g.text(font, process.cpu, x + w - 78, rowY, 0xFF80CBC4.toInt())
                g.text(font, process.mem, x + w - 36, rowY, 0xFFFFCC80.toInt())
            }
        }
    }

    private fun drawWindow(g: GuiGraphicsExtractor, rect: Rect, mouseX: Int, mouseY: Int) {
        g.fill(0, 0, width, height, 0x80000000.toInt())
        g.fill(rect.x1, rect.y1, rect.x2, rect.y2, WINDOW_BACKGROUND)
        g.fill(rect.x1 - 1, rect.y1 - 1, rect.x2 + 1, rect.y1, WINDOW_BORDER)
        g.fill(rect.x1 - 1, rect.y2, rect.x2 + 1, rect.y2 + 1, WINDOW_BORDER)
        g.fill(rect.x1 - 1, rect.y1, rect.x1, rect.y2, WINDOW_BORDER)
        g.fill(rect.x2, rect.y1, rect.x2 + 1, rect.y2, WINDOW_BORDER)
        g.fill(rect.x1, rect.y1, rect.x2, rect.y1 + TITLE_HEIGHT, 0xFF1E222B.toInt())

        val title = "${tr("linuxssh.status.title")}: ${session.userName}@${session.host}:${session.port}"
        g.text(font, fitText(title, rect.x2 - rect.x1 - 30), rect.x1 + 6, rect.y1 + 4, TEXT_PRIMARY)

        val closeHovered = mouseX >= rect.x2 - 18 && mouseX <= rect.x2 && mouseY >= rect.y1 && mouseY <= rect.y1 + TITLE_HEIGHT
        g.text(font, "X", rect.x2 - 12, rect.y1 + 4, if (closeHovered) 0xFFFF8888.toInt() else 0xFFFF5555.toInt())
    }

    private fun drawFooter(g: GuiGraphicsExtractor, rect: Rect, snapshot: HostStatusSnapshot) {
        val footerY = rect.y2 - 12
        val text = when {
            snapshot.error != null -> "Offline: ${snapshot.error}"
            snapshot.updatedAtMs == 0L -> tr("linuxssh.status.collecting")
            else -> {
                val age = ((System.currentTimeMillis() - snapshot.updatedAtMs) / 1000L).coerceAtLeast(0L)
                "Live | updated ${age}s ago"
            }
        }
        g.text(font, fitText(text, rect.x2 - rect.x1 - 12), rect.x1 + 6, footerY, TEXT_MUTED)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val rect = windowRect()
        val mouseX = event.x()
        val mouseY = event.y()

        if (mouseX < rect.x1 || mouseX > rect.x2 || mouseY < rect.y1 || mouseY > rect.y2) {
            this.onClose()
            return true
        }

        if (mouseX >= rect.x2 - 18 && mouseY <= rect.y1 + TITLE_HEIGHT) {
            this.onClose()
            return true
        }

        val upRect = networkUpRect
        if (upRect != null &&
            mouseX >= upRect.x1 && mouseX <= upRect.x2 &&
            mouseY >= upRect.y1 && mouseY <= upRect.y2
        ) {
            sampler.cycleInterface(-1)
            return true
        }

        val downRect = networkDownRect
        if (downRect != null &&
            mouseX >= downRect.x1 && mouseX <= downRect.x2 &&
            mouseY >= downRect.y1 && mouseY <= downRect.y2
        ) {
            sampler.cycleInterface(1)
            return true
        }

        return super.mouseClicked(event, doubleClick)
    }

    private fun windowRect(): Rect {
        val windowWidth = min(this.width - 24, 760).coerceAtLeast(280)
        val windowHeight = min(this.height - 24, 440).coerceAtLeast(180)
        val x1 = (this.width - windowWidth) / 2
        val y1 = (this.height - windowHeight) / 2
        return Rect(x1, y1, x1 + windowWidth, y1 + windowHeight)
    }

    private fun tr(key: String): String = Component.translatable(key).string

    private fun tr(key: String, vararg args: Any): String = Component.translatable(key, *args).string

    private fun fitText(text: String, maxWidth: Int): String {
        if (maxWidth <= 0) {
            return ""
        }
        if (font.width(text) <= maxWidth) {
            return text
        }
        var end = text.length
        while (end > 0 && font.width(text.substring(0, end) + "...") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "..."
    }

    private data class Rect(val x1: Int, val y1: Int, val x2: Int, val y2: Int)

    private data class Series(val values: List<Float>, val lineColor: Int, val areaColor: Int)

    private companion object {
        private const val TITLE_HEIGHT = 16
        private const val ENTRY_HEIGHT = 20
        private const val BAR_HEIGHT = 4
        private val WINDOW_BACKGROUND = 0xFF0F1115.toInt()
        private val WINDOW_BORDER = 0xFF3A404A.toInt()
        private val PANEL_BACKGROUND = 0xFF171A21.toInt()
        private val PANEL_BORDER = 0xFF2C3340.toInt()
        private val TEXT_PRIMARY = 0xFFE6E9EF.toInt()
        private val TEXT_MUTED = 0xFF9EA7B8.toInt()
    }

    private class HostStatusSampler(private val session: Session) {
        private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "LinuxSSH-HostStatus").apply { isDaemon = true }
        }
        private val lock = Any()
        private val cpuHistory = ArrayDeque<Float>()
        private val memHistory = ArrayDeque<Float>()
        private val uptimeHistory = ArrayDeque<Float>()
        private val rxHistory = ArrayDeque<Float>()
        private val txHistory = ArrayDeque<Float>()

        @Volatile
        private var started = false

        @Volatile
        private var snapshot = HostStatusSnapshot()

        private var previousCpuTotal = -1L
        private var previousCpuIdle = -1L
        private var previousRxBytes = -1L
        private var previousTxBytes = -1L
        private var previousNetworkTimeMs = 0L
        private var previousInterface: String? = null

        @Volatile
        private var selectedInterface: String? = null

        @Volatile
        private var availableInterfaces: List<String> = emptyList()

        fun cycleInterface(direction: Int) {
            val interfaces = availableInterfaces
            if (interfaces.isEmpty()) {
                return
            }
            val current = selectedInterface
            val index = interfaces.indexOf(current)
            val next = if (index < 0) {
                if (direction < 0) interfaces.lastIndex else 0
            } else {
                (index + direction + interfaces.size) % interfaces.size
            }
            selectedInterface = interfaces[next]
            synchronized(lock) {
                rxHistory.clear()
                txHistory.clear()
                previousRxBytes = -1L
                previousTxBytes = -1L
                previousNetworkTimeMs = 0L
                previousInterface = null
            }
        }

        fun start() {
            if (started) {
                return
            }
            started = true
            executor.scheduleWithFixedDelay({ sample() }, 0L, 2L, TimeUnit.SECONDS)
        }

        fun stop() {
            executor.shutdownNow()
        }

        fun current(): HostStatusSnapshot = snapshot

        private fun sample() {
            if (!session.isConnected) {
                snapshot = snapshot.copy(error = "disconnected", updatedAtMs = System.currentTimeMillis())
                return
            }

            try {
                val output = runRemote(SCRIPT) ?: return
                val parsed = parse(output) ?: return
                val now = System.currentTimeMillis()

                synchronized(lock) {
                    val cpuPercent = updateCpu(parsed.statLine)
                    if (cpuPercent != null) {
                        push(cpuHistory, cpuPercent)
                    }

                    val memoryPercent = if (parsed.memTotalKb > 0) {
                        (parsed.memUsedKb.toFloat() / parsed.memTotalKb.toFloat() * 100f).coerceIn(0f, 100f)
                    } else {
                        null
                    }
                    if (memoryPercent != null) {
                        push(memHistory, memoryPercent)
                    }

                    if (parsed.uptimeSeconds > 0.0) {
                        push(uptimeHistory, parsed.uptimeSeconds.toFloat())
                    }

                    var rxRate = 0.0
                    var txRate = 0.0
                    val networkInterfaces = parsed.network
                    availableInterfaces = networkInterfaces.map { it.iface }
                    var network = networkInterfaces.firstOrNull { it.iface == selectedInterface }
                    if (network == null) {
                        network = networkInterfaces.firstOrNull {
                            it.iface.startsWith("wlan") ||
                                it.iface.startsWith("wlp") ||
                                it.iface.startsWith("wlx")
                        } ?: networkInterfaces
                            .filter { it.iface != "lo" }
                            .maxByOrNull { it.rxBytes + it.txBytes }
                            ?: networkInterfaces.maxByOrNull { it.rxBytes + it.txBytes }
                        if (network != null) {
                            selectedInterface = network.iface
                        }
                    }
                    if (network != null) {
                        val sameInterface = previousInterface == network.iface
                        if (sameInterface && previousNetworkTimeMs > 0L &&
                            previousRxBytes >= 0L && previousTxBytes >= 0L
                        ) {
                            val deltaSeconds = (now - previousNetworkTimeMs).coerceAtLeast(1L) / 1000.0
                            rxRate = ((network.rxBytes - previousRxBytes).coerceAtLeast(0L) / deltaSeconds)
                            txRate = ((network.txBytes - previousTxBytes).coerceAtLeast(0L) / deltaSeconds)
                        }
                        previousRxBytes = network.rxBytes
                        previousTxBytes = network.txBytes
                        previousNetworkTimeMs = now
                        previousInterface = network.iface
                        push(rxHistory, rxRate.toFloat())
                        push(txHistory, txRate.toFloat())
                    }

                    snapshot = HostStatusSnapshot(
                        updatedAtMs = now,
                        error = null,
                        uptimeSeconds = parsed.uptimeSeconds,
                        cpuPercent = cpuPercent ?: 0f,
                        memUsedBytes = parsed.memUsedKb * 1024.0,
                        memTotalBytes = parsed.memTotalKb * 1024.0,
                        disks = parsed.disks,
                        load1 = parsed.load1 ?: 0f,
                        load5 = parsed.load5 ?: 0f,
                        load15 = parsed.load15 ?: 0f,
                        hostInfo = parsed.hostInfo,
                        interfaceName = network?.iface.orEmpty(),
                        rxRate = rxRate,
                        txRate = txRate,
                        networkAvailable = network != null,
                        cpuHistory = cpuHistory.toList(),
                        memHistory = memHistory.toList(),
                        uptimeHistory = uptimeHistory.toList(),
                        rxHistory = rxHistory.toList(),
                        txHistory = txHistory.toList(),
                        processes = parsed.processes
                    )
                }
            } catch (e: Exception) {
                snapshot = snapshot.copy(
                    error = e.message ?: "unavailable",
                    updatedAtMs = System.currentTimeMillis()
                )
            }
        }

        private fun updateCpu(statLine: String?): Float? {
            if (statLine.isNullOrBlank()) {
                return null
            }
            val line = statLine.trim()

            // toybox / Android top summary: "800%cpu 0%user ... 800%idle ..."
            val topTotal = Regex("([0-9.]+)%cpu", RegexOption.IGNORE_CASE)
                .find(line)?.groupValues?.get(1)?.toFloatOrNull()
            if (topTotal != null) {
                val idle = Regex("([0-9.]+)%idle", RegexOption.IGNORE_CASE)
                    .find(line)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
                if (topTotal > 0f) {
                    return (100f * (topTotal - idle) / topTotal).coerceIn(0f, 100f)
                }
            }

            // procps top summary: "%Cpu(s): 1.2 us, 0.3 sy, ... 97.5 id, ..."
            if (line.contains("%Cpu", ignoreCase = true)) {
                val idle = Regex("([0-9.]+)\\s*id\\b", RegexOption.IGNORE_CASE)
                    .find(line)?.groupValues?.get(1)?.toFloatOrNull()
                if (idle != null) {
                    return (100f - idle).coerceIn(0f, 100f)
                }
            }

            // /proc/stat: "cpu user nice system idle iowait irq softirq steal ..."
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 6 || parts[0] != "cpu") {
                return null
            }
            val values = parts.drop(1).mapNotNull { it.toLongOrNull() }
            if (values.size < 4) {
                return null
            }
            val total = values.take(8).sum()
            val idle = (values.getOrNull(3) ?: 0L) + (values.getOrNull(4) ?: 0L)
            val percent = if (previousCpuTotal >= 0L && total > previousCpuTotal) {
                val deltaTotal = total - previousCpuTotal
                val deltaIdle = (idle - previousCpuIdle).coerceAtLeast(0L)
                (100.0 * (deltaTotal - deltaIdle) / deltaTotal).toFloat().coerceIn(0f, 100f)
            } else if (total > 0L) {
                (100.0 * (total - idle) / total).toFloat().coerceIn(0f, 100f)
            } else {
                0f
            }
            previousCpuTotal = total
            previousCpuIdle = idle
            return percent
        }

        private fun push(history: ArrayDeque<Float>, value: Float) {
            history.addLast(value)
            while (history.size > HISTORY_SIZE) {
                history.removeFirst()
            }
        }

        private fun runRemote(script: String): String? {
            val channel = session.openChannel("exec") as? ChannelExec ?: return null
            val errorOutput = ByteArrayOutputStream()
            try {
                channel.setCommand("sh -c " + shellQuote(script))
                channel.setInputStream(null)
                channel.setErrStream(errorOutput)
                channel.connect(5000)
                val output = channel.inputStream.use { it.readBytes() }
                return String(output, StandardCharsets.UTF_8)
            } finally {
                try {
                    channel.disconnect()
                } catch (_: Exception) {
                }
            }
        }

        private fun parse(output: String): ParsedStatus? {
            val sections = HashMap<String, StringBuilder>()
            var current: String? = null
            output.lineSequence().forEach { line ->
                if (line.startsWith("@@")) {
                    val name = line.trim().removePrefix("@@")
                    current = name
                    sections.getOrPut(name) { StringBuilder() }
                } else {
                    current?.let { sections.getOrPut(it) { StringBuilder() }.appendLine(line) }
                }
            }

            val uptimeSeconds = parseUptime(sections["UPTIME"]?.toString().orEmpty())
            val load = parseLoad(sections["LOAD"]?.toString().orEmpty())
            val statLine = sections["STAT"]?.toString().orEmpty().trim().ifBlank { null }

            val memory = parseMeminfo(sections["MEM"]?.toString().orEmpty())
            val disks = parseDisks(sections["DISK"]?.toString().orEmpty())
            val network = parseNetwork(sections["NET"]?.toString().orEmpty())
            val hostInfo = parseHostInfo(sections["SYS"]?.toString().orEmpty())
            val processes = parseProcesses(sections["PROC"]?.toString().orEmpty())

            return ParsedStatus(
                uptimeSeconds = uptimeSeconds,
                load1 = load?.first,
                load5 = load?.second,
                load15 = load?.third,
                statLine = statLine,
                memTotalKb = memory?.first ?: 0L,
                memUsedKb = memory?.second ?: 0L,
                disks = disks,
                network = network,
                hostInfo = hostInfo,
                processes = processes
            )
        }

        private fun parseLoad(section: String): Triple<Float, Float, Float>? {
            val parts = section.trim().split(Regex("\\s+"))
            if (parts.size < 3) {
                return null
            }
            val one = parts[0].toFloatOrNull() ?: return null
            val five = parts[1].toFloatOrNull() ?: return null
            val fifteen = parts[2].toFloatOrNull() ?: return null
            return Triple(one, five, fifteen)
        }

        private fun parseHostInfo(section: String): HostInfo? {
            if (section.isBlank()) {
                return null
            }
            val values = HashMap<String, String>()
            section.lineSequence().forEach { line ->
                val separator = line.indexOf('=')
                if (separator > 0) {
                    values[line.substring(0, separator).trim()] =
                        line.substring(separator + 1).trim()
                }
            }
            if (values.isEmpty()) {
                return null
            }
            return HostInfo(
                host = values["host"].orEmpty(),
                kernel = values["kernel"].orEmpty(),
                arch = values["arch"].orEmpty(),
                cpu = values["cpu"].orEmpty(),
                cores = values["cores"]?.toIntOrNull() ?: 0,
                threads = values["threads"]?.toIntOrNull() ?: 0,
                mhz = values["mhz"]?.toDoubleOrNull() ?: 0.0,
                chipset = values["chipset"].orEmpty(),
                usb = values["usb"] == "1",
                wlan = values["wlan"] == "1",
                dvd = values["dvd"] == "1",
                cam = values["cam"] == "1"
            )
        }

        private fun parseUptime(section: String): Double {
            val text = section.trim()
            if (text.isEmpty()) {
                return 0.0
            }

            // /proc/uptime: "<seconds> <idle seconds>"
            text.split(Regex("\\s+")).firstOrNull()?.toDoubleOrNull()?.let { return it }

            // uptime(1): "... up 5 days, 14:08, ..." / "... up 14:08 ..." / "... up 3 min ..."
            val match = Regex(
                "up\\s+(?:(\\d+)\\s+days?,?\\s*)?(?:(\\d+):(\\d+)|(\\d+)\\s+min)",
                RegexOption.IGNORE_CASE
            ).find(text) ?: return 0.0
            val days = match.groupValues[1].toLongOrNull() ?: 0L
            val hours = match.groupValues[2].toLongOrNull() ?: 0L
            val minutes = match.groupValues[3].toLongOrNull()
                ?: match.groupValues[4].toLongOrNull()
                ?: 0L
            return (days * 86400L + hours * 3600L + minutes * 60L).toDouble()
        }

        private fun parseMeminfo(text: String): Pair<Long, Long>? {
            if (text.isBlank()) {
                return null
            }
            var total = -1L
            var available = -1L
            var free = -1L
            var buffers = 0L
            var cached = 0L

            text.lineSequence().forEach { line ->
                val separator = line.indexOf(':')
                if (separator <= 0) {
                    return@forEach
                }
                val key = line.substring(0, separator).trim()
                val value = line.substring(separator + 1).trim()
                    .split(Regex("\\s+"))
                    .firstOrNull()
                    ?.toLongOrNull()
                    ?: return@forEach
                when (key) {
                    "MemTotal" -> total = value
                    "MemAvailable" -> available = value
                    "MemFree" -> free = value
                    "Buffers" -> buffers = value
                    "Cached" -> cached = value
                }
            }

            if (total <= 0L) {
                return null
            }
            if (available < 0L) {
                available = if (free >= 0L) free + buffers + cached else 0L
            }
            return total to (total - available).coerceAtLeast(0L)
        }

        private fun parseDisks(text: String): List<DiskRow> {
            if (text.isBlank()) {
                return emptyList()
            }
            return text.lineSequence()
                .mapNotNull { line ->
                    val parts = line.trim().split(Regex("\\s+"))
                    if (parts.size < 3) {
                        return@mapNotNull null
                    }
                    val total = parts[1].toLongOrNull() ?: return@mapNotNull null
                    val used = parts[2].toLongOrNull() ?: return@mapNotNull null
                    if (total <= 0L) {
                        null
                    } else {
                        DiskRow(parts[0], used.coerceIn(0L, total), total)
                    }
                }
                .sortedByDescending { it.totalKb }
                .distinctBy { it.device }
                .take(MAX_DISKS)
                .toList()
        }

        private fun parseNetwork(text: String): List<NetStats> {
            if (text.isBlank()) {
                return emptyList()
            }
            val interfaces = ArrayList<NetStats>()
            text.lineSequence().forEach { line ->
                val separator = line.indexOf(':')
                if (separator <= 0) {
                    return@forEach
                }
                val interfaceName = line.substring(0, separator).trim()
                if (interfaceName.isEmpty() || VIRTUAL_INTERFACE.matches(interfaceName)) {
                    return@forEach
                }
                val fields = line.substring(separator + 1).trim().split(Regex("\\s+"))
                if (fields.size < 9) {
                    return@forEach
                }
                val received = fields[0].toLongOrNull() ?: 0L
                val transmitted = fields[8].toLongOrNull() ?: 0L
                interfaces.add(NetStats(interfaceName, received, transmitted))
            }
            return interfaces
        }

        private fun parseProcesses(text: String): List<ProcRow> {
            if (text.isBlank()) {
                return emptyList()
            }
            return text.lineSequence().mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"), limit = 4)
                if (parts.size >= 4 && parts[0].isNotEmpty() && parts[0].all { it.isDigit() }) {
                    ProcRow(parts[0], parts[1], parts[2], parts[3])
                } else {
                    null
                }
            }.take(14).toList()
        }

        private fun shellQuote(value: String): String {
            return "'" + value.replace("'", "'\\''") + "'"
        }

        companion object {
            private const val HISTORY_SIZE = 90
            private const val MAX_DISKS = 8
            private val VIRTUAL_INTERFACE = Regex(
                "^(ifb|dummy|gre|gretap|erspan|ip_vti|ip6_vti|sit|ip6tnl|ip6gre|tunl|p2p|wifi-aware)"
            )

            // Kept in a resource file so the shell script needs no Kotlin escaping.
            private val SCRIPT: String = LinuxsshHostStatusScreen::class.java
                .getResourceAsStream("/linuxssh/status.sh")
                ?.bufferedReader(StandardCharsets.UTF_8)
                ?.use { it.readText() }
                ?.trim()
                ?: ""

            init {
                if (SCRIPT.isBlank()) {
                    System.err.println("[LinuxSSH] Missing status script resource: /linuxssh/status.sh")
                }
            }
        }
    }
}

private data class ProcRow(val pid: String, val name: String, val cpu: String, val mem: String)

private data class DiskRow(val device: String, val usedKb: Long, val totalKb: Long)

private data class NetStats(val iface: String, val rxBytes: Long, val txBytes: Long)

private data class HostInfo(
    val host: String,
    val kernel: String,
    val arch: String,
    val cpu: String,
    val cores: Int,
    val threads: Int,
    val mhz: Double,
    val chipset: String,
    val usb: Boolean,
    val wlan: Boolean,
    val dvd: Boolean,
    val cam: Boolean
)

private data class ParsedStatus(
    val uptimeSeconds: Double,
    val load1: Float?,
    val load5: Float?,
    val load15: Float?,
    val statLine: String?,
    val memTotalKb: Long,
    val memUsedKb: Long,
    val disks: List<DiskRow>,
    val network: List<NetStats>,
    val hostInfo: HostInfo?,
    val processes: List<ProcRow>
)

private data class HostStatusSnapshot(
    val updatedAtMs: Long = 0L,
    val error: String? = null,
    val uptimeSeconds: Double = 0.0,
    val cpuPercent: Float = 0f,
    val memUsedBytes: Double = 0.0,
    val memTotalBytes: Double = 0.0,
    val disks: List<DiskRow> = emptyList(),
    val load1: Float = 0f,
    val load5: Float = 0f,
    val load15: Float = 0f,
    val hostInfo: HostInfo? = null,
    val interfaceName: String = "",
    val rxRate: Double = 0.0,
    val txRate: Double = 0.0,
    val networkAvailable: Boolean = false,
    val cpuHistory: List<Float> = emptyList(),
    val memHistory: List<Float> = emptyList(),
    val uptimeHistory: List<Float> = emptyList(),
    val rxHistory: List<Float> = emptyList(),
    val txHistory: List<Float> = emptyList(),
    val processes: List<ProcRow> = emptyList()
)

private fun formatUptime(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0L)
    val days = total / 86400
    val hours = (total % 86400) / 3600
    val minutes = (total % 3600) / 60
    val secs = total % 60
    return when {
        days > 0 -> "${days}d ${hours}h ${minutes}m"
        hours > 0 -> "${hours}h ${minutes}m"
        else -> "${minutes}m ${secs}s"
    }
}

private fun formatUptimeCompact(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0L)
    val days = total / 86400
    val hours = (total % 86400) / 3600
    val minutes = (total % 3600) / 60
    val secs = total % 60
    val builder = StringBuilder()
    if (days > 0) builder.append("${days}d")
    if (hours > 0) builder.append("${hours}h")
    if (minutes > 0) builder.append("${minutes}m")
    if (secs > 0 || builder.isEmpty()) builder.append("${secs}s")
    return builder.toString()
}

private fun formatBytes(bytes: Double): String {
    val units = arrayOf("B", "KiB", "MiB", "GiB", "TiB", "PiB")
    var value = bytes.coerceAtLeast(0.0)
    var index = 0
    while (value >= 1024.0 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    return if (index == 0) {
        "${value.toLong()} ${units[index]}"
    } else {
        String.format(Locale.ROOT, "%.1f %s", value, units[index])
    }
}

private fun formatDiskSize(kb: Long): String {
    val units = arrayOf("B", "KB", "MB", "GB", "TB", "PB")
    var value = kb.toDouble() * 1024.0
    var index = 0
    while (value >= 1000.0 && index < units.lastIndex) {
        value /= 1000.0
        index++
    }
    return when {
        index == 0 -> "${value.toLong()}${units[index]}"
        value >= 100.0 -> String.format(Locale.ROOT, "%.0f%s", value, units[index])
        else -> String.format(Locale.ROOT, "%.1f%s", value, units[index])
    }
}

private fun formatRate(bytesPerSecond: Double): String = formatBytes(bytesPerSecond) + "/s"

private fun formatPercent(value: Float): String = String.format(Locale.ROOT, "%.1f%%", value)

private fun formatUsage(used: Double, total: Double): String {
    if (total <= 0.0) {
        return "n/a"
    }
    val percent = (used / total * 100.0).coerceIn(0.0, 100.0)
    return "${formatBytes(used)} / ${formatBytes(total)} (${formatPercent(percent.toFloat())})"
}
