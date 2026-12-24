package com.vicont.agentstatusline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

class StatusLineSetupTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val root by lazy { temp.root.toPath().toRealPath() }
    private val setup by lazy { StatusLineSetup(root.resolve("my store")) }
    private val file by lazy { root.resolve("settings.json") }
    private val original = """
        {
          "env": {
            "A": "<b> é",
            "N": 1.50
          },
          "statusLine": {
            "type": "command",
            "command": "printf 'old '; cat",
            "padding": 0
          },
          "empty": []
        }
    """.trimIndent() + "\n"

    private fun settings(text: String = original): Path = Files.writeString(file, text)

    private fun command(path: Path = file) = parseObject(Files.readString(path))!!.obj("statusLine")!!.text("command")!!

    private fun run(shell: String, command: String, input: String, vararg env: Pair<String, String>): String {
        val process = ProcessBuilder(shell, "-c", command).redirectErrorStream(true).apply { environment().remove(STATUS_FILE_ENV); environment() += env }.start()
        process.outputStream.use { it.write(input.toByteArray()) }
        val output = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(10, TimeUnit.SECONDS))
        return output
    }

    @Test
    fun `connect wraps the command and disconnect restores the file`() {
        settings()
        setup.connect(Agent.CLAUDE, file)
        assertTrue(setup.isConnected(file))
        val connected = Files.readString(file)
        assertTrue("\"A\": \"<b> é\"" in connected && "\"N\": 1.50" in connected && "\"padding\": 0" in connected)
        setup.connect(Agent.CLAUDE, file)
        assertEquals(connected, Files.readString(file))
        setup.disconnect(file)
        assertEquals(original, Files.readString(file))
        val backup = Files.list(root.resolve("my store")).use { files -> files.filter { "$it".endsWith(".backup.json") }.toList().single() }
        assertEquals(original, Files.readString(backup))
    }

    @Test
    fun `script saves the record and runs the previous command`() {
        settings()
        setup.connect(Agent.CLAUDE, file)
        val input = "{\"a\":\"\\\\n %s\"}\n"
        for (shell in listOf("/bin/sh", "/bin/dash").filter { Files.exists(Path.of(it)) }) {
            val target = root.resolve("data dir$shell/tab.json")
            assertEquals("old $input", run(shell, command(), input, STATUS_FILE_ENV to "$target"))
            val saved = target.resolveSibling("${target.fileName}.claude")
            assertEquals(input, Files.readString(saved))
            assertEquals(1L, Files.list(target.parent).use { it.count() })
            assertEquals("old $input", run(shell, command(), input, STATUS_FILE_ENV to "/dev/null/x/y.json"))
            assertEquals("old $input", run(shell, command(), input))
        }
    }

    @Test
    fun `no previous command means no output and no key afterwards`() {
        settings("{}\n")
        setup.connect(Agent.CLAUDE, file)
        assertEquals("", run("/bin/sh", command(), "{}"))
        setup.disconnect(file)
        assertEquals("{}\n", Files.readString(file))
        val missing = root.resolve("new.json")
        setup.connect(Agent.CLAUDE, missing)
        assertTrue(setup.isConnected(missing))
    }

    @Test
    fun `disabled antigravity line stays silent and is restored`() {
        val disabled = "{\n  \"statusLine\": {\n    \"command\": \"echo old\",\n    \"enabled\": false\n  }\n}"
        settings(disabled)
        setup.connect(Agent.ANTIGRAVITY, file)
        assertTrue("\"enabled\": true" in Files.readString(file))
        assertEquals("", run("/bin/sh", command(), "{}"))
        setup.disconnect(file)
        assertEquals(disabled, Files.readString(file))
    }

    @Test
    fun `invalid JSON is left alone`() {
        for (text in listOf("{\"a\": 1,}", "{ // note\n}", "", "[]")) {
            settings(text)
            val error = assertThrows(SetupException::class.java) { setup.connect(Agent.CLAUDE, file) }
            assertTrue(error.message!!.contains(file.toString()))
            assertEquals(text, Files.readString(file))
        }
    }

    @Test
    fun `a change made meanwhile is kept`() {
        settings("{}")
        var changes = 0
        StatusLineSetup(root.resolve("store")) { if (changes++ == 0) settings("{\"other\": true}") }.connect(Agent.CLAUDE, file)
        assertTrue(parseObject(Files.readString(file))!!.get("other").asBoolean)
        assertTrue("statusline.sh" in command())
    }

    @Test
    fun `a failed write leaves the file intact`() {
        val folder = Files.createDirectory(root.resolve("locked"))
        val locked = Files.writeString(folder.resolve("settings.json"), original)
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"))
        try {
            assertThrows(SetupException::class.java) { setup.connect(Agent.CLAUDE, locked) }
            assertEquals(original, Files.readString(locked))
        } finally {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"))
        }
    }

    @Test
    fun `a symbolic link stays a link`() {
        settings()
        val link = Files.createSymbolicLink(root.resolve("link.json"), file)
        setup.connect(Agent.CLAUDE, link)
        assertTrue(Files.isSymbolicLink(link))
        assertTrue(setup.isConnected(file))
        setup.disconnect(link)
        assertTrue(Files.isSymbolicLink(link))
        assertEquals(original, Files.readString(file))
    }

    @Test
    fun `disconnect keeps a command set by the user`() {
        settings()
        setup.connect(Agent.CLAUDE, file)
        settings("{\"statusLine\": {\"command\": \"mine\"}}")
        setup.disconnect(file)
        assertEquals("mine", command())
        assertFalse(setup.isConnected(file))
    }

    @Test
    fun `customized wrapper is preserved on disconnect and rejected on reconnect`() {
        settings()
        setup.connect(Agent.CLAUDE, file)
        val changed = parseObject(Files.readString(file))!!
        changed.obj("statusLine")!!.addProperty("command", command() + " | cat")
        settings(changed.toString())
        val before = Files.readString(file)
        setup.disconnect(file)
        assertEquals(before, Files.readString(file))
        assertThrows(SetupException::class.java) { setup.connect(Agent.CLAUDE, file) }
        assertEquals(before, Files.readString(file))
    }

    @Test
    fun `apostrophes in the script path survive reconnect and disconnect`() {
        settings()
        val quotedSetup = StatusLineSetup(root.resolve("O'Neil store"))
        quotedSetup.connect(Agent.CLAUDE, file)
        assertTrue(quotedSetup.isConnected(file))
        val connected = Files.readString(file)
        quotedSetup.connect(Agent.CLAUDE, file)
        assertEquals(connected, Files.readString(file))
        assertEquals("old {}", run("/bin/sh", command(), "{}"))
        quotedSetup.disconnect(file)
        assertEquals(original, Files.readString(file))
    }

}
