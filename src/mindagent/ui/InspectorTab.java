package mindagent.ui;

import arc.Core;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import arc.util.serialization.Jval;
import mindagent.agent.AgentBackend;
import mindagent.bridge.GameContextProvider;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.AgentConfig;
import mindagent.config.PermissionProfile;
import mindagent.config.ToolPackId;
import mindagent.mcp.McpHttpServer;
import mindagent.mcp.ToolRegistry;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/**
 * Clean read-only Inspector &amp; Safety overview tab with live {@code GameContext} JSON.
 * Editing profile/tool-packs/startup settings lives in {@code Settings -> MindAgent}.
 */
public class InspectorTab extends Table{
    private final AgentBackend backend;
    private final AgentConfig config;
    private final McpHttpServer mcpServer;
    private final ToolRegistry toolRegistry;
    private final MainThreadBridge bridge;
    private final GameContextProvider contextProvider;
    private final Runnable onOpenSettings;

    private final Label contextLabel = new Label("", Styles.defaultLabel);
    private final Label mcpStatusLabel = new Label("", Styles.defaultLabel);
    private final Label safetyLabel = new Label("", Styles.defaultLabel);
    private String lastContextJson = "{}";

    public InspectorTab(
        AgentBackend backend,
        AgentConfig config,
        McpHttpServer mcpServer,
        ToolRegistry toolRegistry,
        MainThreadBridge bridge,
        GameContextProvider contextProvider,
        Runnable onOpenSettings
    ){
        this.backend = backend;
        this.config = config;
        this.mcpServer = mcpServer;
        this.toolRegistry = toolRegistry;
        this.bridge = bridge;
        this.contextProvider = contextProvider;
        this.onOpenSettings = onOpenSettings;

        top().left();
        Table body = new Table();
        body.top().left().margin(8f).defaults().left().growX().minWidth(0f).padBottom(10f);

        // Status & Safety overview
        body.table(hdr -> {
            hdr.left();
            hdr.add("[accent]Status & Safety[]").growX().minWidth(0f).left();
            var settingsBtn = hdr.button("Open Settings", Icon.settingsSmall, Styles.flatt, 16f, () -> {
                if(this.onOpenSettings != null) this.onOpenSettings.run();
            }).height(28f).get();
            settingsBtn.marginLeft(8f).marginRight(10f);
            hdr.row();
            hdr.image(Tex.whiteui).color(Pal.accent).height(1f).colspan(2).growX().padTop(3f);
        }).growX().padBottom(4f).row();

        mcpStatusLabel.setWrap(true);
        safetyLabel.setWrap(true);
        body.table(t -> {
            t.background(Styles.black5).margin(8f).left().defaults().left().growX().minWidth(0f);
            t.add(mcpStatusLabel).padBottom(6f).row();
            t.add(safetyLabel);
        }).growX().row();

        // Live GameContext JSON
        body.table(hdr -> {
            hdr.left();
            hdr.add("[accent]Live GameContext JSON[]").growX().minWidth(0f).left();
            var refreshBtn = hdr.button(Icon.refreshSmall, Styles.clearNonei, 16f, this::refresh)
                .size(28f).padRight(2f).get();
            PickerDialogs.addTooltip(refreshBtn, "Refresh GameContext");
            var copyBtn = hdr.button(Icon.copySmall, Styles.clearNonei, 16f, () -> {
                if(Core.app != null) Core.app.setClipboardText(lastContextJson);
            }).size(28f).get();
            PickerDialogs.addTooltip(copyBtn, "Copy JSON");
            hdr.row();
            hdr.image(Tex.whiteui).color(Pal.accent).height(1f).colspan(3).growX().padTop(3f);
        }).growX().padBottom(4f).row();

        contextLabel.setWrap(true);
        contextLabel.setAlignment(Align.topLeft);
        body.table(t -> t.background(Styles.black5).margin(8f).add(contextLabel).growX().minWidth(0f).left()).growX();

        ScrollPane pane = new ScrollPane(body, Styles.defaultPane);
        pane.setScrollingDisabled(true, false);
        pane.setFadeScrollBars(false);
        add(pane).grow();

        refresh();
    }

    public void refresh(){
        String token = config.sessionToken();
        String masked = (token == null || token.length() < 6) ? "***" : token.substring(0, 6) + "...";
        mcpStatusLabel.setText(
            "[lightgray]MCP URL:[] " + (mcpServer.isRunning() ? mcpServer.mcpUrl() : "stopped")
                + "   [lightgray]Tools:[] " + toolRegistry.sizeEnabled()
                + "   [lightgray]Token:[] " + masked
                + "\n[lightgray]OpenCode:[] " + backend.state() + " (" + (backend.baseUrl().isEmpty() ? "none" : backend.baseUrl()) + ")"
                + "\n[lightgray]Model:[] " + (config.defaultModelFull().isEmpty() ? "(default)" : config.defaultModelFull())
                + "   [lightgray]Agent:[] " + (config.defaultAgentId().isEmpty() ? "(default)" : config.defaultAgentId())
        );

        boolean isMpClient = Vars.net != null && Vars.net.client();
        PermissionProfile configured = config.permissionProfile();
        PermissionProfile effective = PermissionProfile.effective(configured, isMpClient);
        StringBuilder packs = new StringBuilder();
        for(ToolPackId id : ToolPackId.values()){
            if(packs.length() > 0) packs.append(", ");
            packs.append(id.id()).append('=').append(config.isPackEnabled(id) ? "[lime]on[]" : "[gray]off[]");
        }
        String profileLine;
        if(configured != effective){
            profileLine = "[scarlet]Profile: " + effective.name() + " (downgraded from " + configured.name() + " on MP client)[]";
        }else if(isMpClient){
            profileLine = "[gold]Profile: " + effective.name() + " (MP client — privileged actions always ask)[]";
        }else{
            profileLine = "[lime]Profile: " + effective.name() + "[]";
        }
        safetyLabel.setText(profileLine + "\n[lightgray]Packs:[] " + packs);

        try{
            Jval snap = bridge.call(contextProvider::capture, 1000L);
            lastContextJson = snap.toString(Jval.Jformat.formatted);
        }catch(Exception e){
            lastContextJson = "{\"error\":\"" + e.getMessage() + "\"}";
        }
        contextLabel.setText("[lightgray]" + CoordLinkParser.escapeMarkup(lastContextJson));
    }
}
