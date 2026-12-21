package mindagent.agent;

public record ModelInfo(
    String providerId,
    String id,
    String name,
    String status,
    boolean enabled,
    int contextLimit,
    int outputLimit
){
    public String fullId(){
        return (providerId == null || providerId.isEmpty()) ? id : (providerId + "/" + id);
    }
}
