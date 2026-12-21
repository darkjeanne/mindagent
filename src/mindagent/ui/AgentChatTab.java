package mindagent.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.Image;
import arc.scene.ui.ImageButton;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextArea;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Align;
import mindagent.agent.AgentBackend;
import mindagent.agent.AgentEvent;
import mindagent.agent.AgentInfo;
import mindagent.agent.AgentMessage;
import mindagent.agent.AgentSession;
import mindagent.agent.CommandInfo;
import mindagent.agent.FileDiffInfo;
import mindagent.agent.FormPrompt;
import mindagent.agent.ModelInfo;
import mindagent.agent.PermissionRequest;
import mindagent.agent.SkillInfo;
import mindagent.bridge.GameContextProvider;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.AgentConfig;
import mindagent.config.ToolPackId;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared streaming chat tab implementing OpenCode CLI features with a clean 2-row header,
 * accent-bar message bubbles, modal Session/Model/Agent pickers, dynamic Send/Abort button,
 * and two-stage slash command &amp; argument autocomplete.
 */
public class AgentChatTab extends Table{
    public static final class SlashCommand{
        private final String name;
        private final String arg;

        public SlashCommand(String name, String arg){
            this.name = name;
            this.arg = arg;
        }

        public String name(){ return name; }
        public String arg(){ return arg; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof SlashCommand other)) return false;
            return Objects.equals(name, other.name) && Objects.equals(arg, other.arg);
        }

        @Override
        public int hashCode(){
            return Objects.hash(name, arg);
        }

        @Override
        public String toString(){
            return "SlashCommand[name=" + name + ", arg=" + arg + "]";
        }
    }

    private static final Pattern FILE_MENTION_PATTERN = Pattern.compile("(?<![\\w/\\\\])@([a-zA-Z0-9._/\\\\:-]+)");
    private static final int MAX_FILE_MENTIONS = 8;
    private static final int MAX_SUGGESTIONS = 6;

    private static final class MessageBubble{
        final StringBuilder raw = new StringBuilder();
        final Label textLabel;
        final Table extras;
        boolean extrasPopulated = false;

        MessageBubble(Label textLabel, Table extras){
            this.textLabel = textLabel;
            this.extras = extras;
        }
    }

    private final AgentBackend backend;
    private final AgentConfig config;
    private final MainThreadBridge bridge;
    private final GameContextProvider contextProvider;
    private final Runnable onExpandToggle;
    private final Runnable onReconnect;
    private final Runnable onOpenAuthTab;

    private final Table transcript = new Table();
    private final ScrollPane scrollPane;
    private final PermissionBar permissionBar;
    private final FormBar formBar;
    private final Table suggestionsTable = new Table();
    private final TextArea inputArea;
    private final ImageButton sendAbortBtn;
    private final Label sessionLabel;
    private final Label usageLabel;
    private final TextButton modelBtn;
    private final TextButton agentBtn;
    private final ImageButton reconnectBtn;

    private final ObjectMap<String, MessageBubble> assistantBubbles = new ObjectMap<>();
    private final ObjectMap<String, MessageBubble> thinkingBubbles = new ObjectMap<>();
    private final ObjectMap<String, ToolCallCard> toolCards = new ObjectMap<>();

    private volatile String activeSessionId = null;
    private volatile String activeSessionTitle = "No session";
    private volatile String activeSessionModel = "";
    private volatile String activeSessionAgent = "";
    private volatile String lastUserMessageId = null;

    private Seq<CommandInfo> cachedCommands = new Seq<>();
    private Seq<ModelInfo> cachedModels = new Seq<>();
    private Seq<AgentInfo> cachedAgents = new Seq<>();

    private List<CommandAutocomplete.Suggestion> activeSuggestions = Collections.emptyList();
    private int selectedSuggestionIdx = 0;
    private boolean suggestionsVisible = false;
    private boolean suppressAutocomplete = false;

    private boolean contextDirty = true;
    private boolean streaming = false;
    private boolean autoScroll = true;
    private boolean scrollPending = false;

    public AgentChatTab(
        AgentBackend backend,
        AgentConfig config,
        MainThreadBridge bridge,
        GameContextProvider contextProvider,
        Runnable onExpandToggle,
        Runnable onReconnect,
        Runnable onOpenAuthTab
    ){
        this.backend = backend;
        this.config = config;
        this.bridge = bridge;
        this.contextProvider = contextProvider;
        this.onExpandToggle = onExpandToggle;
        this.onReconnect = onReconnect;
        this.onOpenAuthTab = onOpenAuthTab;

        defaults().left();
        top();

        // Row 1: Clean session title + compact icon actions
        this.sessionLabel = new Label("No session", Styles.defaultLabel);
        sessionLabel.setEllipsis(true);
        sessionLabel.setAlignment(Align.left);

        this.reconnectBtn = new ImageButton(Icon.refreshSmall, Styles.clearNonei);
        reconnectBtn.resizeImage(18f);
        reconnectBtn.clicked(() -> {
            if(this.onReconnect != null) this.onReconnect.run();
        });
        PickerDialogs.addTooltip(reconnectBtn, "Reconnect OpenCode");

        table(row1 -> {
            row1.background(Styles.black6).margin(4f).left();
            row1.add(sessionLabel).growX().minWidth(0f).padLeft(4f).padRight(6f);

            var newBtn = row1.button(Icon.addSmall, Styles.clearNonei, 18f, this::startNewSession)
                .size(28f).padRight(2f).get();
            PickerDialogs.addTooltip(newBtn, "New session (/new)");

            var sessBtn = row1.button(Icon.listSmall, Styles.clearNonei, 18f, this::showSessionsCommand)
                .size(28f).padRight(2f).get();
            PickerDialogs.addTooltip(sessBtn, "Switch / manage sessions (/sessions)");

            row1.add(reconnectBtn).size(28f);
        }).growX().row();

        // Row 2: Slim metadata bar (model chip, agent chip, token/cost readout)
        this.modelBtn = new TextButton("Model", Styles.cleart);
        modelBtn.getLabel().setEllipsis(true);
        modelBtn.marginLeft(6f).marginRight(6f);
        modelBtn.clicked(() -> showModelsCommand(""));
        PickerDialogs.addTooltip(modelBtn, "Switch model (/model)");

        this.agentBtn = new TextButton("Agent", Styles.cleart);
        agentBtn.getLabel().setEllipsis(true);
        agentBtn.marginLeft(6f).marginRight(6f);
        agentBtn.clicked(this::showAgentsCommand);
        PickerDialogs.addTooltip(agentBtn, "Switch agent (/agent)");

        this.usageLabel = new Label("", Styles.defaultLabel);
        usageLabel.setAlignment(Align.right);

        table(row2 -> {
            row2.background(Styles.black5).margin(2f).left();
            row2.add(modelBtn).height(22f).maxWidth(180f).padRight(4f);
            row2.add("[gray]|[]").padRight(4f);
            row2.add(agentBtn).height(22f).maxWidth(120f);
            row2.add().growX().minWidth(4f);
            row2.add(usageLabel).padRight(6f);
        }).growX().padBottom(2f).row();

        // Transcript ScrollPane
        transcript.top().left().margin(6f).defaults().growX().minWidth(0f).left().padBottom(6f);
        this.scrollPane = new ScrollPane(transcript, Styles.defaultPane);
        scrollPane.setScrollingDisabled(true, false);
        scrollPane.setFadeScrollBars(false);
        add(scrollPane).grow().row();

        // Inline permission bar
        this.permissionBar = new PermissionBar((req, decision) -> {
            appendSystem("Permission " + decision + ": " + req.action());
            backend.replyPermission(req.sessionId(), req.id(), decision).exceptionally(ex -> {
                Core.app.post(() -> appendError("Permission reply failed: " + ex.getMessage()));
                return null;
            });
        });
        add(permissionBar).growX().padTop(4f).row();

        // Inline interactive form bar
        this.formBar = new FormBar((form, answer) -> {
            appendSystem("Submitted form: " + form.title());
            backend.replyForm(form.sessionId(), form.id(), answer).exceptionally(ex -> {
                Core.app.post(() -> appendError("Form reply failed: " + ex.getMessage()));
                return null;
            });
        });
        add(formBar).growX().padTop(4f).row();

        // Command & argument autocomplete popup (hidden until user types `/...`)
        suggestionsTable.left().top();
        suggestionsTable.visible = false;
        add(suggestionsTable).growX().padTop(2f).row();

        // Composer with dynamic Send / Abort icon button
        this.inputArea = new TextArea("", Styles.areaField);
        inputArea.setMessageText("Type prompt, @file, or /cmd (Shift+Enter newline)...");
        inputArea.setPrefRows(2);
        inputArea.changed(this::refreshAutocomplete);
        inputArea.addCaptureListener(new InputListener(){
            @Override
            public boolean keyDown(InputEvent event, KeyCode key){
                if(suggestionsVisible && !activeSuggestions.isEmpty()){
                    if(key == KeyCode.up){
                        event.stop();
                        selectedSuggestionIdx = (selectedSuggestionIdx - 1 + activeSuggestions.size()) % activeSuggestions.size();
                        renderSuggestions();
                        return true;
                    }
                    if(key == KeyCode.down){
                        event.stop();
                        selectedSuggestionIdx = (selectedSuggestionIdx + 1) % activeSuggestions.size();
                        renderSuggestions();
                        return true;
                    }
                    if(key == KeyCode.tab){
                        event.stop();
                        applySuggestion(activeSuggestions.get(selectedSuggestionIdx), false);
                        return true;
                    }
                    if(key == KeyCode.escape){
                        event.stop();
                        dismissAutocomplete();
                        return true;
                    }
                    if(key == KeyCode.enter && !AgentKeybinds.isShiftDown()){
                        event.stop();
                        applySuggestion(activeSuggestions.get(selectedSuggestionIdx), true);
                        return true;
                    }
                }
                if(key == KeyCode.enter && !AgentKeybinds.isShiftDown()){
                    event.stop();
                    submitInput();
                    return true;
                }
                return false;
            }

            @Override
            public boolean keyTyped(InputEvent event, char character){
                if(character == '\t' && suggestionsVisible){
                    event.stop();
                    return true;
                }
                if((character == '\n' || character == '\r') && !AgentKeybinds.isShiftDown()){
                    event.stop();
                    return true;
                }
                return false;
            }
        });

        this.sendAbortBtn = new ImageButton(Icon.playSmall, Styles.flati);
        sendAbortBtn.resizeImage(20f);
        sendAbortBtn.clicked(() -> {
            if(streaming){
                abortTurn();
            }else{
                submitInput();
            }
        });
        PickerDialogs.addDynamicTooltip(sendAbortBtn, () ->
            streaming ? "Abort current response (/abort)" : "Send message (Enter)"
        );
        updateSendAbortButton();

        table(composer -> {
            composer.background(Styles.black6).margin(6f).left();
            composer.add(inputArea).growX().minWidth(0f).height(62f).padRight(6f);
            composer.add(sendAbortBtn).size(40f, 40f);
        }).growX();

        updateSessionBar();
        appendSystem("MindAgent ready. Type / for commands or press " + AgentKeybinds.displayKeyName(config) + " to toggle.");
    }

    /** Pure Java parser for local UI slash meta-commands (unit-testable). */
    public static SlashCommand parseSlashCommand(String input){
        if(input == null) return null;
        String trimmed = input.trim();
        if(!trimmed.startsWith("/") || trimmed.length() == 1) return null;
        int space = trimmed.indexOf(' ');
        String name = (space == -1 ? trimmed.substring(1) : trimmed.substring(1, space)).toLowerCase(Locale.ROOT);
        String arg = space == -1 ? "" : trimmed.substring(space + 1).trim();
        return new SlashCommand(name, arg);
    }

    /** Pure Java extractor converting {@code @relative/path} tokens into validated {@code file://} URIs. */
    public static List<String> extractFileMentions(String text, String workspaceDir){
        if(text == null || text.isEmpty() || workspaceDir == null || workspaceDir.trim().isEmpty()){
            return Collections.emptyList();
        }
        File root;
        try{
            root = canonicalFile(new File(workspaceDir));
        }catch(Exception e){
            return Collections.emptyList();
        }
        String rootPath = root.getPath();
        String rootPrefix = rootPath.endsWith(File.separator) ? rootPath : rootPath + File.separator;
        Set<String> uris = new LinkedHashSet<>();
        Matcher m = FILE_MENTION_PATTERN.matcher(text);
        while(m.find() && uris.size() < MAX_FILE_MENTIONS){
            String rel = m.group(1);
            try{
                File candidate = canonicalFile(new File(root, rel));
                String candPath = candidate.getPath();
                if((candPath.equals(rootPath) || candPath.startsWith(rootPrefix)) && candidate.isFile()){
                    uris.add(candidate.toURI().toString());
                }
            }catch(Exception ignored){
            }
        }
        return new ArrayList<>(uris);
    }

    private static File canonicalFile(File f){
        try{
            return f.getCanonicalFile();
        }catch(IOException ignored){
            return f.getAbsoluteFile();
        }
    }

    public void markContextDirty(){
        this.contextDirty = true;
    }

    public String activeSessionId(){
        return activeSessionId;
    }

    public void focusInput(){
        if(Core.scene != null){
            Core.scene.setKeyboardFocus(inputArea);
        }
    }

    public boolean dismissAutocompleteIfOpen(){
        if(!suggestionsVisible) return false;
        dismissAutocomplete();
        return true;
    }

    public void onBackendConnected(){
        updateSessionBar();
        backend.listCommands().thenAccept(cmds -> cachedCommands = cmds).exceptionally(ex -> null);
        backend.listModels().thenAccept(models -> cachedModels = models).exceptionally(ex -> null);
        backend.listAgents().thenAccept(agents -> cachedAgents = agents).exceptionally(ex -> null);
    }

    public void setActiveModel(String providerId, String modelId){
        if(modelId != null && !modelId.trim().isEmpty()){
            this.activeSessionModel = (providerId != null && !providerId.trim().isEmpty())
                ? (providerId + "/" + modelId) : modelId;
        }
        updateSessionBar();
        if(activeSessionId != null && providerId != null && modelId != null){
            backend.setSessionModel(activeSessionId, providerId, modelId)
                .thenRun(() -> Core.app.post(() -> appendSystem("Session model switched to " + providerId + "/" + modelId)))
                .exceptionally(ex -> {
                    Core.app.post(() -> appendError("Failed to switch model: " + ex.getMessage()));
                    return null;
                });
        }
    }

    public void setActiveAgent(String agentId){
        if(agentId != null && !agentId.trim().isEmpty()){
            this.activeSessionAgent = agentId;
        }
        updateSessionBar();
        if(activeSessionId != null && agentId != null && !agentId.trim().isEmpty()){
            backend.setSessionAgent(activeSessionId, agentId)
                .thenRun(() -> Core.app.post(() -> appendSystem("Session agent switched to " + agentId)))
                .exceptionally(ex -> {
                    Core.app.post(() -> appendError("Failed to switch agent: " + ex.getMessage()));
                    return null;
                });
        }
    }

    public void updateSessionBar(){
        boolean connected = backend.state() == AgentBackend.ConnectionState.CONNECTED;
        String idShort = activeSessionId == null ? "none"
            : (activeSessionId.length() > 10 ? activeSessionId.substring(0, 10) + ".." : activeSessionId);
        sessionLabel.setText("[lightgray]" + CoordLinkParser.escapeMarkup(activeSessionTitle) + "  [gray](" + idShort + ")[]");

        String model = activeSessionModel;
        if(model == null || model.isEmpty()){
            model = config.defaultModelId();
        }else{
            int slash = model.indexOf('/');
            if(slash >= 0 && slash < model.length() - 1){
                model = model.substring(slash + 1);
            }
        }
        modelBtn.setText("[accent]" + CoordLinkParser.escapeMarkup(model.isEmpty() ? "Model" : truncate(model, 22)) + "[]");
        String agent = (activeSessionAgent != null && !activeSessionAgent.isEmpty())
            ? activeSessionAgent : config.defaultAgentId();
        agentBtn.setText("[lightgray]" + CoordLinkParser.escapeMarkup(agent.isEmpty() ? "Agent" : truncate(agent, 14)) + "[]");
        reconnectBtn.visible = !connected;
        updateSendAbortButton();
    }

    public void handleEvent(AgentEvent event){
        if(event instanceof AgentEvent.StateChanged sc){
            updateSessionBar();
            if(sc.state() == AgentBackend.ConnectionState.CONNECTED){
                onBackendConnected();
            }else if(sc.state() == AgentBackend.ConnectionState.ERROR){
                appendError("OpenCode: " + sc.detail());
            }
        }else if(event instanceof AgentEvent.ThinkingDelta td){
            if(!matchesSession(td.sessionId())) return;
            MessageBubble bubble = thinkingBubbles.get(td.messageId());
            if(bubble == null){
                bubble = addCollapsibleThinkingBubble();
                thinkingBubbles.put(td.messageId(), bubble);
            }
            bubble.raw.append(td.delta());
            bubble.textLabel.setText("[gray]" + CoordLinkParser.escapeMarkup(bubble.raw.toString()));
            scrollToBottomIfNeeded();
        }else if(event instanceof AgentEvent.TextDelta td){
            if(!matchesSession(td.sessionId())) return;
            setStreaming(true);
            MessageBubble bubble = assistantBubbles.get(td.messageId());
            if(bubble == null){
                bubble = addAssistantBubble();
                assistantBubbles.put(td.messageId(), bubble);
            }
            bubble.raw.append(td.delta());
            bubble.textLabel.setText(CoordLinkParser.escapeMarkup(bubble.raw.toString()));
            scrollToBottomIfNeeded();
        }else if(event instanceof AgentEvent.ToolCallUpdated tc){
            if(!matchesSession(tc.sessionId())) return;
            ToolCallCard card = toolCards.get(tc.callId());
            if(card == null){
                card = new ToolCallCard(tc.callId(), tc.toolName(), tc.status(), tc.argsSummary(), tc.output(), tc.durationMs());
                toolCards.put(tc.callId(), card);
                transcript.add(card).growX().minWidth(0f).row();
            }else{
                card.update(tc.toolName(), tc.status(), tc.argsSummary(), tc.output(), tc.durationMs());
            }
            scrollToBottomIfNeeded();
        }else if(event instanceof AgentEvent.PermissionRequested pr){
            PermissionRequest req = pr.request();
            if(matchesSession(req.sessionId())){
                permissionBar.enqueue(req);
                scrollToBottomIfNeeded();
            }
        }else if(event instanceof AgentEvent.FormRequested fr){
            FormPrompt form = fr.form();
            if(matchesSession(form.sessionId())){
                formBar.enqueue(form);
                scrollToBottomIfNeeded();
            }
        }else if(event instanceof AgentEvent.UsageUpdated uu){
            if(matchesSession(uu.sessionId())){
                String cost = uu.costUsd() > 0d ? String.format(Locale.ROOT, " $%.4f", uu.costUsd()) : "";
                usageLabel.setText("[gray]" + formatCount(uu.inputTokens()) + "/" + formatCount(uu.outputTokens()) + cost + "[]");
            }
        }else if(event instanceof AgentEvent.TurnFinished tf){
            if(!matchesSession(tf.sessionId())) return;
            setStreaming(false);
            for(MessageBubble bubble : assistantBubbles.values()){
                if(bubble != null && !bubble.extrasPopulated && bubble.raw.length() > 0){
                    populateAssistantExtras(bubble);
                    bubble.extrasPopulated = true;
                }
            }
            if(tf.aborted()){
                appendSystem("(turn aborted)");
            }
            scrollToBottomIfNeeded();
        }else if(event instanceof AgentEvent.ErrorOccurred err){
            if(err.sessionId().isEmpty() || matchesSession(err.sessionId())){
                setStreaming(false);
                appendError(err.error());
            }
        }
    }

    private void refreshAutocomplete(){
        if(suppressAutocomplete) return;
        String text = inputArea.getText();
        if(text == null || !text.startsWith("/") || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0){
            dismissAutocomplete();
            return;
        }
        List<CommandAutocomplete.Suggestion> next = CommandAutocomplete.suggest(
            text, cachedCommands, cachedModels, cachedAgents, MAX_SUGGESTIONS
        );
        if(next.isEmpty()){
            dismissAutocomplete();
            return;
        }
        activeSuggestions = next;
        if(selectedSuggestionIdx >= activeSuggestions.size()){
            selectedSuggestionIdx = 0;
        }
        suggestionsVisible = true;
        renderSuggestions();
    }

    private void renderSuggestions(){
        suggestionsTable.clearChildren();
        if(!suggestionsVisible || activeSuggestions.isEmpty()){
            suggestionsTable.visible = false;
            return;
        }
        suggestionsTable.visible = true;
        suggestionsTable.background(Styles.black8);
        suggestionsTable.image(Tex.whiteui).color(Pal.accent).height(2f).growX().row();

        Table rows = new Table();
        rows.left().top().margin(2f).defaults().growX().left();
        for(int i = 0; i < activeSuggestions.size(); i++){
            final int idx = i;
            final CommandAutocomplete.Suggestion s = activeSuggestions.get(i);
            boolean selected = (i == selectedSuggestionIdx);

            Table row = new Table(selected ? Styles.grayPanelDark : Styles.none);
            row.left().margin(4f);
            row.marginLeft(6f).marginRight(6f);

            Label cmdLbl = new Label((selected ? "[accent]> " : "  [lightgray]") + CoordLinkParser.escapeMarkup(s.displayTitle()) + "[]", Styles.defaultLabel);
            cmdLbl.setEllipsis(true);
            cmdLbl.setAlignment(Align.left);
            row.add(cmdLbl).minWidth(0f).maxWidth(240f).padRight(10f);

            Label descLbl = new Label("[gray]" + CoordLinkParser.escapeMarkup(s.description()) + "[]", Styles.defaultLabel);
            descLbl.setEllipsis(true);
            descLbl.setAlignment(Align.right);
            row.add(descLbl).growX().minWidth(0f);

            row.clicked(() -> {
                selectedSuggestionIdx = idx;
                applySuggestion(s, true);
            });
            rows.add(row).growX().height(26f).row();
        }
        suggestionsTable.add(rows).growX();
    }

    private void applySuggestion(CommandAutocomplete.Suggestion s, boolean allowAutoSubmit){
        suppressAutocomplete = true;
        try{
            inputArea.setText(s.insertText());
            inputArea.setCursorPosition(s.insertText().length());
        }finally{
            suppressAutocomplete = false;
        }

        if(allowAutoSubmit && s.autoSubmit()){
            dismissAutocomplete();
            submitInput();
        }else{
            selectedSuggestionIdx = 0;
            refreshAutocomplete();
            focusInput();
        }
    }

    private void dismissAutocomplete(){
        suggestionsVisible = false;
        activeSuggestions = Collections.emptyList();
        selectedSuggestionIdx = 0;
        suggestionsTable.clearChildren();
        suggestionsTable.visible = false;
    }

    private void setStreaming(boolean next){
        this.streaming = next;
        updateSendAbortButton();
    }

    private void updateSendAbortButton(){
        if(streaming){
            sendAbortBtn.getStyle().imageUp = Icon.cancelSmall;
            sendAbortBtn.getImage().setColor(Pal.remove);
        }else{
            sendAbortBtn.getStyle().imageUp = Icon.playSmall;
            sendAbortBtn.getImage().setColor(Pal.accent);
        }
    }

    private void submitInput(){
        dismissAutocomplete();
        String text = inputArea.getText();
        if(text == null) return;
        text = text.trim();
        suppressAutocomplete = true;
        try{
            inputArea.setText("");
        }finally{
            suppressAutocomplete = false;
        }
        if(text.isEmpty()) return;

        SlashCommand cmd = parseSlashCommand(text);
        if(cmd != null){
            handleSlashCommand(cmd);
            return;
        }

        if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
            appendError("OpenCode backend is not connected (" + backend.state() + "). Check Settings -> MindAgent.");
            return;
        }

        List<String> fileUris = extractFileMentions(text, config.workspaceDir());
        appendUserBubble(text + (fileUris.isEmpty() ? "" : "\n[attached: " + fileUris.size() + " file(s)]"));

        String header = "";
        if(contextDirty){
            try{
                header = bridge.call(contextProvider::buildCompactHeader, 1000L);
            }catch(Exception ignored){
                header = "";
            }
            contextDirty = false;
        }

        final String promptText = text;
        final String ctxHeader = header;
        if(activeSessionId == null){
            backend.createSession(config.workspaceDir(), "Mindustry Session").thenAccept(session ->
                Core.app.post(() -> {
                    activeSessionId = session.id();
                    activeSessionTitle = session.title().isEmpty() ? "Mindustry Session" : session.title();
                    activeSessionModel = session.model();
                    activeSessionAgent = session.agent();
                    updateSessionBar();
                    dispatchPrompt(session.id(), promptText, ctxHeader, fileUris);
                })
            ).exceptionally(ex -> {
                Core.app.post(() -> appendError("Failed to create session: " + ex.getMessage()));
                return null;
            });
        }else{
            dispatchPrompt(activeSessionId, promptText, ctxHeader, fileUris);
        }
    }

    private void dispatchPrompt(String sessionId, String prompt, String header, List<String> fileUris){
        setStreaming(true);
        backend.sendPrompt(sessionId, prompt, header, fileUris).exceptionally(ex -> {
            Core.app.post(() -> {
                setStreaming(false);
                appendError("Send failed: " + ex.getMessage());
            });
            return null;
        });
    }

    private void handleSlashCommand(SlashCommand cmd){
        switch(cmd.name()){
            case "new" -> startNewSession();
            case "sessions" -> showSessionsCommand();
            case "models" -> showModelsCommand(cmd.arg());
            case "model" -> setModelCommand(cmd.arg());
            case "agents" -> showAgentsCommand();
            case "agent" -> setAgentCommand(cmd.arg());
            case "compact" -> compactCommand();
            case "fork" -> forkCommand();
            case "rename" -> renameCommand(cmd.arg());
            case "diff" -> diffCommand();
            case "undo" -> undoCommand();
            case "commands" -> showOpenCodeCommands();
            case "skills" -> showSkillsCommand();
            case "cd" -> cdCommand(cmd.arg());
            case "context" -> {
                try{
                    appendSystem(bridge.call(contextProvider::buildCompactHeader, 1000L));
                }catch(Exception e){
                    appendError("Failed to read context: " + e.getMessage());
                }
            }
            case "tools" -> {
                StringBuilder sb = new StringBuilder("Tool packs: ");
                for(ToolPackId id : ToolPackId.values()){
                    if(sb.length() > 12) sb.append(", ");
                    sb.append(id.id()).append('=').append(config.isPackEnabled(id) ? "on" : "off");
                }
                sb.append(" | Profile: ").append(config.effectivePermissionProfile(Vars.net != null && Vars.net.client()));
                appendSystem(sb.toString());
            }
            case "drawer", "expand" -> {
                if(onExpandToggle != null) onExpandToggle.run();
            }
            case "clear" -> clearTranscript();
            case "abort" -> abortTurn();
            case "help" -> appendSystem(
                "Commands: /new, /sessions, /models [q], /model <prov/id>, /agents, /agent <id>, "
                    + "/compact, /fork, /rename <title>, /diff, /undo, /commands, /skills, "
                    + "/cd <dir>, /context, /tools, /clear, /abort"
            );
            default -> {
                boolean isOcCmd = false;
                for(CommandInfo c : cachedCommands){
                    if(c.name().equalsIgnoreCase(cmd.name())){
                        isOcCmd = true;
                        break;
                    }
                }
                if(isOcCmd){
                    if(activeSessionId != null){
                        backend.runCommand(activeSessionId, cmd.name(), cmd.arg())
                            .exceptionally(ex -> {
                                Core.app.post(() -> appendError("Command failed: " + ex.getMessage()));
                                return null;
                            });
                    }else{
                        backend.createSession(config.workspaceDir(), "Mindustry Session").thenAccept(session ->
                            Core.app.post(() -> {
                                activeSessionId = session.id();
                                activeSessionTitle = session.title().isEmpty() ? "Mindustry Session" : session.title();
                                activeSessionModel = session.model();
                                activeSessionAgent = session.agent();
                                updateSessionBar();
                                backend.runCommand(session.id(), cmd.name(), cmd.arg())
                                    .exceptionally(ex -> {
                                        Core.app.post(() -> appendError("Command failed: " + ex.getMessage()));
                                        return null;
                                    });
                            })
                        ).exceptionally(ex -> {
                            Core.app.post(() -> appendError("Failed to create session: " + ex.getMessage()));
                            return null;
                        });
                    }
                }else{
                    appendError("Unknown local command '/" + cmd.name() + "'. Type /help or /commands.");
                }
            }
        }
    }

    private void showModelsCommand(String filterRaw){
        if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
            appendError("OpenCode backend is not connected.");
            return;
        }
        PickerDialogs.showModelsDialog(backend, config, filterRaw, (providerId, modelId) -> {
            config.setDefaultModelProvider(providerId);
            config.setDefaultModelId(modelId);
            setActiveModel(providerId, modelId);
        });
    }

    private void setModelCommand(String arg){
        if(arg.isEmpty()){
            appendSystem("Current default model: " + (config.defaultModelFull().isEmpty() ? "(OpenCode default)" : config.defaultModelFull()));
            return;
        }
        try{
            config.setDefaultModelFull(arg);
            setActiveModel(config.defaultModelProvider(), config.defaultModelId());
            if(activeSessionId == null){
                appendSystem("Default model set to " + config.defaultModelFull());
            }
        }catch(IllegalArgumentException e){
            appendError(e.getMessage());
        }
    }

    private void showAgentsCommand(){
        if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
            appendError("OpenCode backend is not connected.");
            return;
        }
        PickerDialogs.showAgentsDialog(backend, config, agentId -> {
            config.setDefaultAgentId(agentId);
            setActiveAgent(agentId);
        });
    }

    private void setAgentCommand(String arg){
        if(arg.isEmpty()){
            appendSystem("Current default agent: " + (config.defaultAgentId().isEmpty() ? "(OpenCode default)" : config.defaultAgentId()));
            return;
        }
        config.setDefaultAgentId(arg);
        setActiveAgent(arg);
        if(activeSessionId == null){
            appendSystem("Default agent set to " + arg);
        }
    }

    private void compactCommand(){
        if(activeSessionId == null){
            appendError("No active session to compact.");
            return;
        }
        backend.compactSession(activeSessionId)
            .thenRun(() -> Core.app.post(() -> appendSystem("Session compaction requested.")))
            .exceptionally(ex -> {
                Core.app.post(() -> appendError("Compact failed: " + ex.getMessage()));
                return null;
            });
    }

    private void forkCommand(){
        if(activeSessionId == null){
            appendError("No active session to fork.");
            return;
        }
        forkSession(activeSessionId);
    }

    private void forkSession(String sourceId){
        backend.forkSession(sourceId, null).thenAccept(forked -> Core.app.post(() -> {
            switchToSession(forked);
            appendSystem("Forked into session " + forked.id());
        })).exceptionally(ex -> {
            Core.app.post(() -> appendError("Fork failed: " + ex.getMessage()));
            return null;
        });
    }

    private void renameCommand(String title){
        if(activeSessionId == null || title.isEmpty()){
            appendError("Usage: /rename <new title> (requires active session).");
            return;
        }
        backend.renameSession(activeSessionId, title)
            .thenRun(() -> Core.app.post(() -> {
                activeSessionTitle = title;
                updateSessionBar();
                appendSystem("Session renamed to: " + title);
            }))
            .exceptionally(ex -> {
                Core.app.post(() -> appendError("Rename failed: " + ex.getMessage()));
                return null;
            });
    }

    private void diffCommand(){
        if(activeSessionId == null){
            appendError("No active session.");
            return;
        }
        backend.getSessionDiff(activeSessionId).thenAccept(diffs -> Core.app.post(() -> {
            if(diffs.isEmpty()){
                appendSystem("No file changes in this session.");
                return;
            }
            StringBuilder sb = new StringBuilder("Session diff (" + diffs.size + " file(s)):");
            for(FileDiffInfo d : diffs){
                sb.append("\n  [").append(d.status()).append("] ").append(d.file())
                    .append(" (+").append(d.additions()).append(" -").append(d.deletions()).append(")");
            }
            appendSystem(sb.toString());
        })).exceptionally(ex -> {
            Core.app.post(() -> appendError("Diff failed: " + ex.getMessage()));
            return null;
        });
    }

    private void undoCommand(){
        if(activeSessionId == null){
            appendError("No active session to undo.");
            return;
        }
        final String targetSessionId = activeSessionId;
        if(lastUserMessageId != null){
            revertAndReload(targetSessionId, lastUserMessageId);
            return;
        }
        backend.getSessionMessages(targetSessionId).thenAccept(msgs -> {
            String foundId = null;
            for(AgentMessage m : msgs){
                if(m.role() == AgentMessage.Role.USER && m.id() != null && !m.id().isEmpty()){
                    foundId = m.id();
                }
            }
            if(foundId == null){
                Core.app.post(() -> appendError("No previous user message found to revert to."));
                return;
            }
            final String msgId = foundId;
            Core.app.post(() -> {
                if(!targetSessionId.equals(activeSessionId)) return;
                lastUserMessageId = msgId;
                revertAndReload(targetSessionId, msgId);
            });
        }).exceptionally(ex -> {
            Core.app.post(() -> appendError("Failed to inspect session history: " + ex.getMessage()));
            return null;
        });
    }

    private void revertAndReload(String targetSessionId, String msgId){
        backend.revertSession(targetSessionId, msgId, true)
            .thenRun(() -> Core.app.post(() -> {
                if(!targetSessionId.equals(activeSessionId)) return;
                reloadActiveSessionMessages(targetSessionId, "Reverted session to message " + msgId);
            }))
            .exceptionally(ex -> {
                Core.app.post(() -> appendError("Undo/revert failed: " + ex.getMessage()));
                return null;
            });
    }

    private void showOpenCodeCommands(){
        if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
            appendError("OpenCode backend is not connected.");
            return;
        }
        backend.listCommands().thenAccept(cmds -> Core.app.post(() -> {
            cachedCommands = cmds;
            if(cmds.isEmpty()){
                appendSystem("No OpenCode custom commands available.");
                return;
            }
            StringBuilder sb = new StringBuilder("OpenCode commands:");
            for(CommandInfo c : cmds){
                sb.append("\n  /").append(c.name());
                if(!c.description().isEmpty()) sb.append(" — ").append(c.description());
            }
            appendSystem(sb.toString());
        })).exceptionally(ex -> {
            Core.app.post(() -> appendError("Failed to list commands: " + ex.getMessage()));
            return null;
        });
    }

    private void showSkillsCommand(){
        if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
            appendError("OpenCode backend is not connected.");
            return;
        }
        backend.listSkills().thenAccept(skills -> Core.app.post(() -> {
            if(skills.isEmpty()){
                appendSystem("No OpenCode skills found.");
                return;
            }
            StringBuilder sb = new StringBuilder("OpenCode skills:");
            for(SkillInfo s : skills){
                sb.append("\n  ").append(s.name());
                if(!s.description().isEmpty()) sb.append(" — ").append(s.description());
            }
            appendSystem(sb.toString());
        })).exceptionally(ex -> {
            Core.app.post(() -> appendError("Failed to list skills: " + ex.getMessage()));
            return null;
        });
    }

    private void cdCommand(String arg){
        if(arg.isEmpty()){
            appendSystem("Workspace: " + config.workspaceDir());
            return;
        }
        File dir = new File(arg);
        if(!dir.isDirectory()){
            appendError("Directory does not exist: " + arg);
            return;
        }
        config.setWorkspaceDir(canonicalFile(dir).getPath());
        activeSessionId = null;
        activeSessionTitle = "New workspace";
        activeSessionModel = "";
        activeSessionAgent = "";
        lastUserMessageId = null;
        setStreaming(false);
        assistantBubbles.clear();
        thinkingBubbles.clear();
        toolCards.clear();
        permissionBar.clearQueue();
        formBar.clearQueue();
        usageLabel.setText("");
        contextDirty = true;
        updateSessionBar();
        appendSystem("Workspace switched to: " + config.workspaceDir() + " (next message starts a new session).");
    }

    private void startNewSession(){
        activeSessionId = null;
        activeSessionTitle = "New session";
        activeSessionModel = "";
        activeSessionAgent = "";
        lastUserMessageId = null;
        setStreaming(false);
        assistantBubbles.clear();
        thinkingBubbles.clear();
        toolCards.clear();
        permissionBar.clearQueue();
        formBar.clearQueue();
        usageLabel.setText("");
        contextDirty = true;
        updateSessionBar();
        appendSystem("Started fresh session slot. Send a message to create it.");
    }

    private void showSessionsCommand(){
        if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
            appendError("OpenCode backend is not connected.");
            return;
        }
        PickerDialogs.showSessionsDialog(
            backend,
            activeSessionId,
            this::switchToSession,
            this::forkSession,
            id -> backend.deleteSession(id).thenRun(() -> Core.app.post(() -> {
                if(id.equals(activeSessionId)) startNewSession();
                appendSystem("Deleted session " + id);
            })).exceptionally(ex -> {
                Core.app.post(() -> appendError("Delete failed: " + ex.getMessage()));
                return null;
            }),
            this::startNewSession
        );
    }

    private void switchToSession(AgentSession session){
        final String targetId = session.id();
        activeSessionId = targetId;
        activeSessionTitle = session.title().isEmpty() ? targetId : session.title();
        activeSessionModel = session.model() == null ? "" : session.model();
        activeSessionAgent = session.agent() == null ? "" : session.agent();
        lastUserMessageId = null;
        setStreaming(false);
        transcript.clearChildren();
        assistantBubbles.clear();
        thinkingBubbles.clear();
        toolCards.clear();
        permissionBar.clearQueue();
        formBar.clearQueue();
        updateSessionBar();

        if(session.inputTokens() > 0 || session.outputTokens() > 0){
            String cost = session.costUsd() > 0d ? String.format(Locale.ROOT, " $%.4f", session.costUsd()) : "";
            usageLabel.setText("[gray]" + formatCount(session.inputTokens()) + "/" + formatCount(session.outputTokens()) + cost + "[]");
        }else{
            usageLabel.setText("");
        }

        appendSystem("Loading session " + targetId + "...");
        if(session.workspaceDir() != null && !session.workspaceDir().trim().isEmpty()){
            try{
                if(!new File(session.workspaceDir()).isDirectory()){
                    appendSystem("Note: session directory no longer exists (" + session.workspaceDir()
                        + "); start a /new session for full MCP access.");
                }
            }catch(Exception ignored){
            }
        }
        backend.ensureMcpForDirectory(session.workspaceDir());
        reloadActiveSessionMessages(targetId, null);
    }

    private void reloadActiveSessionMessages(String targetId, String trailingSystemMsg){
        backend.getSessionMessages(targetId).thenAccept(msgs -> Core.app.post(() -> {
            if(!targetId.equals(activeSessionId)) return;
            transcript.clearChildren();
            assistantBubbles.clear();
            thinkingBubbles.clear();
            toolCards.clear();
            lastUserMessageId = null;
            for(AgentMessage m : msgs){
                switch(m.role()){
                    case USER -> {
                        lastUserMessageId = m.id();
                        appendUserBubble(m.text());
                    }
                    case ASSISTANT -> {
                        MessageBubble b = addAssistantBubble();
                        b.raw.append(m.text());
                        b.textLabel.setText(CoordLinkParser.escapeMarkup(m.text()));
                        populateAssistantExtras(b);
                        b.extrasPopulated = true;
                    }
                    case THINKING -> {
                        MessageBubble tb = addCollapsibleThinkingBubble();
                        tb.raw.append(m.text());
                        tb.textLabel.setText("[gray]" + CoordLinkParser.escapeMarkup(m.text()));
                    }
                    case TOOL -> appendSystem("[tool] " + m.text());
                    case SYSTEM -> appendSystem(m.text());
                    case ERROR -> appendError(m.text());
                }
            }
            if(trailingSystemMsg != null && !trailingSystemMsg.isEmpty()){
                appendSystem(trailingSystemMsg);
            }
            forceScrollToBottom();
        })).exceptionally(ex -> {
            Core.app.post(() -> {
                if(!targetId.equals(activeSessionId)) return;
                appendError("Failed to load history: " + ex.getMessage());
            });
            return null;
        });
    }

    private void abortTurn(){
        if(activeSessionId == null || !streaming) return;
        backend.abort(activeSessionId).exceptionally(ex -> {
            Core.app.post(() -> appendError("Abort failed: " + ex.getMessage()));
            return null;
        });
    }

    private void clearTranscript(){
        transcript.clearChildren();
        assistantBubbles.clear();
        thinkingBubbles.clear();
        toolCards.clear();
        appendSystem("Transcript cleared.");
    }

    private void appendUserBubble(String text){
        Table card = new Table(Styles.grayPanelDark);
        card.left().top();
        card.image(Tex.whiteui).color(Pal.techBlue).width(3f).growY();
        card.table(inner -> {
            inner.left().top().margin(6f);
            inner.add("[sky]You[]").left().row();
            Label lbl = new Label(CoordLinkParser.escapeMarkup(text), Styles.defaultLabel);
            lbl.setWrap(true);
            lbl.setAlignment(Align.left);
            inner.add(lbl).growX().minWidth(0f).padTop(2f);
        }).growX().minWidth(0f);
        transcript.add(card).growX().minWidth(0f).row();
        forceScrollToBottom();
    }

    private MessageBubble addAssistantBubble(){
        Table card = new Table(Styles.black6);
        card.left().top();
        card.image(Tex.whiteui).color(Pal.accent).width(3f).growY();
        Label lbl = new Label("", Styles.defaultLabel);
        lbl.setWrap(true);
        lbl.setAlignment(Align.left);
        Table extras = new Table();
        extras.left();
        card.table(inner -> {
            inner.left().top().margin(6f);
            inner.add("[accent]MindAgent[]").left().row();
            inner.add(lbl).growX().minWidth(0f).padTop(2f).row();
            inner.add(extras).growX().minWidth(0f).padTop(4f);
        }).growX().minWidth(0f);
        transcript.add(card).growX().minWidth(0f).row();
        return new MessageBubble(lbl, extras);
    }

    private MessageBubble addCollapsibleThinkingBubble(){
        Table card = new Table(Styles.black5);
        card.left().top();
        card.image(Tex.whiteui).color(Pal.gray).width(3f).growY();

        Label lbl = new Label("", Styles.defaultLabel);
        lbl.setWrap(true);
        lbl.setAlignment(Align.left);

        Table bodySlot = new Table();
        bodySlot.left().top();
        boolean[] open = {false};

        card.table(inner -> {
            inner.left().top().margin(4f);
            Image arrow = new Image(Icon.rightOpenSmall);
            inner.table(hdr -> {
                hdr.left();
                hdr.add(arrow).size(14f).padRight(4f);
                hdr.add("[gray]Thinking[]").left();
                hdr.clicked(() -> {
                    open[0] = !open[0];
                    arrow.setDrawable(open[0] ? Icon.downOpenSmall : Icon.rightOpenSmall);
                    bodySlot.clearChildren();
                    if(open[0]){
                        bodySlot.add(lbl).growX().minWidth(0f).padLeft(18f).padTop(3f);
                    }
                    card.invalidateHierarchy();
                    transcript.invalidateHierarchy();
                    scrollPane.layout();
                });
            }).left().row();
            inner.add(bodySlot).growX().minWidth(0f);
        }).growX().minWidth(0f);

        transcript.add(card).growX().minWidth(0f).row();
        return new MessageBubble(lbl, card);
    }

    private void populateAssistantExtras(MessageBubble bubble){
        bubble.extras.clearChildren();
        String fullText = bubble.raw.toString();
        var copyBtn = bubble.extras.button(Icon.copySmall, Styles.clearNonei, 16f, () -> {
            if(Core.app != null) Core.app.setClipboardText(fullText);
        }).size(26f).padRight(6f).get();
        PickerDialogs.addTooltip(copyBtn, "Copy message");

        List<CoordLinkParser.TileCoord> coords = CoordLinkParser.parse(fullText);
        for(CoordLinkParser.TileCoord c : coords){
            var chip = bubble.extras.button("[accent]" + c + "[]", Styles.flatBordert, () -> jumpCamera(c.x(), c.y()))
                .height(24f).padRight(4f).get();
            chip.marginLeft(6f).marginRight(6f);
        }
    }

    private void jumpCamera(int tileX, int tileY){
        if(Vars.headless || Core.camera == null || Core.camera.position == null){
            appendSystem("Camera unavailable.");
            return;
        }
        if(Vars.state == null || !Vars.state.isGame()){
            appendSystem("Load a map first to jump to (" + tileX + ", " + tileY + ").");
            return;
        }
        Core.camera.position.set(tileX * Vars.tilesize, tileY * Vars.tilesize);
        appendSystem("Camera moved to (" + tileX + ", " + tileY + ").");
    }

    private void appendSystem(String text){
        Label lbl = new Label("[lightgray]" + CoordLinkParser.escapeMarkup(text), Styles.defaultLabel);
        lbl.setWrap(true);
        lbl.setAlignment(Align.left);
        transcript.add(lbl).growX().minWidth(0f).padLeft(4f).row();
        scrollToBottomIfNeeded();
    }

    private void appendError(String text){
        Table card = new Table(Styles.black5);
        card.left().top();
        card.image(Tex.whiteui).color(Pal.remove).width(3f).growY();
        Label lbl = new Label("[scarlet]Error: " + CoordLinkParser.escapeMarkup(text), Styles.defaultLabel);
        lbl.setWrap(true);
        lbl.setAlignment(Align.left);
        card.add(lbl).growX().minWidth(0f).margin(5f);
        transcript.add(card).growX().minWidth(0f).row();
        scrollToBottomIfNeeded();
    }

    private boolean matchesSession(String eventSessionId){
        return activeSessionId != null && activeSessionId.equals(eventSessionId);
    }

    private void scrollToBottomIfNeeded(){
        if(!autoScroll) return;
        float maxY = scrollPane.getMaxY();
        if(maxY > 1f && (maxY - scrollPane.getScrollY()) > 60f){
            return;
        }
        scheduleScrollToBottom();
    }

    private void forceScrollToBottom(){
        scheduleScrollToBottom();
    }

    private void scheduleScrollToBottom(){
        if(scrollPending) return;
        scrollPending = true;
        Core.app.post(() -> {
            scrollPending = false;
            scrollPane.layout();
            scrollPane.setScrollY(scrollPane.getMaxY());
        });
    }

    private static String truncate(String s, int max){
        if(s == null) return "";
        return s.length() > max ? s.substring(0, max - 2) + ".." : s;
    }

    private static String formatCount(long n){
        if(n >= 1000L) return String.format(Locale.ROOT, "%.1fk", n / 1000d);
        return Long.toString(n);
    }
}
