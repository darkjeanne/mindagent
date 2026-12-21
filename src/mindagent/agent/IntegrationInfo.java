package mindagent.agent;

import java.util.List;

public record IntegrationInfo(
    String id,
    String name,
    boolean connected,
    int connectionCount,
    List<AuthMethodInfo> methods
){
    public record AuthMethodInfo(
        String id,
        String type,
        String label
    ){}
}
