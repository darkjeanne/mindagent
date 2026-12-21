package mindagent.agent;

import java.util.Objects;

public final class OAuthAttempt{
    private final String integrationId;
    private final String attemptId;
    private final String url;
    private final String instructions;
    private final String mode;

    public OAuthAttempt(
        String integrationId,
        String attemptId,
        String url,
        String instructions,
        String mode
    ){
        this.integrationId = integrationId;
        this.attemptId = attemptId;
        this.url = url;
        this.instructions = instructions;
        this.mode = mode;
    }

    public String integrationId(){ return integrationId; }
    public String attemptId(){ return attemptId; }
    public String url(){ return url; }
    public String instructions(){ return instructions; }
    public String mode(){ return mode; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof OAuthAttempt other)) return false;
        return Objects.equals(integrationId, other.integrationId)
            && Objects.equals(attemptId, other.attemptId)
            && Objects.equals(url, other.url)
            && Objects.equals(instructions, other.instructions)
            && Objects.equals(mode, other.mode);
    }

    @Override
    public int hashCode(){
        return Objects.hash(integrationId, attemptId, url, instructions, mode);
    }

    @Override
    public String toString(){
        return "OAuthAttempt[integrationId=" + integrationId + ", attemptId=" + attemptId
            + ", url=" + url + ", instructions=" + instructions + ", mode=" + mode + "]";
    }
}
