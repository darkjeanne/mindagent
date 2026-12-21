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
 * Right-docked translucent draggable HUD drawer hosting the shared {@link AgentChatTab}.
 */
public class CompactDrawerView extends Table{
    private final Label statusLabel = new Label("", Styles.defaultLabel);
    private final Table body = new Table();
    private final Table header;

    public CompactDrawerView(Runnable onSettings, Runnable onExpand, Runnable onClose){
        background(Styles.black8);
        defaults().left();

        this.header = table(hdr -> {
            hdr.background(Styles.grayPanelDark).margin(6f).left();
            hdr.touchable = Touchable.enabled;
            hdr.image(Icon.terminalSmall).size(18f).color(Pal.accent).padRight(6f);

            Table titleCol = new Table();
            titleCol.left();
            titleCol.add("[accent]MindAgent[]").left().row();
            statusLabel.setEllipsis(true);
            statusLabel.setAlignment(Align.left);
            titleCol.add(statusLabel).growX().minWidth(0f);
            hdr.add(titleCol).growX().minWidth(0f).padRight(6f);

            var settingsBtn = hdr.button(Icon.settingsSmall, Styles.clearNonei, 18f, onSettings)
                .size(30f).padRight(2f).get();
            PickerDialogs.addTooltip(settingsBtn, "MindAgent Settings");

            var expandBtn = hdr.button(Icon.resizeSmall, Styles.clearNonei, 18f, onExpand)
                .size(30f).padRight(2f).get();
            PickerDialogs.addTooltip(expandBtn, "Expand Workspace (Ctrl+Key)");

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

    public void setStatusText(String text){
        statusLabel.setText(text);
    }

    public void mountChat(AgentChatTab chatTab){
        body.clearChildren();
        body.add(chatTab).grow();
    }
}
