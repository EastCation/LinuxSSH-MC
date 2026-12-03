package cn.moerain.linuxssh.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

/**
 * Locates, imports and loads SSH private keys.
 *
 * Keys are looked up in three places, in this order:
 *  1. the current player's directory under `config/linuxssh/keys/<uuid>`
 *  2. the shared directory under `config/linuxssh/keys/shared`
 *  3. the user's local `~/.ssh` directory (including `IdentityFile` entries
 *     from `~/.ssh/config`)
 *
 * The local keys are used in place and are never copied unless the player
 * explicitly imports them.
 */
object SshKeyManager {

    private val PREFERRED_LOCAL_KEY_NAMES = listOf(
        "id_ed25519",
        "id_ecdsa",
        "id_rsa",
        "id_dsa"
    )

    private val MAX_KEY_SIZE = 4L * 1024L * 1024L

    data class LoadedKey(val file: File, val local: Boolean)

    data class LoadFailure(val file: File, val message: String)

    data class LoadResult(
        val loaded: List<LoadedKey>,
        val failures: List<LoadFailure>
    ) {
        fun isEmpty(): Boolean = loaded.isEmpty()

        fun localCount(): Int = loaded.count { it.local }
    }

    fun keyRoot(): File = File("config/linuxssh/keys").apply { mkdirs() }

    fun sharedKeyDir(): File = File(keyRoot(), "shared").apply { mkdirs() }

    fun playerKeyDir(playerId: UUID): File =
        File(keyRoot(), playerId.toString()).apply { mkdirs() }

    fun homeDir(): File = File(System.getProperty("user.home") ?: ".")

    fun localKeyDir(): File = File(homeDir(), ".ssh")

    /**
     * Expands `~`, `$HOME`, `%USERPROFILE%` and OpenSSH `%d`/`%u` tokens.
     * Surrounding quotes are stripped so paths copied from a shell work.
     */
    fun expandPath(raw: String): File {
        var value = raw.trim()
        if (value.length >= 2) {
            val first = value.first()
            val last = value.last()
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                value = value.substring(1, value.length - 1).trim()
            }
        }

        val home = homeDir().path
        val userName = System.getProperty("user.name") ?: ""
        value = value
            .replace("%USERPROFILE%", home, ignoreCase = true)
            .replace("\${HOME}", home)
            .replace("\$HOME", home)
            .replace("%d", home)
            .replace("%u", userName)

        value = when {
            value == "~" -> home
            value.startsWith("~/") || value.startsWith("~\\") -> home + value.substring(1)
            else -> value
        }
        return File(value)
    }

    /**
     * Returns true when [file] looks like a readable private key. Public keys
     * and unrelated files in `~/.ssh` are rejected.
     */
    fun isPrivateKeyFile(file: File): Boolean {
        if (!file.isFile || !file.canRead()) {
            return false
        }
        if (file.name.startsWith(".") || file.name.endsWith(".pub", ignoreCase = true)) {
            return false
        }
        val size = file.length()
        if (size <= 0L || size > MAX_KEY_SIZE) {
            return false
        }

        val firstLine = try {
            file.bufferedReader().use { it.readLine() }
        } catch (_: Exception) {
            return false
        } ?: return false

        val header = firstLine.trim().removePrefix("\uFEFF")
        return header.startsWith("-----BEGIN") ||
            header.startsWith("PuTTY-User-Key-File")
    }

    /**
     * Finds private keys in the local `~/.ssh` directory. Only the usual key
     * names plus explicit `IdentityFile` entries from the OpenSSH config are
     * returned, so unrelated files are not loaded.
     */
    fun detectLocalKeys(): List<File> {
        val result = LinkedHashMap<String, File>()
        val sshDir = localKeyDir()

        fun add(file: File) {
            if (!isPrivateKeyFile(file)) {
                return
            }
            result.putIfAbsent(identityKey(file), file)
        }

        for (name in PREFERRED_LOCAL_KEY_NAMES) {
            add(File(sshDir, name))
        }

        readIdentityFileEntries(File(sshDir, "config")).forEach { add(it) }

        return result.values.toList()
    }

    private fun readIdentityFileEntries(configFile: File): List<File> {
        if (!configFile.isFile || !configFile.canRead()) {
            return emptyList()
        }

        val entries = ArrayList<File>()
        try {
            configFile.forEachLine { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    return@forEachLine
                }
                if (!trimmed.startsWith("IdentityFile", ignoreCase = true)) {
                    return@forEachLine
                }
                var value = trimmed.substring("IdentityFile".length).trim()
                if (value.startsWith("=")) {
                    value = value.substring(1).trim()
                }
                if (value.isEmpty() || value.equals("none", ignoreCase = true)) {
                    return@forEachLine
                }
                if (value.startsWith("\"")) {
                    val end = value.indexOf('"', 1)
                    if (end > 1) {
                        value = value.substring(1, end)
                    }
                } else if (value.startsWith("'")) {
                    val end = value.indexOf('\'', 1)
                    if (end > 1) {
                        value = value.substring(1, end)
                    }
                } else {
                    // Strip an unquoted trailing comment.
                    val comment = value.indexOf(" #")
                    if (comment > 0) {
                        value = value.substring(0, comment).trim()
                    }
                }
                if (value.isNotEmpty()) {
                    val expanded = expandPath(value)
                    // OpenSSH treats a relative IdentityFile as relative to the
                    // user's SSH directory.
                    entries.add(
                        if (expanded.isAbsolute) expanded else File(configFile.parentFile, value)
                    )
                }
            }
        } catch (_: Exception) {
            return entries
        }
        return entries
    }

    /**
     * Lists keys imported into the mod's own key store.
     */
    fun listImportedKeys(playerId: UUID?): List<File> {
        val result = LinkedHashMap<String, File>()

        fun addAll(dir: File) {
            dir.listFiles()
                ?.asSequence()
                ?.filter { isPrivateKeyFile(it) }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { result.putIfAbsent(identityKey(it), it) }
        }

        if (playerId != null) {
            addAll(playerKeyDir(playerId))
        }
        addAll(sharedKeyDir())

        return result.values.toList()
    }

    /**
     * Imports a private key (and its `.pub` sibling, when present) into the
     * mod's key store. Passing a null [playerId] imports into the shared store.
     *
     * The key is validated before it is copied so an invalid file cannot
     * replace an existing working key.
     */
    fun importKey(playerId: UUID?, rawPath: String): List<File> {
        val source = expandPath(rawPath)
        if (!source.isFile) {
            throw IllegalArgumentException("key file not found: ${source.path}")
        }
        if (!isPrivateKeyFile(source)) {
            throw IllegalArgumentException("not a private key: ${source.path}")
        }

        // Validate the format early. This only reads the key header/key pair;
        // encrypted keys are unlocked later during the SSH handshake.
        try {
            JSch().addIdentity(source.absolutePath)
        } catch (e: JSchException) {
            throw IllegalArgumentException(e.message ?: "invalid private key", e)
        }

        val targetDir = if (playerId == null) sharedKeyDir() else playerKeyDir(playerId)
        val target = File(targetDir, source.name)
        val copied = ArrayList<File>()

        if (identityKey(source) != identityKey(target)) {
            source.copyTo(target, overwrite = true)
            copied.add(target)
            restrictPermissions(target)
        } else {
            copied.add(target)
        }

        val publicSource = File(source.path + ".pub")
        if (publicSource.isFile) {
            val publicTarget = File(targetDir, publicSource.name)
            if (identityKey(publicSource) != identityKey(publicTarget)) {
                publicSource.copyTo(publicTarget, overwrite = true)
                copied.add(publicTarget)
            }
        }

        return copied
    }

    fun readPublicKey(privateKey: File): String? {
        val publicKey = File(privateKey.path + ".pub")
        if (!publicKey.isFile || !publicKey.canRead() || publicKey.length() > MAX_KEY_SIZE) {
            return null
        }
        return try {
            publicKey.readText().trim().ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Adds every usable identity to [jsch] and reports what was loaded.
     */
    fun loadIdentities(
        jsch: JSch,
        playerId: UUID?,
        includeLocalKeys: Boolean
    ): LoadResult {
        val candidates = LinkedHashMap<String, Pair<File, Boolean>>()

        fun add(file: File, local: Boolean) {
            if (!isPrivateKeyFile(file)) {
                return
            }
            candidates.putIfAbsent(identityKey(file), file to local)
        }

        if (playerId != null) {
            playerKeyDir(playerId).listFiles()
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { add(it, false) }
        }
        sharedKeyDir().listFiles()
            ?.sortedBy { it.name.lowercase() }
            ?.forEach { add(it, false) }

        if (includeLocalKeys) {
            detectLocalKeys().forEach { add(it, true) }
        }

        val loaded = ArrayList<LoadedKey>()
        val failures = ArrayList<LoadFailure>()

        for ((_, entry) in candidates) {
            val (file, local) = entry
            try {
                val publicKey = File(file.path + ".pub")
                if (publicKey.isFile) {
                    try {
                        jsch.addIdentity(file.absolutePath, publicKey.absolutePath, null)
                    } catch (_: JSchException) {
                        // A stale or malformed .pub file should not prevent the
                        // private key from being used.
                        jsch.addIdentity(file.absolutePath)
                    }
                } else {
                    jsch.addIdentity(file.absolutePath)
                }
                loaded.add(LoadedKey(file, local))
            } catch (e: Exception) {
                val message = e.message?.let {
                    if (it.contains("[B@")) "invalid private key format" else it
                } ?: "unknown error"
                failures.add(LoadFailure(file, message))
            }
        }

        return LoadResult(loaded, failures)
    }

    private fun identityKey(file: File): String = try {
        file.canonicalPath
    } catch (_: Exception) {
        file.absolutePath
    }

    private fun restrictPermissions(file: File) {
        try {
            Files.setPosixFilePermissions(
                file.toPath(),
                PosixFilePermissions.fromString("rw-------")
            )
        } catch (_: Exception) {
            // Not a POSIX file system (e.g. Windows); nothing else to do.
        }
    }
}
