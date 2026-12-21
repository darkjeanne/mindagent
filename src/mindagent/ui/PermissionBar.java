package mindagent.ui;

import arc.func.Cons2;
import arc.scene.ui.Label;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import mindagent.agent.PermissionRequest;
import mindustry.Vars;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/**
 * Inline FIFO approval strip shown inside the Agent panel when OpenCode pauses for
 * permission on a Tier-1/Tier-2 tool or OS CLI action.
 */
public class PermissionBar extends Table{
    private final Seq<PermissionRequest> queue = new Seq<>();
    private final Cons2<PermissionRequest, String> onDecision;

    public PermissionBar(Cons2<PermissionRequest, String> onDecision){
        this.onDecision = onDecision;
        background(Styles.black8);
        left().top();
        visible = false;
    }

    public void enqueue(PermissionRequest req){
        if(req == null) return;
        queue.add(req);
        rebuild();
    }

    public void clearQueue(){
        queue.clear();
        rebuild();
    }

    public boolean hasPending(){
        return !queue.isEmpty();
    }

    private void rebuild(){
        clearChildren();
        if(queue.isEmpty()){
            visible = false;
            return;
        }

        visible = true;
        PermissionRequest req = queue.first();
        defaults().left();

        image(Tex.whiteui).color(Pal.remove).height(2f).growX().row();
        table(inner -> {
            inner.left().top().margin(8f).defaults().left();

            String countTag = queue.size > 1 ? " (" + queue.size + " pending)" : "";
            inner.add("[scarlet]! PERMISSION REQUIRED[]" + countTag).growX().minWidth(0f).wrap().row();

            StringBuilder details = new StringBuilder();
            details.append("[accent]").append(CoordLinkParser.escapeMarkup(req.action())).append("[]");
            if(req.resourcesSummary() != null && !req.resourcesSummary().trim().isEmpty()){
                details.append("  ").append(CoordLinkParser.escapeMarkup(req.resourcesSummary()));
            }
            Label detailLabel = new Label(details.toString(), Styles.defaultLabel);
            detailLabel.setWrap(true);
            detailLabel.setAlignment(Align.left);
            inner.add(detailLabel).growX().minWidth(0f).padTop(3f).row();

            if(req.message() != null && !req.message().trim().isEmpty()){
                Label msgLabel = new Label("[lightgray]" + CoordLinkParser.escapeMarkup(req.message()), Styles.defaultLabel);
                msgLabel.setWrap(true);
                msgLabel.setAlignment(Align.left);
                inner.add(msgLabel).growX().minWidth(0f).padTop(2f).row();
            }

            boolean allowAlwaysAllowed = !(Vars.net != null && Vars.net.client());
            inner.table(btns -> {
                btns.left();
                btns.button("Allow Once", Styles.flatt, () -> respond(req, "once"))
                    .height(30f).padRight(6f).get().marginLeft(10f).marginRight(10f);
                if(allowAlwaysAllowed){
                    btns.button("Allow Always", Styles.flatt, () -> respond(req, "always"))
                        .height(30f).padRight(6f).get().marginLeft(10f).marginRight(10f);
                }
                btns.button("Deny", Styles.flatt, () -> respond(req, "reject"))
                    .height(30f).get().marginLeft(10f).marginRight(10f);
            }).growX().padTop(6f);
        }).growX().minWidth(0f);
    }

    private void respond(PermissionRequest req, String decision){
        queue.remove(req, true);
        rebuild();
        if(onDecision != null){
            onDecision.get(req, decision);
        }
    }
}
