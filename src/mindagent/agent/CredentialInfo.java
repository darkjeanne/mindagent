package mindagent.agent;

public record CredentialInfo(
    String id,
    String integrationId,
    String label,
    boolean active
){}
