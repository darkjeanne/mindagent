package mindagent.server;

import arc.util.CommandHandler;
import mindagent.agent.AgentBackend;
import mindagent.agent.AgentEvent;
import mindagent.bridge.GameContextProvider;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.AgentConfig;
import mindustry.Vars;
import mindustry.gen.Player;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registers the optional admin-only {@code /ai <prompt...>} client chat command.
 * Non-admin players are strictly rejected before touching {@link AgentBackend}.
 */
public class ClientAdminCommands{
    private static final int MAX_CHUNK_LEN = Math.max(80, Vars.maxTextLength - 16);

    private final AgentBackend backend;
    private final AgentConfig config;
    private final GameContextProvider contextProvider;
    private final MainThreadBridge bridge;

    private final Map<String, Player> sessionPlayers = new ConcurrentHashMap<>();
    private final Map<String, String> playerSessions = new ConcurrentHashMap<>();
    private final Map<String, StringBuilder> sessionBuffers = new ConcurrentHashMap<>();

    public ClientAdminCommands(AgentBackend backend, AgentConfig config, GameContextProvider contextProvider){
        this(backend, config, contextProvider, null);
    }

    public ClientAdminCommands(AgentBackend backend, AgentConfig config, GameContextProvider contextProvider, MainThreadBridge bridge){
        this.backend = backend;
        this.config = config;
        this.contextProvider = contextProvider;
        this.bridge = bridge;
        this.backend.addListener(this::onEvent);
    }

    public void register(CommandHandler handler){
        handler.<Player>register("ai", "<prompt...>", "Admin-only MindAgent assistant command.", (args, player) -> {
            if(player == null || !player.admin){
                if(player != null){
                    player.sendMessage("[scarlet]Admin privileges required to use /ai.");
                }
                return;
            }
            if(args.length == 0 || args[0].trim().isEmpty()){
                player.sendMessage("[yellow]Usage: /ai <prompt...>");
                return;
            }
            if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
                player.sendMessage("[scarlet]MindAgent backend is not connected (" + backend.state() + ").");
                return;
            }

            String prompt = args[0].trim();
            String uuid = player.uuid() != null ? player.uuid() : player.plainName();
            String existingSession = playerSessions.get(uuid);
            String header = contextProvider.buildCompactHeader();

            if(existingSession != null){
                sessionPlayers.put(existingSession, player);
                send(existingSession, prompt, header, player);
            }else{
                backend.createSession(config.workspaceDir(), "Admin " + player.plainName())
                    .thenAccept(session -> {
                        playerSessions.put(uuid, session.id());
                        sessionPlayers.put(session.id(), player);
                        send(session.id(), prompt, header, player);
                    })
                    .exceptionally(ex -> {
                        postToPlayer(player, () -> player.sendMessage("[scarlet]MindAgent session error: " + ex.getMessage()));
                        return null;
                    });
            }
        });
    }

    private void send(String sessionId, String prompt, String header, Player player){
        sessionBuffers.put(sessionId, new StringBuilder());
        backend.sendPrompt(sessionId, prompt, header)
            .exceptionally(ex -> {
                postToPlayer(player, () -> player.sendMessage("[scarlet]MindAgent error: " + ex.getMessage()));
                return null;
            });
    }

    private void onEvent(AgentEvent event){
        if(event instanceof AgentEvent.TextDelta td){
            StringBuilder buf = sessionBuffers.get(td.sessionId());
            if(buf != null){
                synchronized(buf){
                    buf.append(td.delta());
                }
            }
        }else if(event instanceof AgentEvent.TurnFinished tf){
            Player player = sessionPlayers.get(tf.sessionId());
            StringBuilder buf = sessionBuffers.remove(tf.sessionId());
            if(player == null || buf == null) return;
            String text;
            synchronized(buf){
                text = buf.toString().trim();
            }
            if(tf.aborted()){
                postToPlayer(player, () -> player.sendMessage("[gray][MindAgent] Turn aborted."));
            }else if(!text.isEmpty()){
                postToPlayer(player, () -> sendChunked(player, text));
            }
        }else if(event instanceof AgentEvent.ErrorOccurred err){
            Player player = sessionPlayers.get(err.sessionId());
            sessionBuffers.remove(err.sessionId());
            if(player != null){
                postToPlayer(player, () -> player.sendMessage("[scarlet][MindAgent] " + err.error()));
            }
        }
    }

    private void postToPlayer(Player player, Runnable action){
        if(player == null || action == null) return;
        Runnable guarded = () -> {
            if(Vars.net != null && Vars.net.active() && !player.isAdded()){
                return;
            }
            action.run();
        };
        if(bridge != null){
            bridge.post(guarded);
        }else{
            guarded.run();
        }
    }

    private static void sendChunked(Player player, String text){
        String normalized = text.replace('\r', ' ').replace('\n', ' ');
        int idx = 0;
        int sent = 0;
        while(idx < normalized.length() && sent < 6){
            int end = Math.min(normalized.length(), idx + MAX_CHUNK_LEN);
            player.sendMessage("[accent][AI][] " + normalized.substring(idx, end));
            idx = end;
            sent++;
        }
        if(idx < normalized.length()){
            player.sendMessage("[gray][AI] ...(response truncated in chat; view server log/panel for full text)");
        }
    }
}
