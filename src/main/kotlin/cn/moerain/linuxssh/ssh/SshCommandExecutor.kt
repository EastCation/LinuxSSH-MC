package cn.moerain.linuxssh.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Executes one-shot commands over an existing SSH session.
 *
 * Unlike a plain [ChannelExec] read loop this helper:
 * - forwards stderr as well as stdout, so failures are visible in chat;
 * - feeds the session password to `sudo -S`, allowing commands such as
 *   `sudo apt update` to work on servers that require a password;
 * - reports the remote exit status.
 */
object SshCommandExecutor {
    data class Result(
        val exitStatus: Int,
        val sudoPasswordUsed: Boolean,
        val sudoPasswordMissing: Boolean
    )

    private data class PreparedCommand(
        val command: String,
        val stdin: String? = null,
        val sudoPasswordMissing: Boolean = false
    )

    fun execute(
        session: Session,
        command: String,
        sudoPassword: String?,
        onStdout: (String) -> Unit,
        onStderr: (String) -> Unit
    ): Result {
        val prepared = prepareCommand(command, sudoPassword)
        val channel = session.openChannel("exec") as ChannelExec
        try {
            channel.setCommand(prepared.command)

            val stderr = LineOutputStream(onStderr)
            channel.setErrStream(stderr, true)

            val reader = BufferedReader(
                InputStreamReader(channel.inputStream, StandardCharsets.UTF_8)
            )

            channel.connect(15000)

            // sudo -S reads the password from stdin. Write it only after the
            // channel is connected so the request is forwarded to the remote
            // command rather than being dropped during channel setup.
            if (prepared.stdin != null) {
                val output = channel.outputStream
                output.write(prepared.stdin.toByteArray(StandardCharsets.UTF_8))
                output.flush()
                // A wrong sudo password makes sudo prompt again. Closing stdin
                // turns that retry into an immediate EOF instead of a command
                // that waits forever for input the player cannot provide here.
                output.close()
            }

            var line: String?
            while (reader.readLine().also { line = it } != null) {
                onStdout(line.orEmpty())
            }
            stderr.flushRemaining()

            // The exit-status packet can arrive just after the stdout EOF.
            // Give the channel a moment to close so the reported status is
            // reliable instead of the -1 "not received yet" placeholder.
            val deadline = System.currentTimeMillis() + 2000
            while (!channel.isClosed && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }

            return Result(
                exitStatus = channel.exitStatus,
                sudoPasswordUsed = prepared.stdin != null,
                sudoPasswordMissing = prepared.sudoPasswordMissing
            )
        } finally {
            channel.disconnect()
        }
    }

    private fun prepareCommand(command: String, sudoPassword: String?): PreparedCommand {
        val trimmed = command.trim()
        if (!trimmed.startsWith("sudo") ||
            (trimmed.length > 4 && !trimmed[4].isWhitespace())
        ) {
            return PreparedCommand(command)
        }

        val rest = trimmed.substring(4).trimStart()
        if (rest.isEmpty()) {
            return PreparedCommand(command)
        }

        // Respect commands that already opt out of an interactive prompt.
        if (rest.startsWith("-n") || rest.startsWith("--non-interactive") ||
            rest.startsWith("-A") || rest.startsWith("--askpass")
        ) {
            return PreparedCommand(command)
        }

        if (sudoPassword.isNullOrEmpty()) {
            return PreparedCommand(command, sudoPasswordMissing = true)
        }

        val withStdin = if (rest.startsWith("-S") || rest.startsWith("--stdin")) {
            "sudo $rest"
        } else {
            "sudo -S -p '' $rest"
        }
        return PreparedCommand(withStdin, sudoPassword + "\n")
    }

    /**
     * Collects stderr into complete UTF-8 lines. JSch may split a multi-byte
     * character across writes, so decoding happens only after a newline.
     */
    private class LineOutputStream(
        private val onLine: (String) -> Unit
    ) : OutputStream() {
        private val buffer = ByteArrayOutputStream()

        override fun write(value: Int) {
            buffer.write(value)
            if (value == '\n'.code) {
                flushLine()
            }
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            for (index in offset until offset + length) {
                write(bytes[index].toInt())
            }
        }

        fun flushRemaining() {
            flushLine()
        }

        private fun flushLine() {
            val line = synchronized(buffer) {
                if (buffer.size() == 0) {
                    null
                } else {
                    val text = buffer.toString(StandardCharsets.UTF_8.name())
                    buffer.reset()
                    text
                }
            } ?: return
            onLine(line.trimEnd('\r', '\n'))
        }
    }
}
