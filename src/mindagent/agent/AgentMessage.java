package mindagent.agent;

import java.util.Objects;

public final class AgentMessage{
    private final String id;
    private final Role role;
    private final String text;
    private final long timestampMs;

    public AgentMessage(
        String id,
        Role role,
        String text,
        long timestampMs
    ){
        this.id = id;
        this.role = role;
        this.text = text;
        this.timestampMs = timestampMs;
    }

    public String id(){ return id; }
    public Role role(){ return role; }
    public String text(){ return text; }
    public long timestampMs(){ return timestampMs; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof AgentMessage other)) return false;
        return timestampMs == other.timestampMs
            && Objects.equals(id, other.id)
            && Objects.equals(role, other.role)
            && Objects.equals(text, other.text);
    }

    @Override
    public int hashCode(){
        return Objects.hash(id, role, text, timestampMs);
    }

    @Override
    public String toString(){
        return "AgentMessage[id=" + id + ", role=" + role + ", text=" + text + ", timestampMs=" + timestampMs + "]";
    }

    public enum Role{
        USER,
        ASSISTANT,
        THINKING,
        TOOL,
        SYSTEM,
        ERROR
    }
}
