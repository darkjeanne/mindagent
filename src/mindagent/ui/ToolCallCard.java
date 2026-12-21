package mindagent.ui;

import arc.Core;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/**
 * Collapsible card representing a single MCP or OpenCode tool invocation.
 */
public class ToolCallCard extends Table{
    private final String callId;
    private String toolName;
    private String status;
    private String argsSummary;
    private String output;
    private long durationMs;
    private boolean expanded = false;

    public ToolCallCard(String callId, String toolName, String status, String argsSummary, String output, long durationMs){
        this.callId = callId;
        this.toolName = toolName;
        this.status = status;
        this.argsSummary = argsSummary;
        this.output = output;
        this.durationMs = durationMs;
        background(Styles.black5);
        left().top();
        rebuild();
    }

    public String callId(){
        return callId;
    }

    public void update(String toolName, String status, String argsSummary, String output, long durationMs){
        if(toolName != null && !toolName.trim().isEmpty()) this.toolName = toolName;
        if(status != null && !status.trim().isEmpty()) this.status = status;
        if(argsSummary != null && !argsSummary.isEmpty()) this.argsSummary = argsSummary;
        if(output != null && !output.isEmpty()) this.output = output;
        if(durationMs > 0L) this.durationMs = durationMs;
        rebuild();
    }

    private void rebuild(){
        clearChildren();
        defaults().left();

        var barColor = switch(status == null ? "" : status){
            case "completed" -> Pal.heal;
            case "error" -> Pal.remove;
            case "running" -> Pal.techBlue;
            default -> Pal.gray;
        };
        image(Tex.whiteui).color(barColor).width(2f).growY();

        table(content -> {
            content.left().top().margin(5f).defaults().left().growX().minWidth(0f);

            String statusTag = switch(status == null ? "" : status){
                case "pending" -> "[gold]pending[]";
                case "running" -> "[sky]running[]";
                case "completed" -> "[lime]ok[]";
                case "error" -> "[scarlet]err[]";
                default -> "[lightgray]" + CoordLinkParser.escapeMarkup(status) + "[]";
            };
            String dur = durationMs > 0L ? (" [gray]" + durationMs + "ms[]") : "";

            content.table(hdr -> {
                hdr.left();
                hdr.add(new Image(expanded ? Icon.downOpenSmall : Icon.rightOpenSmall)).size(14f).padRight(5f);
                Label titleLbl = new Label("[lightgray]" + CoordLinkParser.escapeMarkup(toolName == null ? "tool" : toolName) + "[]", Styles.defaultLabel);
                titleLbl.setEllipsis(true);
                titleLbl.setAlignment(Align.left);
                hdr.add(titleLbl).growX().minWidth(0f).padRight(6f);
                hdr.add(statusTag + dur).right();
                hdr.clicked(() -> {
                    expanded = !expanded;
                    rebuild();
                });
            }).growX().row();

            if(!expanded) return;

            content.table(body -> {
                body.left().top().marginLeft(16f).marginTop(4f).defaults().left().growX().minWidth(0f);
                if(argsSummary != null && !argsSummary.trim().isEmpty()){
                    Label argsLabel = new Label("[gray]args:[] " + CoordLinkParser.escapeMarkup(argsSummary), Styles.defaultLabel);
                    argsLabel.setWrap(true);
                    body.add(argsLabel).row();
                }
                if(output != null && !output.trim().isEmpty()){
                    String preview = output.length() > 1200 ? output.substring(0, 1200) + "\n...(truncated)" : output;
                    Label outLabel = new Label("[lightgray]" + CoordLinkParser.escapeMarkup(preview), Styles.defaultLabel);
                    outLabel.setWrap(true);
                    body.add(outLabel).padTop(2f).row();
                    var copyBtn = body.button(Icon.copySmall, Styles.clearNonei, 16f, () -> {
                        if(Core.app != null) Core.app.setClipboardText(output);
                    }).size(26f).left().padTop(4f).get();
                    PickerDialogs.addTooltip(copyBtn, "Copy tool output");
                }
            }).growX();
        }).growX().minWidth(0f);
    }
}
