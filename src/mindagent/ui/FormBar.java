package mindagent.ui;

import arc.func.Cons2;
import arc.scene.ui.Label;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.serialization.Jval;
import mindagent.agent.FormPrompt;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/**
 * Inline approval/question strip rendering OpenCode interactive {@link FormPrompt}s.
 */
public class FormBar extends Table{
    private final Seq<FormPrompt> queue = new Seq<>();
    private final Cons2<FormPrompt, Jval> onSubmit;

    public FormBar(Cons2<FormPrompt, Jval> onSubmit){
        this.onSubmit = onSubmit;
        background(Styles.black8);
        left().top();
        visible = false;
    }

    public void enqueue(FormPrompt form){
        if(form == null) return;
        queue.add(form);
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
        FormPrompt form = queue.first();
        defaults().left();

        image(Tex.whiteui).color(Pal.accent).height(2f).growX().row();
        table(inner -> {
            inner.left().top().margin(8f).defaults().left();

            String countTag = queue.size > 1 ? " (" + queue.size + " pending)" : "";
            Label titleLbl = new Label("[accent]? " + CoordLinkParser.escapeMarkup(form.title()) + "[]" + countTag, Styles.defaultLabel);
            titleLbl.setWrap(true);
            inner.add(titleLbl).growX().minWidth(0f).row();

            ObjectMap<String, String> values = new ObjectMap<>();
            for(FormPrompt.FormField field : form.fields()){
                Label lbl = new Label("[lightgray]" + CoordLinkParser.escapeMarkup(field.label())
                    + (field.required() ? " [scarlet]*[]" : ""), Styles.defaultLabel);
                lbl.setWrap(true);
                lbl.setAlignment(Align.left);
                inner.add(lbl).growX().minWidth(0f).padTop(4f).row();

                if(field.options() != null && !field.options().isEmpty()){
                    values.put(field.name(), field.options().get(0));
                    inner.table(opts -> {
                        opts.left();
                        for(String opt : field.options()){
                            opts.button(CoordLinkParser.escapeMarkup(opt), Styles.flatTogglet, () -> values.put(field.name(), opt))
                                .checked(b -> opt.equals(values.get(field.name())))
                                .height(26f).padRight(4f).padBottom(2f).get().marginLeft(8f).marginRight(8f);
                        }
                    }).growX().padTop(2f).row();
                }else{
                    TextField tf = new TextField("", Styles.defaultField);
                    tf.setMessageText("Enter value...");
                    tf.changed(() -> values.put(field.name(), tf.getText()));
                    inner.add(tf).growX().minWidth(0f).height(30f).padTop(2f).row();
                }
            }

            inner.table(btns -> {
                btns.left();
                btns.button("Submit", Styles.flatt, () -> {
                    Jval answer = Jval.newObject();
                    for(ObjectMap.Entry<String, String> e : values){
                        answer.put(e.key, e.value == null ? "" : e.value);
                    }
                    queue.remove(form, true);
                    rebuild();
                    if(onSubmit != null) onSubmit.get(form, answer);
                }).height(30f).padRight(6f).get().marginLeft(10f).marginRight(10f);
                btns.button("Dismiss", Styles.flatt, () -> {
                    queue.remove(form, true);
                    rebuild();
                }).height(30f).get().marginLeft(10f).marginRight(10f);
            }).growX().padTop(6f);
        }).growX().minWidth(0f);
    }
}
