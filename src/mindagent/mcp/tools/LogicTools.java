package mindagent.mcp.tools;

import arc.struct.Seq;
import arc.util.serialization.Jval;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.ToolPackId;
import mindagent.mcp.McpTool;
import mindagent.mcp.ToolContext;
import mindagent.mcp.ToolDefinition;
import mindagent.mcp.ToolRegistry;
import mindagent.mcp.ToolResult;
import mindagent.mcp.ToolTier;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.logic.LAssembler;
import mindustry.logic.LExecutor;
import mindustry.logic.LVar;
import mindustry.world.blocks.logic.LogicBlock;

import java.nio.charset.StandardCharsets;

/**
 * Registers the 5 {@code logic-studio} MCP tools.
 */
public final class LogicTools{
    public static final int MAX_BYTE_LEN = 1024 * 100;
    public static final int MAX_COMPRESSED_LEN = 16_000;
    public static final int MAX_LINKS = 6000;

    private LogicTools(){}

    public static void registerAll(ToolRegistry registry){
        registry.register(new ListLogicProcessorsTool());
        registry.register(new ReadLogicTool());
        registry.register(new ValidateLogicTool());
        registry.register(new WriteLogicTool());
        registry.register(new RollbackLogicTool());
    }

    private static boolean isInGame(){
        return Vars.state != null && Vars.state.isGame() && Vars.world != null;
    }

    private static boolean isRemoteMpClient(){
        return Vars.net != null && Vars.net.client();
    }

    private static Team localTeam(){
        return (!Vars.headless && Vars.player != null) ? Vars.player.team() : null;
    }

    private static boolean hiddenByFog(Building b){
        if(!isRemoteMpClient()) return false;
        Team team = localTeam();
        return team != null && b.inFogTo(team);
    }

    private static void addIntProp(Jval props, String name, String desc){
        Jval p = Jval.newObject();
        p.put("type", "integer");
        p.put("description", desc);
        props.put(name, p);
    }

    private static void addStringProp(Jval props, String name, String desc){
        Jval p = Jval.newObject();
        p.put("type", "string");
        p.put("description", desc);
        props.put(name, p);
    }

    private static void addBoolProp(Jval props, String name, String desc){
        Jval p = Jval.newObject();
        p.put("type", "boolean");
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

    private static int countLines(String code){
        if(code == null || code.isEmpty()) return 0;
        return code.split("\\R", -1).length;
    }

    private static String checkWriteAccess(LogicBlock.LogicBuild lb){
        LogicBlock block = (LogicBlock)lb.block;
        if(!block.accessible()){
            return "FORBIDDEN_PRIVILEGED";
        }
        if(isRemoteMpClient()){
            Team t = localTeam();
            if(t == null || lb.team != t){
                return "FORBIDDEN_TEAM";
            }
        }
        return null;
    }

    private static final class ListLogicProcessorsTool implements McpTool{
        private final ToolDefinition def;

        ListLogicProcessorsTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "team", "Optional team name filter (e.g. sharded, crux).");
            this.def = new ToolDefinition(
                "list_logic_processors",
                "Lists LogicBlock processors on the map with coordinates, type, privileged flag, link count, line count, and initialized state.",
                ToolPackId.LOGIC_STUDIO,
                ToolTier.TIER_0_READ,
                schema(props)
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            String teamFilter = args.getString("team", "").trim();
            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()) return null;
                    Jval arr = Jval.newArray();
                    if(Groups.build != null){
                        for(Building b : Groups.build){
                            if(!(b instanceof LogicBlock.LogicBuild lb)) continue;
                            if(!teamFilter.isEmpty() && (b.team == null || !b.team.name.equalsIgnoreCase(teamFilter))) continue;
                            if(hiddenByFog(b)) continue;

                            Jval item = Jval.newObject();
                            item.put("x", b.tile.x);
                            item.put("y", b.tile.y);
                            item.put("block", b.block != null ? b.block.name : "unknown");
                            item.put("team", b.team != null ? b.team.name : "unknown");
                            item.put("privileged", b.block != null && b.block.privileged);
                            item.put("ipt", lb.ipt);
                            item.put("linkCount", lb.links != null ? lb.links.size : 0);
                            item.put("codeLines", countLines(lb.code));
                            item.put("initialized", lb.executor != null && lb.executor.initialized());
                            arr.add(item);
                        }
                    }
                    Jval out = Jval.newObject();
                    out.put("count", arr.asArray().size);
                    out.put("processors", arr);
                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result == null) return ToolResult.error("NOT_IN_GAME", "No map is currently loaded.");
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("LOGIC_LIST_ERROR", e.getMessage());
            }
        }
    }

    private static final class ReadLogicTool implements McpTool{
        private final ToolDefinition def;

        ReadLogicTool(){
            Jval props = Jval.newObject();
            addIntProp(props, "x", "Tile X coordinate of the logic processor.");
            addIntProp(props, "y", "Tile Y coordinate of the logic processor.");
            addBoolProp(props, "includeVars", "Include live executor variable snapshot (default true).");
            addIntProp(props, "maxVars", "Maximum number of variables to return (1..200, default 80).");
            this.def = new ToolDefinition(
                "read_logic",
                "Reads mlog source code, links, ipt, privileged flag, and live executor.vars from a LogicBlock at (x, y).",
                ToolPackId.LOGIC_STUDIO,
                ToolTier.TIER_0_READ,
                schema(props, "x", "y")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            if(!args.has("x") || !args.has("y")){
                return ToolResult.error("INVALID_ARGS", "Required integer arguments: x, y.");
            }
            int x = args.getInt("x", 0);
            int y = args.getInt("y", 0);
            boolean includeVars = args.getBool("includeVars", true);
            int maxVars = Math.max(1, Math.min(200, args.getInt("maxVars", 80)));

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()) return Jval.newObject().put("__err", "NOT_IN_GAME");
                    Building b = Vars.world.build(x, y);
                    if(b == null) return Jval.newObject().put("__err", "NOT_FOUND");
                    if(hiddenByFog(b)) return Jval.newObject().put("__err", "IN_FOG");
                    if(!(b instanceof LogicBlock.LogicBuild lb)) return Jval.newObject().put("__err", "NOT_LOGIC_BLOCK");

                    Jval links = Jval.newArray();
                    if(lb.links != null){
                        for(LogicBlock.LogicLink link : lb.links){
                            if(link == null) continue;
                            Jval lj = Jval.newObject();
                            lj.put("name", link.name != null ? link.name : "");
                            lj.put("x", link.x);
                            lj.put("y", link.y);
                            lj.put("valid", link.valid);
                            links.add(lj);
                        }
                    }

                    Jval out = Jval.newObject();
                    out.put("x", b.tile.x);
                    out.put("y", b.tile.y);
                    out.put("block", b.block != null ? b.block.name : "unknown");
                    out.put("team", b.team != null ? b.team.name : "unknown");
                    out.put("privileged", b.block != null && b.block.privileged);
                    out.put("ipt", lb.ipt);
                    out.put("code", MainThreadBridge.untrusted("logic_code", lb.code == null ? "" : lb.code));
                    out.put("links", links);

                    if(includeVars && lb.executor != null && lb.executor.vars != null){
                        Jval vars = Jval.newArray();
                        for(LVar v : lb.executor.vars){
                            if(v == null || vars.asArray().size >= maxVars) continue;
                            Jval vj = Jval.newObject();
                            vj.put("name", v.name != null ? v.name : "");
                            vj.put("isobj", v.isobj);
                            vj.put("constant", v.constant);
                            String val = v.isobj ? String.valueOf(v.objval) : Double.toString(v.numval);
                            if(val.length() > 160) val = val.substring(0, 160) + "...";
                            vj.put("value", val);
                            vars.add(vj);
                        }
                        out.put("vars", vars);
                    }
                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String code = result.getString("__err", "ERROR");
                    return ToolResult.error(code, switch(code){
                        case "NOT_IN_GAME" -> "No map is currently loaded.";
                        case "NOT_FOUND" -> "No building at (" + x + ", " + y + ").";
                        case "IN_FOG" -> "Building at (" + x + ", " + y + ") is hidden by fog of war.";
                        case "NOT_LOGIC_BLOCK" -> "Building at (" + x + ", " + y + ") is not a logic processor.";
                        default -> code;
                    });
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("LOGIC_READ_ERROR", e.getMessage());
            }
        }
    }

    private static final class ValidateLogicTool implements McpTool{
        private final ToolDefinition def;

        ValidateLogicTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "code", "Mindustry Logic (mlog) source code to validate.");
            addBoolProp(props, "privileged", "Validate with world processor privileges (default false).");
            this.def = new ToolDefinition(
                "validate_logic",
                "Dry-run compiles mlog code with LAssembler and checks compressed/uncompressed byte size and instruction limits without modifying the world.",
                ToolPackId.LOGIC_STUDIO,
                ToolTier.TIER_0_READ,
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
            boolean privileged = args.getBool("privileged", false);

            int byteLength = code.getBytes(StandardCharsets.UTF_8).length;
            if(byteLength > MAX_BYTE_LEN){
                Jval out = Jval.newObject();
                out.put("valid", false);
                out.put("byteLength", byteLength);
                out.put("maxByteLen", MAX_BYTE_LEN);
                out.put("maxCompressedLen", MAX_COMPRESSED_LEN);
                out.put("error", "Source exceeds max uncompressed byte length of " + MAX_BYTE_LEN);
                return ToolResult.ok(out);
            }

            try{
                Jval out = ctx.bridge().call(() -> {
                    if(Vars.logicVars == null){
                        return Jval.newObject().put("__err", "LOGIC_VARS_UNAVAILABLE");
                    }
                    LAssembler asm = LAssembler.assemble(code, privileged);
                    byte[] compressed = LogicBlock.compress(code, new Seq<>());
                    int instructionCount = asm.instructions == null ? 0 : asm.instructions.length;
                    int varCount = asm.vars == null ? 0 : asm.vars.size;
                    int maxInstructions = LExecutor.maxInstructions;

                    Jval warnings = Jval.newArray();
                    boolean valid = true;
                    String error = null;

                    if(compressed.length > MAX_COMPRESSED_LEN){
                        valid = false;
                        error = "Compressed code (" + compressed.length + " bytes) exceeds maxCompressedLen (" + MAX_COMPRESSED_LEN + ").";
                    }else if(instructionCount > maxInstructions){
                        valid = false;
                        error = "Instruction count (" + instructionCount + ") exceeds maxInstructions (" + maxInstructions + ").";
                    }

                    if(compressed.length > (MAX_COMPRESSED_LEN * 0.85)){
                        warnings.add("Compressed size is above 85% of the limit.");
                    }

                    Jval res = Jval.newObject();
                    res.put("valid", valid);
                    res.put("privileged", privileged);
                    res.put("instructionCount", instructionCount);
                    res.put("maxInstructions", maxInstructions);
                    res.put("varCount", varCount);
                    res.put("byteLength", byteLength);
                    res.put("maxByteLen", MAX_BYTE_LEN);
                    res.put("compressedLength", compressed.length);
                    res.put("maxCompressedLen", MAX_COMPRESSED_LEN);
                    res.put("warnings", warnings);
                    if(error != null) res.put("error", error);
                    return res;
                }, ctx.config().mainThreadTimeoutMs());
                if(out.has("__err")){
                    return ToolResult.error("LOGIC_VARS_UNAVAILABLE", "Vars.logicVars is not initialized yet.");
                }
                return ToolResult.ok(out);
            }catch(Exception e){
                Jval out = Jval.newObject();
                out.put("valid", false);
                out.put("byteLength", byteLength);
                out.put("maxCompressedLen", MAX_COMPRESSED_LEN);
                out.put("error", e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                return ToolResult.ok(out);
            }
        }
    }

    private static final class WriteLogicTool implements McpTool{
        private final ToolDefinition def;

        WriteLogicTool(){
            Jval props = Jval.newObject();
            addIntProp(props, "x", "Tile X coordinate of the logic processor.");
            addIntProp(props, "y", "Tile Y coordinate of the logic processor.");
            addStringProp(props, "code", "Validated mlog source code to write.");
            Jval linksProp = Jval.newObject();
            linksProp.put("type", "array");
            linksProp.put("description", "Optional replacement links [{x, y, name?}]. If omitted, existing links are preserved.");
            props.put("links", linksProp);

            this.def = new ToolDefinition(
                "write_logic",
                "Saves an undo snapshot, validates mlog code, and updates a LogicBlock at (x, y) via build.configure (routes through Call.tileConfig in MP).",
                ToolPackId.LOGIC_STUDIO,
                ToolTier.TIER_1_REVERSIBLE_GAME,
                schema(props, "x", "y", "code")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            if(!args.has("x") || !args.has("y") || !args.has("code") || !args.get("code").isString()){
                return ToolResult.error("INVALID_ARGS", "Required arguments: x (int), y (int), code (string).");
            }
            int x = args.getInt("x", 0);
            int y = args.getInt("y", 0);
            String code = args.getString("code", "");
            int byteLength = code.getBytes(StandardCharsets.UTF_8).length;
            if(byteLength > MAX_BYTE_LEN){
                return ToolResult.error("CODE_TOO_LARGE", "Code exceeds maxByteLen (" + MAX_BYTE_LEN + " bytes).");
            }
            Jval linksArg = (args.has("links") && args.get("links").isArray()) ? args.get("links") : null;

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()) return Jval.newObject().put("__err", "NOT_IN_GAME");
                    Building b = Vars.world.build(x, y);
                    if(b == null) return Jval.newObject().put("__err", "NOT_FOUND");
                    if(!(b instanceof LogicBlock.LogicBuild lb)) return Jval.newObject().put("__err", "NOT_LOGIC_BLOCK");

                    String denied = checkWriteAccess(lb);
                    if(denied != null) return Jval.newObject().put("__err", denied);

                    if(!ctx.rateLimiter().tryAcquire("tile_config")){
                        return Jval.newObject().put("__err", "RATE_LIMITED");
                    }
                    if(Vars.logicVars == null){
                        return Jval.newObject().put("__err", "LOGIC_VARS_UNAVAILABLE");
                    }

                    boolean privileged = lb.block.privileged;
                    LAssembler asm = LAssembler.assemble(code, privileged);
                    if(asm.instructions != null && asm.instructions.length > LExecutor.maxInstructions){
                        return Jval.newObject().put("__err", "TOO_MANY_INSTRUCTIONS");
                    }

                    Seq<LogicBlock.LogicLink> linkSeq;
                    if(linksArg != null){
                        if(linksArg.asArray().size > MAX_LINKS){
                            return Jval.newObject().put("__err", "TOO_MANY_LINKS");
                        }
                        linkSeq = new Seq<>();
                        for(Jval item : linksArg.asArray()){
                            if(!item.isObject() || !item.has("x") || !item.has("y")) continue;
                            int lx = item.getInt("x", 0) - b.tile.x;
                            int ly = item.getInt("y", 0) - b.tile.y;
                            Building target = Vars.world.build(item.getInt("x", 0), item.getInt("y", 0));
                            String name = item.getString("name", "");
                            if(name.trim().isEmpty() && target != null && target.block != null){
                                name = lb.findLinkName(target.block);
                            }
                            if(name.trim().isEmpty()) name = "link" + (linkSeq.size + 1);
                            linkSeq.add(new LogicBlock.LogicLink(lx, ly, name, true));
                        }
                    }else{
                        linkSeq = lb.relativeConnections();
                    }

                    byte[] compressed = LogicBlock.compress(code, linkSeq);
                    if(compressed.length > MAX_COMPRESSED_LEN){
                        return Jval.newObject().put("__err", "COMPRESSED_TOO_LARGE");
                    }

                    ctx.logicUndo().push(b.tile.pos(), lb.code);
                    lb.configure(compressed);

                    Jval out = Jval.newObject();
                    out.put("applied", true);
                    out.put("x", b.tile.x);
                    out.put("y", b.tile.y);
                    out.put("compressedBytes", compressed.length);
                    out.put("linksCount", linkSeq.size);
                    out.put("undoDepth", ctx.logicUndo().depth(b.tile.pos()));
                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String err = result.getString("__err", "ERROR");
                    return ToolResult.error(err, switch(err){
                        case "NOT_IN_GAME" -> "No map is currently loaded.";
                        case "NOT_FOUND" -> "No building at (" + x + ", " + y + ").";
                        case "NOT_LOGIC_BLOCK" -> "Building at (" + x + ", " + y + ") is not a logic processor.";
                        case "FORBIDDEN_PRIVILEGED" -> "This logic processor is privileged (World Processor) and cannot be edited here.";
                        case "FORBIDDEN_TEAM" -> "Cannot edit a logic processor owned by another team on a multiplayer client.";
                        case "RATE_LIMITED" -> "tile_config rate limit exceeded; retry shortly.";
                        case "LOGIC_VARS_UNAVAILABLE" -> "Vars.logicVars is not initialized yet.";
                        case "TOO_MANY_INSTRUCTIONS" -> "Code exceeds LExecutor.maxInstructions.";
                        case "TOO_MANY_LINKS" -> "Links exceed maxLinks (" + MAX_LINKS + ").";
                        case "COMPRESSED_TOO_LARGE" -> "Compressed code exceeds maxCompressedLen (" + MAX_COMPRESSED_LEN + " bytes).";
                        default -> err;
                    });
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("LOGIC_WRITE_ERROR", e.getMessage());
            }
        }
    }

    private static final class RollbackLogicTool implements McpTool{
        private final ToolDefinition def;

        RollbackLogicTool(){
            Jval props = Jval.newObject();
            addIntProp(props, "x", "Tile X coordinate of the logic processor.");
            addIntProp(props, "y", "Tile Y coordinate of the logic processor.");
            this.def = new ToolDefinition(
                "rollback_logic",
                "Restores the previous mlog code snapshot from LogicUndoStack for the processor at (x, y).",
                ToolPackId.LOGIC_STUDIO,
                ToolTier.TIER_1_REVERSIBLE_GAME,
                schema(props, "x", "y")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            if(!args.has("x") || !args.has("y")){
                return ToolResult.error("INVALID_ARGS", "Required integer arguments: x, y.");
            }
            int x = args.getInt("x", 0);
            int y = args.getInt("y", 0);

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()) return Jval.newObject().put("__err", "NOT_IN_GAME");
                    Building b = Vars.world.build(x, y);
                    if(b == null) return Jval.newObject().put("__err", "NOT_FOUND");
                    if(!(b instanceof LogicBlock.LogicBuild lb)) return Jval.newObject().put("__err", "NOT_LOGIC_BLOCK");

                    String denied = checkWriteAccess(lb);
                    if(denied != null) return Jval.newObject().put("__err", denied);

                    if(!ctx.rateLimiter().tryAcquire("tile_config")){
                        return Jval.newObject().put("__err", "RATE_LIMITED");
                    }

                    var previousOpt = ctx.logicUndo().pop(b.tile.pos());
                    if(!previousOpt.isPresent()){
                        return Jval.newObject().put("__err", "NO_UNDO_HISTORY");
                    }

                    String previousCode = previousOpt.get();
                    byte[] compressed = LogicBlock.compress(previousCode, lb.relativeConnections());
                    lb.configure(compressed);

                    Jval out = Jval.newObject();
                    out.put("rolledBack", true);
                    out.put("x", b.tile.x);
                    out.put("y", b.tile.y);
                    out.put("compressedBytes", compressed.length);
                    out.put("remainingUndoDepth", ctx.logicUndo().depth(b.tile.pos()));
                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String err = result.getString("__err", "ERROR");
                    return ToolResult.error(err, switch(err){
                        case "NOT_IN_GAME" -> "No map is currently loaded.";
                        case "NOT_FOUND" -> "No building at (" + x + ", " + y + ").";
                        case "NOT_LOGIC_BLOCK" -> "Building at (" + x + ", " + y + ") is not a logic processor.";
                        case "FORBIDDEN_PRIVILEGED" -> "This logic processor is privileged and cannot be edited here.";
                        case "FORBIDDEN_TEAM" -> "Cannot edit a logic processor owned by another team on a multiplayer client.";
                        case "RATE_LIMITED" -> "tile_config rate limit exceeded; retry shortly.";
                        case "NO_UNDO_HISTORY" -> "No undo snapshots available for (" + x + ", " + y + ").";
                        default -> err;
                    });
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("LOGIC_ROLLBACK_ERROR", e.getMessage());
            }
        }
    }
}
