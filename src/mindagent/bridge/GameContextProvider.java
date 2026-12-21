package mindagent.bridge;

import arc.Core;
import arc.struct.IntSet;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.game.Teams;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.world.blocks.power.PowerGraph;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.world.modules.ItemModule;
import mindagent.config.AgentConfig;
import mindagent.config.PermissionProfile;

/**
 * Produces a compact, headless-safe {@link Jval} snapshot of the current Mindustry state.
 * Call {@link #capture()} on the main thread (via {@link MainThreadBridge}).
 */
public class GameContextProvider{
    private final AgentConfig config;

    public GameContextProvider(AgentConfig config){
        this.config = config;
    }

    public Jval capture(){
        Jval root = Jval.newObject();

        boolean headless = Vars.headless;
        boolean netActive = Vars.net != null && Vars.net.active();
        boolean netClient = Vars.net != null && Vars.net.client();
        boolean netServer = Vars.net != null && Vars.net.server();
        boolean isMenu = Vars.state == null || Vars.state.isMenu();
        boolean isGame = Vars.state != null && Vars.state.isGame();
        boolean isPlaying = Vars.state != null && Vars.state.isPlaying();
        boolean isPaused = Vars.state != null && Vars.state.isPaused();
        boolean isEditor = Vars.state != null && Vars.state.isEditor();
        boolean isCampaign = Vars.state != null && Vars.state.isCampaign();
        boolean gameOver = Vars.state != null && Vars.state.gameOver;
        boolean isAdmin = Vars.player != null && Vars.player.admin;
        int pingMs = (netClient && Vars.netClient != null) ? Vars.netClient.getPing() : 0;

        String mode = resolveMode(isMenu, netClient, netServer, headless);
        root.put("mode", mode);

        Jval stateJson = Jval.newObject();
        stateJson.put("isMenu", isMenu);
        stateJson.put("isGame", isGame);
        stateJson.put("isPlaying", isPlaying);
        stateJson.put("isPaused", isPaused);
        stateJson.put("isEditor", isEditor);
        stateJson.put("isCampaign", isCampaign);
        stateJson.put("gameOver", gameOver);
        root.put("state", stateJson);

        Jval netJson = Jval.newObject();
        netJson.put("active", netActive);
        netJson.put("client", netClient);
        netJson.put("server", netServer);
        netJson.put("headless", headless);
        netJson.put("isAdmin", isAdmin);
        netJson.put("pingMs", pingMs);
        root.put("network", netJson);

        PermissionProfile configured = config.permissionProfile();
        PermissionProfile effective = PermissionProfile.effective(configured, netClient);
        Jval permJson = Jval.newObject();
        permJson.put("configuredProfile", configured.name());
        permJson.put("effectiveProfile", effective.name());
        permJson.put("downgradedForMp", configured != effective);
        root.put("permission", permJson);

        root.put("workspaceDir", config.workspaceDir());

        if(isGame && Vars.state != null){
            Jval mapJson = Jval.newObject();
            String mapName = Vars.state.map != null ? Vars.state.map.name() : "unknown";
            String mapAuthor = Vars.state.map != null ? Vars.state.map.author() : "";
            mapJson.put("name", MainThreadBridge.untrusted("map_name", mapName));
            mapJson.put("author", MainThreadBridge.untrusted("map_author", mapAuthor));
            mapJson.put("width", Vars.world != null ? Vars.world.width() : 0);
            mapJson.put("height", Vars.world != null ? Vars.world.height() : 0);
            mapJson.put("wave", Vars.state.wave);
            mapJson.put("waveTimeSec", Math.round((Vars.state.wavetime / 60f) * 10f) / 10f);
            mapJson.put("enemies", Vars.state.enemies);
            mapJson.put("serverTps", Vars.state.serverTps);
            root.put("map", mapJson);

            Team activeTeam = null;
            if(!headless && Vars.player != null){
                activeTeam = Vars.player.team();
                Jval playerJson = Jval.newObject();
                playerJson.put("name", MainThreadBridge.untrusted("player_name", Vars.player.plainName()));
                playerJson.put("team", activeTeam != null ? activeTeam.name : "unknown");
                playerJson.put("tileX", Vars.player.tileX());
                playerJson.put("tileY", Vars.player.tileY());
                playerJson.put("unitType", Vars.player.unit() != null && Vars.player.unit().type() != null
                    ? Vars.player.unit().type().name : "none");
                if(Core.input != null){
                    playerJson.put("cursorTileX", (int)Math.floor(Core.input.mouseWorldX() / Vars.tilesize));
                    playerJson.put("cursorTileY", (int)Math.floor(Core.input.mouseWorldY() / Vars.tilesize));
                }
                if(Core.camera != null && Core.camera.position != null){
                    playerJson.put("cameraTileX", (int)Math.floor(Core.camera.position.x / Vars.tilesize));
                    playerJson.put("cameraTileY", (int)Math.floor(Core.camera.position.y / Vars.tilesize));
                }
                root.put("player", playerJson);
            }else if(Vars.state.rules != null){
                activeTeam = Vars.state.rules.defaultTeam;
            }

            if(activeTeam != null && Vars.state.teams != null){
                Teams.TeamData teamData = Vars.state.teams.getOrNull(activeTeam);
                if(teamData != null && teamData.hasCore()){
                    CoreBlock.CoreBuild core = teamData.core();
                    ItemModule items = core != null ? core.items : null;
                    if(items != null){
                        Jval coreItems = Jval.newObject();
                        items.each((item, amount) -> {
                            if(amount > 0){
                                coreItems.put(item.name, amount);
                            }
                        });
                        root.put("coreItems", coreItems);
                    }
                }
                root.put("powerSummary", summarizePower(activeTeam, netClient));
            }
        }

        return root;
    }

    public String buildCompactHeader(){
        boolean headless = Vars.headless;
        boolean netClient = Vars.net != null && Vars.net.client();
        boolean netServer = Vars.net != null && Vars.net.server();
        boolean isMenu = Vars.state == null || Vars.state.isMenu();
        String mode = resolveMode(isMenu, netClient, netServer, headless);

        StringBuilder sb = new StringBuilder();
        sb.append("[Context: ").append(mode);
        if(!isMenu && Vars.state != null){
            String mapName = Vars.state.map != null ? sanitizeInline(Vars.state.map.name()) : "unknown";
            int w = Vars.world != null ? Vars.world.width() : 0;
            int h = Vars.world != null ? Vars.world.height() : 0;
            sb.append(" | \"").append(mapName).append("\" ").append(w).append("x").append(h);
            sb.append(" | Wave ").append(Vars.state.wave);
            if(!headless && Core.input != null){
                int cx = (int)Math.floor(Core.input.mouseWorldX() / Vars.tilesize);
                int cy = (int)Math.floor(Core.input.mouseWorldY() / Vars.tilesize);
                sb.append(" | Cursor (").append(cx).append(",").append(cy).append(")");
            }
        }
        sb.append(" | Workspace: ").append(config.workspaceDir()).append(']');
        return sb.toString();
    }

    private static String resolveMode(boolean isMenu, boolean netClient, boolean netServer, boolean headless){
        if(headless) return netServer ? "dedicated_server" : "headless_idle";
        if(isMenu) return "menu";
        if(netClient) return "multiplayer_client";
        if(netServer) return "local_host";
        return "singleplayer";
    }

    private static Jval summarizePower(Team team, boolean netClient){
        Jval power = Jval.newObject();
        IntSet seenGraphs = new IntSet();
        float producedPerSec = 0f;
        float neededPerSec = 0f;
        float stored = 0f;
        float capacity = 0f;

        if(Groups.build != null){
            for(Building b : Groups.build){
                if(b == null || b.team != team || b.power == null || b.power.graph == null) continue;
                if(netClient && b.inFogTo(team)) continue;
                PowerGraph g = b.power.graph;
                if(seenGraphs.add(g.getID())){
                    producedPerSec += g.getLastPowerProduced() * 60f;
                    neededPerSec += g.getLastPowerNeeded() * 60f;
                    stored += g.getBatteryStored();
                    capacity += g.getBatteryCapacity();
                }
            }
        }

        power.put("graphs", seenGraphs.size);
        power.put("producedPerSec", Math.round(producedPerSec * 10f) / 10f);
        power.put("neededPerSec", Math.round(neededPerSec * 10f) / 10f);
        power.put("balancePerSec", Math.round((producedPerSec - neededPerSec) * 10f) / 10f);
        power.put("batteryStored", Math.round(stored * 10f) / 10f);
        power.put("batteryCapacity", Math.round(capacity * 10f) / 10f);
        return power;
    }

    private static String sanitizeInline(String s){
        if(s == null) return "unknown";
        return s.replaceAll("[\\r\\n\\t]+", " ").replace("[", "(").replace("]", ")");
    }
}
