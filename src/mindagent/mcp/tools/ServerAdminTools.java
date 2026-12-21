package mindagent.mcp.tools;

import arc.util.CommandHandler;
import arc.util.serialization.Jval;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.ToolPackId;
import mindagent.mcp.McpTool;
import mindagent.mcp.ToolContext;
import mindagent.mcp.ToolDefinition;
import mindagent.mcp.ToolRegistry;
import mindagent.mcp.ToolResult;
import mindagent.mcp.ToolTier;
import mindagent.server.ScopedLogCapture;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.net.Administration;
import mindustry.net.Packets;
import mindustry.server.ServerControl;

/**
 * Registers the 4 privileged {@code server-admin} MCP tools (all {@link ToolTier#TIER_2_PRIVILEGED_OR_DEVICE}).
 */
public final class ServerAdminTools{
    private ServerAdminTools(){}

    public static void registerAll(ToolRegistry registry){
        registry.register(new RunServerCommandTool());
        registry.register(new SendChatOrSlashTool());
        registry.register(new ModeratePlayerTool());
        registry.register(new EvalMindustryJsTool());
    }

    private static boolean isServerAuthority(){
        return Vars.net != null && Vars.net.server();
    }

    private static boolean isRemoteMpClient(){
        return Vars.net != null && Vars.net.client();
    }

    private static boolean isMpClientAdmin(){
        return isRemoteMpClient() && Vars.player != null && Vars.player.admin;
    }

    private static void addStringProp(Jval props, String name, String desc){
        Jval p = Jval.newObject();
        p.put("type", "string");
        p.put("description", desc);
        props.put(name, p);
    }

    private static Jval schema(Jval props, String... required){
        Jval schema = Jval.newObject();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("additionalProperties", false);
        if(required.length > 0){
            Jval req = Jval.newArray();
            for(String r : required) req.add(r);
            schema.put("required", req);
        }
        return schema;
    }

    private static Player findOnlinePlayer(String target){
        if(target == null || target.trim().isEmpty() || Groups.player == null) return null;
        String t = target.trim();
        for(Player p : Groups.player){
            if(p == null) continue;
            if(t.equals(p.uuid()) || t.equalsIgnoreCase(p.plainName())) return p;
        }
        String lower = t.toLowerCase();
        for(Player p : Groups.player){
            if(p == null) continue;
            String name = p.plainName();
            if(name != null && name.toLowerCase().contains(lower)) return p;
        }
        return null;
    }

    private static Team findTeam(String name){
        if(name == null || name.trim().isEmpty()) return null;
        String lower = name.trim().toLowerCase();
        for(Team team : Team.all){
            if(team != null && team.name != null && team.name.equalsIgnoreCase(lower)){
                return team;
            }
        }
        return null;
    }

    private static final class RunServerCommandTool implements McpTool{
        private final ToolDefinition def;

        RunServerCommandTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "command", "Server console command line (e.g. 'status', 'players', 'maps').");
            this.def = new ToolDefinition(
                "run_server_command",
                "Executes a command on ServerControl.instance.handler and captures log output. Server/host only (Tier 2).",
                ToolPackId.SERVER_ADMIN,
                ToolTier.TIER_2_PRIVILEGED_OR_DEVICE,
                schema(props, "command")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            String command = args.getString("command", "").trim();
            if(command.isEmpty()){
                return ToolResult.error("INVALID_ARGS", "Required non-empty string argument: command.");
            }

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(isRemoteMpClient() || ServerControl.instance == null){
                        return Jval.newObject().put("__err", "FORBIDDEN");
                    }
                    CommandHandler.CommandResponse[] respHolder = new CommandHandler.CommandResponse[1];
                    ScopedLogCapture.CaptureResult captured = ScopedLogCapture.capture(() ->
                        respHolder[0] = ServerControl.instance.handler.handleMessage(command)
                    );
                    Jval out = Jval.newObject();
                    out.put("command", command);
                    out.put("responseType", respHolder[0] != null && respHolder[0].type != null
                        ? respHolder[0].type.name() : "unknown");
                    out.put("output", captured.output());
                    out.put("lineCount", captured.lineCount());
                    out.put("truncated", captured.truncated());
                    return out;
                }, ctx.config().mainThreadTimeoutMs());
                if(result.has("__err")){
                    return ToolResult.error("FORBIDDEN", "run_server_command requires local host or dedicated server authority.");
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("SERVER_CMD_ERROR", e.getMessage());
            }
        }
    }

    private static final class SendChatOrSlashTool implements McpTool{
        private final ToolDefinition def;

        SendChatOrSlashTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "message", "Chat message or /slash command (max " + Vars.maxTextLength + " chars).");
            this.def = new ToolDefinition(
                "send_chat_or_slash",
                "Sends an in-game chat message or /command (rate-limited, Tier 2).",
                ToolPackId.SERVER_ADMIN,
                ToolTier.TIER_2_PRIVILEGED_OR_DEVICE,
                schema(props, "message")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            String message = args.getString("message", "").trim();
            if(message.isEmpty()){
                return ToolResult.error("INVALID_ARGS", "Required non-empty string argument: message.");
            }
            if(message.length() > Vars.maxTextLength){
                return ToolResult.error("MESSAGE_TOO_LONG", "Message exceeds Vars.maxTextLength (" + Vars.maxTextLength + ").");
            }

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!Vars.headless && (Vars.state == null || !Vars.state.isGame())){
                        return Jval.newObject().put("__err", "NOT_IN_GAME");
                    }
                    if(!ctx.rateLimiter().tryAcquire("chat")){
                        return Jval.newObject().put("__err", "RATE_LIMITED");
                    }
                    if(Vars.headless || (isServerAuthority() && Vars.player == null)){
                        Call.sendMessage(message);
                    }else{
                        Call.sendChatMessage(message);
                    }
                    return Jval.newObject().put("sent", true).put("length", message.length());
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String err = result.getString("__err", "ERROR");
                    return ToolResult.error(err, err.equals("NOT_IN_GAME")
                        ? "No map is currently loaded."
                        : "chat rate limit exceeded; retry shortly.");
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("CHAT_SEND_ERROR", e.getMessage());
            }
        }
    }

    private static final class ModeratePlayerTool implements McpTool{
        private final ToolDefinition def;

        ModeratePlayerTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "action", "Action: kick, ban, trace, wave, switchTeam, unban, whitelist, unwhitelist, admin, unadmin.");
            addStringProp(props, "target", "Player name, UUID, or IP (depending on action).");
            addStringProp(props, "reason", "Optional kick reason.");
            addStringProp(props, "team", "Team name for switchTeam.");
            this.def = new ToolDefinition(
                "moderate_player",
                "Performs server moderation using Administration on server/host or Call.adminRequest for MP client admins (Tier 2).",
                ToolPackId.SERVER_ADMIN,
                ToolTier.TIER_2_PRIVILEGED_OR_DEVICE,
                schema(props, "action")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            String action = args.getString("action", "").trim();
            String target = args.getString("target", "").trim();
            String reason = args.getString("reason", "").trim();
            String teamName = args.getString("team", "").trim();

            if(action.isEmpty()){
                return ToolResult.error("INVALID_ARGS", "Required string argument: action.");
            }

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(isServerAuthority()){
                        return executeAsServer(action, target, reason, teamName);
                    }
                    if(isMpClientAdmin()){
                        return executeAsClientAdmin(action, target, teamName);
                    }
                    return errObj("FORBIDDEN", "Moderation requires server/host authority or multiplayer admin privileges.");
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    return ToolResult.error(result.getString("__err", "FORBIDDEN"), result.getString("__msg", "Denied"));
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("MODERATION_ERROR", e.getMessage());
            }
        }

        private static Jval executeAsServer(String action, String target, String reason, String teamName){
            if(Vars.netServer == null || Vars.netServer.admins == null){
                return errObj("NO_NET_SERVER", "Vars.netServer is unavailable.");
            }
            Administration admins = Vars.netServer.admins;

            return switch(action.toLowerCase()){
                case "kick" -> {
                    Player p = findOnlinePlayer(target);
                    if(p == null) yield errObj("PLAYER_NOT_FOUND", "No online player matched: " + target);
                    p.kick(reason.isEmpty() ? "Kicked by admin" : reason);
                    yield Jval.newObject().put("action", "kick").put("ok", true).put("target", MainThreadBridge.untrusted("player_name", p.plainName()));
                }
                case "ban" -> {
                    Player p = findOnlinePlayer(target);
                    if(p != null){
                        admins.banPlayerID(p.uuid());
                        admins.banPlayerIP(p.ip());
                        p.kick(Packets.KickReason.banned);
                        yield Jval.newObject().put("action", "ban").put("ok", true).put("uuid", p.uuid());
                    }
                    if(target.isEmpty()) yield errObj("INVALID_ARGS", "target is required for ban.");
                    boolean banned = target.contains(".") ? admins.banPlayerIP(target) : admins.banPlayerID(target);
                    yield Jval.newObject().put("action", "ban").put("ok", banned).put("target", target);
                }
                case "unban" -> {
                    if(target.isEmpty()) yield errObj("INVALID_ARGS", "target (ID or IP) is required for unban.");
                    boolean ok = target.contains(".") ? admins.unbanPlayerIP(target) : admins.unbanPlayerID(target);
                    yield Jval.newObject().put("action", "unban").put("ok", ok).put("target", target);
                }
                case "whitelist" -> {
                    if(target.isEmpty()) yield errObj("INVALID_ARGS", "target UUID is required for whitelist.");
                    yield Jval.newObject().put("action", "whitelist").put("ok", admins.whitelist(target)).put("target", target);
                }
                case "unwhitelist" -> {
                    if(target.isEmpty()) yield errObj("INVALID_ARGS", "target UUID is required for unwhitelist.");
                    yield Jval.newObject().put("action", "unwhitelist").put("ok", admins.unwhitelist(target)).put("target", target);
                }
                case "admin" -> {
                    Player p = findOnlinePlayer(target);
                    if(p == null) yield errObj("PLAYER_NOT_FOUND", "Player must be online to grant admin: " + target);
                    boolean ok = admins.adminPlayer(p.uuid(), p.usid());
                    p.admin(true);
                    yield Jval.newObject().put("action", "admin").put("ok", ok).put("uuid", p.uuid());
                }
                case "unadmin" -> {
                    Player p = findOnlinePlayer(target);
                    String uuid = p != null ? p.uuid() : target;
                    if(uuid.isEmpty()) yield errObj("INVALID_ARGS", "target player or UUID is required for unadmin.");
                    boolean ok = admins.unAdminPlayer(uuid);
                    if(p != null) p.admin(false);
                    yield Jval.newObject().put("action", "unadmin").put("ok", ok).put("uuid", uuid);
                }
                case "trace" -> {
                    Player p = findOnlinePlayer(target);
                    Administration.PlayerInfo info = p != null ? admins.getInfoOptional(p.uuid()) : admins.getInfoOptional(target);
                    if(info == null) yield errObj("PLAYER_NOT_FOUND", "No player info found for: " + target);
                    Jval names = Jval.newArray();
                    if(info.names != null){
                        for(String n : info.names){
                            names.add(MainThreadBridge.untrusted("player_name", n));
                        }
                    }
                    Jval out = Jval.newObject();
                    out.put("action", "trace");
                    out.put("uuid", info.id != null ? info.id : "");
                    out.put("lastName", MainThreadBridge.untrusted("player_name", info.plainLastName()));
                    out.put("lastIP", info.lastIP != null ? info.lastIP : "");
                    out.put("timesJoined", info.timesJoined);
                    out.put("timesKicked", info.timesKicked);
                    out.put("names", names);
                    yield out;
                }
                case "wave" -> {
                    if(Vars.logic == null) yield errObj("NO_LOGIC", "Vars.logic is unavailable.");
                    Vars.logic.skipWave();
                    yield Jval.newObject().put("action", "wave").put("ok", true);
                }
                case "switchteam" -> {
                    Player p = findOnlinePlayer(target);
                    if(p == null) yield errObj("PLAYER_NOT_FOUND", "No online player matched: " + target);
                    Team team = findTeam(teamName);
                    if(team == null) yield errObj("INVALID_TEAM", "Unknown team: " + teamName);
                    p.team(team);
                    yield Jval.newObject().put("action", "switchTeam").put("ok", true).put("team", team.name);
                }
                default -> errObj("INVALID_ACTION", "Unsupported moderation action: " + action);
            };
        }

        private static Jval executeAsClientAdmin(String action, String target, String teamName){
            return switch(action.toLowerCase()){
                case "kick" -> {
                    Player p = findOnlinePlayer(target);
                    if(p == null) yield errObj("PLAYER_NOT_FOUND", "No online player matched: " + target);
                    Call.adminRequest(p, Packets.AdminAction.kick, null);
                    yield Jval.newObject().put("action", "kick").put("requested", true);
                }
                case "ban" -> {
                    Player p = findOnlinePlayer(target);
                    if(p == null) yield errObj("PLAYER_NOT_FOUND", "No online player matched: " + target);
                    Call.adminRequest(p, Packets.AdminAction.ban, null);
                    yield Jval.newObject().put("action", "ban").put("requested", true);
                }
                case "trace" -> {
                    Player p = findOnlinePlayer(target);
                    if(p == null) yield errObj("PLAYER_NOT_FOUND", "No online player matched: " + target);
                    Call.adminRequest(p, Packets.AdminAction.trace, null);
                    yield Jval.newObject().put("action", "trace").put("requested", true);
                }
                case "wave" -> {
                    Call.adminRequest(null, Packets.AdminAction.wave, null);
                    yield Jval.newObject().put("action", "wave").put("requested", true);
                }
                case "switchteam" -> {
                    Player p = findOnlinePlayer(target);
                    if(p == null) yield errObj("PLAYER_NOT_FOUND", "No online player matched: " + target);
                    Team team = findTeam(teamName);
                    if(team == null) yield errObj("INVALID_TEAM", "Unknown team: " + teamName);
                    Call.adminRequest(p, Packets.AdminAction.switchTeam, team);
                    yield Jval.newObject().put("action", "switchTeam").put("requested", true).put("team", team.name);
                }
                default -> errObj("FORBIDDEN", "Action '" + action + "' is only available with server/host authority.");
            };
        }

        private static Jval errObj(String code, String message){
            return Jval.newObject().put("__err", code).put("__msg", message);
        }
    }

    private static final class EvalMindustryJsTool implements McpTool{
        private final ToolDefinition def;

        EvalMindustryJsTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "code", "Rhino JavaScript code to evaluate in Mindustry's script engine.");
            this.def = new ToolDefinition(
                "eval_mindustry_js",
                "Evaluates Rhino JavaScript via Vars.mods.getScripts().runConsole(code). Full JVM access — always Tier 2.",
                ToolPackId.SERVER_ADMIN,
                ToolTier.TIER_2_PRIVILEGED_OR_DEVICE,
                schema(props, "code")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            if(!args.has("code") || !args.get("code").isString()){
                return ToolResult.error("INVALID_ARGS", "Required string argument: code.");
            }
            String code = args.getString("code", "");
            try{
                Jval result = ctx.bridge().call(() -> {
                    if(isRemoteMpClient()){
                        return Jval.newObject().put("__err", "FORBIDDEN");
                    }
                    if(Vars.mods == null || Vars.mods.getScripts() == null){
                        return Jval.newObject().put("__err", "SCRIPTS_UNAVAILABLE");
                    }
                    String output = Vars.mods.getScripts().runConsole(code);
                    return Jval.newObject().put("output", output == null ? "null" : output);
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String err = result.getString("__err", "ERROR");
                    if("FORBIDDEN".equals(err)){
                        return ToolResult.error("FORBIDDEN", "eval_mindustry_js is disabled while connected to a remote multiplayer server.");
                    }
                    return ToolResult.error("SCRIPTS_UNAVAILABLE", "Vars.mods.getScripts() is not initialized.");
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("JS_EVAL_ERROR", e.getMessage());
            }
        }
    }
}
