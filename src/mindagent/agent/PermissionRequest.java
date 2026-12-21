package mindagent.agent;

import java.util.Objects;

public final class PermissionRequest{
    private final String id;
    private final String sessionId;
    private final String action;
    private final String resourcesSummary;
    private final String message;

    public PermissionRequest(
        String id,
        String sessionId,
        String action,
        String resourcesSummary,
        String message
    ){
        this.id = id;
        this.sessionId = sessionId;
        this.action = action;
        this.resourcesSummary = resourcesSummary;
        this.message = message;
    }

    public String id(){ return id; }
    public String sessionId(){ return sessionId; }
    public String action(){ return action; }
    public String resourcesSummary(){ return resourcesSummary; }
    public String message(){ return message; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof PermissionRequest other)) return false;
        return Objects.equals(id, other.id)
            && Objects.equals(sessionId, other.sessionId)
            && Objects.equals(action, other.action)
            && Objects.equals(resourcesSummary, other.resourcesSummary)
            && Objects.equals(message, other.message);
    }

    @Override
    public int hashCode(){
        return Objects.hash(id, sessionId, action, resourcesSummary, message);
    }

    @Override
    public String toString(){
        return "PermissionRequest[id=" + id + ", sessionId=" + sessionId
            + ", action=" + action + ", resourcesSummary=" + resourcesSummary
            + ", message=" + message + "]";
    }
}
