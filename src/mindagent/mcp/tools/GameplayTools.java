package mindagent.mcp.tools;

import arc.Core;
import arc.math.geom.Vec2;
import arc.struct.IntSeq;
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
import mindustry.ai.UnitCommand;
import mindustry.ai.UnitStance;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Schematic;
import mindustry.game.Schematics;
import mindustry.game.Team;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.world.Block;

/**
 * Registers the 6 {@code gameplay-assist} MCP tools.
 */
public final class GameplayTools{
    private static final int MAX_PLANS_PER_CALL = 40;
    private static final int MAX_SCHEMATIC_PLANS = 150;
    private static final int MAX_UNIT_IDS = 100;
    private static final int MAX_PING_TEXT = 60;

    private GameplayTools(){}

    public static void registerAll(ToolRegistry registry){
        registry.register(new ListSchematicsTool());
        registry.register(new QueueBuildPlansTool());
        registry.register(new PlaceSchematicTool());
        registry.register(new PingLocationTool());
        registry.register(new MoveCameraTool());
        registry.register(new CommandUnitsTool());
    }

    private static boolean isInGame(){
        return Vars.state != null && Vars.state.isGame() && Vars.world != null;
    }

    private static boolean isRemoteMpClient(){
        return Vars.net != null && Vars.net.client();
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

    private static Schematic findSchematicByName(String query){
        if(Vars.schematics == null || query == null || query.trim().isEmpty()) return null;
        String q = query.trim().toLowerCase();
        Schematic partial = null;
        for(Schematic s : Vars.schematics.all()){
            if(s == null) continue;
            String name = s.name() == null ? "" : s.name().toLowerCase();
            if(name.equals(q)) return s;
            if(partial == null && name.contains(q)) partial = s;
        }
        return partial;
    }

    private static final class ListSchematicsTool implements McpTool{
        private final ToolDefinition def;

        ListSchematicsTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "query", "Optional case-insensitive name substring filter.");
            addIntProp(props, "limit", "Maximum number of schematics to return (1..100, default 25).");
            this.def = new ToolDefinition(
                "list_schematics",
                "Lists saved Mindustry schematics with dimensions, tile count, and resource requirements.",
                ToolPackId.GAMEPLAY_ASSIST,
                ToolTier.TIER_0_READ,
                schema(props)
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            String query = args.getString("query", "").trim().toLowerCase();
            int limit = Math.max(1, Math.min(100, args.getInt("limit", 25)));
            try{
                Jval result = ctx.bridge().call(() -> {
                    Jval arr = Jval.newArray();
                    if(Vars.schematics != null){
                        for(Schematic s : Vars.schematics.all()){
                            if(s == null || arr.asArray().size >= limit) continue;
                            String rawName = s.name() == null ? "" : s.name();
                            if(!query.isEmpty() && !rawName.toLowerCase().contains(query)) continue;

                            Jval reqs = Jval.newObject();
                            if(s.requirements() != null){
                                s.requirements().each((item, amount) -> {
                                    if(amount > 0) reqs.put(item.name, amount);
                                });
                            }

                            Jval item = Jval.newObject();
                            item.put("name", MainThreadBridge.untrusted("schematic_name", rawName));
                            item.put("width", s.width);
                            item.put("height", s.height);
                            item.put("tileCount", s.tiles != null ? s.tiles.size : 0);
                            item.put("requirements", reqs);
                            arr.add(item);
                        }
                    }
                    Jval out = Jval.newObject();
                    out.put("count", arr.asArray().size);
                    out.put("schematics", arr);
                    return out;
                }, ctx.config().mainThreadTimeoutMs());
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("SCHEMATICS_LIST_ERROR", e.getMessage());
            }
        }
    }

    private static final class QueueBuildPlansTool implements McpTool{
        private final ToolDefinition def;

        QueueBuildPlansTool(){
            Jval props = Jval.newObject();
            Jval plansProp = Jval.newObject();
            plansProp.put("type", "array");
            plansProp.put("description", "Up to 40 build plans: [{x, y, block?, rotation?, break?}].");
            props.put("plans", plansProp);
            this.def = new ToolDefinition(
                "queue_build_plans",
                "Queues up to 40 BuildPlans (place or break) on the local player unit (rate-limited).",
                ToolPackId.GAMEPLAY_ASSIST,
                ToolTier.TIER_1_REVERSIBLE_GAME,
                schema(props, "plans")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            if(!args.has("plans") || !args.get("plans").isArray()){
                return ToolResult.error("INVALID_ARGS", "Required array argument: plans.");
            }
            Jval plans = args.get("plans");
            int count = plans.asArray().size;
            if(count == 0){
                return ToolResult.ok(Jval.newObject().put("queued", 0).put("skipped", 0));
            }
            if(count > MAX_PLANS_PER_CALL){
                return ToolResult.error("TOO_MANY_PLANS", "Maximum " + MAX_PLANS_PER_CALL + " plans per call.");
            }

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()) return Jval.newObject().put("__err", "NOT_IN_GAME");
                    if(Vars.headless || Vars.player == null || Vars.player.unit() == null){
                        return Jval.newObject().put("__err", "NO_PLAYER_UNIT");
                    }
                    if(!ctx.rateLimiter().tryAcquire("build_plan", count)){
                        return Jval.newObject().put("__err", "RATE_LIMITED");
                    }

                    Unit unit = Vars.player.unit();
                    int queued = 0;
                    int skipped = 0;
                    Jval errors = Jval.newArray();

                    for(Jval p : plans.asArray()){
                        if(!p.isObject() || !p.has("x") || !p.has("y")){
                            skipped++;
                            continue;
                        }
                        int tx = p.getInt("x", 0);
                        int ty = p.getInt("y", 0);
                        if(tx < 0 || ty < 0 || tx >= Vars.world.width() || ty >= Vars.world.height()){
                            skipped++;
                            errors.add("Out of bounds: (" + tx + ", " + ty + ")");
                            continue;
                        }
                        boolean breaking = p.getBool("break", false);
                        if(breaking){
                            unit.addBuild(new BuildPlan(tx, ty));
                            queued++;
                            continue;
                        }
                        String blockName = p.getString("block", "").trim();
                        Block block = Vars.content != null ? Vars.content.block(blockName) : null;
                        if(block == null){
                            skipped++;
                            errors.add("Unknown block: " + blockName);
                            continue;
                        }
                        int rot = p.getInt("rotation", 0) & 3;
                        unit.addBuild(new BuildPlan(tx, ty, rot, block));
                        queued++;
                    }

                    Jval out = Jval.newObject();
                    out.put("queued", queued);
                    out.put("skipped", skipped);
                    if(errors.asArray().size > 0) out.put("errors", errors);
                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String err = result.getString("__err", "ERROR");
                    return ToolResult.error(err, switch(err){
                        case "NOT_IN_GAME" -> "No map is currently loaded.";
                        case "NO_PLAYER_UNIT" -> "No controllable player unit is available.";
                        case "RATE_LIMITED" -> "build_plan rate limit exceeded; retry shortly.";
                        default -> err;
                    });
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("QUEUE_PLANS_ERROR", e.getMessage());
            }
        }
    }

    private static final class PlaceSchematicTool implements McpTool{
        private final ToolDefinition def;

        PlaceSchematicTool(){
            Jval props = Jval.newObject();
            addIntProp(props, "x", "Origin tile X coordinate.");
            addIntProp(props, "y", "Origin tile Y coordinate.");
            addStringProp(props, "name", "Saved schematic name (exact or substring match).");
            addStringProp(props, "base64", "Base64 schematic string (alternative to name).");
            addIntProp(props, "rotation", "Clockwise 90-degree rotations (0..3, default 0).");
            addBoolProp(props, "direct", "If true, place instantly via Schematics.place (forbidden on remote MP client).");
            this.def = new ToolDefinition(
                "place_schematic",
                "Places a saved or base64 schematic at (x, y) as BuildPlans (default, max 150) or directly on SP/host/server.",
                ToolPackId.GAMEPLAY_ASSIST,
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
            String name = args.getString("name", "").trim();
            String base64 = args.getString("base64", "").trim();
            int rotation = args.getInt("rotation", 0) & 3;
            boolean direct = args.getBool("direct", false);

            if(name.isEmpty() && base64.isEmpty()){
                return ToolResult.error("INVALID_ARGS", "Provide either 'name' or 'base64'.");
            }

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()) return Jval.newObject().put("__err", "NOT_IN_GAME");
                    if(direct && isRemoteMpClient()){
                        return Jval.newObject().put("__err", "FORBIDDEN");
                    }

                    Schematic schem;
                    if(!base64.isEmpty()){
                        schem = Schematics.readBase64(base64);
                    }else{
                        schem = findSchematicByName(name);
                    }
                    if(schem == null){
                        return Jval.newObject().put("__err", "SCHEMATIC_NOT_FOUND");
                    }
                    if(rotation != 0){
                        schem = Schematics.rotate(schem, rotation);
                    }

                    if(direct){
                        Team team = (Vars.player != null && Vars.player.team() != null)
                            ? Vars.player.team()
                            : (Vars.state.rules != null ? Vars.state.rules.defaultTeam : Team.sharded);
                        Schematics.place(schem, x, y, team);
                        Jval out = Jval.newObject();
                        out.put("placedDirectly", true);
                        out.put("x", x);
                        out.put("y", y);
                        out.put("width", schem.width);
                        out.put("height", schem.height);
                        out.put("tiles", schem.tiles != null ? schem.tiles.size : 0);
                        return out;
                    }

                    if(Vars.headless || Vars.player == null || Vars.player.unit() == null || Vars.schematics == null){
                        return Jval.newObject().put("__err", "NO_PLAYER_UNIT");
                    }

                    Seq<BuildPlan> plans = Vars.schematics.toPlans(schem, x, y);
                    if(plans.size > MAX_SCHEMATIC_PLANS){
                        return Jval.newObject().put("__err", "TOO_MANY_PLANS");
                    }
                    int cost = Math.min(20, Math.max(1, plans.size));
                    if(!ctx.rateLimiter().tryAcquire("build_plan", cost)){
                        return Jval.newObject().put("__err", "RATE_LIMITED");
                    }

                    Unit unit = Vars.player.unit();
                    for(BuildPlan plan : plans){
                        unit.addBuild(plan);
                    }

                    Jval out = Jval.newObject();
                    out.put("placedDirectly", false);
                    out.put("queuedPlans", plans.size);
                    out.put("x", x);
                    out.put("y", y);
                    out.put("width", schem.width);
                    out.put("height", schem.height);
                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String err = result.getString("__err", "ERROR");
                    return ToolResult.error(err, switch(err){
                        case "NOT_IN_GAME" -> "No map is currently loaded.";
                        case "FORBIDDEN" -> "direct=true schematic placement is forbidden on remote multiplayer clients.";
                        case "SCHEMATIC_NOT_FOUND" -> "Schematic could not be found or parsed.";
                        case "NO_PLAYER_UNIT" -> "No controllable player unit is available.";
                        case "TOO_MANY_PLANS" -> "Schematic exceeds max plan count (" + MAX_SCHEMATIC_PLANS + ").";
                        case "RATE_LIMITED" -> "build_plan rate limit exceeded; retry shortly.";
                        default -> err;
                    });
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("PLACE_SCHEMATIC_ERROR", e.getMessage());
            }
        }
    }

    private static final class PingLocationTool implements McpTool{
        private final ToolDefinition def;

        PingLocationTool(){
            Jval props = Jval.newObject();
            addIntProp(props, "x", "Tile X coordinate.");
            addIntProp(props, "y", "Tile Y coordinate.");
            addStringProp(props, "text", "Optional short ping label (max 60 chars).");
            this.def = new ToolDefinition(
                "ping_location",
                "Sends a map ping at tile (x, y) with optional short text (rate-limited).",
                ToolPackId.GAMEPLAY_ASSIST,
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
            String text = args.getString("text", "");
            if(text.length() > MAX_PING_TEXT) text = text.substring(0, MAX_PING_TEXT);
            final String label = text;

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()) return Jval.newObject().put("__err", "NOT_IN_GAME");
                    if(Vars.headless || Vars.player == null){
                        return Jval.newObject().put("__err", "NO_PLAYER");
                    }
                    if(!ctx.rateLimiter().tryAcquire("ping")){
                        return Jval.newObject().put("__err", "RATE_LIMITED");
                    }
                    Call.pingLocation(Vars.player, x * Vars.tilesize, y * Vars.tilesize, label);
                    return Jval.newObject().put("pinged", true).put("x", x).put("y", y).put("text", label);
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String err = result.getString("__err", "ERROR");
                    return ToolResult.error(err, switch(err){
                        case "RATE_LIMITED" -> "ping rate limit exceeded; retry shortly.";
                        case "NO_PLAYER" -> "No local player entity available for pingLocation.";
                        default -> "No map is currently loaded.";
                    });
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("PING_ERROR", e.getMessage());
            }
        }
    }

    private static final class MoveCameraTool implements McpTool{
        private final ToolDefinition def;

        MoveCameraTool(){
            Jval props = Jval.newObject();
            addIntProp(props, "x", "Target tile X coordinate.");
            addIntProp(props, "y", "Target tile Y coordinate.");
            this.def = new ToolDefinition(
                "move_camera",
                "Moves the local client camera to tile (x, y).",
                ToolPackId.GAMEPLAY_ASSIST,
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
                    if(Vars.headless || Core.camera == null || Core.camera.position == null){
                        return Jval.newObject().put("__err", "HEADLESS");
                    }
                    if(!isInGame()){
                        return Jval.newObject().put("__err", "NOT_IN_GAME");
                    }
                    Core.camera.position.set(x * Vars.tilesize, y * Vars.tilesize);
                    return Jval.newObject().put("moved", true).put("x", x).put("y", y);
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String err = result.getString("__err", "ERROR");
                    return ToolResult.error(err, err.equals("HEADLESS")
                        ? "Camera control is unavailable on a headless server."
                        : "No map is currently loaded.");
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("CAMERA_ERROR", e.getMessage());
            }
        }
    }

    private static final class CommandUnitsTool implements McpTool{
        private final ToolDefinition def;

        CommandUnitsTool(){
            Jval props = Jval.newObject();
            Jval idsProp = Jval.newObject();
            idsProp.put("type", "array");
            idsProp.put("description", "Array of unit IDs (max 100).");
            props.put("unitIds", idsProp);
            addIntProp(props, "targetX", "Optional move/attack target tile X.");
            addIntProp(props, "targetY", "Optional move/attack target tile Y.");
            addStringProp(props, "command", "Optional UnitCommand name (e.g. move, repair, rebuild, mine, assist).");
            addStringProp(props, "stance", "Optional UnitStance name (e.g. pursueTarget, holdPosition, patrol, boost).");
            addBoolProp(props, "stanceEnable", "Enable or disable the specified stance (default true).");
            addBoolProp(props, "queue", "Queue the move order (default false).");
            this.def = new ToolDefinition(
                "command_units",
                "Issues RTS move/command/stance orders to up to 100 friendly units.",
                ToolPackId.GAMEPLAY_ASSIST,
                ToolTier.TIER_1_REVERSIBLE_GAME,
                schema(props, "unitIds")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            if(!args.has("unitIds") || !args.get("unitIds").isArray()){
                return ToolResult.error("INVALID_ARGS", "Required array argument: unitIds.");
            }
            Jval idsArr = args.get("unitIds");
            if(idsArr.asArray().size == 0){
                return ToolResult.error("INVALID_ARGS", "unitIds must not be empty.");
            }
            if(idsArr.asArray().size > MAX_UNIT_IDS){
                return ToolResult.error("TOO_MANY_UNITS", "Maximum " + MAX_UNIT_IDS + " units per call.");
            }

            boolean hasTarget = args.has("targetX") && args.has("targetY");
            int targetX = args.getInt("targetX", 0);
            int targetY = args.getInt("targetY", 0);
            String commandName = args.getString("command", "").trim();
            String stanceName = args.getString("stance", "").trim();
            boolean stanceEnable = args.getBool("stanceEnable", true);
            boolean queue = args.getBool("queue", false);

            if(!hasTarget && commandName.isEmpty() && stanceName.isEmpty()){
                return ToolResult.error("INVALID_ARGS", "Specify at least one of targetX/targetY, command, or stance.");
            }

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()) return Jval.newObject().put("__err", "NOT_IN_GAME");
                    if(Vars.player == null) return Jval.newObject().put("__err", "NO_PLAYER");
                    if(!ctx.rateLimiter().tryAcquire("unit_command")){
                        return Jval.newObject().put("__err", "RATE_LIMITED");
                    }

                    IntSeq validIds = new IntSeq();
                    Team myTeam = Vars.player.team();

                    for(Jval item : idsArr.asArray()){
                        if(!item.isNumber()) continue;
                        int id = item.asInt();
                        Unit u = Groups.unit != null ? Groups.unit.getByID(id) : null;
                        if(u == null) continue;
                        if(myTeam != null && u.team() != myTeam) continue;
                        validIds.add(id);
                    }

                    if(validIds.size == 0){
                        return Jval.newObject().put("__err", "NO_VALID_UNITS");
                    }

                    int[] ids = validIds.toArray();
                    Jval applied = Jval.newArray();

                    if(!commandName.isEmpty() && Vars.content != null){
                        UnitCommand cmd = Vars.content.unitCommand(commandName);
                        if(cmd == null) return Jval.newObject().put("__err", "UNKNOWN_COMMAND");
                        Call.setUnitCommand(Vars.player, ids, cmd);
                        applied.add("command:" + cmd.name);
                    }

                    if(!stanceName.isEmpty() && Vars.content != null){
                        UnitStance st = Vars.content.unitStance(stanceName);
                        if(st == null) return Jval.newObject().put("__err", "UNKNOWN_STANCE");
                        Call.setUnitStance(Vars.player, ids, st, stanceEnable);
                        applied.add("stance:" + st.name + "=" + stanceEnable);
                    }

                    if(hasTarget){
                        Call.commandUnits(Vars.player, ids, null, null,
                            new Vec2(targetX * Vars.tilesize, targetY * Vars.tilesize), queue, false);
                        applied.add("move:(" + targetX + "," + targetY + ")");
                    }

                    Jval out = Jval.newObject();
                    out.put("unitCount", ids.length);
                    out.put("applied", applied);
                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String err = result.getString("__err", "ERROR");
                    return ToolResult.error(err, switch(err){
                        case "NOT_IN_GAME" -> "No map is currently loaded.";
                        case "NO_PLAYER" -> "No local player entity available.";
                        case "RATE_LIMITED" -> "unit_command rate limit exceeded; retry shortly.";
                        case "NO_VALID_UNITS" -> "No valid friendly units matched the provided unitIds.";
                        case "UNKNOWN_COMMAND" -> "Unknown UnitCommand: " + commandName;
                        case "UNKNOWN_STANCE" -> "Unknown UnitStance: " + stanceName;
                        default -> err;
                    });
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("COMMAND_UNITS_ERROR", e.getMessage());
            }
        }
    }
}
