package mindagent.agent;

import java.util.Objects;

public final class ModelInfo{
    private final String providerId;
    private final String id;
    private final String name;
    private final String status;
    private final boolean enabled;
    private final int contextLimit;
    private final int outputLimit;

    public ModelInfo(
        String providerId,
        String id,
        String name,
        String status,
        boolean enabled,
        int contextLimit,
        int outputLimit
    ){
        this.providerId = providerId;
        this.id = id;
        this.name = name;
        this.status = status;
        this.enabled = enabled;
        this.contextLimit = contextLimit;
        this.outputLimit = outputLimit;
    }

    public String providerId(){ return providerId; }
    public String id(){ return id; }
    public String name(){ return name; }
    public String status(){ return status; }
    public boolean enabled(){ return enabled; }
    public int contextLimit(){ return contextLimit; }
    public int outputLimit(){ return outputLimit; }

    public String fullId(){
        return (providerId == null || providerId.isEmpty()) ? id : (providerId + "/" + id);
    }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof ModelInfo other)) return false;
        return enabled == other.enabled
            && contextLimit == other.contextLimit
            && outputLimit == other.outputLimit
            && Objects.equals(providerId, other.providerId)
            && Objects.equals(id, other.id)
            && Objects.equals(name, other.name)
            && Objects.equals(status, other.status);
    }

    @Override
    public int hashCode(){
        return Objects.hash(providerId, id, name, status, enabled, contextLimit, outputLimit);
    }

    @Override
    public String toString(){
        return "ModelInfo[providerId=" + providerId + ", id=" + id + ", name=" + name
            + ", status=" + status + ", enabled=" + enabled
            + ", contextLimit=" + contextLimit + ", outputLimit=" + outputLimit + "]";
    }
}
