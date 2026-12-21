# UI & Class Design

This document specifies the `src/mindagent/` package layout, class responsibilities, core Java interface contracts, Arc Scene2D UI wireframes, input focus rules, and runtime sequence flows.

Related docs:
- [Architecture](ARCHITECTURE.md)
- [Roadmap](ROADMAP.md)
- [Development Guidelines](DEVELOPMENT_GUIDELINES.md)

---

## 1. Package & Class Architecture

```text
src/mindagent/
├── MindAgentMod.java                 # Mod entrypoint; detects Vars.headless, wires lifecycle & shutdown
├── config/
│   ├── AgentConfig.java              # Persisted Core.settings wrapper (ports, URL, auto-spawn, workspace, profile, packs)
│   ├── PermissionProfile.java        # SAFE_ASK, DEV_WORKSPACE, SANDBOX_AUTO (+ effectiveProfile() MP downgrade)
│   └── ToolPackId.java               # Enum: CORE_INSPECT, LOGIC_STUDIO, GAMEPLAY_ASSIST, SERVER_ADMIN, MEMORY
├── bridge/
│   ├── MainThreadBridge.java         # Core.app.post + CompletableFuture bounded-timeout marshaling
│   ├── GameContextProvider.java      # Builds compact state snapshot (menu/SP/MP/admin/map/wave/cursor/power)
│   ├── ChatHistoryBuffer.java        # Bounded ring-buffer of PlayerChatEvent with untrusted-data escaping
│   ├── ActionRateLimiter.java        # Token-bucket rate limiter protecting Call.* against MP spam kicks
│   └── LogicUndoStack.java           # Per-building (packed pos) undo stack for LogicBlock code rollbacks
├── mcp/
│   ├── McpHttpServer.java            # com.sun.net.httpserver.HttpServer on 127.0.0.1 with Bearer auth
│   ├── McpJsonRpcHandler.java        # JSON-RPC 2.0 dispatcher (initialize, notifications/initialized, tools/list, tools/call)
│   ├── ToolRegistry.java             # Registers/filters tools by enabled ToolPackId and exports MCP JSON schemas
│   ├── McpTool.java                  # Interface for a single callable tool
│   ├── ToolDefinition.java           # Name, description, pack, tier, JSON Schema (Jval)
│   ├── ToolResult.java               # Success/error result with output truncation helper
│   ├── ToolTier.java                 # TIER_0_READ, TIER_1_REVERSIBLE_GAME, TIER_2_PRIVILEGED_OR_DEVICE
│   └── tools/
│       ├── InspectTools.java         # core-inspect pack (7 tools)
│       ├── LogicTools.java           # logic-studio pack (5 tools)
│       ├── GameplayTools.java        # gameplay-assist pack (6 tools)
│       ├── ServerAdminTools.java     # server-admin pack (4 tools)
│       └── MemoryTools.java          # memory pack (4 tools)
├── agent/
│   ├── AgentBackend.java             # Pluggable backend interface (decouples UI & server commands from OpenCode)
│   ├── AgentSession.java             # Session metadata (id, title, workspaceDir, model)
│   ├── AgentMessage.java             # UI transcript entry (user, assistant, thinking, tool call, system)
│   ├── AgentEvent.java               # Sealed/typed event stream (StateChanged, TextDelta, ThinkingDelta, ToolCall, Permission, Error, Done)
│   ├── PermissionRequest.java        # Pending approval item (id, title, action, detail, allowOnce/deny)
│   ├── OpenCodeBackend.java          # Java 17 HttpClient REST + SSE implementation of AgentBackend
│   ├── OpenCodeProcessManager.java   # Optional managed `opencode serve` child process + clean DisposeEvent teardown
│   └── OpenCodeSseClient.java        # Dedicated SSE reader thread parsing OpenCode event frames via Jval
├── ui/
│   ├── AgentPanel.java               # Root Scene2D container added to Core.scene; toggles Compact vs Expanded mode
│   ├── CompactDrawerView.java        # Right-docked translucent HUD drawer (~32% width)
│   ├── ExpandedWorkspaceView.java    # Centered overlay (~80% viewport) hosting Agent, Terminal, and Inspector tabs
│   ├── AgentChatTab.java             # Shared streaming transcript, multi-line prompt box, local slash commands, session bar
│   ├── TerminalTab.java              # Direct runner switching between [Shell | Mindustry JS | Server]
│   ├── InspectorTab.java             # Live GameContext badge, MCP port/status, ToolPack toggles, PermissionProfile, Settings
│   ├── PermissionBar.java            # Inline Allow Once / Deny approval strip when AWAITING_PERMISSION
│   ├── ToolCallCard.java             # Collapsible pill/card showing tool name, args summary, status, duration, output
│   ├── CoordLinkParser.java          # Detects `(x, y)` tile coords in messages and builds clickable camera-jump chips
│   └── AgentKeybinds.java            # Toggle drawer (F9), expand workspace (Ctrl+F9), Esc close, send shortcut (Ctrl+Enter / Enter)
└── server/
    ├── ServerAgentCommands.java      # Mod.registerServerCommands: ai, ai-status, ai-reset, ai-mcp-info
    ├── ClientAdminCommands.java      # Optional Mod.registerClientCommands: admin-only /ai <prompt>
    └── ScopedLogCapture.java         # Temporary Log.LogHandler wrapper capturing ServerControl command output
```

### Design Rules Across Packages
- `mindagent.mcp.*` must **never** depend on `mindagent.ui.*` (so the dedicated headless server can instantiate `McpHttpServer` and all tools without any Arc Scene2D classes).
- `mindagent.agent.*` must **never** depend on `mindagent.ui.*` (same reason: `ServerAgentCommands` reuses `OpenCodeBackend`).
- `mindagent.ui.*` must **never** import `OpenCode*` internals directly — it depends only on `AgentBackend`, `AgentConfig`, and `GameContextProvider`.

---

## 2. Core Java Interfaces & Contracts

These signatures represent the minimal contracts before implementation begins:

```java
package mindagent.bridge;

import java.util.concurrent.Callable;

public interface MainThreadBridge {
    /** Executes work on Mindustry's main thread and waits up to timeoutMs. */
    <T> T call(Callable<T> task, long timeoutMs) throws Exception;

    /** Convenience overload using the default timeout (e.g. 3000 ms). */
    default <T> T call(Callable<T> task) throws Exception {
        return call(task, 3000L);
    }

    /** Posts fire-and-forget work to the main thread. */
    void post(Runnable task);
}
```

```java
package mindagent.mcp;

import arc.util.serialization.Jval;

public interface McpTool {
    ToolDefinition definition();

    /**
     * Executes the tool. Runs on an HTTP worker thread; implementations that read/write
     * Mindustry game state MUST marshal through MainThreadBridge.
     */
    ToolResult execute(Jval args, ToolContext ctx);
}
```

```java
package mindagent.agent;

import arc.func.Cons;
import arc.struct.Seq;
import java.util.concurrent.CompletableFuture;

public interface AgentBackend {
    void start(String mcpUrl, String mcpBearerToken);
    void stop();

    ConnectionState state();
    CompletableFuture<AgentSession> createSession(String workspaceDir, String title);
    CompletableFuture<Seq<AgentSession>> listSessions();
    CompletableFuture<Void> sendPrompt(String sessionId, String text, String contextHeader);
    CompletableFuture<Void> abort(String sessionId);
    CompletableFuture<Void> replyPermission(String requestId, boolean allow);

    void addListener(Cons<AgentEvent> listener);
    void removeListener(Cons<AgentEvent> listener);

    enum ConnectionState { DISCONNECTED, STARTING, CONNECTED, RECONNECTING, ERROR }
}
```

```java
package mindagent.agent;

public sealed interface AgentEvent permits
    AgentEvent.StateChanged,
    AgentEvent.TextDelta,
    AgentEvent.ThinkingDelta,
    AgentEvent.ToolCallUpdated,
    AgentEvent.PermissionRequested,
    AgentEvent.TurnFinished,
    AgentEvent.ErrorOccurred {

    record StateChanged(AgentBackend.ConnectionState state, String detail) implements AgentEvent {}
    record TextDelta(String sessionId, String messageId, String delta) implements AgentEvent {}
    record ThinkingDelta(String sessionId, String messageId, String delta) implements AgentEvent {}
    record ToolCallUpdated(String sessionId, String callId, String toolName, String status,
                           String argsSummary, String output, long durationMs) implements AgentEvent {}
    record PermissionRequested(PermissionRequest request) implements AgentEvent {}
    record TurnFinished(String sessionId, String messageId, boolean aborted) implements AgentEvent {}
    record ErrorOccurred(String messageId, String error) implements AgentEvent {}
}
```

---

## 3. UI Design & Wireframes (Arc Scene2D)

### Why a Standalone `Core.scene` Panel (Not `ChatFragment`)
Verified directly against Mindustry `v160`'s `ChatFragment.java`:
- `ChatFragment` clears its messages and hides whenever `!net.active()` (disabled in singleplayer, editor, and main menu).
- It renders only 10 fading lines manually onto the canvas (no `ScrollPane`, no text selection/copy, no buttons, no collapsible cards).
- `chatfield` is hard-capped at `Vars.maxTextLength` (~150 chars), and `sendMessage()` fires non-cancellable `ClientChatEvent` followed immediately by `Call.sendChatMessage(message)`.

A standalone `AgentPanel` mounted on `Core.scene` avoids all four limits while keeping vanilla `ChatFragment` and `ConsoleFragment` completely untouched.

### Mode 1: Compact HUD Drawer (`F9`)
- Right-docked translucent panel (~30–35% screen width, full height minus small margin).
- Leaves the map visible and interactive on the left so the player can inspect/build while chatting.

```text
                                           +----------------------------------+
                                           | MindAgent  [SP|Ground Zero] [<>] |
                                           | OC: Connected | MCP :18492   [X] |
                                           +----------------------------------+
                                           | You                              |
                                           |  Check why my graphite line      |
                                           |  stalled near the core.          |
                                           |                                  |
                                           | > inspect_region(40,52,20,20) ok |
                                           | > inspect_building(48,59)     ok |
                                           |                                  |
                                           | Agent                            |
                                           |  The router at [(48,59)] is      |
                                           |  fed coal faster than sand...    |
                                           |  (click chip to jump camera)     |
                                           +----------------------------------+
                                           | ! PERMISSION (Tier 2)            |
                                           | bash: python scripts/analyze.py  |
                                           |      [Allow Once]   [Deny]       |
                                           +----------------------------------+
                                           | Type prompt or /cmd...           |
                                           | [Expand]        [Abort]  [Send]  |
                                           +----------------------------------+
```

### Mode 2: Expanded Workspace (`Ctrl+F9` or `[<>]` button)
- Centered modal/overlay (~75–85% viewport) suited for coding, shell output, `mlog` editing, and settings.

```text
+-----------------------------------------------------------------------------+
| MindAgent Workspace   [Agent] [Terminal] [Inspector]        [><] [Close X]  |
| Session: [v #1 Debug Graphite] [+ New]   Dir: [D:\work\my-mod...] [Change]  |
+-----------------------------------------------------------------------------+
|                                                                             |
|  (Agent Tab)                                                                |
|   - Full streaming conversation with thinking toggles & ToolCallCards       |
|   - Multi-line code/mlog blocks with [Copy] button                          |
|   - Clickable (x, y) coordinate jump chips                                  |
|   - Inline PermissionBar when Tier 1/2 approval is needed                   |
|                                                                             |
|  (Terminal Tab)                                                             |
|   - Target selector: [Shell (OpenCode)]  [Mindustry JS]  [Server Cmd]       |
|   - Scrollable monospace output pane with [Clear] & [Copy All]              |
|   - Command input with Up/Down history                                      |
|                                                                             |
|  (Inspector Tab)                                                            |
|   - Live GameContext snapshot + [Copy JSON]                                 |
|   - Connection: OpenCode URL / auto-spawn toggle / MCP port & token reset   |
|   - PermissionProfile: (o) SAFE_ASK  ( ) DEV_WORKSPACE  ( ) SANDBOX_AUTO*   |
|   - Tool Packs: [x] core-inspect [x] logic-studio [x] gameplay-assist       |
|                 [x] server-admin [x] memory                                 |
|   - Recent MCP tool call audit log                                          |
|                                                                             |
+-----------------------------------------------------------------------------+
| Multi-line prompt / command...                             [Abort] [Send]   |
+-----------------------------------------------------------------------------+
* SANDBOX_AUTO automatically shows a warning badge and enforces SAFE_ASK
  while connected as a remote multiplayer client (Vars.net.client() == true).
```

### Input Focus & Hotkey Rules
1. **No gameplay bleed**: While the prompt `TextArea` / `TextField` has `Core.scene.getKeyboardFocus()`, gameplay WASD panning, building hotkeys, and spacebar pause must not fire (Arc handles keyboard focus checks in `DesktopInput` when a `TextField`/`TextArea` owns focus).
2. **Respect vanilla overlays**: `F9` / `Ctrl+F9` toggles are ignored while `ui.chatfrag.shown()` or `ui.consolefrag.shown()` is active, or when typing in another text field.
3. **Clean `Esc` handling**: Pressing `Esc` inside the prompt first releases keyboard focus; pressing `Esc` again collapses/closes the panel without accidentally triggering the game's pause menu on the same frame.
4. **Menu-to-game persistence**: `AgentPanel` lives on `Core.scene` and stays intact across `WorldLoadEvent`, `ResetEvent`, and switching between Menu, Singleplayer, Editor, and Multiplayer — only its status header refreshes.

---

## 4. End-to-End Sequence Flows

### Flow A — Prompt -> MCP Inspection -> Streaming Reply
```text
User             AgentPanel        OpenCodeBackend     opencode serve     McpHttpServer     MainThreadBridge
 |---prompt--------->|                    |                  |                  |                  |
 |                   |--sendPrompt()----->|                  |                  |                  |
 |                   |                    |--POST prompt---->|                  |                  |
 |                   |                    |<--SSE streaming--|                  |                  |
 |                   |                    |                  |--POST /mcp------>|                  |
 |                   |                    |                  |  (tools/call)    |--Core.app.post-->|
 |                   |                    |                  |                  |<--Game snapshot--|
 |                   |                    |                  |<--JSON-RPC res---|                  |
 |                   |<--ToolCallUpdated--|<--SSE tool event-|                  |                  |
 |                   |<--TextDelta--------|<--SSE text delta-|                  |                  |
 |<--rendered reply--|                    |                  |                  |                  |
```

### Flow B — Tier-2 Permission Approval (OS Shell / Moderation / `eval_js`)
```text
opencode serve     OpenCodeSseClient     AgentPanel/PermissionBar       User
      |--SSE permission req-->|                    |                      |
      |                       |--Core.app.post()-->|                      |
      |                       |                    |--shows [Allow/Deny]->|
      |                       |                    |<--clicks Allow Once--|
      |<--POST permission reply (allowOnce)--------|                      |
      | (resumes tool execution & streaming)       |                      |
```

### Flow C — Dedicated Server JLine Command (`ai <prompt>`)
```text
Admin (JLine)     ServerAgentCommands     OpenCodeBackend     opencode serve     McpHttpServer
      |--"ai status"-->|                        |                  |                  |
      |                |--sendPrompt()--------->|--POST prompt---->|--POST /mcp------>|
      |                |                        |                  |<--Server state---|
      |<--Log.info()---|<--TurnFinished---------|<-SSE text/done---|                  |
```
*(No Scene2D UI is constructed when `Vars.headless == true`.)*
