package cn.moerain.linuxssh

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.minecraft.commands.Commands
import net.minecraft.commands.CommandSourceStack
import net.minecraft.network.chat.Component
import net.minecraft.server.commands.ServerPackCommand
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.KeyPair
import cn.moerain.linuxssh.config.LinuxsshConfig
import cn.moerain.linuxssh.ssh.SshCommandExecutor
import cn.moerain.linuxssh.ssh.SshKeyManager
import cn.moerain.linuxssh.util.ColorUtil
import java.io.File
import java.io.FileOutputStream
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class Linuxssh : ModInitializer {
    // Map to store active SSH sessions for players
    companion object {
        @JvmField
        val activeSessions = mutableMapOf<UUID, Session>()
    }
    
    // Map to store pending password inputs for players
    private val pendingPasswords = mutableMapOf<UUID, (String) -> Unit>()

    // Map to store pending fingerprint confirmations for players
    private val pendingFingerprints = mutableMapOf<UUID, (Boolean) -> Unit>()

    // Map to store pending key passphrases for players
    private val pendingPassphrases = mutableMapOf<UUID, (String) -> Unit>()

    // Directory to store known hosts
    private val knownHostsFile = File("config/linuxssh/known_hosts")

    override fun onInitialize() {
        // Create SSH key directories if they don't exist
        SshKeyManager.keyRoot()
        SshKeyManager.sharedKeyDir()

        // Create parent directory for known_hosts if it doesn't exist
        if (!knownHostsFile.parentFile.exists()) {
            knownHostsFile.parentFile.mkdirs()
        }

        // Create known_hosts file if it doesn't exist
        if (!knownHostsFile.exists()) {
            knownHostsFile.createNewFile()
        }

        // Initialize configuration
        LinuxsshConfig.load()

        /*
        // Register the SSH command
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            registerSshCommand(dispatcher)
        }
        */
    }
    
    private data class SshTarget(val username: String, val host: String, val port: Int)

    private fun parseSshTarget(input: String): SshTarget? {
        var trimmed = input.trim()

        // Also accept "user@host 2222" and "user@host -p 2222".
        val parts = trimmed.split(Regex("\\s+"))
        if (parts.size == 2 && parts[1].toIntOrNull() != null) {
            trimmed = "${parts[0]}:${parts[1]}"
        } else if (parts.size == 3 && parts[1] == "-p" && parts[2].toIntOrNull() != null) {
            trimmed = "${parts[0]}:${parts[2]}"
        }

        val at = trimmed.lastIndexOf('@')
        if (at <= 0 || at >= trimmed.length - 1) {
            return null
        }

        val username = trimmed.substring(0, at)
        val hostPart = trimmed.substring(at + 1)
        var host: String
        var port = 22

        if (hostPart.startsWith("[")) {
            val end = hostPart.indexOf(']')
            if (end < 0) {
                return null
            }
            host = hostPart.substring(1, end)
            val rest = hostPart.substring(end + 1)
            if (rest.startsWith(":")) {
                port = rest.substring(1).toIntOrNull() ?: return null
            } else if (rest.isNotEmpty()) {
                return null
            }
        } else {
            val firstColon = hostPart.indexOf(':')
            val lastColon = hostPart.lastIndexOf(':')
            // A single colon means host:port. Multiple colons are treated as a
            // bare IPv6 address so that no port was specified.
            if (firstColon > 0 && firstColon == lastColon) {
                val portPart = hostPart.substring(lastColon + 1)
                val parsedPort = portPart.toIntOrNull()
                if (parsedPort != null) {
                    host = hostPart.substring(0, lastColon)
                    port = parsedPort
                } else {
                    return null
                }
            } else {
                host = hostPart
            }
        }

        if (username.isBlank() || host.isBlank() || port !in 1..65535) {
            return null
        }
        return SshTarget(username, host, port)
    }

    /**
     * Delete a host fingerprint from the known_hosts file
     *
     * @param host The host to delete
     * @param port The port the host was connected on
     * @return True if the host was found and deleted, false otherwise
     */
    private fun deleteHostFingerprint(host: String, port: Int): Boolean {
        try {
            val jsch = JSch()
            jsch.setKnownHosts(knownHostsFile.absolutePath)
            val hostKeyRepository = jsch.hostKeyRepository

            val before = hostKeyRepository.getHostKey().size
            val candidates = setOf(host, "[$host]:$port", "$host:$port")
            for (candidate in candidates) {
                try {
                    hostKeyRepository.remove(candidate, null)
                } catch (_: Exception) {
                }
            }

            return hostKeyRepository.getHostKey().size < before
        } catch (e: Exception) {
            e.printStackTrace()
            return false
        }
    }

    fun registerSshCommand(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("ssh").apply {
                then(Commands.literal("disconnect").executes { handleDisconnect(it.source) })
                then(Commands.literal("password").then(
                    Commands.argument("password", StringArgumentType.greedyString()).executes { handlePasswordInput(it.source, StringArgumentType.getString(it, "password")) }
                ))
                then(Commands.literal("passphrase").then(
                    Commands.argument("passphrase", StringArgumentType.greedyString()).executes { handlePassphraseInput(it.source, StringArgumentType.getString(it, "passphrase")) }
                ))
                then(Commands.literal("confirm").apply {
                    then(Commands.literal("yes").executes { handleFingerprintConfirmation(it.source, true) })
                    then(Commands.literal("no").executes { handleFingerprintConfirmation(it.source, false) })
                })
                then(Commands.literal("key").apply {
                    then(Commands.literal("list").executes { handleKeyList(it.source) })
                    then(Commands.literal("import").then(
                        Commands.argument("keypath", StringArgumentType.greedyString()).executes { handleKeyImport(it.source, StringArgumentType.getString(it, "keypath")) }
                    ))
                    then(Commands.literal("generate").executes { handleKeyGenerate(it.source) })
                })
                then(Commands.literal("connect").then(
                    Commands.argument("connection", StringArgumentType.greedyString()).executes { handleSshConnect(it.source, StringArgumentType.getString(it, "connection")) }
                ))
                then(Commands.literal("command").then(
                    Commands.argument("command", StringArgumentType.greedyString()).executes { handleSshCommand(it.source, StringArgumentType.getString(it, "command")) }
                ))
            }
        )
    }

    fun handleFingerprintConfirmation(source: Any, confirmed: Boolean): Int {
        val player = try {
            val getPlayerMethod = source.javaClass.getMethod("getPlayer")
            getPlayerMethod.invoke(source) as? net.minecraft.world.entity.player.Player
        } catch (e: Exception) {
            null
        } ?: return 0

        val fingerprintCallback = pendingFingerprints[player.uuid]
        if (fingerprintCallback != null) {
            fingerprintCallback(confirmed)
            pendingFingerprints.remove(player.uuid)
            if (confirmed) {
                sendFeedback(source, Component.translatable("linuxssh.command.fingerprint_accepted"))
            } else {
                sendFeedback(source, Component.translatable("linuxssh.command.fingerprint_rejected"))
            }
        } else {
            sendFeedback(source, Component.translatable("linuxssh.command.not_connected"))
        }

        return 1
    }

    fun handleDisconnect(source: Any): Int {
        val player = try {
            val getPlayerMethod = source.javaClass.getMethod("getPlayer")
            getPlayerMethod.invoke(source) as? net.minecraft.world.entity.player.Player
        } catch (e: Exception) {
            null
        } ?: return 0

        val session = activeSessions[player.uuid]
        if (session != null && session.isConnected) {
            session.disconnect()
            activeSessions.remove(player.uuid)
            sendFeedback(source, Component.translatable("linuxssh.command.disconnect"))
        } else {
            sendFeedback(source, Component.translatable("linuxssh.command.not_connected"))
        }

        return 1
    }

    fun handlePasswordInput(source: Any, password: String): Int {
        val player = try {
            val getPlayerMethod = source.javaClass.getMethod("getPlayer")
            getPlayerMethod.invoke(source) as? net.minecraft.world.entity.player.Player
        } catch (e: Exception) {
            null
        } ?: return 0

        val passwordCallback = pendingPasswords[player.uuid]
        if (passwordCallback != null) {
            passwordCallback(password)
            pendingPasswords.remove(player.uuid)
            sendFeedback(source, Component.translatable("linuxssh.command.password_received"))
        } else {
            sendFeedback(source, Component.translatable("linuxssh.command.not_connected"))
        }

        return 1
    }

    fun handlePassphraseInput(source: Any, passphrase: String): Int {
        val player = try {
            val getPlayerMethod = source.javaClass.getMethod("getPlayer")
            getPlayerMethod.invoke(source) as? net.minecraft.world.entity.player.Player
        } catch (e: Exception) {
            null
        } ?: return 0

        val passphraseCallback = pendingPassphrases[player.uuid]
        if (passphraseCallback != null) {
            passphraseCallback(passphrase)
            pendingPassphrases.remove(player.uuid)
            sendFeedback(source, Component.translatable("linuxssh.command.passphrase_received"))
        } else {
            sendFeedback(source, Component.translatable("linuxssh.command.not_connected"))
        }

        return 1
    }

    fun handleKeyImport(source: Any, keyPath: String): Int {
        val player = try {
            val getPlayerMethod = source.javaClass.getMethod("getPlayer")
            getPlayerMethod.invoke(source) as? net.minecraft.world.entity.player.Player
        } catch (e: Exception) {
            null
        } ?: return 0

        CompletableFuture.runAsync {
            try {
                val imported = SshKeyManager.importKey(player.uuid, keyPath)
                val privateKey = imported.firstOrNull()
                    ?: throw IllegalStateException("no key file was imported")

                sendFeedback(
                    source,
                    Component.translatable("linuxssh.command.key_imported", privateKey.name)
                )

                // The public key is safe to display and is useful for adding
                // the key to a server's authorized_keys file. The private key
                // is never echoed into chat.
                val publicKeyContent = SshKeyManager.readPublicKey(privateKey)
                if (publicKeyContent != null) {
                    sendFeedback(source, Component.translatable("linuxssh.key.imported_public_content_header"))
                    sendFeedback(source, Component.literal("§a$publicKeyContent"))
                    sendFeedback(source, Component.translatable("linuxssh.key.imported_public_content_footer"))
                }
            } catch (e: Exception) {
                sendFeedback(source, Component.translatable("linuxssh.command.key_import_error", e.message ?: ""))
                e.printStackTrace()
            }
        }

        return 1
    }

    fun handleKeyList(source: Any): Int {
        val player = try {
            val getPlayerMethod = source.javaClass.getMethod("getPlayer")
            getPlayerMethod.invoke(source) as? net.minecraft.world.entity.player.Player
        } catch (e: Exception) {
            null
        } ?: return 0

        CompletableFuture.runAsync {
            try {
                val imported = SshKeyManager.listImportedKeys(player.uuid)
                if (imported.isEmpty()) {
                    sendFeedback(source, Component.translatable("linuxssh.command.key_list_empty"))
                } else {
                    sendFeedback(source, Component.translatable("linuxssh.command.key_list_header"))
                    imported.take(32).forEach { key ->
                        sendFeedback(
                            source,
                            Component.translatable("linuxssh.command.key_list_entry", key.name)
                        )
                    }
                }

                val local = SshKeyManager.detectLocalKeys()
                if (local.isEmpty()) {
                    sendFeedback(source, Component.translatable("linuxssh.command.local_key_list_empty"))
                } else {
                    sendFeedback(source, Component.translatable("linuxssh.command.local_key_list_header"))
                    local.take(32).forEach { key ->
                        sendFeedback(
                            source,
                            Component.translatable("linuxssh.command.key_list_entry", key.name)
                        )
                    }
                }
            } catch (e: Exception) {
                sendFeedback(source, Component.translatable("linuxssh.command.error", e.message ?: ""))
            }
        }

        return 1
    }

    private fun sendFeedback(source: Any, component: Component) {
        // Run on main thread if possible to avoid IllegalStateException: Rendersystem called from wrong thread
        try {
            val minecraftClass = Class.forName("net.minecraft.client.Minecraft")
            val getInstanceMethod = minecraftClass.getMethod("getInstance")
            val minecraftInstance = getInstanceMethod.invoke(null)
            if (minecraftInstance != null) {
                val executeMethod = minecraftClass.getMethod("execute", Runnable::class.java)
                executeMethod.invoke(minecraftInstance, Runnable { performSendFeedback(source, component) })
                return
            }
        } catch (e: Exception) {
            // Not on client side or Minecraft class not found, proceed with direct call
        }

        performSendFeedback(source, component)
    }

    private fun performSendFeedback(source: Any, component: Component) {
        try {
            val sourceClass = source.javaClass
            // Try to find a method that takes a Component and sends it
            // This covers FabricClientCommandSource and ClientSuggestionProvider (which uses sendFeedback in recent versions or similar)
            
            // 1. Try sendFeedback(Component)
            try {
                val method = sourceClass.getMethod("sendFeedback", Component::class.java)
                method.invoke(source, component)
                return
            } catch (e: NoSuchMethodException) {}

            // 2. Try sendSuccess(Supplier, boolean) - CommandSourceStack
            try {
                val method = sourceClass.getMethod("sendSuccess", java.util.function.Supplier::class.java, Boolean::class.javaPrimitiveType)
                method.invoke(source, java.util.function.Supplier { component }, false)
                return
            } catch (e: NoSuchMethodException) {}

            // 3. Fallback: Try sendSystemMessage(Component) - Many Minecraft classes have this
            try {
                val method = sourceClass.getMethod("sendSystemMessage", Component::class.java)
                method.invoke(source, component)
                return
            } catch (e: NoSuchMethodException) {}

            // 4. If everything fails, try reflection on the player if it's a command source that has a player
            try {
                val getPlayerMethod = sourceClass.getMethod("getPlayer")
                val player = getPlayerMethod.invoke(source) as? net.minecraft.world.entity.player.Player
                player?.sendSystemMessage(component)
                if (player != null) return
            } catch (e: Exception) {}

        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
    
    fun handleKeyGenerate(source: Any): Int {
        val player = try {
            val getPlayerMethod = source.javaClass.getMethod("getPlayer")
            getPlayerMethod.invoke(source) as? net.minecraft.world.entity.player.Player
        } catch (e: Exception) {
            null
        } ?: return 0
        
        // Check if key generation is enabled in config
        val config = LinuxsshConfig
        if (!config.enableKeyGeneration) {
            sendFeedback(source, Component.translatable("linuxssh.command.key_generation_disabled"))
            return 1
        }

        CompletableFuture.runAsync {
            try {
                // Create player-specific directory
                val playerKeyDir = SshKeyManager.playerKeyDir(player.uuid)
                
                // Define key files
                val privateKeyFile = File(playerKeyDir, "id_rsa")
                val publicKeyFile = File(playerKeyDir, "id_rsa.pub")
                
                // Generate a new key pair
                val keyPair = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 2048)
                
                // Save the private key
                keyPair.writePrivateKey(FileOutputStream(privateKeyFile), ByteArray(0))
                
                // Save the public key
                keyPair.writePublicKey(FileOutputStream(publicKeyFile), "")
                
                // Dispose of the key pair
                keyPair.dispose()
                
                sendFeedback(source, Component.translatable("linuxssh.command.key_generated"))
                sendFeedback(
                    source,
                    Component.translatable("linuxssh.command.key_saved", privateKeyFile.absolutePath)
                )
                
                // Display the public key content for copying and viewing
                val publicKeyContent = publicKeyFile.readText()
                sendFeedback(source, Component.translatable("linuxssh.key.generated_public_header"))
                sendFeedback(source, Component.literal("§a$publicKeyContent"))
                sendFeedback(source, Component.translatable("linuxssh.key.generated_public_footer"))
                
                // Additional message for using the keys
                sendFeedback(source, Component.translatable("linuxssh.command.key_usage_info"))
            } catch (e: Exception) {
                sendFeedback(source, Component.translatable("linuxssh.command.key_generation_error", e.message ?: ""))
                e.printStackTrace()
            }
        }

        return 1
    }

    fun handleSshConnect(source: Any, connectionString: String): Int {
        val player = try {
            val getPlayerMethod = source.javaClass.getMethod("getPlayer")
            getPlayerMethod.invoke(source) as? net.minecraft.world.entity.player.Player
        } catch (e: Exception) {
            null
        } ?: return 0

        val target = parseSshTarget(connectionString)
        if (target == null) {
            sendFeedback(source, Component.translatable("linuxssh.command.invalid_format"))
            return 1
        }

        // Run SSH operations in a separate thread to avoid blocking the main game thread
        CompletableFuture.runAsync {
            try {
                activeSessions.remove(player.uuid)?.let { existing ->
                    try {
                        if (existing.isConnected) {
                            existing.disconnect()
                        }
                    } catch (_: Exception) {
                    }
                }

                val config = LinuxsshConfig
                if (config.deleteHostFingerprint && deleteHostFingerprint(target.host, target.port)) {
                    sendFeedback(source, Component.translatable("linuxssh.command.fingerprint_deleted", target.host))
                }

                val jsch = JSch()
                try {
                    jsch.setKnownHosts(knownHostsFile.absolutePath)
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                // Keys are always tried first when any usable identity exists.
                // Password authentication is only used as a fallback.
                val hasIdentities = loadPlayerIdentities(jsch, player, source)

                val userInfo = FingerprintUserInfo(source, player.uuid)
                val displayTarget = "${target.username}@${target.host}:${target.port}"
                sendFeedback(source, Component.translatable("linuxssh.command.connect", displayTarget))

                if (hasIdentities) {
                    val keySession = createSession(jsch, target, userInfo)
                    keySession.setConfig("PreferredAuthentications", "publickey")

                    try {
                        // Allow time for the host-key confirmation and for an
                        // encrypted key's passphrase prompt.
                        keySession.connect(180000)
                        if (keySession.isConnected) {
                            activeSessions[player.uuid] = keySession
                            sendFeedback(source, Component.translatable("linuxssh.command.connected", displayTarget))
                            return@runAsync
                        }
                    } catch (e: Exception) {
                        try {
                            keySession.disconnect()
                        } catch (_: Exception) {
                        }
                        if (userInfo.fingerprintRejected) {
                            return@runAsync
                        }
                        sendFeedback(source, Component.translatable("linuxssh.command.key_auth_failed"))
                    }
                }

                if (userInfo.fingerprintRejected) {
                    return@runAsync
                }

                val passwordSession = createSession(jsch, target, userInfo)
                passwordSession.setConfig("PreferredAuthentications", "keyboard-interactive,password")

                val passwordPromise = CompletableFuture<String>()
                pendingPasswords[player.uuid] = { password ->
                    if (!passwordPromise.isDone) {
                        passwordPromise.complete(password)
                    }
                }
                sendFeedback(source, Component.translatable("linuxssh.command.password_prompt"))

                val password = try {
                    passwordPromise.get(120, TimeUnit.SECONDS)
                } catch (e: Exception) {
                    pendingPasswords.remove(player.uuid)
                    sendFeedback(source, Component.translatable("linuxssh.command.connection_failed", e.message ?: ""))
                    return@runAsync
                }
                pendingPasswords.remove(player.uuid)

                userInfo.passwordValue = password
                passwordSession.setPassword(password)

                try {
                    // The first connection may still need a host-key prompt.
                    passwordSession.connect(180000)
                    if (passwordSession.isConnected) {
                        activeSessions[player.uuid] = passwordSession
                        sendFeedback(source, Component.translatable("linuxssh.command.connected", displayTarget))
                    } else {
                        sendFeedback(source, Component.translatable("linuxssh.command.connection_failed", "not connected"))
                    }
                } catch (e: Exception) {
                    sendFeedback(source, Component.translatable("linuxssh.command.connection_failed", e.message ?: ""))
                    try {
                        passwordSession.disconnect()
                    } catch (_: Exception) {
                    }
                }
            } catch (e: Exception) {
                sendFeedback(source, Component.translatable("linuxssh.command.error", e.message ?: ""))
                e.printStackTrace()
            }
        }

        return 1
    }

    private fun createSession(jsch: JSch, target: SshTarget, userInfo: UserInfo): Session {
        val session = jsch.getSession(target.username, target.host, target.port)
        session.setConfig("StrictHostKeyChecking", "ask")
        session.setUserInfo(userInfo)
        return session
    }

    private fun loadPlayerIdentities(
        jsch: JSch,
        player: net.minecraft.world.entity.player.Player,
        source: Any
    ): Boolean {
        val result = SshKeyManager.loadIdentities(
            jsch,
            player.uuid,
            LinuxsshConfig.useLocalSshKeys
        )

        println(
            "[LinuxSSH] Loaded ${result.loaded.size} SSH identity/identities " +
                "(${result.localCount()} local), failures=${result.failures.size}"
        )

        if (result.loaded.isNotEmpty()) {
            sendFeedback(
                source,
                Component.translatable("linuxssh.command.keys_loaded", result.loaded.size)
            )
            val localCount = result.localCount()
            if (localCount > 0) {
                sendFeedback(
                    source,
                    Component.translatable("linuxssh.command.local_keys_loaded", localCount)
                )
            }
        } else {
            if (LinuxsshConfig.useLocalSshKeys) {
                println("[LinuxSSH] No local SSH keys found in ${SshKeyManager.localKeyDir()}")
            }
            sendFeedback(source, Component.translatable("linuxssh.command.no_keys_found"))
        }

        result.failures.forEach { failure ->
            sendFeedback(
                source,
                Component.translatable(
                    "linuxssh.command.key_load_error",
                    failure.file.name,
                    failure.message
                )
            )
        }

        return result.loaded.isNotEmpty()
    }

    private inner class FingerprintUserInfo(
        private val source: Any,
        private val playerId: UUID
    ) : UserInfo {
        @Volatile
        var passwordValue: String? = null

        @Volatile
        var passphraseValue: String? = null

        @Volatile
        var fingerprintRejected = false

        override fun getPassword(): String? = passwordValue

        override fun promptYesNo(message: String): Boolean {
            val promise = CompletableFuture<Boolean>()
            pendingFingerprints[playerId] = { confirmed ->
                if (!promise.isDone) {
                    promise.complete(confirmed)
                }
            }

            val formatted = message.replace("\n", " ")
            sendFeedback(source, Component.literal("§e$formatted"))
            sendFeedback(source, Component.translatable("linuxssh.command.fingerprint_prompt"))

            return try {
                val confirmed = promise.get(120, TimeUnit.SECONDS)
                if (!confirmed) {
                    fingerprintRejected = true
                }
                confirmed
            } catch (e: Exception) {
                fingerprintRejected = true
                pendingFingerprints.remove(playerId)
                sendFeedback(source, Component.translatable("linuxssh.command.fingerprint_rejected"))
                false
            }
        }

        override fun promptPassword(message: String): Boolean = true

        override fun promptPassphrase(message: String): Boolean {
            val promise = CompletableFuture<String>()
            pendingPassphrases[playerId] = { value ->
                if (!promise.isDone) {
                    promise.complete(value)
                }
            }

            val formatted = message.replace("\n", " ")
            sendFeedback(source, Component.literal("§e$formatted"))
            sendFeedback(source, Component.translatable("linuxssh.command.passphrase_prompt"))

            return try {
                passphraseValue = promise.get(120, TimeUnit.SECONDS)
                true
            } catch (e: Exception) {
                pendingPassphrases.remove(playerId)
                sendFeedback(source, Component.translatable("linuxssh.command.passphrase_timeout"))
                false
            }
        }

        override fun getPassphrase(): String? = passphraseValue

        override fun showMessage(message: String) {
            if (message.isNotBlank()) {
                println("[LinuxSSH] $message")
            }
        }
    }

    fun handleSshCommand(source: Any, command: String): Int {
        val player = try {
            val getPlayerMethod = source.javaClass.getMethod("getPlayer")
            getPlayerMethod.invoke(source) as? net.minecraft.world.entity.player.Player
        } catch (e: Exception) {
            null
        }

        // Run SSH operations in a separate thread to avoid blocking the main game thread
        CompletableFuture.runAsync {
            try {
                val session = player?.let { activeSessions[it.uuid] }

                if (session == null || !session.isConnected) {
                    sendFeedback(source, Component.translatable("linuxssh.command.not_connected"))
                    return@runAsync
                }

                val userInfo = session.userInfo as? FingerprintUserInfo
                val result = SshCommandExecutor.execute(
                    session = session,
                    command = command,
                    sudoPassword = userInfo?.passwordValue,
                    onStdout = { line ->
                        val formatted = ColorUtil.formatAnsiToMinecraft(line)
                        sendFeedback(source, Component.literal(formatted))
                    },
                    onStderr = { line ->
                        val formatted = ColorUtil.formatAnsiToMinecraft(line)
                        sendFeedback(source, Component.literal("§c$formatted"))
                    }
                )

                if (result.sudoPasswordMissing) {
                    sendFeedback(
                        source,
                        Component.translatable("linuxssh.command.sudo_password_missing")
                    )
                }

                if (result.exitStatus != 0 && result.exitStatus != -1) {
                    sendFeedback(
                        source,
                        Component.translatable("linuxssh.command.exit_status", result.exitStatus)
                    )
                }
            } catch (e: Exception) {
                sendFeedback(source, Component.translatable("linuxssh.command.error", e.message ?: ""))
                e.printStackTrace()
            }
        }

        return 1
    }
}