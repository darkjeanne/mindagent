package mindagent.agent;

import java.util.Objects;

public final class AgentInfo{
    private final String id;
    private final String name;
    private final String description;
    private final String mode;
    private final boolean hidden;

    public AgentInfo(
        String id,
        String name,
        String description,
        String mode,
        boolean hidden
    ){
        this.id = id;
        this.name = name;
        this.description = description;
        this.mode = mode;
        this.hidden = hidden;
    }

    public String id(){ return id; }
    public String name(){ return name; }
    public String description(){ return description; }
    public String mode(){ return mode; }
    public boolean hidden(){ return hidden; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof AgentInfo other)) return false;
        return hidden == other.hidden
            && Objects.equals(id, other.id)
            && Objects.equals(name, other.name)
            && Objects.equals(description, other.description)
            && Objects.equals(mode, other.mode);
    }

    @Override
    public int hashCode(){
        return Objects.hash(id, name, description, mode, hidden);
    }

    @Override
    public String toString(){
        return "AgentInfo[id=" + id + ", name=" + name + ", description=" + description
            + ", mode=" + mode + ", hidden=" + hidden + "]";
    }
}
