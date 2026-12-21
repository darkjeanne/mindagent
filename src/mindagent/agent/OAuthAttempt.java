package mindagent.agent;

public record OAuthAttempt(
    String integrationId,
    String attemptId,
    String url,
    String instructions,
    String mode
){}
