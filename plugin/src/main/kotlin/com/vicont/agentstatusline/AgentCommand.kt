package com.vicont.agentstatusline

private val ASSIGNMENT = Regex("[A-Za-z_][A-Za-z0-9_]*\\+?=.*", RegexOption.DOT_MATCHES_ALL)

/** The agent a shell command line starts, or `null`. */
fun agentOfCommand(command: String, aliases: Map<String, String> = emptyMap()): Agent? {
    var line = command
    val expanded = mutableSetOf<String>()
    while (true) {
        val program = firstProgram(line) ?: return null
        val alias = aliases[program]
        if (alias == null || !expanded.add(program)) return agentOfProgram(program)
        line = alias
    }
}

fun agentOfProgram(path: String): Agent? = Agent.entries.find { it.command == path.substringAfterLast('/') }

private val INTERPRETERS = setOf("node", "bun", "sh", "bash", "zsh", "dash")

/** The agent behind a process: npm installs run as `node …/claude`, native Claude as `…/claude/versions/N`. */
fun agentOfProcess(executable: String?, arguments: List<String>): Agent? {
    if (executable == null) return null
    if ("app-server" in arguments || "/app-server-daemon/" in executable) return null
    if (executable.contains("/claude/versions/")) return Agent.CLAUDE
    return agentOfProgram(executable)
        ?: arguments.firstOrNull { !it.startsWith("-") }?.takeIf { executable.substringAfterLast('/') in INTERPRETERS }?.let(::agentOfProgram)
}

private fun firstProgram(line: String): String? = words(line).firstOrNull { !ASSIGNMENT.matches(it) }

/** Splits the first simple command into words, honouring quotes and backslashes. */
private fun words(line: String): List<String> {
    val words = mutableListOf<String>()
    val word = StringBuilder()
    var started = false
    var quote: Char? = null
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            quote != null && c == quote -> quote = null
            c == '\\' && quote != '\'' && i + 1 < line.length -> { word.append(line[++i]); started = true }
            quote != null -> word.append(c)
            c == '\'' || c == '"' -> { quote = c; started = true }
            c.isWhitespace() || c in ";|&" -> {
                if (started) words += word.toString()
                word.clear(); started = false
                if (words.isNotEmpty() && !c.isWhitespace()) return words
            }
            else -> { word.append(c); started = true }
        }
        i++
    }
    if (started) words += word.toString()
    return words
}
