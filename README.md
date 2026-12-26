# Agent Status Line

A free, open-source WebStorm plugin that shows context usage and rate limits for Claude Code, Codex and Antigravity CLI, right below each terminal tab.

![The panel for Claude Code, Codex and Antigravity CLI](docs/screenshots/1-panel.png)

- **Context against your own budget**, 150k tokens by default. A session using 150k tokens fills only 15% of a 1M context window, but reaches 100% of your chosen budget.
- **5-hour and weekly limits** with the time until reset.
- **Model name and reasoning effort.**
- **A separate panel for each terminal tab.** It appears while the agent runs.

| Color | Context | Limits |
|---|---|---|
| Green | below 80% of the budget | below 60% used |
| Yellow | from 80% | from 60% to 85% |
| Red | from 100%, marked `OVER` | above 85% |

<details>
<summary>See the over-budget warning</summary>

![A 141k-token session exceeds a custom 100k budget](docs/screenshots/2-over-budget.png)

The screenshot uses a custom 100k budget. The default is 150k.

</details>

## Requirements

- WebStorm 2026.3 on macOS. Other JetBrains IDEs are not tested. Windows, WSL and remote development are not supported.
- **Settings | Tools | Terminal | Terminal engine** set to **Reworked**.

## Getting started

1. In **Settings | Plugins | Marketplace**, search for **Agent Status Line** and click **Install**. You can also start from the [plugin page](https://plugins.jetbrains.com/plugin/37722-agent-status-line).
2. Restart WebStorm.
3. Open a new terminal tab and run `claude`, `codex` or `agy`.
4. For Claude Code and Antigravity CLI, click **Connect** in the panel. Codex needs no setup.

**Connect** puts the plugin's script in front of the `statusLine` command in the agent's `settings.json`. Your previous status line keeps working. The script and a backup of the settings are in `~/.agent-status-line`.

**Settings | Tools | Agent Status Line** has the context budget, extra settings folders (for example, a second Claude profile) and the **Connect** and **Disconnect** buttons.

<details>
<summary>See the settings and connection controls</summary>

![Context budget, extra profile folders, and connection controls](docs/screenshots/3-settings.png)

</details>

## Uninstalling

Click **Disconnect** in **Settings | Tools | Agent Status Line** before you remove the plugin. This restores the previous status line unless you have edited the installed command yourself. If you customized it, remove the plugin wrapper from that command manually.

The scripts and backups in `~/.agent-status-line` remain after disconnecting. You can delete this folder after disconnecting every profile and checking that no settings still reference it. If you uninstall without disconnecting, keep the folder so the installed command can still run.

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

The plugin itself makes no network requests, sends no telemetry and does not create copies of conversations. It reads local data:

- **Claude Code and Antigravity CLI:** the JSON they pass to the status line command. It is kept in a temporary file per terminal tab and removed when the agent exits or the tab closes.
- **Codex:** session logs in `~/.codex/sessions` and any extra folders you configure, plus the list of files open in Codex processes (`lsof`). These logs can contain conversations; the plugin extracts model, context and limit information for the panel.
- **Connect and Disconnect:** agent `settings.json` files. Connect saves a full settings backup and the previous status line command in `~/.agent-status-line`. These copies are readable only by your user account, but can include secrets already present in your settings. They remain after Disconnect.

The plugin does not read agent authentication files. Temporary status records can include paths and session identifiers; after an IDE crash, they are cleaned up when a new terminal starts. Do not share status records or settings backups.

If the plugin crashes or freezes the IDE, the IDE can send an error report (stack trace or thread dumps, OS, IDE and plugin versions) to JetBrains Marketplace, where the plugin's author can read it. It is sent automatically only if you enabled automatic error reports in the IDE; otherwise the IDE asks you first.

## Report a problem

[Open an issue](https://github.com/vkomolaev/agent-statusline/issues) with your WebStorm, plugin and agent versions, what the panel shows and what you expected. Session logs and settings files can contain private data, so do not attach them.

## Without the plugin

`terminal/` has status lines that work in any terminal. They need `jq` and are tested on macOS.

- **Claude Code:** in `~/.claude/settings.json` set `"statusLine": {"type": "command", "command": "/path/to/terminal/claude.sh"}`. Budget: `CLAUDE_CTX_WARN_TOKENS`.
- **Antigravity CLI:** in `~/.gemini/antigravity-cli/settings.json` set `"statusLine": {"type": "command", "command": "/path/to/terminal/antigravity.sh", "enabled": true}`. Budget: `AGY_CTX_WARN_TOKENS`.
- **Codex:** merge `terminal/codex.toml` into `~/.codex/config.toml`. This is the built-in Codex line, without the 150k budget bar.

## Development

To build the plugin, you need Git and Java 25:

```sh
git clone https://github.com/vkomolaev/agent-statusline.git
cd agent-statusline/plugin
./gradlew buildPlugin
```

To install your build, open **Settings | Plugins**, choose **Install Plugin from Disk…** in the gear menu and pick the zip from `plugin/build/distributions`.

Run all checks from the repository root:

```sh
terminal/check.sh
cd plugin && ./gradlew check buildPlugin verifyPlugin
```

The first build downloads WebStorm and any missing Java 25 toolchain. On Apple Silicon, run Gradle with an ARM build of Java, otherwise the tests do not start. To use an installed WebStorm, add `-PwebstormPath=/Applications/WebStorm.app`. `fixtures/` has synthetic sample data for each agent.

This is an independent project, not affiliated with the makers of these agents. [MIT license](LICENSE).
