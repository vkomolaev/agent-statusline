package com.vicont.agentstatusline

import com.google.gson.GsonBuilder
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import java.io.IOException
import java.io.StringReader
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readText

class SetupException(message: String, cause: Throwable? = null) : Exception(message, cause)

private const val KEY = "statusLine"
private val GSON = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create()

/** Puts the script from [dir] in front of the status line command in agent settings, and takes it back out. */
class StatusLineSetup(private val dir: Path, private val beforeReplace: () -> Unit = {}) {
    private val script = dir.resolve("statusline.sh")

    fun isConnected(settings: Path): Boolean =
        try { settings.exists() && isOurs(parse(settings, settings.readText()), settings.toRealPath()) } catch (_: Exception) { false }

    fun connect(agent: Agent, settings: Path) = guarded(settings) {
        Files.createDirectories(dir)
        privately(script, StatusLineSetup::class.java.getResource("/statusline.sh")!!.readText())
        edit(settings) { root, target ->
            if (isOurs(root, target)) return@edit false
            val existingCommand = root.obj(KEY)?.text("command")
            if (existingCommand != null && (quote(script) in existingCommand || script.toString() in existingCommand)) {
                throw SetupException("The status line in $settings was customized after connecting; restore or remove its plugin command before reconnecting")
            }
            val previous = root.obj(KEY)
            val key = key(target)
            val commandFile = dir.resolve("$key.sh")
            val command = previous?.text("command")?.takeIf { previous.get("enabled")?.toString() != "false" }
            privately(dir.resolve("$key.json"), GSON.toJson(JsonObject().apply {
                addProperty("settings", target.toString())
                add(KEY, root.get(KEY) ?: JsonNull.INSTANCE)
                addProperty("existed", root.has(KEY))
            }))
            if (command != null) privately(commandFile, command + "\n") else Files.deleteIfExists(commandFile)
            root.add(KEY, (previous?.deepCopy() ?: JsonObject()).apply {
                addProperty("type", "command")
                addProperty("command", installedCommand(agent, target))
                if (agent == Agent.ANTIGRAVITY) addProperty("enabled", true)
            })
            true
        }
    }

    fun disconnect(settings: Path) = guarded(settings) {
        if (settings.exists()) edit(settings) { root, target ->
            if (!isOurs(root, target)) return@edit false
            val saved = dir.resolve("${key(target)}.json")
            val state = if (saved.exists()) parse(saved, saved.readText()) else throw SetupException("Previous status line not found: $saved")
            if (state.get("existed").asBoolean) root.add(KEY, state.get(KEY)) else root.remove(KEY)
            true
        }
    }

    /** Applies [change] to fresh content and replaces the file atomically; starts over if somebody else wrote to it. */
    private fun edit(settings: Path, change: (JsonObject, Path) -> Boolean) {
        val target = if (Files.exists(settings, LinkOption.NOFOLLOW_LINKS)) settings.toRealPath() else settings.toAbsolutePath()
        repeat(5) {
            val before = if (target.exists()) target.readText() else null
            val root = if (before == null) JsonObject() else parse(settings, before)
            if (!change(root, target)) return
            // Only the state before connecting is worth keeping.
            if (before != null && !isOurs(parse(settings, before), target)) privately(dir.resolve("${key(target)}.backup.json"), before)
            val temp = Files.createTempFile(target.parent, ".${target.name}", ".tmp")
            try {
                Files.writeString(temp, GSON.toJson(root) + if (before == null || before.endsWith("\n")) "\n" else "")
                if (before != null) Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target))
                beforeReplace()
                if ((if (target.exists()) target.readText() else null) == before) {
                    Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING)
                    return
                }
            } finally {
                Files.deleteIfExists(temp)
            }
        }
        throw SetupException("$settings keeps changing, try again")
    }

    private fun guarded(settings: Path, action: () -> Unit) {
        try {
            action()
        } catch (e: IOException) {
            throw SetupException("Cannot update $settings: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    private fun installedCommand(agent: Agent, target: Path) =
        "sh ${quote(script)} ${agent.command} ${quote(dir.resolve("${key(target)}.sh"))}"

    private fun isOurs(root: JsonObject, target: Path): Boolean {
        val command = root.obj(KEY)?.text("command") ?: return false
        return CONNECTABLE.any { command == installedCommand(it, target) }
    }

    private fun parse(file: Path, text: String): JsonObject =
        try {
            JsonParser.parseReader(JsonReader(StringReader(text)).apply { strictness = Strictness.STRICT }) as JsonObject
        } catch (e: RuntimeException) {
            throw SetupException("$file is not valid JSON, nothing was changed", e)
        }

    private fun key(target: Path) =
        MessageDigest.getInstance("SHA-256").digest(target.toString().toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    private fun quote(path: Path) = path.toString().let { if (it.matches(Regex("[\\w@%+=:,./-]+"))) it else "'${it.replace("'", "'\\''")}'" }

    /** Settings may hold tokens, so the copies are readable only by their owner. */
    private fun privately(file: Path, text: String) {
        val temp = Files.createTempFile(dir, "new", null, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        try {
            Files.writeString(temp, text)
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
