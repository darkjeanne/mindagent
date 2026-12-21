package mindagent.bridge;

import mindustry.gen.Player;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Thread-safe bounded ring buffer capturing recent {@code PlayerChatEvent} messages.
 */
public class ChatHistoryBuffer{
    public static final int DEFAULT_CAPACITY = 100;

    public record ChatEntry(long timestampMs, String sender, String team, boolean admin, String message){}

    private final int capacity;
    private final Deque<ChatEntry> entries = new ArrayDeque<>();

    public ChatHistoryBuffer(){
        this(DEFAULT_CAPACITY);
    }

    public ChatHistoryBuffer(int capacity){
        this.capacity = Math.max(1, capacity);
    }

    public synchronized void record(Player player, String message){
        if(message == null) return;
        String sender = player == null ? "server" : player.plainName();
        String team = (player == null || player.team() == null) ? "unknown" : player.team().name;
        boolean admin = player != null && player.admin;
        recordRaw(sender, team, admin, message);
    }

    public synchronized void recordRaw(String sender, String team, boolean admin, String message){
        if(message == null) return;
        while(entries.size() >= capacity){
            entries.removeFirst();
        }
        entries.addLast(new ChatEntry(
            System.currentTimeMillis(),
            sender == null ? "unknown" : sender,
            team == null ? "unknown" : team,
            admin,
            message
        ));
    }

    /** Returns up to {@code limit} (clamped 1..capacity) most recent entries in chronological order. */
    public synchronized List<ChatEntry> snapshot(int limit){
        int clamped = Math.max(1, Math.min(capacity, limit));
        int size = entries.size();
        int skip = Math.max(0, size - clamped);
        List<ChatEntry> out = new ArrayList<>(Math.min(size, clamped));
        int idx = 0;
        for(ChatEntry entry : entries){
            if(idx++ >= skip){
                out.add(entry);
            }
        }
        return out;
    }

    public synchronized int size(){
        return entries.size();
    }

    public synchronized void clear(){
        entries.clear();
    }
}
