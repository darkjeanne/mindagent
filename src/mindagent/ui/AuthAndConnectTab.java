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
import mindagent.agent.CredentialInfo;
import mindagent.agent.IntegrationInfo;
import mindagent.agent.ModelInfo;
import mindagent.agent.OAuthAttempt;
import mindagent.config.AgentConfig;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

import java.util.Locale;

/**
 * Decluttered {@code Models & Auth} workspace tab. Startup/connection fields live in
 * {@code Settings -> MindAgent}; this tab focuses on model/agent picking, provider login,
 * and saved credentials.
 */
public class AuthAndConnectTab extends Table{
    private static final int MAX_MODELS_SHOWN = 40;
    private static final int MAX_INTEGRATIONS_SHOWN = 30;

    private final AgentBackend backend;
    private final AgentConfig config;
    private final Runnable onOpenSettings;
    private final Cons2<String, String> onModelChanged;
    private final Cons<String> onAgentChanged;

    private final Label statusLabel = new Label("", Styles.defaultLabel);
    private final Label activeModelLabel = new Label("", Styles.defaultLabel);
    private final Label activeAgentLabel = new Label("", Styles.defaultLabel);
    private final Table modelsTable = new Table();
    private final Table agentsTable = new Table();
    private final Table integrationsTable = new Table();
    private final Table oauthPanel = new Table();
    private final Table credentialsTable = new Table();

    private Seq<ModelInfo> cachedModels = new Seq<>();
    private Seq<AgentInfo> cachedAgents = new Seq<>();
    private Seq<IntegrationInfo> cachedIntegrations = new Seq<>();
    private String modelFilter = "";
    private String integrationFilter = "";
    private int modelsRefreshGen = 0;

    public AuthAndConnectTab(
        AgentBackend backend,
        AgentConfig config,
        Runnable onOpenSettings,
        Cons2<String, String> onModelChanged,
        Cons<String> onAgentChanged
    ){
        this.backend = backend;
        this.config = config;
        this.onOpenSettings = onOpenSettings;
        this.onModelChanged = onModelChanged;
        this.onAgentChanged = onAgentChanged;

        top().left();
        Table body = new Table();
        body.top().left().margin(8f).defaults().left().growX().minWidth(0f).padBottom(10f);

        // Top compact status bar (connection/startup settings live in Settings -> MindAgent)
        statusLabel.setEllipsis(true);
        statusLabel.setAlignment(Align.left);
        body.table(bar -> {
            bar.background(Styles.black5).margin(6f).left();
            bar.add(statusLabel).growX().minWidth(0f).padRight(8f);
            var settingsBtn = bar.button("Settings", Icon.settingsSmall, Styles.flatt, 16f, () -> {
                if(this.onOpenSettings != null) this.onOpenSettings.run();
            }).height(30f).padRight(6f).get();
            settingsBtn.marginLeft(8f).marginRight(10f);
            var refreshBtn = bar.button(Icon.refreshSmall, Styles.clearNonei, 18f, this::refreshAll)
                .size(30f).get();
            PickerDialogs.addTooltip(refreshBtn, "Refresh models, providers, and credentials");
        }).growX().row();

        // Section 1: Models & Agents
        addHeader(body, "Models & Agents", this::refreshModelsAndAgents);

        TextField filterField = new TextField("", Styles.defaultField);
        filterField.setMessageText("Filter models (e.g. gemini, deepseek, claude, free)...");
        filterField.changed(() -> {
            modelFilter = filterField.getText().trim().toLowerCase(Locale.ROOT);
            renderModels();
        });

        activeModelLabel.setEllipsis(true);
        activeAgentLabel.setEllipsis(true);
        body.table(box -> {
            box.background(Styles.black5).margin(6f).left().defaults().left().growX().minWidth(0f).padBottom(4f);
            box.add(activeModelLabel).row();
            box.add(activeAgentLabel).row();
            box.add(agentsTable).row();
            box.add(filterField).height(32f).row();
            box.add(modelsTable);
        }).growX().row();

        // Section 2: Provider Login / Connect (API Key & OAuth)
        addHeader(body, "Provider Login / Connect", this::refreshAuth);

        TextField intFilterField = new TextField("", Styles.defaultField);
        intFilterField.setMessageText("Filter providers (e.g. google, openai, anthropic, openrouter)...");
        intFilterField.changed(() -> {
            integrationFilter = intFilterField.getText().trim().toLowerCase(Locale.ROOT);
            renderIntegrations(cachedIntegrations);
        });
        body.add(intFilterField).height(32f).row();

        oauthPanel.left().top();
        oauthPanel.visible = false;
        body.add(oauthPanel).growX().row();
        body.add(integrationsTable).growX().row();

        // Section 3: Saved Credentials
        addHeader(body, "Saved Credentials", null);
        body.add(credentialsTable).growX();

        ScrollPane pane = new ScrollPane(body, Styles.defaultPane);
        pane.setScrollingDisabled(true, false);
        pane.setFadeScrollBars(false);
        add(pane).grow();

        updateHeaderLabels();
    }

    private static void addHeader(Table body, String title, Runnable onRefresh){
        body.table(hdr -> {
            hdr.left();
            hdr.add("[accent]" + title + "[]").growX().minWidth(0f).left();
            if(onRefresh != null){
                var btn = hdr.button(Icon.refreshSmall, Styles.clearNonei, 16f, onRefresh)
                    .size(26f).get();
                PickerDialogs.addTooltip(btn, "Refresh " + title);
            }
            hdr.row();
            hdr.image(Tex.whiteui).color(Pal.accent).height(1f).colspan(onRefresh != null ? 2 : 1).growX().padTop(2f);
        }).growX().padBottom(4f).row();
    }

    public void refreshAll(){
        updateHeaderLabels();
        if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
            modelsTable.clearChildren();
            modelsTable.add("[gray]Connect to OpenCode (Settings -> MindAgent) to load models.").left().wrap().growX().minWidth(0f);
            agentsTable.clearChildren();
            integrationsTable.clearChildren();
            integrationsTable.add("[gray]Connect to OpenCode to manage provider logins.").left().wrap().growX().minWidth(0f);
            credentialsTable.clearChildren();
            return;
        }
        refreshModelsAndAgents();
        refreshAuth();
    }

    public void updateHeaderLabels(){
        String stateColor = switch(backend.state()){
            case CONNECTED -> "[lime]";
            case STARTING, RECONNECTING -> "[gold]";
            case ERROR -> "[scarlet]";
            default -> "[gray]";
        };
        statusLabel.setText("[lightgray]Status:[] " + stateColor + backend.state() + "[]  [gray]"
            + (backend.baseUrl().isEmpty() ? "" : CoordLinkParser.escapeMarkup(backend.baseUrl())));
        String curModel = config.defaultModelFull();
        activeModelLabel.setText("[lightgray]Default Model:[] " + (curModel.isEmpty() ? "[gray](OpenCode default)[]" : "[accent]" + CoordLinkParser.escapeMarkup(curModel) + "[]"));
        String curAgent = config.defaultAgentId();
        activeAgentLabel.setText("[lightgray]Default Agent:[] " + (curAgent.isEmpty() ? "[gray](OpenCode default)[]" : "[accent]" + CoordLinkParser.escapeMarkup(curAgent) + "[]"));
    }

    private void refreshModelsAndAgents(){
        int gen = ++modelsRefreshGen;
        refreshModelsAndAgents(gen, 0);
    }

    private void refreshModelsAndAgents(int gen, int retryCount){
        if(gen != modelsRefreshGen) return;
        if(backend.state() != AgentBackend.ConnectionState.CONNECTED) return;

        backend.listModels().thenAccept(models -> Core.app.post(() -> {
            if(gen != modelsRefreshGen) return;
            cachedModels = models;
            renderModels();
            if(models.isEmpty() && retryCount < 4){
                arc.util.Time.runTask(90f, () -> refreshModelsAndAgents(gen, retryCount + 1));
            }
        })).exceptionally(ex -> {
            Core.app.post(() -> {
                if(gen != modelsRefreshGen) return;
                modelsTable.clearChildren();
                modelsTable.add("[scarlet]Failed to load models: " + CoordLinkParser.escapeMarkup(ex.getMessage())).left().wrap().growX().minWidth(0f);
            });
            return null;
        });

        backend.listAgents().thenAccept(agents -> Core.app.post(() -> {
            if(gen != modelsRefreshGen) return;
            cachedAgents = agents;
            renderAgents();
        })).exceptionally(ex -> {
            Core.app.post(() -> {
                if(gen != modelsRefreshGen) return;
                agentsTable.clearChildren();
                agentsTable.add("[scarlet]Failed to load agents: " + CoordLinkParser.escapeMarkup(ex.getMessage())).left().wrap().growX().minWidth(0f);
            });
            return null;
        });
    }

    private void renderAgents(){
        agentsTable.clearChildren();
        agentsTable.left();
        agentsTable.add("[lightgray]Agents:[] ").padRight(6f);
        String active = config.defaultAgentId();
        for(AgentInfo a : cachedAgents){
            if(a.hidden()) continue;
            boolean selected = a.id().equals(active);
            var btn = agentsTable.button((selected ? "[accent]" : "") + CoordLinkParser.escapeMarkup(a.name()),
                Styles.flatTogglet, () -> {
                    config.setDefaultAgentId(a.id());
                    updateHeaderLabels();
                    renderAgents();
                    if(onAgentChanged != null) onAgentChanged.get(a.id());
                }).checked(b -> a.id().equals(config.defaultAgentId())).height(26f).padRight(4f).padBottom(2f).get();
            btn.marginLeft(8f).marginRight(8f);
        }
    }

    private void renderModels(){
        modelsTable.clearChildren();
        modelsTable.left().top().defaults().left().growX().minWidth(0f).padBottom(2f);
        String active = config.defaultModelFull();
        int shown = 0;
        int totalMatches = 0;
        for(ModelInfo m : cachedModels){
            if(!m.enabled()) continue;
            String hay = (m.fullId() + " " + m.name()).toLowerCase(Locale.ROOT);
            if(!modelFilter.isEmpty() && !hay.contains(modelFilter)) continue;
            totalMatches++;
            if(shown >= MAX_MODELS_SHOWN) continue;
            shown++;

            boolean isSelected = m.fullId().equals(active);
            Table row = new Table(isSelected ? Styles.grayPanelDark : Styles.none);
            row.left().margin(3f);
            Label idLbl = new Label((isSelected ? "[lime]* []" : "  ") + CoordLinkParser.escapeMarkup(m.fullId()), Styles.defaultLabel);
            idLbl.setEllipsis(true);
            idLbl.setAlignment(Align.left);
            row.add(idLbl).growX().minWidth(0f).padRight(8f);
            if(m.contextLimit() > 0){
                row.add("[gray]ctx " + (m.contextLimit() / 1000) + "k / out " + (m.outputLimit() / 1000) + "k[]").right();
            }
            row.clicked(() -> {
                config.setDefaultModelProvider(m.providerId());
                config.setDefaultModelId(m.id());
                updateHeaderLabels();
                renderModels();
                if(onModelChanged != null) onModelChanged.get(m.providerId(), m.id());
            });
            modelsTable.add(row).growX().height(24f).row();
        }
        if(totalMatches == 0){
            modelsTable.add("[gray]No matching models found.").left();
        }else if(totalMatches > MAX_MODELS_SHOWN){
            modelsTable.add("[gray]Showing " + shown + " of " + totalMatches + " models. Use filter to narrow.").left();
        }
    }

    private void refreshAuth(){
        if(backend.state() != AgentBackend.ConnectionState.CONNECTED) return;

        backend.listIntegrations().thenAccept(items -> Core.app.post(() -> {
            cachedIntegrations = items;
            renderIntegrations(items);
        })).exceptionally(ex -> {
            Core.app.post(() -> {
                integrationsTable.clearChildren();
                integrationsTable.add("[scarlet]Failed to load integrations: " + CoordLinkParser.escapeMarkup(ex.getMessage())).left().wrap().growX().minWidth(0f);
            });
            return null;
        });

        backend.listCredentials().thenAccept(creds -> Core.app.post(() -> renderCredentials(creds)))
            .exceptionally(ex -> {
                Core.app.post(() -> {
                    credentialsTable.clearChildren();
                    credentialsTable.add("[scarlet]Failed to load credentials: " + CoordLinkParser.escapeMarkup(ex.getMessage())).left().wrap().growX().minWidth(0f);
                });
                return null;
            });
    }

    private void renderIntegrations(Seq<IntegrationInfo> items){
        integrationsTable.clearChildren();
        integrationsTable.left().top().defaults().left().growX().minWidth(0f).padBottom(4f);
        if(items.isEmpty()){
            integrationsTable.add("[gray]No integrations reported by OpenCode.").left();
            return;
        }
        Seq<IntegrationInfo> sorted = new Seq<>(items);
        sorted.sort((a, b) -> {
            int connCmp = Boolean.compare(b.connected(), a.connected());
            if(connCmp != 0) return connCmp;
            return a.name().compareToIgnoreCase(b.name());
        });

        int totalMatches = 0;
        int shown = 0;
        for(IntegrationInfo info : sorted){
            String hay = (info.id() + " " + info.name()).toLowerCase(Locale.ROOT);
            if(!integrationFilter.isEmpty() && !hay.contains(integrationFilter)) continue;
            totalMatches++;
            if(shown >= MAX_INTEGRATIONS_SHOWN) continue;
            shown++;

            Table card = new Table(Styles.black5);
            card.left().top().margin(6f).defaults().left().growX().minWidth(0f);
            String badge = info.connected()
                ? "[lime]Connected (" + info.connectionCount() + ")[]"
                : "[gray]Not connected[]";
            Label nameLbl = new Label("[accent]" + CoordLinkParser.escapeMarkup(info.name()) + "[]  [gray]("
                + CoordLinkParser.escapeMarkup(info.id()) + ")[]  " + badge, Styles.defaultLabel);
            nameLbl.setEllipsis(true);
            card.add(nameLbl).row();

            boolean hasKey = false;
            IntegrationInfo.AuthMethodInfo oauthMethod = null;
            for(IntegrationInfo.AuthMethodInfo m : info.methods()){
                String t = m.type().toLowerCase(Locale.ROOT);
                if(t.contains("key")) hasKey = true;
                if(oauthMethod == null && t.contains("oauth")) oauthMethod = m;
            }

            if(hasKey){
                TextField keyField = new TextField("", Styles.defaultField);
                keyField.setPasswordMode(true);
                keyField.setPasswordCharacter('*');
                keyField.setMessageText("Paste API key...");
                TextField labelField = new TextField("", Styles.defaultField);
                labelField.setMessageText("Label");
                card.table(row -> {
                    row.left();
                    row.add(keyField).growX().minWidth(0f).height(28f).padRight(4f);
                    row.add(labelField).width(100f).height(28f).padRight(4f);
                    var btn = row.button("Connect", Styles.flatt, () -> {
                        String key = keyField.getText().trim();
                        if(key.isEmpty()) return;
                        keyField.setText("");
                        backend.connectApiKey(info.id(), key, labelField.getText().trim())
                            .thenRun(() -> Core.app.post(() -> {
                                refreshAuth();
                                refreshModelsAndAgents();
                            }))
                            .exceptionally(ex -> {
                                Core.app.post(() -> showOAuthError("API key login failed: " + ex.getMessage()));
                                return null;
                            });
                    }).height(28f).get();
                    btn.marginLeft(8f).marginRight(8f);
                }).growX().padTop(4f).row();
            }

            if(oauthMethod != null){
                final IntegrationInfo.AuthMethodInfo chosen = oauthMethod;
                var oauthBtn = card.button("OAuth (" + CoordLinkParser.escapeMarkup(chosen.label()) + ")", Styles.flatt, () -> {
                    backend.startOAuth(info.id(), chosen.id(), "")
                        .thenAccept(attempt -> Core.app.post(() -> showOAuthPanel(attempt)))
                        .exceptionally(ex -> {
                            Core.app.post(() -> showOAuthError("OAuth start failed: " + ex.getMessage()));
                            return null;
                        });
                }).height(28f).left().padTop(4f).get();
                oauthBtn.marginLeft(8f).marginRight(10f);
            }

            integrationsTable.add(card).growX().row();
        }
        if(totalMatches == 0){
            integrationsTable.add("[gray]No providers match filter.").left();
        }else if(totalMatches > MAX_INTEGRATIONS_SHOWN){
            integrationsTable.add("[gray]Showing " + shown + " of " + totalMatches + " providers (connected first). Use filter to narrow.").left();
        }
    }

    private void showOAuthPanel(OAuthAttempt attempt){
        oauthPanel.clearChildren();
        oauthPanel.background(Styles.black8).margin(8f).left().top().defaults().left().growX().minWidth(0f).padBottom(4f);
        oauthPanel.visible = true;

        oauthPanel.add("[accent]OAuth Login: " + CoordLinkParser.escapeMarkup(attempt.integrationId()) + "[]").row();
        if(!attempt.instructions().trim().isEmpty()){
            Label instr = new Label("[lightgray]" + CoordLinkParser.escapeMarkup(attempt.instructions()), Styles.defaultLabel);
            instr.setWrap(true);
            oauthPanel.add(instr).row();
        }
        if(!attempt.url().trim().isEmpty()){
            Label urlLbl = new Label("[sky]" + CoordLinkParser.escapeMarkup(attempt.url()), Styles.defaultLabel);
            urlLbl.setWrap(true);
            oauthPanel.add(urlLbl).row();
            oauthPanel.table(btns -> {
                btns.left();
                var openBtn = btns.button("Open Browser", Styles.flatt, () -> {
                    if(Core.app != null) Core.app.openURI(attempt.url());
                }).height(28f).padRight(6f).get();
                openBtn.marginLeft(8f).marginRight(8f);
                var copyBtn = btns.button("Copy URL", Styles.flatt, () -> {
                    if(Core.app != null) Core.app.setClipboardText(attempt.url());
                }).height(28f).get();
                copyBtn.marginLeft(8f).marginRight(8f);
            }).left().row();
        }

        TextField codeField = new TextField("", Styles.defaultField);
        codeField.setMessageText("Authorization code (if required)...");
        oauthPanel.table(row -> {
            row.left();
            row.add(codeField).growX().minWidth(0f).height(28f).padRight(6f);
            var doneBtn = row.button("Complete", Styles.flatt, () -> {
                backend.completeOAuth(attempt.integrationId(), attempt.attemptId(), codeField.getText().trim())
                    .thenRun(() -> Core.app.post(() -> {
                        oauthPanel.clearChildren();
                        oauthPanel.visible = false;
                        refreshAuth();
                        refreshModelsAndAgents();
                    }))
                    .exceptionally(ex -> {
                        Core.app.post(() -> showOAuthError("OAuth completion failed: " + ex.getMessage()));
                        return null;
                    });
            }).height(28f).padRight(4f).get();
            doneBtn.marginLeft(8f).marginRight(8f);
            var cancelBtn = row.button("Cancel", Styles.flatt, () -> {
                oauthPanel.clearChildren();
                oauthPanel.visible = false;
            }).height(28f).get();
            cancelBtn.marginLeft(8f).marginRight(8f);
        }).growX();
    }

    private void showOAuthError(String msg){
        oauthPanel.clearChildren();
        oauthPanel.background(Styles.black8).margin(8f).left();
        oauthPanel.visible = true;
        Label errLbl = new Label("[scarlet]" + CoordLinkParser.escapeMarkup(msg), Styles.defaultLabel);
        errLbl.setWrap(true);
        oauthPanel.add(errLbl).growX().minWidth(0f).row();
        var btn = oauthPanel.button("Dismiss", Styles.flatt, () -> {
            oauthPanel.clearChildren();
            oauthPanel.visible = false;
        }).height(26f).left().padTop(4f).get();
        btn.marginLeft(8f).marginRight(8f);
    }

    private void renderCredentials(Seq<CredentialInfo> creds){
        credentialsTable.clearChildren();
        credentialsTable.left().top().defaults().left().growX().minWidth(0f).padBottom(3f);
        if(creds.isEmpty()){
            credentialsTable.add("[gray]No saved credentials.").left();
            return;
        }
        for(CredentialInfo c : creds){
            Table row = new Table(Styles.black5);
            row.left().margin(5f);
            String tag = c.active() ? "[lime]ACTIVE[] " : "[gray]inactive[] ";
            Label lbl = new Label(tag + CoordLinkParser.escapeMarkup(c.integrationId()) + " — " + CoordLinkParser.escapeMarkup(c.label()), Styles.defaultLabel);
            lbl.setEllipsis(true);
            row.add(lbl).growX().minWidth(0f).padRight(8f);
            if(!c.active()){
                var actBtn = row.button("Activate", Styles.flatt, () ->
                    backend.activateCredential(c.id())
                        .thenRun(() -> Core.app.post(() -> { refreshAuth(); refreshModelsAndAgents(); }))
                        .exceptionally(ex -> {
                            Core.app.post(() -> showOAuthError("Failed to activate credential: " + ex.getMessage()));
                            return null;
                        })
                ).height(26f).padRight(4f).get();
                actBtn.marginLeft(8f).marginRight(8f);
            }
            var delBtn = row.button(Icon.trashSmall, Styles.clearNonei, 16f, () ->
                backend.deleteCredential(c.id())
                    .thenRun(() -> Core.app.post(() -> { refreshAuth(); refreshModelsAndAgents(); }))
                    .exceptionally(ex -> {
                        Core.app.post(() -> showOAuthError("Failed to delete credential: " + ex.getMessage()));
                        return null;
                    })
            ).size(26f).get();
            PickerDialogs.addTooltip(delBtn, "Delete credential");
            credentialsTable.add(row).growX().row();
        }
    }
}
