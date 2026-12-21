package mindagent.ui;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.Button;
import arc.scene.ui.Image;
import arc.scene.ui.ImageButton;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import mindagent.agent.AgentBackend;
import mindagent.agent.AgentEvent;
import mindagent.bridge.GameContextProvider;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.AgentConfig;
import mindagent.mcp.McpHttpServer;
import mindagent.mcp.ToolRegistry;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Standalone dockable, draggable, &amp; expandable Arc Scene2D Agent Panel mounted on {@code Core.scene}.
 * Never modifies vanilla {@code ChatFragment} or {@code ConsoleFragment}.
 */
public class AgentPanel extends Table{
    public enum Mode{ HIDDEN, COMPACT, EXPANDED }

    private final AgentBackend backend;
    private final AgentConfig config;
    private final McpHttpServer mcpServer;

    private final AgentChatTab chatTab;
    private final TerminalTab terminalTab;
    private final AuthAndConnectTab authTab;
    private final InspectorTab inspectorTab;
    private final CompactDrawerView compactView;
    private final ExpandedWorkspaceView expandedView;
    private final Table edgeHandle;
    private final Image edgeStatusBar;
    private final ImageButton edgeHandleBtn;
    private final AtomicBoolean reconnecting = new AtomicBoolean(false);

    private Runnable openSettingsAction;
    private Mode mode = Mode.HIDDEN;

    public AgentPanel(
        AgentBackend backend,
        AgentConfig config,
        McpHttpServer mcpServer,
        ToolRegistry toolRegistry,
        MainThreadBridge bridge,
        GameContextProvider contextProvider
    ){
        this.backend = backend;
        this.config = config;
        this.mcpServer = mcpServer;

        setFillParent(true);
        this.touchable = Touchable.childrenOnly;

        this.chatTab = new AgentChatTab(
            backend, config, bridge, contextProvider,
            this::toggleExpanded,
            this::triggerReconnect,
            this::openAuthModelsTab
        );
        this.terminalTab = new TerminalTab(backend, config, bridge);
        this.authTab = new AuthAndConnectTab(
            backend, config,
            this::openSettings,
            chatTab::setActiveModel,
            chatTab::setActiveAgent
        );
        this.inspectorTab = new InspectorTab(
            backend, config, mcpServer, toolRegistry, bridge, contextProvider,
            this::openSettings
        );

        this.compactView = new CompactDrawerView(this::openSettings, this::showExpanded, this::hidePanel);
        this.expandedView = new ExpandedWorkspaceView(
            terminalTab, authTab, inspectorTab,
            this::openSettings, this::showCompact, this::hidePanel
        );

        installDragListener(compactView.dragHeader(), compactView, true);
        installDragListener(expandedView.dragHeader(), expandedView, false);

        // Slim mid-right edge handle (hidden on menu, cleanly between minimap and block palette in-game)
        this.edgeStatusBar = new Image(Tex.whiteui);
        this.edgeHandle = new Table(Styles.black6);
        edgeHandle.touchable = Touchable.childrenOnly;
        edgeHandle.add(edgeStatusBar).width(3f).growY();
        this.edgeHandleBtn = edgeHandle.button(Icon.terminalSmall, Styles.clearNonei, 18f, this::showCompact)
            .size(26f, 52f).get();
        PickerDialogs.addDynamicTooltip(edgeHandleBtn, () -> "MindAgent (" + AgentKeybinds.displayKeyName(config) + ")");
        edgeHandle.visible(() -> mode == Mode.HIDDEN && config.showEdgeHandle() && Vars.state != null && Vars.state.isGame());

        backend.addListener(ev -> {
            if(Core.app != null){
                Core.app.post(() -> onAgentEvent(ev));
            }
        });

        Events.on(EventType.WorldLoadEvent.class, e -> {
            chatTab.markContextDirty();
            refreshStatus();
        });
        Events.on(EventType.ResetEvent.class, e -> {
            chatTab.markContextDirty();
            refreshStatus();
        });
        Events.on(EventType.ClientServerConnectEvent.class, e -> {
            chatTab.markContextDirty();
            refreshStatus();
        });
        Events.on(EventType.ResizeEvent.class, e -> renderMode());

        update(() -> AgentKeybinds.pollGlobalHotkeys(this, config));

        renderMode();
        refreshStatus();
        if(backend.state() == AgentBackend.ConnectionState.CONNECTED){
            chatTab.onBackendConnected();
            authTab.refreshAll();
        }
    }

    public void setOpenSettingsAction(Runnable action){
        this.openSettingsAction = action;
    }

    public void build(Group parent){
        if(parent != null){
            parent.addChild(this);
        }else if(Core.scene != null){
            Core.scene.add(this);
        }
    }

    public boolean isOpen(){
        return mode != Mode.HIDDEN;
    }

    public void triggerReconnect(){
        if(!reconnecting.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try{
                backend.stop();
                backend.start(mcpServer.mcpUrl(), config.sessionToken());
            }finally{
                reconnecting.set(false);
            }
        }, "mindagent-reconnect");
        t.setDaemon(true);
        t.start();
    }

    public void refreshVisibility(){
        refreshStatus();
        renderMode();
    }

    public void resetPositions(){
        config.resetPanelPositions();
        renderMode();
    }

    public boolean consumeEscape(){
        return chatTab.dismissAutocompleteIfOpen();
    }

    public void openSettings(){
        if(openSettingsAction != null){
            openSettingsAction.run();
        }else if(Vars.ui != null && Vars.ui.settings != null){
            Vars.ui.settings.show();
        }
    }

    public void toggleCompact(){
        if(mode == Mode.COMPACT){
            hidePanel();
        }else{
            showCompact();
        }
    }

    public void toggleExpanded(){
        if(mode == Mode.EXPANDED){
            showCompact();
        }else{
            showExpanded();
        }
    }

    public void showCompact(){
        this.mode = Mode.COMPACT;
        renderMode();
        refreshStatus();
        chatTab.focusInput();
    }

    public void showExpanded(){
        this.mode = Mode.EXPANDED;
        renderMode();
        refreshStatus();
        chatTab.focusInput();
    }

    public void openAuthModelsTab(){
        this.mode = Mode.EXPANDED;
        renderMode();
        expandedView.selectTab(ExpandedWorkspaceView.Tab.AUTH_MODELS);
        refreshStatus();
    }

    public void hidePanel(){
        chatTab.dismissAutocompleteIfOpen();
        if(Core.scene != null && Core.scene.getKeyboardFocus() != null && Core.scene.getKeyboardFocus().isDescendantOf(this)){
            Core.scene.setKeyboardFocus(null);
        }
        this.mode = Mode.HIDDEN;
        renderMode();
    }

    private void renderMode(){
        clearChildren();
        margin(0f);
        float sceneW = Core.scene != null ? Core.scene.getWidth() : 1280f;
        float sceneH = Core.scene != null ? Core.scene.getHeight() : 720f;
        float scale = Math.max(0.5f, Scl.scl());

        switch(mode){
            case HIDDEN -> {
                // In Arc Table, right() sets horizontal-right + vertical-center alignment (do not chain .center()).
                right();
                add(edgeHandle);
            }
            case COMPACT -> {
                compactView.mountChat(chatTab);
                float w = Mathf.clamp(sceneW * 0.32f, 340f * scale, Math.max(340f * scale, Math.min(480f * scale, sceneW - 16f)));
                w = Math.min(w, Math.max(240f, sceneW - 16f));
                float h = Mathf.clamp(sceneH * 0.72f, 380f * scale, Math.max(380f * scale, sceneH - 24f));
                h = Math.min(h, Math.max(260f, sceneH - 16f));

                float savedX = config.compactPosX();
                float savedY = config.compactPosY();
                float x = savedX >= 0f ? savedX : (sceneW - w - 10f);
                float y = savedY >= 0f ? savedY : ((sceneH - h) * 0.5f);
                x = clampX(x, w, sceneW);
                y = clampY(y, h, sceneH);

                addChild(compactView);
                compactView.setBounds(x, y, w, h);
                compactView.invalidateHierarchy();
                compactView.layout();
            }
            case EXPANDED -> {
                expandedView.mountChat(chatTab);
                float w = Mathf.clamp(sceneW * 0.78f, 600f * scale, Math.max(600f * scale, sceneW - 20f));
                w = Math.min(w, Math.max(320f, sceneW - 16f));
                float h = Mathf.clamp(sceneH * 0.80f, 420f * scale, Math.max(420f * scale, sceneH - 20f));
                h = Math.min(h, Math.max(280f, sceneH - 16f));

                float savedX = config.expandedPosX();
                float savedY = config.expandedPosY();
                float x = savedX >= 0f ? savedX : ((sceneW - w) * 0.5f);
                float y = savedY >= 0f ? savedY : ((sceneH - h) * 0.5f);
                x = clampX(x, w, sceneW);
                y = clampY(y, h, sceneH);

                addChild(expandedView);
                expandedView.setBounds(x, y, w, h);
                expandedView.invalidateHierarchy();
                expandedView.layout();
            }
        }
    }

    private void installDragListener(Table header, Table targetPanel, boolean isCompact){
        header.addListener(new InputListener(){
            float startStageX;
            float startStageY;
            float panelStartX;
            float panelStartY;

            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                if(button != KeyCode.mouseLeft) return false;
                if(isInsideButton(event.targetActor, header)) return false;
                startStageX = event.stageX;
                startStageY = event.stageY;
                panelStartX = targetPanel.x;
                panelStartY = targetPanel.y;
                return true;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer){
                float sceneW = Core.scene != null ? Core.scene.getWidth() : 1280f;
                float sceneH = Core.scene != null ? Core.scene.getHeight() : 720f;
                float nx = clampX(panelStartX + (event.stageX - startStageX), targetPanel.getWidth(), sceneW);
                float ny = clampY(panelStartY + (event.stageY - startStageY), targetPanel.getHeight(), sceneH);
                targetPanel.setPosition(nx, ny);
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button){
                if(isCompact){
                    config.setCompactPos(targetPanel.x, targetPanel.y);
                }else{
                    config.setExpandedPos(targetPanel.x, targetPanel.y);
                }
            }
        });
    }

    private static boolean isInsideButton(Element actor, Element boundary){
        Element cur = actor;
        while(cur != null && cur != boundary){
            if(cur instanceof Button) return true;
            cur = cur.parent;
        }
        return false;
    }

    private static float clampX(float x, float w, float sceneW){
        float maxX = Math.max(8f, sceneW - w - 8f);
        return Mathf.clamp(x, 8f, maxX);
    }

    private static float clampY(float y, float h, float sceneH){
        float maxY = Math.max(8f, sceneH - h - 8f);
        return Mathf.clamp(y, 8f, maxY);
    }

    private void onAgentEvent(AgentEvent event){
        chatTab.handleEvent(event);
        terminalTab.handleEvent(event);
        if(event instanceof AgentEvent.StateChanged sc){
            refreshStatus();
            authTab.updateHeaderLabels();
            if(sc.state() == AgentBackend.ConnectionState.CONNECTED){
                authTab.refreshAll();
            }
        }
    }

    private void refreshStatus(){
        String gameMode = "Menu";
        if(Vars.state != null && Vars.state.isGame()){
            if(Vars.net != null && Vars.net.client()) gameMode = "MP";
            else if(Vars.net != null && Vars.net.server()) gameMode = "Host";
            else gameMode = "SP";
        }
        Color barColor = switch(backend.state()){
            case CONNECTED -> Pal.heal;
            case STARTING, RECONNECTING -> Pal.accent;
            case ERROR -> Pal.remove;
            default -> Color.gray;
        };
        edgeStatusBar.setColor(barColor);

        String ocColor = switch(backend.state()){
            case CONNECTED -> "[lime]";
            case STARTING, RECONNECTING -> "[gold]";
            case ERROR -> "[scarlet]";
            default -> "[gray]";
        };
        String mcpPart = mcpServer.isRunning() ? ("MCP :" + mcpServer.actualPort()) : "MCP off";
        String compactSummary = ocColor + backend.state() + "[] [gray]| " + gameMode + "[]";
        String expandedSummary = "[lightgray]" + gameMode + "[]  |  " + ocColor + backend.state() + "[]  |  [gray]" + mcpPart + "[]";
        compactView.setStatusText(compactSummary);
        expandedView.setStatusText(expandedSummary);
    }
}
