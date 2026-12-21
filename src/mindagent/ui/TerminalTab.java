package mindagent.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.CommandHandler;
import arc.util.Strings;
import mindagent.agent.AgentBackend;
import mindagent.agent.AgentEvent;
import mindagent.agent.AgentSession;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.AgentConfig;
import mindagent.server.ScopedLogCapture;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.server.ServerControl;
import mindustry.ui.Styles;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;

/**
 * Direct command terminal tab switching between OpenCode Shell, Mindustry JS (Rhino),
 * and local/dedicated ServerControl commands.
 */
public class TerminalTab extends Table{
    public enum Target{ SHELL, MINDUSTRY_JS, SERVER_CMD }

    private static final int MAX_LINES = 500;

    private final AgentBackend backend;
    private final AgentConfig config;
    private final MainThreadBridge bridge;

    private Target target = Target.MINDUSTRY_JS;
    private final Deque<String> outputLines = new ArrayDeque<>();
    private final Seq<String> history = new Seq<>();
    private int historyPos = 0;

    private final Label outputLabel;
    private final ScrollPane scrollPane;
    private final TextField inputField;
    private volatile String shellSessionId = null;
    private CompletableFuture<String> shellSessionFuture = null;

    public TerminalTab(AgentBackend backend, AgentConfig config, MainThreadBridge bridge){
        this.backend = backend;
        this.config = config;
        this.bridge = bridge;

        defaults().left();
        top();

        // Compact target selector bar
        table(bar -> {
            bar.background(Styles.black6).margin(4f).left();
            bar.button("Shell", Styles.flatTogglet, () -> target = Target.SHELL)
                .checked(b -> target == Target.SHELL).height(28f).padRight(4f).get().marginLeft(10f).marginRight(10f);
            bar.button("JS", Styles.flatTogglet, () -> target = Target.MINDUSTRY_JS)
                .checked(b -> target == Target.MINDUSTRY_JS).height(28f).padRight(4f).get().marginLeft(10f).marginRight(10f);
            bar.button("Server", Styles.flatTogglet, () -> target = Target.SERVER_CMD)
                .checked(b -> target == Target.SERVER_CMD).height(28f).padRight(8f).get().marginLeft(10f).marginRight(10f);
            bar.add().growX().minWidth(4f);
            var copyBtn = bar.button(Icon.copySmall, Styles.clearNonei, 16f, () -> {
                if(Core.app != null) Core.app.setClipboardText(Strings.stripColors(joinLines()));
            }).size(28f).padRight(2f).get();
            PickerDialogs.addTooltip(copyBtn, "Copy output");
            var clearBtn = bar.button(Icon.trashSmall, Styles.clearNonei, 16f, () -> {
                outputLines.clear();
                refreshOutput();
            }).size(28f).get();
            PickerDialogs.addTooltip(clearBtn, "Clear output");
        }).growX().row();

        // Monospace output pane
        this.outputLabel = new Label("", Styles.defaultLabel);
        outputLabel.setWrap(true);
        outputLabel.setAlignment(Align.topLeft);

        Table outWrapper = new Table(Styles.black5);
        outWrapper.top().left().margin(6f).add(outputLabel).growX().minWidth(0f).top().left();
        this.scrollPane = new ScrollPane(outWrapper, Styles.defaultPane);
        scrollPane.setScrollingDisabled(true, false);
        scrollPane.setFadeScrollBars(false);
        add(scrollPane).grow().row();

        // Command input bar with Up/Down history
        this.inputField = new TextField("", Styles.defaultField);
        inputField.setMessageText("Enter command...");
        inputField.addListener(new InputListener(){
            @Override
            public boolean keyDown(InputEvent event, KeyCode key){
                if(key == KeyCode.enter){
                    executeCurrent();
                    return true;
                }
                if(key == KeyCode.up && historyPos > 0){
                    historyPos--;
                    inputField.setText(history.get(historyPos));
                    inputField.setCursorPosition(inputField.getText().length());
                    return true;
                }
                if(key == KeyCode.down){
                    if(historyPos < history.size - 1){
                        historyPos++;
                        inputField.setText(history.get(historyPos));
                    }else{
                        historyPos = history.size;
                        inputField.setText("");
                    }
                    inputField.setCursorPosition(inputField.getText().length());
                    return true;
                }
                return false;
            }
        });

        table(row -> {
            row.background(Styles.black6).margin(6f).left();
            row.add("[accent]> []").padRight(4f);
            row.add(inputField).growX().minWidth(0f).height(32f).padRight(6f);
            var runBtn = row.button(Icon.playSmall, Styles.flati, 18f, this::executeCurrent).size(32f).get();
            PickerDialogs.addTooltip(runBtn, "Run command (Enter)");
        }).growX();

        appendLine("[gray]Terminal ready. Switch between Shell (OpenCode), Mindustry JS, and Server Cmd.");
    }

    public void handleEvent(AgentEvent event){
        if(event instanceof AgentEvent.StateChanged sc){
            if(sc.state() == AgentBackend.ConnectionState.DISCONNECTED
                || sc.state() == AgentBackend.ConnectionState.ERROR){
                synchronized(this){
                    shellSessionId = null;
                    shellSessionFuture = null;
                }
            }
        }else if(event instanceof AgentEvent.TextDelta td && shellSessionId != null && shellSessionId.equals(td.sessionId())){
            appendLine("[lightgray]" + CoordLinkParser.escapeMarkup(td.delta()));
        }else if(event instanceof AgentEvent.ToolCallUpdated tc && shellSessionId != null && shellSessionId.equals(tc.sessionId())){
            if("completed".equals(tc.status()) || "error".equals(tc.status())){
                String prefix = "error".equals(tc.status()) ? "[scarlet]" : "[lightgray]";
                appendLine(prefix + CoordLinkParser.escapeMarkup(tc.output()));
            }
        }else if(event instanceof AgentEvent.ErrorOccurred err && shellSessionId != null && shellSessionId.equals(err.sessionId())){
            appendLine("[scarlet]Shell error: " + CoordLinkParser.escapeMarkup(err.error()));
        }
    }

    private void executeCurrent(){
        String cmd = inputField.getText().trim();
        inputField.setText("");
        if(cmd.isEmpty()) return;

        if(history.isEmpty() || !history.peek().equals(cmd)){
            history.add(cmd);
        }
        historyPos = history.size;

        appendLine("[accent]> [" + target.name() + "] " + CoordLinkParser.escapeMarkup(cmd));

        switch(target){
            case SHELL -> runShell(cmd);
            case MINDUSTRY_JS -> runMindustryJs(cmd);
            case SERVER_CMD -> runServerCmd(cmd);
        }
    }

    private void runShell(String cmd){
        if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
            appendLine("[scarlet]OpenCode backend is not connected (" + backend.state() + ").");
            return;
        }
        CompletableFuture<String> sessionFut;
        synchronized(this){
            if(shellSessionId != null){
                sessionFut = CompletableFuture.completedFuture(shellSessionId);
            }else if(shellSessionFuture != null){
                sessionFut = shellSessionFuture;
            }else{
                sessionFut = backend.createSession(config.workspaceDir(), "MindAgent Terminal")
                    .thenApply(AgentSession::id)
                    .whenComplete((id, ex) -> {
                        synchronized(this){
                            if(ex == null && id != null){
                                shellSessionId = id;
                            }else{
                                shellSessionFuture = null;
                            }
                        }
                    });
                shellSessionFuture = sessionFut;
            }
        }
        sessionFut.thenAccept(sessionId ->
            backend.runShell(sessionId, cmd).exceptionally(ex -> {
                Core.app.post(() -> appendLine("[scarlet]Shell failed: " + CoordLinkParser.escapeMarkup(ex.getMessage())));
                return null;
            })
        ).exceptionally(ex -> {
            Core.app.post(() -> appendLine("[scarlet]Session error: " + CoordLinkParser.escapeMarkup(ex.getMessage())));
            return null;
        });
    }

    private void runMindustryJs(String cmd){
        try{
            String result = bridge.call(() -> {
                if(Vars.mods == null || Vars.mods.getScripts() == null){
                    return "[ERROR] Scripts engine unavailable.";
                }
                String out = Vars.mods.getScripts().runConsole(cmd);
                return out == null ? "null" : out;
            }, config.mainThreadTimeoutMs());
            appendLine("[lightgray]" + CoordLinkParser.escapeMarkup(result));
        }catch(Exception e){
            appendLine("[scarlet]JS error: " + CoordLinkParser.escapeMarkup(e.getMessage()));
        }
    }

    private void runServerCmd(String cmd){
        if(Vars.net != null && Vars.net.client()){
            appendLine("[scarlet]FORBIDDEN: Server commands are unavailable on a remote multiplayer client.");
            return;
        }
        if(ServerControl.instance == null){
            appendLine("[scarlet]ServerControl is not active (host a game or run a dedicated server first).");
            return;
        }
        try{
            String out = bridge.call(() -> {
                CommandHandler.CommandResponse[] resp = new CommandHandler.CommandResponse[1];
                ScopedLogCapture.CaptureResult cap = ScopedLogCapture.capture(() ->
                    resp[0] = ServerControl.instance.handler.handleMessage(cmd)
                );
                String prefix = resp[0] != null && resp[0].type != null ? "[" + resp[0].type.name() + "] " : "";
                return prefix + cap.output();
            }, config.mainThreadTimeoutMs());
            appendLine("[lightgray]" + CoordLinkParser.escapeMarkup(out));
        }catch(Exception e){
            appendLine("[scarlet]Server command error: " + CoordLinkParser.escapeMarkup(e.getMessage()));
        }
    }

    private void appendLine(String line){
        if(line == null) return;
        for(String part : line.split("\\R", -1)){
            while(outputLines.size() >= MAX_LINES){
                outputLines.removeFirst();
            }
            outputLines.addLast(part);
        }
        refreshOutput();
    }

    private void refreshOutput(){
        outputLabel.setText(joinLines());
        Core.app.post(() -> {
            scrollPane.layout();
            scrollPane.setScrollY(scrollPane.getMaxY());
        });
    }

    private String joinLines(){
        StringBuilder sb = new StringBuilder();
        for(String l : outputLines){
            if(sb.length() > 0) sb.append('\n');
            sb.append(l);
        }
        return sb.toString();
    }
}
