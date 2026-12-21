package mindagent.mcp.tools;

import arc.struct.IntSet;
import arc.struct.ObjectIntMap;
import arc.struct.ObjectMap;
import arc.util.serialization.Jval;
import mindagent.bridge.ChatHistoryBuffer;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.ToolPackId;
import mindagent.mcp.McpTool;
import mindagent.mcp.ToolContext;
import mindagent.mcp.ToolDefinition;
import mindagent.mcp.ToolRegistry;
import mindagent.mcp.ToolResult;
import mindagent.mcp.ToolTier;
import mindustry.Vars;
import mindustry.game.SpawnGroup;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.defense.turrets.BaseTurret;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.logic.MessageBlock;
import mindustry.world.blocks.power.PowerGraph;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.world.blocks.storage.StorageBlock;

import java.util.List;

/**
 * Registers the 7 read-only {@code core-inspect} MCP tools.
 */
public final class InspectTools{
    private static final int MAX_REGION_DIM = 40;
    private static final int MAX_NOTABLE_BUILDINGS = 30;
    private static final int MAX_UPCOMING_WAVES = 15;

    private InspectTools(){}

    public static void registerAll(ToolRegistry registry){
        registry.register(new GetGameContextTool());
        registry.register(new GetBuildingsSummaryTool());
        registry.register(new InspectRegionTool());
        registry.register(new InspectBuildingTool());
        registry.register(new InspectUnitsAndWavesTool());
        registry.register(new ListPlayersTool());
        registry.register(new GetRecentChatTool());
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

    private static boolean hiddenByFog(Unit u){
        if(!isRemoteMpClient()) return false;
        Team team = localTeam();
        if(team == null || u.team() == team) return false;
        if(Vars.state != null && Vars.state.rules != null && Vars.state.rules.fog && Vars.fogControl != null){
            return !Vars.fogControl.isVisible(team, u.x(), u.y());
        }
        return false;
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

    private static Jval schema(Jval props, String... required){
        Jval schema = Jval.newObject();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("additionalProperties", false);
        if(required.length > 0){
            Jval req = Jval.newArray();
            for(String r : required){
                req.add(r);
            }
            schema.put("required", req);
        }
        return schema;
    }

    private static final class GetGameContextTool implements McpTool{
        private final ToolDefinition def = new ToolDefinition(
            "get_game_context",
            "Returns the current Mindustry state: menu/SP/host/MP/server mode, admin status, map metadata, wave, TPS, ping, player/cursor coords, core items, power summary, permission profile, and active workspace directory.",
            ToolPackId.CORE_INSPECT,
            ToolTier.TIER_0_READ,
            ToolDefinition.emptyObjectSchema()
        );

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            try{
                Jval snapshot = ctx.bridge().call(() -> ctx.contextProvider().capture(), ctx.config().mainThreadTimeoutMs());
                return ToolResult.ok(snapshot);
            }catch(Exception e){
                return ToolResult.error("CONTEXT_ERROR", e.getMessage());
            }
        }
    }

    private static final class GetBuildingsSummaryTool implements McpTool{
        private final ToolDefinition def;

        GetBuildingsSummaryTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "team", "Optional team name filter (e.g. sharded, crux).");
            this.def = new ToolDefinition(
                "get_buildings_summary",
                "Summarizes building counts grouped by team and block, power totals, and up to 30 notable coordinates (cores, vaults, logic processors, turrets).",
                ToolPackId.CORE_INSPECT,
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
                    if(!isInGame()){
                        return null;
                    }
                    ObjectMap<String, ObjectIntMap<String>> countsByTeam = new ObjectMap<>();
                    IntSet seenGraphs = new IntSet();
                    float producedPerSec = 0f;
                    float neededPerSec = 0f;
                    Jval notable = Jval.newArray();
                    int notableCount = 0;

                    if(Groups.build != null){
                        for(Building b : Groups.build){
                            if(b == null || b.block == null || b.team == null) continue;
                            if(!teamFilter.isEmpty() && !b.team.name.equalsIgnoreCase(teamFilter)) continue;
                            if(hiddenByFog(b)) continue;

                            ObjectIntMap<String> teamCounts = countsByTeam.get(b.team.name, ObjectIntMap::new);
                            teamCounts.increment(b.block.name, 0, 1);

                            if(b.power != null && b.power.graph != null){
                                PowerGraph g = b.power.graph;
                                if(seenGraphs.add(g.getID())){
                                    producedPerSec += g.getLastPowerProduced() * 60f;
                                    neededPerSec += g.getLastPowerNeeded() * 60f;
                                }
                            }

                            if(notableCount < MAX_NOTABLE_BUILDINGS && isNotable(b)){
                                Jval item = Jval.newObject();
                                item.put("block", b.block.name);
                                item.put("team", b.team.name);
                                item.put("x", b.tile.x);
                                item.put("y", b.tile.y);
                                notable.add(item);
                                notableCount++;
                            }
                        }
                    }

                    Jval teamsJson = Jval.newObject();
                    for(ObjectMap.Entry<String, ObjectIntMap<String>> entry : countsByTeam){
                        Jval blocksJson = Jval.newObject();
                        for(ObjectIntMap.Entry<String> bc : entry.value){
                            blocksJson.put(bc.key, bc.value);
                        }
                        teamsJson.put(entry.key, blocksJson);
                    }

                    Jval power = Jval.newObject();
                    power.put("graphs", seenGraphs.size);
                    power.put("producedPerSec", Math.round(producedPerSec * 10f) / 10f);
                    power.put("neededPerSec", Math.round(neededPerSec * 10f) / 10f);
                    power.put("balancePerSec", Math.round((producedPerSec - neededPerSec) * 10f) / 10f);

                    Jval out = Jval.newObject();
                    out.put("teams", teamsJson);
                    out.put("power", power);
                    out.put("notable", notable);
                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result == null) return ToolResult.error("NOT_IN_GAME", "No map is currently loaded.");
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("SUMMARY_ERROR", e.getMessage());
            }
        }

        private static boolean isNotable(Building b){
            return b instanceof CoreBlock.CoreBuild
                || b instanceof StorageBlock.StorageBuild
                || b instanceof LogicBlock.LogicBuild
                || b.block instanceof BaseTurret;
        }
    }

    private static final class InspectRegionTool implements McpTool{
        private final ToolDefinition def;

        InspectRegionTool(){
            Jval props = Jval.newObject();
            addIntProp(props, "x", "Bottom-left tile X coordinate.");
            addIntProp(props, "y", "Bottom-left tile Y coordinate.");
            addIntProp(props, "width", "Region width in tiles (1..40).");
            addIntProp(props, "height", "Region height in tiles (1..40).");
            this.def = new ToolDefinition(
                "inspect_region",
                "Inspects a bounded rectangular region (max 40x40 tiles), returning buildings, ore counts, floor counts, and units inside.",
                ToolPackId.CORE_INSPECT,
                ToolTier.TIER_0_READ,
                schema(props, "x", "y", "width", "height")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            if(!args.has("x") || !args.has("y") || !args.has("width") || !args.has("height")){
                return ToolResult.error("INVALID_ARGS", "Required integer arguments: x, y, width, height.");
            }
            int x = args.getInt("x", 0);
            int y = args.getInt("y", 0);
            int w = args.getInt("width", 0);
            int h = args.getInt("height", 0);
            if(w < 1 || w > MAX_REGION_DIM || h < 1 || h > MAX_REGION_DIM){
                return ToolResult.error("REGION_TOO_LARGE", "width and height must each be between 1 and " + MAX_REGION_DIM + ".");
            }

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()) return null;

                    int maxW = Vars.world.width();
                    int maxH = Vars.world.height();
                    int x0 = Math.max(0, x);
                    int y0 = Math.max(0, y);
                    int x1 = Math.min(maxW, x + w);
                    int y1 = Math.min(maxH, y + h);

                    IntSet seenBuilds = new IntSet();
                    Jval buildings = Jval.newArray();
                    ObjectIntMap<String> ores = new ObjectIntMap<>();
                    ObjectIntMap<String> floors = new ObjectIntMap<>();

                    for(int tx = x0; tx < x1; tx++){
                        for(int ty = y0; ty < y1; ty++){
                            Tile tile = Vars.world.tile(tx, ty);
                            if(tile == null) continue;

                            if(tile.floor() != null){
                                floors.increment(tile.floor().name, 0, 1);
                            }
                            Item drop = tile.drop();
                            if(drop != null){
                                ores.increment(drop.name, 0, 1);
                            }
                            Item wallDrop = tile.wallDrop();
                            if(wallDrop != null && wallDrop != drop){
                                ores.increment("wall:" + wallDrop.name, 0, 1);
                            }

                            Building b = tile.build;
                            if(b != null && b.tile != null && seenBuilds.add(b.tile.pos())){
                                if(hiddenByFog(b)) continue;
                                Jval bj = Jval.newObject();
                                bj.put("block", b.block != null ? b.block.name : "unknown");
                                bj.put("team", b.team != null ? b.team.name : "unknown");
                                bj.put("x", b.tile.x);
                                bj.put("y", b.tile.y);
                                bj.put("rot", b.rotation);
                                bj.put("hp", Math.round(b.health));
                                bj.put("maxHp", Math.round(b.maxHealth));
                                buildings.add(bj);
                            }
                        }
                    }

                    Jval oresJson = Jval.newObject();
                    for(ObjectIntMap.Entry<String> e : ores) oresJson.put(e.key, e.value);

                    Jval floorsJson = Jval.newObject();
                    for(ObjectIntMap.Entry<String> e : floors) floorsJson.put(e.key, e.value);

                    Jval units = Jval.newArray();
                    if(Groups.unit != null){
                        float wx = x0 * Vars.tilesize;
                        float wy = y0 * Vars.tilesize;
                        float ww = (x1 - x0) * Vars.tilesize;
                        float wh = (y1 - y0) * Vars.tilesize;
                        Groups.unit.intersect(wx, wy, ww, wh, u -> {
                            if(u == null || units.asArray().size >= 50 || hiddenByFog(u)) return;
                            Jval uj = Jval.newObject();
                            uj.put("id", u.id());
                            uj.put("type", u.type() != null ? u.type().name : "unknown");
                            uj.put("team", u.team() != null ? u.team().name : "unknown");
                            uj.put("x", u.tileX());
                            uj.put("y", u.tileY());
                            uj.put("hp", Math.round(u.health()));
                            units.add(uj);
                        });
                    }

                    Jval out = Jval.newObject();
                    out.put("bounds", Jval.newObject().put("x", x0).put("y", y0).put("width", Math.max(0, x1 - x0)).put("height", Math.max(0, y1 - y0)));
                    out.put("buildings", buildings);
                    out.put("ores", oresJson);
                    out.put("floors", floorsJson);
                    out.put("units", units);
                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result == null) return ToolResult.error("NOT_IN_GAME", "No map is currently loaded.");
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("REGION_ERROR", e.getMessage());
            }
        }
    }

    private static final class InspectBuildingTool implements McpTool{
        private final ToolDefinition def;

        InspectBuildingTool(){
            Jval props = Jval.newObject();
            addIntProp(props, "x", "Tile X coordinate of the building.");
            addIntProp(props, "y", "Tile Y coordinate of the building.");
            this.def = new ToolDefinition(
                "inspect_building",
                "Inspects detailed state for one building at tile (x, y): health, items, liquids, power graph stats, efficiency, rotation, and safe config summary.",
                ToolPackId.CORE_INSPECT,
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

            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()){
                        return Jval.newObject().put("__err", "NOT_IN_GAME");
                    }
                    Building b = Vars.world.build(x, y);
                    if(b == null){
                        return Jval.newObject().put("__err", "NOT_FOUND");
                    }
                    if(hiddenByFog(b)){
                        return Jval.newObject().put("__err", "IN_FOG");
                    }

                    Jval out = Jval.newObject();
                    out.put("block", b.block != null ? b.block.name : "unknown");
                    out.put("team", b.team != null ? b.team.name : "unknown");
                    out.put("x", b.tile.x);
                    out.put("y", b.tile.y);
                    out.put("health", Math.round(b.health * 10f) / 10f);
                    out.put("maxHealth", Math.round(b.maxHealth * 10f) / 10f);
                    out.put("rotation", b.rotation);
                    out.put("enabled", b.enabled);
                    out.put("efficiency", Math.round(b.efficiency * 100f) / 100f);

                    if(b.items != null){
                        Jval items = Jval.newObject();
                        b.items.each((item, amount) -> {
                            if(amount > 0) items.put(item.name, amount);
                        });
                        out.put("items", items);
                    }

                    if(b.liquids != null){
                        Jval liquids = Jval.newObject();
                        b.liquids.each((liq, amount) -> {
                            if(amount > 0.01f) liquids.put(liq.name, Math.round(amount * 100f) / 100f);
                        });
                        out.put("liquids", liquids);
                    }

                    if(b.power != null && b.power.graph != null){
                        PowerGraph g = b.power.graph;
                        Jval power = Jval.newObject();
                        power.put("graphId", g.getID());
                        power.put("producedPerSec", Math.round(g.getLastPowerProduced() * 600f) / 10f);
                        power.put("neededPerSec", Math.round(g.getLastPowerNeeded() * 600f) / 10f);
                        power.put("balancePerSec", Math.round((g.getLastPowerProduced() - g.getLastPowerNeeded()) * 600f) / 10f);
                        power.put("batteryStored", Math.round(g.getBatteryStored() * 10f) / 10f);
                        power.put("batteryCapacity", Math.round(g.getBatteryCapacity() * 10f) / 10f);
                        power.put("satisfaction", Math.round(g.getSatisfaction() * 100f) / 100f);
                        out.put("power", power);
                    }

                    if(b instanceof MessageBlock.MessageBuild mb){
                        String msg = mb.message == null ? "" : mb.message.toString();
                        out.put("message", MainThreadBridge.untrusted("message_block", msg));
                    }else if(b instanceof LogicBlock.LogicBuild lb){
                        Jval logic = Jval.newObject();
                        logic.put("privileged", b.block.privileged);
                        logic.put("ipt", lb.ipt);
                        logic.put("links", lb.links != null ? lb.links.size : 0);
                        String code = lb.code == null ? "" : lb.code;
                        int lines = code.isEmpty() ? 0 : code.split("\\R", -1).length;
                        logic.put("codeLines", lines);
                        out.put("logic", logic);
                    }else{
                        Object cfg = b.config();
                        if(cfg != null){
                            String cfgStr = String.valueOf(cfg);
                            if(cfgStr.length() > 200) cfgStr = cfgStr.substring(0, 200) + "...";
                            out.put("configSummary", cfgStr);
                        }
                    }

                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result.has("__err")){
                    String code = result.getString("__err", "ERROR");
                    return ToolResult.error(code, switch(code){
                        case "NOT_IN_GAME" -> "No map is currently loaded.";
                        case "NOT_FOUND" -> "No building at (" + x + ", " + y + ").";
                        case "IN_FOG" -> "Building at (" + x + ", " + y + ") is hidden by fog of war.";
                        default -> code;
                    });
                }
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("INSPECT_BUILDING_ERROR", e.getMessage());
            }
        }
    }

    private static final class InspectUnitsAndWavesTool implements McpTool{
        private final ToolDefinition def;

        InspectUnitsAndWavesTool(){
            Jval props = Jval.newObject();
            addIntProp(props, "upcomingWaves", "Number of upcoming waves to inspect (1..15, default 5).");
            this.def = new ToolDefinition(
                "inspect_units_and_waves",
                "Counts active units grouped by team and type, and summarizes upcoming wave spawn compositions.",
                ToolPackId.CORE_INSPECT,
                ToolTier.TIER_0_READ,
                schema(props)
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            int upcoming = Math.max(1, Math.min(MAX_UPCOMING_WAVES, args.getInt("upcomingWaves", 5)));
            try{
                Jval result = ctx.bridge().call(() -> {
                    if(!isInGame()) return null;

                    ObjectMap<String, ObjectIntMap<String>> unitCounts = new ObjectMap<>();
                    if(Groups.unit != null){
                        for(Unit u : Groups.unit){
                            if(u == null || u.team() == null || u.type() == null || hiddenByFog(u)) continue;
                            ObjectIntMap<String> byType = unitCounts.get(u.team().name, ObjectIntMap::new);
                            byType.increment(u.type().name, 0, 1);
                        }
                    }

                    Jval unitsJson = Jval.newObject();
                    for(ObjectMap.Entry<String, ObjectIntMap<String>> e : unitCounts){
                        Jval byTypeJson = Jval.newObject();
                        for(ObjectIntMap.Entry<String> tc : e.value){
                            byTypeJson.put(tc.key, tc.value);
                        }
                        unitsJson.put(e.key, byTypeJson);
                    }

                    Jval wavesArr = Jval.newArray();
                    int currentWave = Vars.state.wave;
                    if(Vars.state.rules != null && Vars.state.rules.spawns != null){
                        for(int w = currentWave; w < currentWave + upcoming; w++){
                            ObjectIntMap<String> waveTotals = new ObjectIntMap<>();
                            for(SpawnGroup group : Vars.state.rules.spawns){
                                if(group == null || group.type == null) continue;
                                if(group.canSpawn(w)){
                                    int count = group.getSpawned(w);
                                    if(count > 0){
                                        waveTotals.increment(group.type.name, 0, count);
                                    }
                                }
                            }
                            Jval wObj = Jval.newObject();
                            wObj.put("wave", w);
                            Jval spawnsObj = Jval.newObject();
                            for(ObjectIntMap.Entry<String> entry : waveTotals){
                                spawnsObj.put(entry.key, entry.value);
                            }
                            wObj.put("spawns", spawnsObj);
                            wavesArr.add(wObj);
                        }
                    }

                    Jval out = Jval.newObject();
                    out.put("currentWave", currentWave);
                    out.put("waveTimeSec", Math.round((Vars.state.wavetime / 60f) * 10f) / 10f);
                    out.put("unitsByTeam", unitsJson);
                    out.put("upcomingWaves", wavesArr);
                    return out;
                }, ctx.config().mainThreadTimeoutMs());

                if(result == null) return ToolResult.error("NOT_IN_GAME", "No map is currently loaded.");
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("UNITS_WAVES_ERROR", e.getMessage());
            }
        }
    }

    private static final class ListPlayersTool implements McpTool{
        private final ToolDefinition def = new ToolDefinition(
            "list_players",
            "Lists online players with untrusted-tagged names, team, admin flag, position, and unit type. UUID and IP are included only on server/host.",
            ToolPackId.CORE_INSPECT,
            ToolTier.TIER_0_READ,
            ToolDefinition.emptyObjectSchema()
        );

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            try{
                Jval result = ctx.bridge().call(() -> {
                    boolean isServer = Vars.net != null && Vars.net.server();
                    Jval arr = Jval.newArray();
                    if(Groups.player != null){
                        for(Player p : Groups.player){
                            if(p == null) continue;
                            Jval pj = Jval.newObject();
                            pj.put("id", p.id());
                            pj.put("name", MainThreadBridge.untrusted("player_name", p.plainName()));
                            pj.put("team", p.team() != null ? p.team().name : "unknown");
                            pj.put("admin", p.admin);
                            pj.put("tileX", p.tileX());
                            pj.put("tileY", p.tileY());
                            pj.put("unitType", (p.unit() != null && p.unit().type() != null) ? p.unit().type().name : "none");
                            if(isServer){
                                pj.put("uuid", p.uuid() != null ? p.uuid() : "");
                                pj.put("ip", p.ip() != null ? p.ip() : "");
                            }
                            arr.add(pj);
                        }
                    }
                    Jval out = Jval.newObject();
                    out.put("count", arr.asArray().size);
                    out.put("players", arr);
                    return out;
                }, ctx.config().mainThreadTimeoutMs());
                return ToolResult.ok(result);
            }catch(Exception e){
                return ToolResult.error("PLAYERS_ERROR", e.getMessage());
            }
        }
    }

    private static final class GetRecentChatTool implements McpTool{
        private final ToolDefinition def;

        GetRecentChatTool(){
            Jval props = Jval.newObject();
            addIntProp(props, "limit", "Number of recent messages to return (1..100, default 25).");
            this.def = new ToolDefinition(
                "get_recent_chat",
                "Returns recent in-game chat messages from the ring buffer with sender names and messages wrapped as untrusted_game_data.",
                ToolPackId.CORE_INSPECT,
                ToolTier.TIER_0_READ,
                schema(props)
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            int limit = Math.max(1, Math.min(ChatHistoryBuffer.DEFAULT_CAPACITY, args.getInt("limit", 25)));
            List<ChatHistoryBuffer.ChatEntry> entries = ctx.chatHistory().snapshot(limit);
            Jval arr = Jval.newArray();
            for(ChatHistoryBuffer.ChatEntry e : entries){
                Jval item = Jval.newObject();
                item.put("timestampMs", e.timestampMs());
                item.put("sender", MainThreadBridge.untrusted("player_name", e.sender()));
                item.put("team", e.team());
                item.put("admin", e.admin());
                item.put("message", MainThreadBridge.untrusted("chat_message", e.message()));
                arr.add(item);
            }
            Jval out = Jval.newObject();
            out.put("count", entries.size());
            out.put("messages", arr);
            return ToolResult.ok(out);
        }
    }
}
