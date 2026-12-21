# MindAgent Development Guidelines

Engineering conventions, verified Mindustry `v160` API patterns, security checklist, and build/verification workflow.

Related docs:
- [Architecture](ARCHITECTURE.md)
- [UI & Class Design](UI_AND_CLASS_DESIGN.md)
- [Roadmap](ROADMAP.md)

---

## 1. Coding Conventions

- **Java 17 (Desktop Client + Dedicated Server only)**: No Android API 21 desugaring constraints (`d8` / `jarAndroid` is not targeted).
- **Prefer `java.base` + Arc/Mindustry utilities**: Mindustry `v160.4` ships a stripped jlink JRE 25 containing `java.base` without `java.net.http` or `jdk.httpserver` (`com.sun.net.httpserver`).
  - HTTP server: `java.net.ServerSocket` / `java.net.Socket` (HTTP/1.1 + chunked support)
  - HTTP / SSE client: `java.net.HttpURLConnection`
  - JSON parsing/generation: `arc.util.serialization.Jval`
  - Collections: `arc.struct.Seq`, `arc.struct.ObjectMap`, `arc.struct.IntMap`
  - Settings persistence: `arc.Core.settings`
  - Logging: `arc.util.Log`
- **Dependencies**: Always declare Mindustry/Arc as `compileOnly` in `build.gradle.kts`. Do not bundle new runtime JARs unless strictly necessary and discussed first.
- **Headless safety**: Never reference `Core.scene`, `Vars.ui`, `Core.camera`, `Core.input`, or any `arc.scene.*` class from `mindagent.mcp.*`, `mindagent.bridge.*`, `mindagent.agent.*`, or `mindagent.server.*` without guarding on `!Vars.headless`.
- **Small, explicit classes**: Keep each tool pack concise and focused. Validate arguments early and return structured error messages (`ToolResult.error(code, message)`) rather than throwing unchecked exceptions over JSON-RPC.

---

## 2. Mindustry `v160` Verified API Cheat Sheet & Gotchas

All items below were verified directly against `Mindustry-v160.jar` in the local Gradle cache.

### Hidden Dual-Mode Mod Rules
- Setting `hidden: true` in `mod.hjson` excludes the mod from `Mods.getModStrings()`, allowing clients to join vanilla servers without mod mismatch and dedicated servers to run without client installation.
- `loadContent()` is **not** called for hidden mods — do not add custom blocks, units, or items.
- Check `Vars.headless` inside `MindAgentMod.init()` to branch between client UI registration and server-only setup.

### Thread Safety (`Core.app.post`)
- Mindustry's `Vars.world`, `Groups.*`, `Call.*`, `Core.scene`, and Rhino `Scripts` are **not** thread-safe.
- Always wrap reads/writes triggered from `McpHttpServer` or `OpenCodeSseClient` inside `MainThreadBridge.call(...)` (backed by `Core.app.post` + `CompletableFuture.get(timeoutMs, TimeUnit.MILLISECONDS)`).
- Never block the main thread waiting for HTTP I/O, child processes, or LLM responses.

### Multiplayer Authority Checks
- Detect mode accurately:
  - Menu: `Vars.state.isMenu()`
  - Singleplayer: `!Vars.net.active() && Vars.state.isGame()`
  - Local Host: `Vars.net.server() && !Vars.headless`
  - Dedicated Server: `Vars.headless && Vars.net.server()`
  - Remote MP Client: `Vars.net.client()`
  - Admin on MP Client: `Vars.player != null && Vars.player.admin`
- Moderation actions:
  - On server/host: use `Vars.netServer.admins` (`banPlayer*`, `unbanPlayer*`, `adminPlayer`, `whitelist`, `getInfo`, `addChatFilter`, `addActionFilter`).
  - On MP client (admin only): use `Call.adminRequest(Vars.player, target, Packets.AdminAction.<action>, params)` (`kick`, `ban`, `trace`, `wave`, `switchTeam`).
  - Otherwise return `ToolResult.error("FORBIDDEN", "...")`.

### Mindustry Logic (`mlog`) Gotchas
- Processor buildings are `mindustry.world.blocks.logic.LogicBlock.LogicBuild`.
- **World Processors** have `block.privileged == true` and cannot be edited by normal clients outside the editor.
- Always validate before writing:
  1. `LAssembler.assemble(code, build.block.privileged)`
  2. `byte[] compressed = LogicBlock.compress(code, build.relativeConnections())` (check against `LogicBlock`'s max compressed length).
- Apply edits using `build.configure(compressed)` (which routes properly through `Call.tileConfig` in multiplayer) — never mutate `build.code` directly in multiplayer.

### Console, Chat & Server Commands
- Vanilla `ConsoleFragment` calls `Vars.mods.getScripts().runConsole(injectConsoleVariables() + message)`. Rhino has **no `ClassShutter` sandbox** — treat `eval_mindustry_js` as full JVM execution (`TIER_2_PRIVILEGED_OR_DEVICE`).
- Vanilla `ChatFragment` clears/hides when `!net.active()`, only draws 10 fading lines, caps input at `Vars.maxTextLength`, and fires non-cancellable `ClientChatEvent` + `Call.sendChatMessage`. Do not modify it.
- `ServerControl` exposes `handler` (`arc.util.CommandHandler`) and accepts TCP commands if `Administration.Config.socketInput` is enabled, but that socket is **write-only** (no stdout response). Use `ServerControl.instance.handler.handleMessage(...)` paired with `ScopedLogCapture` instead.

### Rate Limits & Lifecycle Cleanup
- Vanilla servers enforce `Administration.Config.interactRateLimit`, `chatSpamLimit`, and `actionFilters`. Always route bulk/repeated `Call.*` packets through `ActionRateLimiter`.
- Hook `EventType.WorldLoadEvent`, `EventType.ResetEvent`, and `EventType.ClientServerConnectEvent` to refresh context headers and clear stale per-map undo stacks (`LogicUndoStack`).
- Hook `EventType.DisposeEvent` to stop `McpHttpServer`, close `OpenCodeSseClient`, and terminate any child `opencode serve` process spawned by MindAgent.

---

## 3. Security Checklist for New MCP Tools

Before merging any new `McpTool`:

- [ ] Assigned to the right `ToolPackId` and `ToolTier` (`TIER_0_READ`, `TIER_1_REVERSIBLE_GAME`, or `TIER_2_PRIVILEGED_OR_DEVICE`).
- [ ] Enforces multiplayer authority checks (`Vars.net.client()`, `Vars.player.admin`, `Vars.headless`, `block.privileged`).
- [ ] Runs all game-state access through `MainThreadBridge` with a bounded timeout.
- [ ] Enforces explicit output size / region caps (e.g., max 40×40 tiles, max N log lines/chars).
- [ ] Wraps any untrusted player-authored text in `<untrusted_game_data source="...">...</untrusted_game_data>` with inner closing tags escaped.
- [ ] Routes outbound `Call.*` actions through `ActionRateLimiter`.
- [ ] Never bypasses the `Vars.net.client()` downgrade rule (`SANDBOX_AUTO` -> `SAFE_ASK`).

---

## 4. Build, Inspection & Local Verification

### Build the Mod JAR
```powershell
.\gradlew.bat jar
```
Artifact path: `build/libs/<projectName>Desktop.jar`.

### Inspect Mindustry `v160` API Classes or Bundled Sources
The Gradle cache JAR contains both bytecode and `.java` sources:
```powershell
$jar = "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1\Anuken\Mindustry\v160\13d3ef8a5c9a1a6dcdf316a9e0f18f37d67ddae2\Mindustry-v160.jar"
javap -cp $jar mindustry.world.blocks.logic.LogicBlock
```

### Smoke-Test the Embedded MCP Endpoint (Once Phase 1 Is Built)
```powershell
# Confirm 401 without token:
Invoke-WebRequest -Method Post -Uri "http://127.0.0.1:<port>/mcp" -ContentType "application/json" -Body '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'

# Confirm 200 with token:
Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:<port>/mcp" -Headers @{ Authorization = "Bearer <token>" } -ContentType "application/json" -Body '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

### Check OpenCode CLI Locally
```powershell
opencode --version
opencode serve --help
opencode mcp add --help
```
