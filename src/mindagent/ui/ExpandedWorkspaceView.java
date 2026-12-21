package mindagent.ui;

import arc.scene.event.Touchable;
import arc.scene.ui.Label;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/**
 * Centered draggable expanded CLI Workspace overlay hosting {@code Chat}, {@code Terminal},
 * {@code Models & Auth}, and {@code Inspector} tabs.
 */
public class ExpandedWorkspaceView extends Table{
    public enum Tab{ AGENT, TERMINAL, AUTH_MODELS, INSPECTOR }

    private final Label statusLabel = new Label("", Styles.defaultLabel);
    private final Table body = new Table();
    private final Table header;

    private Tab activeTab = Tab.AGENT;
    private AgentChatTab chatTab;
    private final TerminalTab terminalTab;
    private final AuthAndConnectTab authTab;
    private final InspectorTab inspectorTab;

    public ExpandedWorkspaceView(
        TerminalTab terminalTab,
        AuthAndConnectTab authTab,
        InspectorTab inspectorTab,
        Runnable onSettings,
        Runnable onCompact,
        Runnable onClose
    ){
        this.terminalTab = terminalTab;
        this.authTab = authTab;
        this.inspectorTab = inspectorTab;

        background(Styles.black8);
        defaults().left();

        this.header = table(hdr -> {
            hdr.background(Styles.grayPanelDark).margin(6f).left();
            hdr.touchable = Touchable.enabled;
            hdr.image(Icon.terminalSmall).size(18f).color(Pal.accent).padLeft(4f).padRight(6f);
            hdr.add("[accent]MindAgent[]").padRight(12f);

            addTabButton(hdr, "Chat", Tab.AGENT);
            addTabButton(hdr, "Terminal", Tab.TERMINAL);
            addTabButton(hdr, "Models & Auth", Tab.AUTH_MODELS);
            addTabButton(hdr, "Inspector", Tab.INSPECTOR);

            statusLabel.setEllipsis(true);
            statusLabel.setAlignment(Align.right);
            hdr.add(statusLabel).growX().minWidth(0f).padLeft(10f).padRight(8f);

            var settingsBtn = hdr.button(Icon.settingsSmall, Styles.clearNonei, 18f, onSettings)
                .size(30f).padRight(2f).get();
            PickerDialogs.addTooltip(settingsBtn, "MindAgent Settings");

            var compactBtn = hdr.button(Icon.rightOpenSmall, Styles.clearNonei, 18f, onCompact)
                .size(30f).padRight(2f).get();
            PickerDialogs.addTooltip(compactBtn, "Compact Drawer");

            var closeBtn = hdr.button(Icon.cancelSmall, Styles.clearNonei, 18f, onClose)
                .size(30f).get();
            PickerDialogs.addTooltip(closeBtn, "Hide Panel (Esc)");
        }).growX().get();
        row();

        image(Tex.whiteui).color(Pal.accent).height(2f).growX().row();
        add(body).grow().pad(4f);
    }

    public Table dragHeader(){
        return header;
    }

    private void addTabButton(Table hdr, String label, Tab tab){
        var btn = hdr.button(label, Styles.flatTogglet, () -> selectTab(tab))
            .checked(b -> activeTab == tab)
            .height(30f).padRight(4f).get();
        btn.marginLeft(10f).marginRight(10f);
    }

    public void setStatusText(String text){
        statusLabel.setText(text);
    }

    public void mountChat(AgentChatTab chatTab){
        this.chatTab = chatTab;
        if(activeTab == Tab.AGENT){
            showActiveTab();
        }
    }

    public void selectTab(Tab tab){
        this.activeTab = tab;
        if(tab == Tab.AUTH_MODELS){
            authTab.refreshAll();
        }else if(tab == Tab.INSPECTOR){
            inspectorTab.refresh();
        }
        showActiveTab();
    }

    private void showActiveTab(){
        body.clearChildren();
        switch(activeTab){
            case AGENT -> {
                if(chatTab != null) body.add(chatTab).grow();
            }
            case TERMINAL -> body.add(terminalTab).grow();
            case AUTH_MODELS -> body.add(authTab).grow();
            case INSPECTOR -> body.add(inspectorTab).grow();
        }
    }
}
