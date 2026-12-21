# MindAgent Implementation Roadmap

This roadmap breaks MindAgent into incremental, independently testable phases. Do not skip exit criteria between phases.

Related docs:
- [Architecture](ARCHITECTURE.md)
- [UI & Class Design](UI_AND_CLASS_DESIGN.md)
- [Development Guidelines](DEVELOPMENT_GUIDELINES.md)

---

## Phase 0 — Mod Skeleton & Core Infrastructure
**Goal**: Replace template placeholder with a clean dual-mode `hidden: true` mod that loads cleanly on Desktop Client and Dedicated Server.

- **Files touched**:
  - `mod.hjson` (set `name: "mindagent"`, `displayName: "MindAgent"`, `main: "mindagent.MindAgentMod"`, `minGameVersion: 160.3`, `hidden: true`, `java: true`)
  - `src/mindagent/MindAgentMod.java`
  - `src/mindagent/config/{AgentConfig,PermissionProfile,ToolPackId}.java`
  - `src/mindagent/bridge/{MainThreadBridge,GameContextProvider,ChatHistoryBuffer,ActionRateLimiter,LogicUndoStack}.java`
  - Remove or retire `src/example/ExampleJavaMod.java`
- **Deliverables**:
  - `Vars.headless` branch skips all client UI initialization.
  - `Core.settings`-backed config with defaults (localhost-only MCP port `0`/ephemeral or configurable, random per-launch Bearer token, `SAFE_ASK` downgrade invariant on `Vars.net.client()`).
  - `ChatHistoryBuffer` listens to `EventType.PlayerChatEvent` and escapes untrusted XML tags.
  - Clean `DisposeEvent` hook ready for server/process teardown.
- **Exit criteria**:
  - `.\gradlew.bat jar` succeeds with zero warnings/errors.
  - JAR loads cleanly in Mindustry `v160` Desktop client (menu & SP) and joins a vanilla server without mod mismatch.

---

## Phase 1 — Embedded MCP Server & `core-inspect` Tool Pack
**Goal**: Expose a working, authenticated localhost MCP server with read-only game inspection tools.

- **Files added**:
  - `src/mindagent/mcp/{McpHttpServer,McpJsonRpcHandler,ToolRegistry,McpTool,ToolDefinition,ToolResult,ToolTier,ToolPack}.java`
  - `src/mindagent/mcp/tools/InspectTools.java`
- **Deliverables**:
  - `POST /mcp` JSON-RPC 2.0 (`initialize`, `notifications/initialized`, `tools/list`, `tools/call`) + `GET /health`.
  - Bearer token authentication returning `401` on missing/invalid tokens.
  - All 7 `core-inspect` tools (`get_game_context`, `get_buildings_summary`, `inspect_region` capped 40×40, `inspect_building`, `inspect_units_and_waves`, `list_players`, `get_recent_chat`) marshaled via `MainThreadBridge`.
  - Output truncation caps on every tool response.
- **Exit criteria**:
  - Automated unit/smoke tests or `curl` checks confirm `401` without token, `200` with token, valid `tools/list` schema, and accurate `get_game_context` output in Menu and Singleplayer.

---

## Phase 2 — Action, Logic, Gameplay, Server-Admin & Memory Tool Packs
**Goal**: Complete all v1 Mindustry tool packs with strict authority checks, rate limits, and undo safety.

- **Files added**:
  - `src/mindagent/mcp/tools/{LogicTools,GameplayTools,ServerAdminTools,MemoryTools}.java`
  - `src/mindagent/server/ScopedLogCapture.java`
- **Deliverables**:
  - `logic-studio`: `list_logic_processors`, `read_logic`, `validate_logic`, `write_logic`, `rollback_logic`.
  - `gameplay-assist`: `list_schematics`, `queue_build_plans`, `place_schematic`, `ping_location`, `move_camera`, `command_units`.
  - `server-admin`: `run_server_command`, `send_chat_or_slash`, `moderate_player`, `eval_mindustry_js`.
  - `memory`: `memory_list`, `memory_read`, `memory_write`, `memory_delete` under `Vars.dataDirectory/mindagent/memories/`.
  - Hard authority checks (`FORBIDDEN` when a non-admin MP client requests server/admin actions) and `ActionRateLimiter` on all `Call.*` packets.
- **Exit criteria**:
  - Validate/write/rollback cycle works on a real `LogicBuild` in singleplayer.
  - `run_server_command` captures `ServerControl` output cleanly on a local host/dedicated server.
  - Non-admin MP client cleanly receives `FORBIDDEN` on `moderate_player` and `run_server_command`.

---

## Phase 3 — OpenCode Backend Integration (`AgentBackend`)
**Goal**: Wire Mindustry to `opencode v2.4.0` over REST + SSE with seamless MCP registration.

- **Files added**:
  - `src/mindagent/agent/{AgentBackend,AgentSession,AgentMessage,AgentEvent,PermissionRequest}.java`
  - `src/mindagent/agent/{OpenCodeBackend,OpenCodeProcessManager,OpenCodeSseClient}.java`
  - `src/mindagent/server/{ServerAgentCommands,ClientAdminCommands}.java`
- **Deliverables**:
  - Support both managed auto-spawn (`opencode serve --hostname 127.0.0.1 --port <port>`) and attach-to-existing URL.
  - Clean `DisposeEvent` termination of any child process spawned by the mod.
  - Workspace-scoped MCP wiring pointing OpenCode at `http://127.0.0.1:<mcpPort>/mcp` with the rotating Bearer token.
  - Session creation/listing, prompt submission, SSE streaming, abort, and permission reply endpoints.
  - Dedicated server JLine commands (`ai`, `ai-status`, `ai-reset`, `ai-mcp-info`) and optional admin-only `/ai`.
- **Exit criteria**:
  - End-to-end prompt sent via `OpenCodeBackend` invokes `mindagent-mcp` `get_game_context` and streams back the live map/state answer.
  - Dedicated server `ai <prompt>` command responds cleanly in JLine without crashing headless mode.

---

## Phase 4 — Standalone Agent Panel UI (Compact + Expanded)
**Goal**: Deliver the full desktop UX without touching vanilla `ChatFragment` or `ConsoleFragment`.

- **Files added**:
  - `src/mindagent/ui/{AgentPanel,CompactDrawerView,ExpandedWorkspaceView,AgentChatTab,TerminalTab,InspectorTab,PermissionBar,ToolCallCard,CoordLinkParser,AgentKeybinds}.java`
- **Deliverables**:
  - `F9` Compact HUD Drawer + `Ctrl+F9` Expanded Workspace (`Agent`, `Terminal [Shell | Mindustry JS | Server]`, `Inspector`).
  - Streaming assistant text, collapsible thinking & `ToolCallCard` views, clickable `(x, y)` camera jump chips.
  - Inline `PermissionBar` (`Allow Once` / `Deny`) for Tier-1/Tier-2 approvals.
  - Local slash meta-commands (`/new`, `/sessions`, `/cd`, `/context`, `/tools`, `/compact`, `/clear`, `/abort`).
  - Clean input focus rules (no WASD bleed, safe `Esc`, ignores hotkeys when vanilla chat/console is open).
- **Exit criteria**:
  - Smooth 60 FPS gameplay while streaming replies.
  - Works in Main Menu, Singleplayer, Editor, and Multiplayer.
  - Pressing `[Allow Once]` / `[Deny]` on a shell command or `eval_mindustry_js` correctly resumes or cancels execution.

---

## Phase 5 — Security Hardening, Tests & Polish
**Goal**: Verify safety invariants, edge cases, and ergonomics before calling v1 complete.

- **Deliverables**:
  - Automated unit tests for: `McpJsonRpcHandler` auth/framing, `inspect_region` size caps, `ChatHistoryBuffer` XML delimiter escaping, `PermissionProfile` MP auto-downgrade, `LogicUndoStack`, and `CoordLinkParser`.
  - Live verification matrix: SP, local host, vanilla remote MP client (`hidden: true`), and dedicated headless server.
  - Update `README.md` with setup instructions (OpenCode requirement, keybinds, security model, troubleshooting).
- **Exit criteria**:
  - All unit tests pass; `.\gradlew.bat jar` succeeds cleanly.
  - Verified that `SANDBOX_AUTO` enforces `SAFE_ASK` on remote MP clients.
  - Verified zero leaked child processes after closing Mindustry.

---

## Phase 6 (Future) — `algo-autopilot` Extension ("Slow Brain + Fast Reflexes")
Out of scope for v1, enabled cleanly by the Phase 1–4 architecture:
- Deterministic Java primitives: `find_ore_clusters`, `find_chokepoints`, `find_schematic_spot`, `auto_route_conveyor`, `manage_squad` (backed by `BlockIndexer`, `Astar`, `Build.validPlace`, `RtsAI`, `UnitCommand`, `UnitStance`).
- Event-driven LLM wakeups (`WaveEvent`, `BuildDamageEvent`, `CoreChangeEvent`) to allow low-token autonomous macro loops on early Serpulo survival sectors.
- Constrained schematic synthesis with deterministic overlap/power/IO verifier.
