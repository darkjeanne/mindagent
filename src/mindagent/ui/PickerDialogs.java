package mindagent.ui;

import arc.Core;
import arc.func.Cons;
import arc.func.Cons2;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import mindagent.agent.AgentBackend;
import mindagent.agent.AgentInfo;
import mindagent.agent.AgentSession;
import mindagent.agent.ModelInfo;
import mindagent.config.AgentConfig;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.util.Locale;

/**
 * Clean modal {@link BaseDialog} pickers for Sessions, Models, and Agents so chat scrollback
 * stays uncluttered.
 */
public final class PickerDialogs{
    private static final int MAX_MODELS_SHOWN = 60;

    private PickerDialogs(){}

    public static void showSessionsDialog(
        AgentBackend backend,
        String activeSessionId,
        Cons<AgentSession> onOpen,
        Cons<String> onFork,
        Cons<String> onDelete,
        Runnable onNew
    ){
        BaseDialog dialog = new BaseDialog("MindAgent Sessions");
        dialog.addCloseButton();
        dialog.addCloseListener();

        TextField filterField = new TextField("", Styles.defaultField);
        filterField.setMessageText("Filter sessions...");

        Table listTable = new Table();
        listTable.top().left().defaults().growX().left().padBottom(4f);
        ScrollPane pane = new ScrollPane(listTable, Styles.defaultPane);
        pane.setScrollingDisabled(true, false);
        pane.setFadeScrollBars(false);

        Seq<AgentSession> loaded = new Seq<>();
        Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            listTable.clearChildren();
            String q = filterField.getText().trim().toLowerCase(Locale.ROOT);
            int shown = 0;
            for(AgentSession s : loaded){
                String title = s.title().isEmpty() ? s.id() : s.title();
                String hay = (title + " " + s.id() + " " + s.model()).toLowerCase(Locale.ROOT);
                if(!q.isEmpty() && !hay.contains(q)) continue;
                shown++;

                boolean isActive = s.id().equals(activeSessionId);
                Table card = new Table(isActive ? Styles.grayPanelDark : Styles.black5);
                card.left().margin(6f);

                Table info = new Table();
                info.left();
                Label titleLbl = new Label((isActive ? "[lime]* []" : "") + CoordLinkParser.escapeMarkup(title), Styles.defaultLabel);
                titleLbl.setEllipsis(true);
                titleLbl.setAlignment(Align.left);
                info.add(titleLbl).growX().minWidth(0f).row();

                String shortId = s.id().length() > 14 ? s.id().substring(0, 14) + ".." : s.id();
                String meta = shortId
                    + (s.model().isEmpty() ? "" : "  |  " + s.model())
                    + ((s.inputTokens() > 0 || s.outputTokens() > 0)
                        ? ("  |  " + formatCount(s.inputTokens()) + "/" + formatCount(s.outputTokens())) : "");
                Label metaLbl = new Label("[gray]" + CoordLinkParser.escapeMarkup(meta), Styles.defaultLabel);
                metaLbl.setEllipsis(true);
                metaLbl.setAlignment(Align.left);
                info.add(metaLbl).growX().minWidth(0f);

                card.add(info).growX().minWidth(0f).padRight(8f);

                var openBtn = card.button(Icon.playSmall, Styles.clearNonei, 18f, () -> {
                    dialog.hide();
                    if(onOpen != null) onOpen.get(s);
                }).size(32f).padRight(2f).get();
                addTooltip(openBtn, "Open session");

                var forkBtn = card.button(Icon.copySmall, Styles.clearNonei, 18f, () -> {
                    dialog.hide();
                    if(onFork != null) onFork.get(s.id());
                }).size(32f).padRight(2f).get();
                addTooltip(forkBtn, "Fork session");

                var delBtn = card.button(Icon.trashSmall, Styles.clearNonei, 18f, () -> {
                    if(onDelete != null) onDelete.get(s.id());
                    loaded.remove(s, true);
                    renderRef[0].run();
                }).size(32f).get();
                addTooltip(delBtn, "Delete session");

                listTable.add(card).growX().row();
            }
            if(shown == 0){
                listTable.add("[gray]No matching sessions.").left().pad(8f);
            }
        };

        filterField.changed(() -> renderRef[0].run());

        dialog.cont.table(top -> {
            top.left();
            top.add(filterField).growX().minWidth(0f).height(34f).padRight(8f);
            var newBtn = top.button("New Session", Icon.addSmall, Styles.flatt, 18f, () -> {
                dialog.hide();
                if(onNew != null) onNew.run();
            }).height(34f).get();
            newBtn.marginLeft(8f).marginRight(10f);
        }).width(580f).maxWidth(Core.scene != null ? Core.scene.getWidth() * 0.9f : 580f).padBottom(8f).row();

        dialog.cont.add(pane).width(580f).height(380f).grow();

        listTable.add("[gray]Loading sessions...").left().pad(8f);
        dialog.show();

        backend.listSessions().thenAccept(sessions -> Core.app.post(() -> {
            loaded.set(sessions);
            renderRef[0].run();
        })).exceptionally(ex -> {
            Core.app.post(() -> {
                listTable.clearChildren();
                listTable.add("[scarlet]Failed to load sessions: " + CoordLinkParser.escapeMarkup(ex.getMessage())).left().wrap().growX().pad(8f);
            });
            return null;
        });
    }

    public static void showModelsDialog(
        AgentBackend backend,
        AgentConfig config,
        String initialFilter,
        Cons2<String, String> onSelect
    ){
        BaseDialog dialog = new BaseDialog("Select Model");
        dialog.addCloseButton();
        dialog.addCloseListener();

        TextField filterField = new TextField(initialFilter == null ? "" : initialFilter, Styles.defaultField);
        filterField.setMessageText("Filter models (e.g. gemini, deepseek, claude, free)...");

        Label countLabel = new Label("", Styles.defaultLabel);
        Table listTable = new Table();
        listTable.top().left().defaults().growX().left().padBottom(3f);
        ScrollPane pane = new ScrollPane(listTable, Styles.defaultPane);
        pane.setScrollingDisabled(true, false);
        pane.setFadeScrollBars(false);

        Seq<ModelInfo> loaded = new Seq<>();
        Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            listTable.clearChildren();
            String q = filterField.getText().trim().toLowerCase(Locale.ROOT);
            String active = config.defaultModelFull();
            int totalMatches = 0;
            int shown = 0;
            for(ModelInfo m : loaded){
                if(!m.enabled()) continue;
                String hay = (m.fullId() + " " + m.name()).toLowerCase(Locale.ROOT);
                if(!q.isEmpty() && !hay.contains(q)) continue;
                totalMatches++;
                if(shown >= MAX_MODELS_SHOWN) continue;
                shown++;

                boolean isActive = m.fullId().equals(active);
                Table row = new Table(isActive ? Styles.grayPanelDark : Styles.black5);
                row.left().margin(6f);

                String limits = m.contextLimit() > 0
                    ? ("ctx " + (m.contextLimit() / 1000) + "k / out " + (m.outputLimit() / 1000) + "k")
                    : "";
                Label idLbl = new Label((isActive ? "[lime]* []" : "") + CoordLinkParser.escapeMarkup(m.fullId()), Styles.defaultLabel);
                idLbl.setEllipsis(true);
                idLbl.setAlignment(Align.left);
                row.add(idLbl).growX().minWidth(0f).padRight(8f);
                if(!limits.isEmpty()){
                    row.add("[gray]" + limits + "[]").right().padRight(8f);
                }
                row.button(Icon.okSmall, Styles.clearNonei, 16f, () -> {
                    dialog.hide();
                    if(onSelect != null) onSelect.get(m.providerId(), m.id());
                }).size(28f);

                row.clicked(() -> {
                    dialog.hide();
                    if(onSelect != null) onSelect.get(m.providerId(), m.id());
                });
                listTable.add(row).growX().row();
            }
            if(totalMatches == 0){
                listTable.add("[gray]No matching models.").left().pad(8f);
                countLabel.setText("[gray]0 models");
            }else{
                countLabel.setText("[gray]" + shown + "/" + totalMatches + " models");
            }
        };

        filterField.changed(() -> renderRef[0].run());

        dialog.cont.table(top -> {
            top.left();
            top.add(filterField).growX().minWidth(0f).height(34f).padRight(8f);
            top.add(countLabel).right();
        }).width(580f).padBottom(8f).row();

        dialog.cont.add(pane).width(580f).height(400f).grow();

        listTable.add("[gray]Loading models...").left().pad(8f);
        dialog.show();

        backend.listModels().thenAccept(models -> Core.app.post(() -> {
            loaded.set(models);
            renderRef[0].run();
        })).exceptionally(ex -> {
            Core.app.post(() -> {
                listTable.clearChildren();
                listTable.add("[scarlet]Failed to load models: " + CoordLinkParser.escapeMarkup(ex.getMessage())).left().wrap().growX().pad(8f);
            });
            return null;
        });
    }

    public static void showAgentsDialog(
        AgentBackend backend,
        AgentConfig config,
        Cons<String> onSelect
    ){
        BaseDialog dialog = new BaseDialog("Select Agent");
        dialog.addCloseButton();
        dialog.addCloseListener();

        Table listTable = new Table();
        listTable.top().left().defaults().growX().left().padBottom(4f);
        ScrollPane pane = new ScrollPane(listTable, Styles.defaultPane);
        pane.setScrollingDisabled(true, false);
        pane.setFadeScrollBars(false);

        dialog.cont.add(pane).width(460f).height(300f).grow();
        listTable.add("[gray]Loading agents...").left().pad(8f);
        dialog.show();

        backend.listAgents().thenAccept(agents -> Core.app.post(() -> {
            listTable.clearChildren();
            String active = config.defaultAgentId();
            int shown = 0;
            for(AgentInfo a : agents){
                if(a.hidden()) continue;
                shown++;
                boolean isActive = a.id().equals(active);
                Table card = new Table(isActive ? Styles.grayPanelDark : Styles.black5);
                card.left().margin(8f);

                Table info = new Table();
                info.left();
                info.add((isActive ? "[lime]* []" : "") + "[accent]" + CoordLinkParser.escapeMarkup(a.name())
                    + "[]  [gray](" + CoordLinkParser.escapeMarkup(a.id()) + ")[]").left().row();
                if(!a.description().trim().isEmpty()){
                    Label d = new Label("[lightgray]" + CoordLinkParser.escapeMarkup(a.description()), Styles.defaultLabel);
                    d.setWrap(true);
                    d.setAlignment(Align.left);
                    info.add(d).growX().minWidth(0f).padTop(2f);
                }
                card.add(info).growX().minWidth(0f);
                card.clicked(() -> {
                    dialog.hide();
                    if(onSelect != null) onSelect.get(a.id());
                });
                listTable.add(card).growX().row();
            }
            if(shown == 0){
                listTable.add("[gray]No agents available.").left().pad(8f);
            }
        })).exceptionally(ex -> {
            Core.app.post(() -> {
                listTable.clearChildren();
                listTable.add("[scarlet]Failed to load agents: " + CoordLinkParser.escapeMarkup(ex.getMessage())).left().wrap().growX().pad(8f);
            });
            return null;
        });
    }

    static void addTooltip(arc.scene.Element elem, String text){
        if(Vars.ui != null && elem != null && text != null && !text.trim().isEmpty()){
            Vars.ui.addDescTooltip(elem, text);
        }
    }

    static void addDynamicTooltip(arc.scene.Element elem, arc.func.Prov<String> textProv){
        if(elem == null || textProv == null) return;
        elem.addListener(new arc.scene.ui.Tooltip(t -> {
            t.background(Styles.black8).margin(4f);
            arc.scene.ui.Label lbl = t.add("").color(arc.graphics.Color.lightGray).get();
            lbl.update(() -> {
                String txt = textProv.get();
                lbl.setText(txt == null ? "" : txt);
            });
        }){
            {
                allowMobile = true;
            }
        });
    }

    private static String formatCount(long n){
        if(n >= 1000L) return String.format(Locale.ROOT, "%.1fk", n / 1000d);
        return Long.toString(n);
    }
}
