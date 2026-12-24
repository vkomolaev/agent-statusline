# Agent Status Line

A WebStorm plugin that shows context size and rate limits right under the terminal, for Claude Code, Codex and Antigravity CLI.

![The panel for Claude Code, Codex and Antigravity CLI](docs/screenshots/1-panel.png)

- **Context against your own budget**, 150k tokens by default. On a 1M model, 150k reads as a harmless "15%", so a chat that has grown too long is easy to miss.
- **5-hour and weekly limits** with the time until reset.
- **Model name and reasoning effort.**
- **A separate panel for each terminal tab.** It appears while the agent runs.

| Color | Context | Limits |
|---|---|---|
| Green | below 80% of the budget | below 60% used |
| Yellow | from 80% | from 60% to 85% |
| Red | from 100%, marked `OVER` | above 85% |

## Requirements

- WebStorm 2026.3 on macOS. Other JetBrains IDEs are not tested. Windows, WSL and remote development are not supported.
- **Settings | Tools | Terminal | Terminal engine** set to **Reworked**.

## Getting started

The plugin is not on JetBrains Marketplace yet, so build it and install it from disk:

1. Run `cd plugin && ./gradlew buildPlugin`.
2. In **Settings | Plugins**, open the gear menu, choose **Install Plugin from Disk…** and pick the zip from `plugin/build/distributions`.
3. Open a new terminal tab and run `claude`, `codex` or `agy`.
4. For Claude Code and Antigravity CLI, click **Connect** in the panel. Codex needs no setup.

**Connect** puts the plugin's script in front of the `statusLine` command in the agent's `settings.json`. Your previous status line keeps working. The script and a backup of the settings are in `~/.agent-status-line`.

**Settings | Tools | Agent Status Line** has the context budget, extra settings folders (for example, a second Claude profile) and the **Connect** and **Disconnect** buttons.

## Uninstalling

Click **Disconnect** in **Settings | Tools | Agent Status Line** before you remove the plugin. If you forget, your status line still works as long as `~/.agent-status-line` stays in place.

## FAQ

**There is no panel.**
Open a new terminal tab: agents started before the plugin was installed are not tracked. Also check that the terminal engine is **Reworked**.

**The panel says "Waiting for the first reply" and does not change.**
Send a message to the agent. If nothing changes, look for a `statusLine` in the project's own Claude settings: it overrides the one the plugin connects to.

**The context disappeared after `/compact`.**
Claude Code does not report the new size right away. It comes back after the next reply.

**The panel says "Context hidden: cannot tell which Codex session runs in this tab".**
By default Codex keeps all sessions in one background process, so two sessions in the same folder cannot be told apart. The panel then shows only the limits until the agent exits. The same happens after you start a new session inside Codex. Run `codex --no-daemon` for an exact match.

**The panel shows the context of another Codex.**
A Codex running in the same folder in another terminal can appear briefly, for the same reason. `codex --no-daemon` helps here too.

**There are no limits.**
The agent does not always report them, for example when you pay per API use. The panel hides what it does not know.

## Privacy

The plugin makes no network requests, does not open the agents' token files and does not store conversations. It reads:

- **Claude Code and Antigravity CLI:** the JSON they pass to the status line command. It is kept in a temporary file per terminal tab and removed when the agent exits or the tab closes.
- **Codex:** session logs in `~/.codex/sessions`, and the list of files open in Codex processes (`lsof`).

## Report a problem

[Open an issue](https://github.com/vkomolaev/agent-statusline/issues) with your WebStorm, plugin and agent versions, what the panel shows and what you expected. Session logs and settings files can contain private data, so do not attach them.

## Without the plugin

`terminal/` has status lines that work in any terminal. They need `jq` and are tested on macOS.

- **Claude Code:** in `~/.claude/settings.json` set `"statusLine": {"type": "command", "command": "/path/to/terminal/claude.sh"}`. Budget: `CLAUDE_CTX_WARN_TOKENS`.
- **Antigravity CLI:** in `~/.gemini/antigravity-cli/settings.json` set `"statusLine": {"type": "command", "command": "/path/to/terminal/antigravity.sh", "enabled": true}`. Budget: `AGY_CTX_WARN_TOKENS`.
- **Codex:** merge `terminal/codex.toml` into `~/.codex/config.toml`. This is the built-in Codex line, without the 150k budget bar.

## Development

    terminal/check.sh
    cd plugin && ./gradlew check buildPlugin verifyPlugin

The first build downloads WebStorm and Java 25. On Apple Silicon, run Gradle with an ARM build of Java, otherwise the tests do not start. To use an installed WebStorm, add `-PwebstormPath=/Applications/WebStorm.app`. `fixtures/` has synthetic sample data for each agent.

This is an independent project, not affiliated with the makers of these agents. [MIT license](LICENSE).
