# Change Log

Changes to Calva Backseat Driver

## [Unreleased]

## [v0.0.50] - 2026-11-29

- Fix: [`clojure_edit_files` results are long when an edit went well](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/75)

## [v0.0.49] - 2026-11-27

- Update info aboyt Awesome Backseat Driver in bundled skills

## [v0.0.48] - 2026-11-27

- Fix: A failed MCP server start shows no error message
- Fix: A failed Cursor registration from the command shows no message
- Fix: Cursor registrations are not written to the MCP server log
- Tools called through the Language Model API now refuse a blank session key for load file matching the MCP server's behaviour
- Tools called through the Language Model API now refuse a tool whose setting is off, matching the MCP server's behaviour
- Fix: [An edit to the file in the active editor can leave the buffer unsaved](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/72). An edit comes back when VS Code has saved the file, format on save included
- Fix: Text after an image, and a second image in the same result, are taken as part of the first image
- Fix: The start message's copy buttons don't work
- Fix: Skill descriptions are listed with YAML quotes retained
- Fix: A failed start when the server is already listening leaves the socket open
- Removed when-contexts `calva-backseat-driver/starting?` and `calva-backseat-driver/stopping?` (they were never used for anything)
- Each time the MCP server starts, it installs Backseat Driver's skills in `~/.config/vscode-mcp/skills/calva-backseat-driver/`, for the user (or agent) to symlink
- The `backseat-driver` and `editing-clojure-files` skills are always provided. (Settings removed)
- Fix: Starting or stopping the MCP server while it is still starting can leave the server half started
- Fix: The output log query examples in the `backseat-driver` skill use regex literals, which doesn't work
- For contributors: the e2e suite can run in another editor, such as Cursor, with `bb run-e2e-tests-ws --local --vscode-executable <path>`

## [v0.0.47] - 2026-11-25

- Fix: [Generated ECA config fails on Windows: ${env:HOME} is unset](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/74)

## [v0.0.46] - 2026-11-22

- Support starting the MCP server without specififying port file for harnesses running inside VS Code

## [v0.0.45] - 2026-10-18

- Fix: [clojure_edit_files leaves active editor buffer unsaved](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/72)

## [v0.0.44] - 2026-09-19

- Fix: [Generated ECA config has hardcoded absolute path to MCP port file](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/70) (depends on vscode-mcp #3)

## [v0.0.43] - 2026-09-19

- [Stop writing MCP port under .calva](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/68)

## [v0.0.42] - 2026-09-10

- [Prettify Backseat Driver “owned” ECA config](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/67)

## [v0.0.41] - 2026-09-09

- [Create MCP wrapper port files in a stable directory](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/66)

## [v0.0.40] - 2026-08-28

- [Add an MCP server registry so external agents can discover running Backseat Driver windows](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/63). The registry has an AI agent interface, mainly through:
  - **bb list**: Discover and find connect information. *Ask your AI agent to connect you, and it will do it.*
  - **bb mcp**: A one-request-at-the-time command that speaks MCP-ish. For bots and agents that can't run an MCP connector on the VS Code machine (e.g. Grok Bots, at the time of this writing)

## [v0.0.39] - 2026-07-25

- Auto-register MCP server with [ECA](https://eca.dev/) (project-local `.eca/config.json`) when `calva-backseat-driver.autoRegisterEcaMcp` is enabled (default `true`)

## [v0.0.38] - 2026-07-07

- The MCP default host explicitly set to `127.0.0.1`
  - Setting added for selecting MCP host
- The MCP default port changes from `1664` to `0` (random available port)
- Isolate and stabilize Cursor auto-registered MCP servers per VS Code window
- Add command for registering the MCP server with Cursor on demand

## [v0.0.37] - 2026-06-22

- Backseat Driver is now also a Cursor extension making its Clojure tools available to the agent with Zero Config.

## [v0.0.36] - 2026-06-21

- Update the evaluation tool to handle targeting of shadow-cljs runtimes
- Update the REPL output log tool to include build and runtime for shadow-cljs evaluations
- No info toast on auto-start of the MCP server
- MCP REPL evaluation is enabled by default; set `calva-backseat-driver.enableMcpReplEvaluation` to `false` to opt out

## [v0.0.35] - 2026-06-07

- Fix MCP request hanging on errors downstream
- Fix MCP server occasionally hanging on large responses or when several requests arrive at once

## [v0.0.34] - 2026-05-17

- [One (multi-)edit tool to rule them all](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/58)
  - Adds `clojure_edit_files` tool, replacing: `replace_top_level_form`, `insert_top_level_form`, `clojure_create_file`, `clojure_append_code`
  - Supports multiple edits over multiple files in one batch
  - Built-in bottom-up sort order for insert and replace

## [v0.0.33] - 2026-05-15

- [Make editing tools headless](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/57)

## [v0.0.32] - 2026-05-10

- MCP server: Fix `input` param schema for log tool

## [v0.0.31] - 2026-04-30

- Workaround: VS Code is not exposing bundled skills in a way that the agent can consume, duplicating them as instructions for now
  - https://github.com/microsoft/vscode/issues/313263
- Fix: Structural editor leaving extra blank lines behind

## [v0.0.30] - 2026-04-26

- [Add `clojure_load_file` tool — loads and evaluates entire Clojure files through Calva's connected REPL (requires Calva >= 2.0.576)](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/28)
- Fix: [The output log tool can return to many images, stopping the agent in its tracks](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/51)

## [v0.0.29] - 2026-04-22

- Return image data as images to the agent, both from the evaluation and output log tool

## [v0.0.28] - 2026-04-04

- Use Datascript, including datalog for the REPL Output Log tool
- Persist evaluations from the REPL Output Log across Extension Host restarts

## [v0.0.27] - 2026-03-30

- Provide Backseat Driver instructions for the AI
- Update provided skills
- Add information about [Awesome Backseat Driver](https://github.com/BetterThanTomorrow/awesome-backseat-driver)
- Fix: [Version >= 0.0.26 is not compatible with Cursor, Windsurf, possibly other forks](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/50)
- [Add Antigravity configuration](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/49)

## [v0.0.26] - 2026-03-23

- Leverage Calva's Who's evaluating API, in both the evaluation and REPL output tools
- Provide Backseat Driver Skill to Copilot and MCP (opt-out)
- Provide Clojure Editing Skill to Copilot and MCP (opt-out)

## [v0.0.25] - 2025-12-15

- [Make Backseat driver compatible with multi-repl-sessions Calva](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/47)

## [v0.0.24] - 2025-10-31

- [Restrict the depth and length of evaluation results](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/45)

## [v0.0.23] - 2025-10-25

- [Avoid using potentially incorrectly auto-balanced code in evaluations and edits](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/41)
- Fix: [Insert and replace top level forms doesn't work on one-line forms ending in a line comment](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/43)

## [v0.0.22] - 2025-10-01

- Fix: [Evaluation tool not available in v0.0.21](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/39)

## [v0.0.21] - 2025-09-30

- [Make the structural editing tools return file context when the tool call is invalid](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/37)
  - Add user settings/configurability: `calva-backseat-driver.editor.fuzzyLineTargetingPadding` and `calva-backseat-driver.editor.lineContextResponsePadding`

## [v0.0.20] - 2025-09-11

- [Update tool ids to qualify them as Clojure](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/34)
- [Remove Human Intelligence tool](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/35)

## [v0.0.19] - 2025-09-11

- Fix: [The structural insert/replace top-level forms tools do not prevent editing non-top-level forms](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/32)
- [Add tool for creating files](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/30)
- [Add tool for appending top-level forms to a file](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/31)

## [v0.0.18] - 2025-08-21

- [Remove default copilot instructions settings](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/24)
- [Improve instructions to agents for the structural editing tools](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/27)

## [v0.0.17] - 2025-08-13

- [Balance brackets before evaluating code](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/25)

## [v0.0.16] - 2025-08-12

- [Human Intelligence input box closes when focus is lost (should persist)](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/22)

## [v0.0.15] - 2025-07-01

- [Limit the lines of REPL output to be passed to the AI by the REPL output tool](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/20)

## [v0.0.14] - 2025-06-22

- [Add human intelligence tool, for the agent to ask the human for guidance](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/17)
- [Place MCP stdio wrapper script in user home Calva config directory](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/15)

## [v0.0.13] - 2025-05-28

- [Add replace-top-level-form structural editing tool](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/12)
- [Add insert-top-level-form structural editing tool](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/12)
- [Enable REPL Tool for CoPilot by default (keep disabled default for MCP)](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/14)

## [v0.0.12] - 2025-05-22

- [Add `requests/list` MCP op](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/9)

## [v0.0.11] - 2025-05-12

- Clarify instructions to AI of how to use the Bracket Balancer tool

## [v0.0.10] - 2025-05-10

- Use preconfigured port for the MCP server
- Make the stdio wrapper script accept either a port or a port file

## [v0.0.9] - 2025-05-09

- [The MCP stdio script crashes when Claude Desktop uses it](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/7)
- Remove `parenTrails` from Bracket Balancer result

## [v0.0.8] - 2025-05-08

- Try improve tool usage descriptions for the AI.

## [v0.0.7] - 2025-05-08

- [Add tool for balancing brackets](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/6)

## [v0.0.6] - 2025-05-08

- Fix: [Enable for Cursor install and use](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/5)

## [v0.0.5] - 2025-05-07

- Fix: [The MCP server doesn't work with the released VSIX](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/2)
- [Help the MCP user figure out the stdio server start command](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/3)
- [Add configuration for auto-starting the MCP server](https://github.com/BetterThanTomorrow/calva-backseat-driver/issues/4)

## [v0.0.4] - 2025-05-06

- Fix: Missing user title for Output log tool
- Downbump VS Code version dependency to `1.98.0`, because Windsurf uses that

## [v0.0.3] - 2025-05-04

- Fix misconfiguration of get_symbol_info replSessionKey (for realz)
- Auto-activate in Clojure projects

## [v0.0.2] - 2025-05-03

- Fix misconfiguration of get_symbol_info replSessionKey

## [v0.0.1] - 2025-05-03

- **Initial Release**, WIP af
- **Tool**: Clojure Code Evaluation
- **Tool**: Symbol info lookup
- **Tool**: Clojuredocs lookup
- **Tool**: REPL Output log
- **Resource** (experimental): Symbol info lookup
- **Resource** (experimental): Clojuredocs lookup
