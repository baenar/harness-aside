# Harness Aside — Project Architecture & Agent Guidelines

## 1. Vision & Goals

**Harness Aside** is an IntelliJ Platform plugin designed to integrate AI coding CLI harnesses into a dedicated, distraction-free environment.

* **Right-Docked Dedicated Workspace**: Embeds AI harnesses directly in a dedicated right-side tool window dock (alongside Gradle/Maven/Database), keeping the primary bottom terminal dock completely free for standard build commands, git workflows, and general shell operations.
* **Single-Session Discipline**: Enforces a strict one-active-tab invariant to eliminate tab clutter. When no harness session is active, a launcher panel is shown.
* **Frictionless Context Sharing**: Provides editor and project view actions to send current file paths and selections directly into the active harness terminal.
* **Minimal, Non-Intrusive Feedback**: Displays status through animated and static tool window icons (custom Manul pixel art) that convey harness activity without stealing focus or interrupting flow.

---

## 2. Current Functionalities

### Harness Launcher & Tab Lifecycle
* **Launcher Panel (`HarnessLauncherPanel`)**: An empty-state Swing UI displayed when no harness is active. Lists registered harnesses from `HarnessRegistry` with one-click launch buttons.
* **Session Modes (`HarnessToolWindowUi`)**: The tool window always holds exactly one content. In single-session mode (the default) it is the launcher panel or one terminal; the circular-arrow title action ends the session and returns to the launcher. "Multiple Sessions" in the options menu switches the project to multi-session mode (asking first when that ends running sessions). The header shows plain text (`running <harness>`), not a tab.
* **Multi-Session Tabs (`MultiSessionPanel`)**: A scrollable strip of tabs, one terminal each, with "+" for a new tab and "–" (shown on hover) to close one. A new tab shows the launcher. Each tab has a seed (`HarnessTabsState`, in the per-user workspace file) that picks its manul; the manul shows that session's status, and the tool window button stays still. Tabs come back after an IDE restart and start their terminal when first selected; a Claude tab is pinned to its own session id (`--session-id`, then `-r`).
* **Generated Manuls (`ManulComposer`, `ManulIcon`)**: `ManulComposer` composes a manul from a seed and renders it as SVG, which `ManulIcon` draws with Java2D. A tab's manul is painted with its harness's `manulInk`, so the harness is recognisable at a glance: Claude's orange, Antigravity's gradient, Mistral's five flat bands, OpenCode's white with a shadow, the theme gray for a plain terminal or the launcher.

### Claude Code Harness Integration
* **CLI Execution (`ClaudeHarness`)**: Launches or resumes Claude Code CLI sessions (`claude` or `claude -c`, depending on whether the project has a session to continue) inside the embedded JetBrains terminal widget.
* **Session Storage Discovery (`ClaudeSessions`)**: Automatically resolves Claude session paths and transcripts across Linux, native Windows, and WSL environments (translating Windows UNC paths such as `\\wsl$\` and `\\wsl.localhost\`).
* **Interrupt Detection (`ClaudeInterruptKeys`)**: Detects interrupt signals (e.g., Ctrl+C) to reset the status icon back to idle.

### Antigravity CLI Harness Integration
* **CLI Execution (`AntigravityHarness`)**: Launches Antigravity CLI sessions (`agy`) inside the dedicated terminal tool window using the Antigravity brand icon.
* **Push-Based Hook Configuration (`AntigravityStatusHooks`)**: Generates and merges lifecycle hooks into global `~/.gemini/config/hooks.json` (`SessionStart`, `PreInvocation`, `PreToolUse`, `PostToolUse`, `Stop`) with guarded curl status webhooks. The commands are written per target: POSIX `sh` syntax for Linux/macOS/WSL, and a quote-free `cmd.exe` variant (`curl.exe`, `%VAR%`, always `exit 0`) for native Windows, where `PreToolUse`/`PostToolUse` forward their stdin to `POST /status?event=` and the server classifies the tool/error (`AntigravityHookEvents`).
* **Interrupt Detection**: Wires terminal interrupt signals (Ctrl+C) via `HarnessStatusManager` to reset status icons back to idle.

### Mistral Vibe Harness Integration
* **CLI Execution (`MistralHarness`)**: Launches Mistral Vibe (`vibe`) in the terminal, with its logo as the launcher icon.
* **Push-Based Hook Configuration (`MistralStatusHooks`)**: Writes a marked `[[hooks]]` block at the end of global `~/.vibe/hooks.toml` and replaces only that block on every launch (`session_start`, `pre_agent`, `pre_tool`, `post_tool`, `session_end`, and `notification` matched on `approval_requested`, `question_asked`, `turn_completed`, `turn_failed`). Commands drain stdin and print nothing, since Vibe reads non-empty stdout as a JSON reply. On native Windows Vibe runs hooks in Git Bash or PowerShell, so that variant is one `curl.exe` command valid in both (`--variable` for the port and token, `; exit 0`).

### Push-Based Status Server (`HarnessStatusServer`)
* **Localhost Loopback Server**: An embedded HTTP server built on the standard JDK `com.sun.net.httpserver.HttpServer`, bound to `127.0.0.1` on an ephemeral port.
* **Environment Injection**: Injects `HARNESS_ASIDE_IDE_PORT` and an ephemeral `HARNESS_ASIDE_IDE_TOKEN` into the terminal shell environment at startup. Every terminal gets its own token, which routes its events to its own `SessionStatus`; unknown tokens are rejected.
* **Automatic Hook Configuration (`ClaudeStatusHooks`)**: Merges lightweight HTTP webhook hooks into global `~/.claude/settings.json`, triggering on events (`SessionStart`, `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `Stop`, `Notification`, etc.).
* **Endpoint (`POST /status?state=...`)**: Receives state notifications and updates the IDE tool window header and stripe button on the Event Dispatch Thread (EDT).

### Status Visuals & Animations (`StatusIcons`)
* **States Supported**: `IDLE`, `THINKING`, `EXECUTING_TOOL`, `WAITING`, and `DONE` (idle after a finished turn).
* **Adaptive Theme SVGs**: Separate color palettes for Light (`#6C707E`) and Dark (`#CED0D6`) IDE themes that integrate with IntelliJ's `SvgAttributePatcher`.
* **Animated Feedback**: Custom animated SVG pixel art frames for working and waiting states.
* **Alerts (`AlertOptionAction`)**: Two checkable options in the tool window's options menu play a sound and show a notification. "Sound When Input Needed" fires on entering `WAITING`; when off, a notification appears only if the tool window is hidden. "Sound When Done" fires on `DONE`, unless the user interrupted the turn.

### Editor Context Sharing (`SendSelectionToHarnessAction`)
* **Context Menus**: Appears in the Editor context menu and Project View popup menu.
* **Payload Injection**: Inserts formatted file references and text selections into the active harness terminal.

---

## 3. Coding Practices & Architecture Rules (Zero Bloat Policy)

All code modifications must strictly adhere to the following principles:

### 1. Push-Based Event IPC (Zero CPU at Idle)
* **Never scrape terminal buffers**: Do not poll or read the terminal output stream or parse ANSI escape codes with regular expressions. Dynamic TUI rendering libraries (e.g., Ink, Bubbletea, Curses) continuously rewrite lines, making buffer scraping CPU-intensive, prone to regex deadlocks, and unstable.
* **Zero CPU overhead when idle**: Status reporting must always rely on push-based HTTP webhooks to the embedded loopback server. When the agent is waiting or idle, CPU consumption must remain at **0.00%**.
* **Fail-safe hook commands**: Hook invocations must be non-blocking and fail-safe (`>/dev/null 2>&1 || true`). A failure to connect to the IDE server must never cause the CLI harness process to fail.

### 2. Dependency & Resource Hygiene
* **No unnecessary dependencies**: Rely on the JetBrains Platform SDK and the standard JDK (`java.*`, `com.sun.net.httpserver.*`). Do not introduce heavyweight external networking, JSON, or reactive libraries.
* **Thread safety and EDT rules**: Any code updating Swing components, tool window titles, or icons must execute strictly on the Event Dispatch Thread using `ApplicationManager.getApplication().invokeLater`. Network listening and I/O must remain on background threads.

### 3. Strict Single-Content Invariant
* The tool window must always hold exactly one content element: the launcher panel or the active harness terminal in single-session mode, the `MultiSessionPanel` in multi-session mode.
* Never let platform content tabs accumulate; multi-session tabs live inside `MultiSessionPanel`, only when the user chose that mode.

### 4. Cross-Platform Path Handling
* Never assume a standard POSIX or Windows-only filesystem.
* When interacting with paths, always account for WSL environments, Windows drive letters, and UNC network paths (`\\wsl$\`, `\\wsl.localhost\`).

### 5. Release Versioning
* **Keep `gradle.properties` in sync with the release tag**: every release `vX.Y.Z` must have `version = X.Y.Z` in `gradle.properties`, committed *before* the tag is created. The release workflow takes the version from the tag, but local builds use the file, so a stale value makes them report the wrong version.
* **Order of steps**: bump `gradle.properties` in a commit on `main`, then `git tag -a vX.Y.Z` on that commit and `git push origin vX.Y.Z`.

---

## 4. Planned Roadmap: Embedded MCP Server for PR Swarming

A shared MCP server lets all registered CLI harnesses participate in coordinated PR reviews, with each agent analyzing its own `git worktree` and reporting structured findings into one place.

* **No Docker by default for local swarming**: `git worktree` files reference absolute host repository paths, which break across container mounts and add extra friction on Windows/WSL2 (`\\wsl.localhost\`) while violating the Zero Bloat Policy. Run MCP embedded inside the plugin alongside `/status` on `HarnessStatusServer` (`127.0.0.1`, JDK `HttpServer`, zero extra dependencies, zero CPU at idle), reusing `HARNESS_ASIDE_IDE_PORT` and per-session `HARNESS_ASIDE_IDE_TOKEN` (already forwarded via `WSLENV`) to identify which tab/agent sent each call.

### Implementation Order

#### 1. Embedded MCP Endpoint & Core PR Swarm Contract (MVP)
* **Streamable HTTP / JSON-RPC 2.0 (`/mcp`)**: Expose MCP on the existing `HarnessStatusServer`, rejecting unknown tokens just like `/status`.
* **Core tools**:
  * `get_pr_context()`: Shared source of truth (base/head ref, changed files, diff stat, optional PR description).
  * `register_agent(role, scope, worktree_path)`: Registers each agent's role (e.g., `security`, `logic`, `perf`, `tests`) and worktree.
  * `submit_finding(...)`: Enforces a strict schema — `severity` (`blocker | high | medium | low | nit`), `category` (`bug | security | perf | architecture | test | style`), repo-relative `file`, `lineStart`/`lineEnd`, `summary`, `evidence`, `suggestion`, and `confidence` (`0.0–1.0`). Compute a server-side `fingerprint` (e.g., file + range + category) to deduplicate overlapping findings across agents.
  * `list_findings(filters)` / `get_report()`: Returns aggregated findings for synthesizer agents and IDE UI.
  * `finish_review(summary)`: Marks the agent's review turn as complete (and can update its tab status).

#### 2. Per-CLI MCP Wiring, Persistence & IDE Results View
* **Automatic CLI configuration**: Mirror `installStatusHooks(project)` with `installMcpConfig(project)` (or launch-time flags in `launchCommand`) so each harness discovers the same MCP server with its own session token. Provide a minimal `stdio -> HTTP` bridge only if a CLI does not support HTTP MCP directly.
* **State persistence**: Persist swarm state (lightweight JSON in `.idea/` or project cache) so findings survive IDE restarts.
* **IDE findings UI**: Display findings sorted by severity and confirmation count, mapping worktree paths back to the main project for click-to-navigate (`file:line`). Support one-click actions: send finding to the active fixer session (reusing the `SendSelectionToHarnessAction` pattern), dismiss as false positive, and export to Markdown / `gh pr comment`.

#### 3. Cross-Verification, Coordination & Worktree Lifecycle
* **Cross-model verification**:
  * `verify_finding(id, verdict, note)`: Allows a critic agent (potentially on a different CLI/model) to mark findings as `confirmed`, `false_positive`, or `duplicate_of`.
  * `update_finding_status(id, status, commit)`: Tracks `open | fixed | dismissed` as fixer agents resolve issues.
* **Swarm coordination**:
  * `claim_scope(paths_or_globs)` / `release_scope`: Soft locks to prevent multiple agents from reviewing the same area while missing others.
  * `post_note(topic, text)` / `read_notes(since)`: Lightweight blackboard for sharing context (e.g., generated files to skip, changed contracts).
  * `get_swarm_status()`: Progress overview (active/finished agents, finding counts) so an orchestrator knows when to synthesize.
* **Managed worktrees**: `create_worktree(name, ref)` / `cleanup_worktree(name)` under a single directory (e.g., `.harness-aside/worktrees/`), handling Linux/Windows/WSL/UNC paths and cleaning up cleanly on session end.

#### 4. Optional / Future Extensions
* **Read-only IDE intelligence tools**: Expose `get_diagnostics(file)` and `find_references(symbol)` through MCP to give CLI agents access to IntelliJ's semantic index.
* **Optional remote/Docker backend**: Introduce a standalone containerized server only if cross-machine or CI-based PR swarming requires a shared remote store (or use Docker solely to sandbox untrusted agent execution, not the MCP server itself).
