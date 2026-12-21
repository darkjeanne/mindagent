# MindAgent

**MindAgent** is a dual-mode **Mindustry `v160`** Java mod (Desktop Client + Dedicated Headless Server) that embeds a standalone AI agent panel, CLI workspace, and localhost MCP server backed by **OpenCode (`v2.4.0`)**.

- **Vanilla multiplayer compatible**: `mod.hjson` sets `hidden: true` and registers no custom game content, so desktop clients can join vanilla servers and dedicated servers do not require players to install anything.
- **`java.base` only**: Built strictly on `java.base`, Arc, and Mindustry APIs so it runs natively inside Mindustry `v160.4`'s stripped jlink JRE 25 (no `java.net.http` or `jdk.httpserver`).

---

## Prerequisites

- **Java 17** (for building; Desktop / Dedicated Server only, Android is not targeted)
- **Mindustry `v160.3+`**
- **OpenCode CLI `v2.4.0+`** (`opencode --version`) for AI agent & OS CLI workspace support

---

## Build & Install

```powershell
# Windows
.\gradlew.bat jar
```

```bash
# Linux / macOS
./gradlew jar
```

Output JAR: `build/libs/MindustryJavaModTemplate-masterDesktop.jar`

By default, building also runs `copyModToMindustry` and copies the JAR to your Mindustry `mods/` directory as `MindAgent.jar`:
- Override destination with `-PmindustryModsDir=/path/to/mods` or the `MINDUSTRY_MODS_DIR` environment variable.
- Disable auto-copy with `-PskipModCopy`.

---

## Setup & Settings

Open **`Settings -> MindAgent`** from the Main Menu or in-game Pause Menu, or click any gear icon inside the MindAgent panel to open the direct **MindAgent Settings** dialog.

- **Status & Quick Actions**: Live OpenCode connection state, MCP port & enabled tool count, **`Open MindAgent`**, and **`Reconnect`**.
- **Controls & UI**:
  - **Toggle Key**: Click-to-rebind global hotkey (default `F9`).
  - **Show slim in-game edge handle**: Toggle the optional mid-right in-game handle (default ON).
  - **Reset Position**: Snap both Compact and Expanded panels back to their default positions.
- **Startup & OpenCode Backend**:
  - **Auto-spawn local `opencode serve` (recommended, default ON)**: Spawns `opencode serve` bound strictly to `127.0.0.1` on an ephemeral port with a random per-launch Basic-auth password, registers the local MCP endpoint per workspace directory, and cleans up the child process tree on exit.
  - **Attach to an existing server**: Disable auto-spawn and configure `OpenCode URL`, `Username`, `Password`, `Executable`, and `Workspace Dir`, then click **`Save & Reconnect`**.
- **Safety & Tool Packs**: Select the **Permission Profile** (`SAFE_ASK`, `DEV_WORKSPACE`, `SANDBOX_AUTO`) and toggle individual MCP tool packs.

---

## Controls, Panels & Chat Features

### Entry Points & Hotkeys
- **Main Menu**: Native **`MindAgent`** button added to the left-side menu.
- **In-Game Edge Handle**: Optional slim `26×52` handle on the middle-right edge (between the minimap and block palette) with a live status color strip.
- **`F9`** *(rebindable)*: Toggle **Compact Drawer** (right-docked by default, leaving the center battlefield clear).
- **`Ctrl+F9`**: Toggle **Expanded Workspace**.
- **`Shift+F9`**: Reset both panel positions to their defaults.
- **`Esc`**: Dismisses autocomplete first, then releases input focus, then hides the panel.
- **Draggable Headers**: Both Compact and Expanded panels can be dragged by their header bar; positions are clamped to the viewport and persisted across restarts.

### Chat Composer & Autocomplete
- **`Enter`** sends; **`Shift+Enter`** inserts a newline.
- **Two-stage `/` Autocomplete**: Type `/` to see up to 6 matching local and OpenCode custom commands (e.g. `/model`, `/goal`). After a space, `/model <query>` and `/agent <query>` filter cached enabled models and non-hidden agents. Navigate with **`Up`/`Down`**, complete with **`Tab`**, accept/run with **`Enter`**, or dismiss with **`Esc`**.
- **`@file` Attachments**: Mention workspace-relative files (e.g. `@src/Main.java`) to attach validated `file://` URIs.
- **Modal Pickers**: Sessions (filter, open, fork, delete, new), Models (filter with token limits), and Agents open in clean `BaseDialog` modals instead of cluttering chat history.
- **Inline Controls**: Collapsible thinking & tool-call cards, clickable `(x, y)` camera jump chips, copy buttons, dynamic Send/Abort button, inline `PermissionBar`, and interactive `FormBar`.

### Slash Commands
- `/new` — Start a fresh session slot
- `/sessions` — Open the session picker modal
- `/model <provider/id>` — Switch active model
- `/models [filter]` — Open the model picker modal
- `/agent <id>` — Switch active agent
- `/agents` — Open the agent picker modal
- `/compact` — Compact session context
- `/fork` — Fork the current session
- `/rename <title>` — Rename the active session
- `/diff` — Show session file diffs
- `/undo` — Revert to the last user message and reload history
- `/commands` — List OpenCode custom commands
- `/skills` — List OpenCode skills
- `/cd <dir>` — Switch the active CLI workspace directory
- `/context` — Print the current live Mindustry context header
- `/tools` — Show enabled MCP tool packs and active permission profile
- `/drawer` / `/expand` — Toggle Compact vs Expanded mode
- `/clear` — Clear the visible transcript
- `/abort` — Interrupt the current response
- `/help` — Show command summary
- Any OpenCode custom command (e.g. `/goal`, `/review`) is forwarded directly to the active session.

### Expanded Workspace Tabs
- **`Chat`**: Shared streaming chat tab with autocomplete and modal pickers.
- **`Terminal`**: Direct command runner supporting **`Shell`** (OpenCode), **`JS`** (Rhino `runConsole`), and **`Server`** (`ServerControl` on host/dedicated server).
- **`Models & Auth`**: Model & agent selection, provider login (API key & OAuth), and saved credential management.
- **`Inspector`**: Read-only MCP server status, effective permission profile, tool pack overview, and live `GameContext` JSON preview.

---

## Dedicated Server & Admin Commands

**Server JLine console** (`Mod.registerServerCommands`):
- `ai <prompt...>` — Send a prompt to MindAgent
- `ai-allow <requestId>` / `ai-deny <requestId>` — Approve once or deny a pending permission request
- `ai-status` — Show OpenCode backend state, MCP URL, enabled tools, session ID, and pending permissions
- `ai-reset` — Clear the active server session
- `ai-mcp-info` — Show MCP URL, masked token prefix, and enabled tool packs
- `ai-models [filter]` — List enabled OpenCode models
- `ai-model <provider/model>` — Set default model and update the active session

**In-game chat command** (`Mod.registerClientCommands`):
- `/ai <prompt...>` — **Admin-only** (non-admin players are rejected before touching the backend; replies are marshaled onto the main thread).

---

## Embedded MCP Tool Packs (26 Tools)

MindAgent runs a localhost JSON-RPC 2.0 MCP server at `http://127.0.0.1:<port>/mcp` (requires per-launch Bearer token):

| Pack | Tools | Description |
| :--- | :---: | :--- |
| **`core-inspect`** | 7 | `get_game_context`, `get_buildings_summary`, `inspect_region` (max 40×40), `inspect_building`, `inspect_units_and_waves`, `list_players`, `get_recent_chat` |
| **`logic-studio`** | 5 | `list_logic_processors`, `read_logic`, `validate_logic`, `write_logic` (with undo), `rollback_logic` |
| **`gameplay-assist`** | 6 | `list_schematics`, `queue_build_plans`, `place_schematic`, `ping_location`, `move_camera`, `command_units` |
| **`server-admin`** | 4 | `run_server_command`, `send_chat_or_slash`, `moderate_player`, `eval_mindustry_js` (all Tier-2) |
| **`memory`** | 4 | `memory_list`, `memory_read`, `memory_write`, `memory_delete` (global, map, and server scopes) |

---

## Security & Multiplayer Safety

- **Localhost-only + Auth**: Both the embedded MCP server and managed `opencode serve` bind strictly to `127.0.0.1`. MCP requests require the per-launch Bearer token (`401 Unauthorized` otherwise), and registration is scoped per workspace directory via `?location[directory]=...`.
- **Prompt-injection boundary**: Untrusted game text (chat messages, player names, Message Blocks, logic code, map/schematic names) is wrapped in `<untrusted_game_data source="...">...</untrusted_game_data>` with inner tags escaped.
- **Fog-of-war filtering**: Remote multiplayer clients filter enemy buildings and enemy units hidden by fog of war.
- **Hard multiplayer guardrails**: `SANDBOX_AUTO` automatically downgrades to `SAFE_ASK`, `Allow Always` is hidden, and `eval_mindustry_js` is disabled whenever `Vars.net.client()` is `true`.
- **Authority & rate limits**: Server/admin actions return `FORBIDDEN` without proper authority, and outbound `Call.*` packets pass through `ActionRateLimiter`.
- **Standalone UI**: Vanilla `ChatFragment` and `ConsoleFragment` are never modified.

---

## Documentation

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — System architecture, OpenCode integration, MCP tool catalog, and security model
- [docs/UI_AND_CLASS_DESIGN.md](docs/UI_AND_CLASS_DESIGN.md) — Package layout, contracts, Arc Scene2D wireframes, and sequence flows
- [docs/ROADMAP.md](docs/ROADMAP.md) — Phased implementation plan (Phases 0–5 + future Phase 6 `algo-autopilot`)
- [docs/DEVELOPMENT_GUIDELINES.md](docs/DEVELOPMENT_GUIDELINES.md) — Java 17 conventions, verified Mindustry `v160` APIs, and security checklist
