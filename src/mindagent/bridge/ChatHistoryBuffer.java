package mindagent.bridge;

import mindustry.gen.Player;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * Thread-safe bounded ring buffer capturing recent {@code PlayerChatEvent} messages.
 */
public class ChatHistoryBuffer{
    public static final int DEFAULT_CAPACITY = 100;

    public static final class ChatEntry{
        private final long timestampMs;
        private final String sender;
        private final String team;
        private final boolean admin;
        private final String message;

        public ChatEntry(long timestampMs, String sender, String team, boolean admin, String message){
            this.timestampMs = timestampMs;
            this.sender = sender;
            this.team = team;
            this.admin = admin;
            this.message = message;
        }

        public long timestampMs(){ return timestampMs; }
        public String sender(){ return sender; }
        public String team(){ return team; }
        public boolean admin(){ return admin; }
        public String message(){ return message; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof ChatEntry other)) return false;
            return timestampMs == other.timestampMs
                && admin == other.admin
                && Objects.equals(sender, other.sender)
                && Objects.equals(team, other.team)
                && Objects.equals(message, other.message);
        }

        @Override
        public int hashCode(){
            return Objects.hash(timestampMs, sender, team, admin, message);
        }

        @Override
        public String toString(){
            return "ChatEntry[timestampMs=" + timestampMs + ", sender=" + sender
                + ", team=" + team + ", admin=" + admin + ", message=" + message + "]";
        }
    }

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
