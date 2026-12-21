package mindagent.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.scene.ui.CheckBox;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import mindagent.MindAgentMod;
import mindagent.agent.AgentBackend;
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
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SettingsMenuDialog;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Registers the native Mindustry {@code Settings -> MindAgent} category and provides a direct
 * {@link #showDirectDialog(MindAgentMod, AgentPanel)} modal so gear buttons inside MindAgent
 * open MindAgent settings in a single click.
 */
public final class MindAgentSettingsCategory{
    private MindAgentSettingsCategory(){}

    public static void register(MindAgentMod mod, AgentPanel panel){
        if(Vars.ui == null || Vars.ui.settings == null) return;
        Vars.ui.settings.addCategory("MindAgent", Icon.terminal, table -> buildInSettings(table, mod, panel));
    }

    public static void showDirectDialog(MindAgentMod mod, AgentPanel panel){
        BaseDialog dialog = new BaseDialog("MindAgent Settings");
        dialog.addCloseButton();
        dialog.addCloseListener();

        Table content = buildRootContent(mod, panel, dialog::hide);
        ScrollPane pane = new ScrollPane(content, Styles.defaultPane);
        pane.setScrollingDisabled(true, false);
        pane.setFadeScrollBars(false);

        float contentW = computeWidth();
        float sceneH = Core.scene != null ? Core.scene.getHeight() : 720f;
        float scale = Math.max(0.5f, Scl.scl());
        float dialogH = Math.max(320f, Math.min(620f, sceneH / scale - 150f));

        dialog.cont.add(pane).width(contentW + 24f).height(dialogH).grow();
        dialog.show();
    }

    private static void buildInSettings(SettingsMenuDialog.SettingsTable table, MindAgentMod mod, AgentPanel panel){
        table.pref(new SettingsMenuDialog.SettingsTable.Setting(null){
            @Override
            public void add(SettingsMenuDialog.SettingsTable t){
                Table root = buildRootContent(mod, panel, () -> {
                    if(Vars.ui != null && Vars.ui.settings != null){
                        Vars.ui.settings.hide();
                    }
                });
                t.add(root).left().padTop(6f).padBottom(10f).row();
            }
        });
    }

    private static Table buildRootContent(MindAgentMod mod, AgentPanel panel, Runnable onCloseDialog){
        AgentConfig config = mod.config();
        AgentBackend backend = mod.backend();
        McpHttpServer mcpServer = mod.mcpServer();
        ToolRegistry toolRegistry = mod.toolRegistry();

        float contentW = computeWidth();
        Table root = new Table();
        root.top().left().defaults().left().width(contentW).padBottom(10f);

        // Section 1: Status & Quick Actions
        root.add(buildStatusCard(backend, mcpServer, toolRegistry, panel, onCloseDialog)).row();

        // Section 2: Controls & UI
        addSectionHeader(root, "Controls & UI");
        root.add(buildControlsCard(config, panel)).row();

        // Section 3: Startup & OpenCode Backend
        addSectionHeader(root, "Startup & OpenCode Backend");
        root.add(buildConnectionCard(config, panel)).row();

        // Section 4: Safety & Tool Packs
        addSectionHeader(root, "Safety & Tool Packs");
        root.add(buildSafetyCard(config)).row();

        return root;
    }

    private static float computeWidth(){
        float sceneW = Core.scene != null ? Core.scene.getWidth() : 1280f;
        float scale = Math.max(0.5f, Scl.scl());
        float avail = sceneW / scale - 80f;
        return Math.max(360f, Math.min(560f, avail));
    }

    private static void addSectionHeader(Table parent, String title){
        Table hdr = new Table();
        hdr.left();
        hdr.add("[accent]" + title + "[]").left().row();
        hdr.image(Tex.whiteui).color(Pal.accent).height(2f).growX().padTop(3f);
        parent.add(hdr).padTop(6f).padBottom(4f).row();
    }

    private static Table buildStatusCard(
        AgentBackend backend,
        McpHttpServer mcpServer,
        ToolRegistry toolRegistry,
        AgentPanel panel,
        Runnable onCloseDialog
    ){
        Table card = new Table(Styles.black5);
        card.left().top().margin(10f).defaults().left();

        Label statusLabel = new Label("", Styles.defaultLabel);
        statusLabel.setWrap(true);
        statusLabel.setAlignment(Align.left);
        statusLabel.update(() -> {
            AgentBackend.ConnectionState st = backend.state();
            String color = switch(st){
                case CONNECTED -> "[lime]";
                case STARTING, RECONNECTING -> "[gold]";
                case ERROR -> "[scarlet]";
                default -> "[gray]";
            };
            String url = backend.baseUrl().isEmpty() ? "not connected" : backend.baseUrl();
            String mcp = mcpServer.isRunning()
                ? (":" + mcpServer.actualPort() + " (" + toolRegistry.sizeEnabled() + " tools)")
                : "stopped";
            statusLabel.setText(
                "[lightgray]OpenCode:[] " + color + st + "[]  [gray]" + CoordLinkParser.escapeMarkup(url) + "[]"
                    + "\n[lightgray]MCP Server:[] " + mcp
            );
        });
        card.add(statusLabel).growX().minWidth(0f).padBottom(8f).row();

        card.table(btns -> {
            btns.left();
            btns.button("Open MindAgent", Icon.terminalSmall, Styles.flatt, 18f, () -> {
                if(onCloseDialog != null) onCloseDialog.run();
                panel.showExpanded();
            }).height(34f).padRight(8f).get().marginLeft(8f).marginRight(10f);

            btns.button("Reconnect", Icon.refreshSmall, Styles.flatt, 18f, panel::triggerReconnect)
                .height(34f).get().marginLeft(8f).marginRight(10f);
        }).left();

        return card;
    }

    private static Table buildControlsCard(AgentConfig config, AgentPanel panel){
        Table card = new Table(Styles.black5);
        card.left().top().margin(10f).defaults().left().growX().padBottom(8f);

        // Toggle Panel Keybind row
        boolean[] listening = {false};
        TextButton keyBtn = new TextButton(AgentKeybinds.displayKeyName(config), Styles.flatt);
        keyBtn.clicked(() -> {
            listening[0] = !listening[0];
            keyBtn.setText(listening[0] ? "[gold]Press any key...[]" : AgentKeybinds.displayKeyName(config));
        });
        keyBtn.update(() -> {
            if(!listening[0] || Core.input == null) return;
            if(Core.input.keyTap(KeyCode.escape)){
                listening[0] = false;
                keyBtn.setText(AgentKeybinds.displayKeyName(config));
                return;
            }
            for(KeyCode kc : KeyCode.all){
                if(kc == null || kc == KeyCode.unknown || isIgnoredBindKey(kc)) continue;
                if(Core.input.keyTap(kc)){
                    config.setToggleKeyName(kc.name());
                    listening[0] = false;
                    keyBtn.setText(AgentKeybinds.displayKeyName(config));
                    panel.refreshVisibility();
                    return;
                }
            }
        });

        Table keyRow = new Table();
        keyRow.left();
        Label keyLbl = new Label("Toggle Key  [gray](Ctrl = Workspace, Shift = Reset Pos)[]", Styles.defaultLabel);
        keyLbl.setWrap(true);
        keyRow.add(keyLbl).growX().minWidth(0f).padRight(8f);
        keyRow.add(keyBtn).height(32f).minWidth(120f);
        card.add(keyRow).row();

        // Optional mid-right edge handle toggle + Reset Position button
        Table optsRow = new Table();
        optsRow.left();
        CheckBox handleBox = new CheckBox(" Show slim in-game edge handle", Styles.defaultCheck);
        handleBox.setChecked(config.showEdgeHandle());
        handleBox.changed(() -> {
            config.setShowEdgeHandle(handleBox.isChecked());
            panel.refreshVisibility();
        });
        optsRow.add(handleBox).left().growX().minWidth(0f).padRight(8f);

        var resetPosBtn = optsRow.button("Reset Position", Icon.undoSmall, Styles.flatt, 16f, panel::resetPositions)
            .height(30f).right().get();
        resetPosBtn.marginLeft(8f).marginRight(10f);
        card.add(optsRow).padBottom(0f);

        return card;
    }

    private static Table buildConnectionCard(AgentConfig config, AgentPanel panel){
        Table card = new Table(Styles.black5);
        card.left().top().margin(10f).defaults().left().padBottom(6f);

        CheckBox autoSpawnBox = new CheckBox(" Auto-spawn local opencode serve (recommended)", Styles.defaultCheck);
        autoSpawnBox.setChecked(config.autoSpawnOpenCode());

        TextField urlField = new TextField(config.openCodeUrl(), Styles.defaultField);
        TextField userField = new TextField(config.openCodeUsername(), Styles.defaultField);
        TextField passField = new TextField(config.openCodePassword(), Styles.defaultField);
        passField.setPasswordMode(true);
        passField.setPasswordCharacter('*');
        TextField execField = new TextField(config.openCodeExecutable(), Styles.defaultField);
        TextField dirField = new TextField(config.workspaceDir(), Styles.defaultField);

        Label warnLabel = new Label("", Styles.defaultLabel);
        warnLabel.setWrap(true);
        warnLabel.visible = false;

        card.add(autoSpawnBox).colspan(2).growX().left().row();
        addFieldRow(card, "OpenCode URL:", urlField);
        addFieldRow(card, "Username:", userField);
        addFieldRow(card, "Password:", passField);
        addFieldRow(card, "Executable:", execField);
        addFieldRow(card, "Workspace Dir:", dirField);

        card.add(warnLabel).colspan(2).growX().minWidth(0f).row();

        card.button("Save & Reconnect", Icon.refreshSmall, Styles.flatt, 18f, () -> {
            String dir = dirField.getText().trim();
            config.setAutoSpawnOpenCode(autoSpawnBox.isChecked());
            config.setOpenCodeUrl(urlField.getText());
            config.setOpenCodeUsername(userField.getText());
            config.setOpenCodePassword(passField.getText());
            config.setOpenCodeExecutable(execField.getText());
            config.setWorkspaceDir(dir);

            boolean dirValid = true;
            if(!dir.isEmpty()){
                try{
                    dirValid = Files.isDirectory(Path.of(dir));
                }catch(Exception ex){
                    dirValid = false;
                }
            }
            if(!dirValid){
                warnLabel.setText("[gold]Warning: workspace directory does not exist: " + CoordLinkParser.escapeMarkup(dir) + "[]");
                warnLabel.visible = true;
            }else{
                warnLabel.setText("[lime]Saved. Reconnecting...[]");
                warnLabel.visible = true;
            }
            panel.triggerReconnect();
        }).colspan(2).height(34f).left().padTop(4f).padBottom(0f).get().marginLeft(10f).marginRight(12f);

        return card;
    }

    private static void addFieldRow(Table card, String label, TextField field){
        card.add("[lightgray]" + label + "[]").width(126f).left().padRight(8f);
        card.add(field).growX().minWidth(0f).height(32f).row();
    }

    private static Table buildSafetyCard(AgentConfig config){
        Table card = new Table(Styles.black5);
        card.left().top().margin(10f).defaults().left().growX().padBottom(8f);

        Label profileNote = new Label("", Styles.defaultLabel);
        profileNote.setWrap(true);
        profileNote.update(() -> {
            boolean isMpClient = Vars.net != null && Vars.net.client();
            PermissionProfile configured = config.permissionProfile();
            PermissionProfile effective = PermissionProfile.effective(configured, isMpClient);
            if(configured != effective){
                profileNote.setText("[scarlet]MP client detected: SANDBOX_AUTO downgraded to SAFE_ASK.[]");
            }else if(isMpClient){
                profileNote.setText("[gold]MP client mode: privileged & device actions always ask.[]");
            }else{
                profileNote.setText("[gray]Effective profile: " + effective.name() + "[]");
            }
        });

        card.add("[lightgray]Permission Profile[]").row();
        card.table(btns -> {
            btns.left();
            for(PermissionProfile p : PermissionProfile.values()){
                btns.button(p.name(), Styles.flatTogglet, () -> config.setPermissionProfile(p))
                    .checked(b -> config.permissionProfile() == p)
                    .height(30f).padRight(6f).get().marginLeft(8f).marginRight(8f);
            }
        }).left().row();
        card.add(profileNote).growX().minWidth(0f).row();

        card.add("[lightgray]Enabled Tool Packs[]").padTop(4f).row();
        card.table(packs -> {
            packs.left();
            int col = 0;
            for(ToolPackId id : ToolPackId.values()){
                CheckBox cb = new CheckBox(" " + id.id(), Styles.defaultCheck);
                cb.setChecked(config.isPackEnabled(id));
                cb.changed(() -> config.setPackEnabled(id, cb.isChecked()));
                packs.add(cb).left().padRight(14f).padBottom(4f);
                if(++col % 2 == 0) packs.row();
            }
        }).left().padBottom(0f);

        return card;
    }

    private static boolean isIgnoredBindKey(KeyCode kc){
        return kc == KeyCode.mouseLeft || kc == KeyCode.mouseRight || kc == KeyCode.mouseMiddle
            || kc == KeyCode.mouseBack || kc == KeyCode.mouseForward || kc == KeyCode.scroll
            || kc == KeyCode.controlLeft || kc == KeyCode.controlRight
            || kc == KeyCode.shiftLeft || kc == KeyCode.shiftRight
            || kc == KeyCode.altLeft || kc == KeyCode.altRight;
    }
}
