package mindagent.agent;

import java.util.Objects;

public final class CredentialInfo{
    private final String id;
    private final String integrationId;
    private final String label;
    private final boolean active;

    public CredentialInfo(
        String id,
        String integrationId,
        String label,
        boolean active
    ){
        this.id = id;
        this.integrationId = integrationId;
        this.label = label;
        this.active = active;
    }

    public String id(){ return id; }
    public String integrationId(){ return integrationId; }
    public String label(){ return label; }
    public boolean active(){ return active; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof CredentialInfo other)) return false;
        return active == other.active
            && Objects.equals(id, other.id)
            && Objects.equals(integrationId, other.integrationId)
            && Objects.equals(label, other.label);
    }

    @Override
    public int hashCode(){
        return Objects.hash(id, integrationId, label, active);
    }

    @Override
    public String toString(){
        return "CredentialInfo[id=" + id + ", integrationId=" + integrationId
            + ", label=" + label + ", active=" + active + "]";
    }
}
