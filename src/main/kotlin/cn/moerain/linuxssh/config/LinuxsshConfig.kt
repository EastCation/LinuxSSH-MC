package cn.moerain.linuxssh.config

import com.google.gson.GsonBuilder
import net.fabricmc.loader.api.FabricLoader

/**
 * Configuration class for the LinuxSSH mod
 */
object LinuxsshConfig {
    // Configuration options
    var deleteHostFingerprint: Boolean = false
    
    // SSH Key Management options
    var enableKeyGeneration: Boolean = true
    var showPublicKeyPassword: Boolean = false
    var useLocalSshKeys: Boolean = true

    private val configFile = FabricLoader.getInstance().configDir.resolve("linuxssh.cfg").toFile()
    private val gson = GsonBuilder().setPrettyPrinting().create()

    /**
     * Data class to represent the configuration for serialization
     */
    private data class ConfigData(
        val deleteHostFingerprint: Boolean,
        val enableKeyGeneration: Boolean,
        val showPublicKeyPassword: Boolean,
        // Nullable so configuration files written by older versions keep the
        // default value for options they do not contain.
        val useLocalSshKeys: Boolean? = null
    )

    /**
     * Load the configuration from file
     */
    fun load() {
        if (!configFile.exists()) return
        
        try {
            configFile.bufferedReader().use { reader ->
                val loaded = gson.fromJson(reader, ConfigData::class.java)
                if (loaded != null) {
                    deleteHostFingerprint = loaded.deleteHostFingerprint
                    enableKeyGeneration = loaded.enableKeyGeneration
                    showPublicKeyPassword = loaded.showPublicKeyPassword
                    loaded.useLocalSshKeys?.let { useLocalSshKeys = it }
                }
            }
        } catch (e: Exception) {
            println("Failed to load LinuxSSH config: ${e.message}")
            e.printStackTrace()
        }
    }

    /**
     * Save the configuration to file
     */
    fun save() {
        try {
            if (!configFile.parentFile.exists()) {
                configFile.parentFile.mkdirs()
            }
            
            val data = ConfigData(
                deleteHostFingerprint,
                enableKeyGeneration,
                showPublicKeyPassword,
                useLocalSshKeys
            )
            
            configFile.bufferedWriter().use { writer ->
                gson.toJson(data, writer)
            }
        } catch (e: Exception) {
            println("Failed to save LinuxSSH config: ${e.message}")
            e.printStackTrace()
        }
    }
}