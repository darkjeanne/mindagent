package mindagent.agent;

import java.util.Objects;

public final class CommandInfo{
    private final String name;
    private final String description;

    public CommandInfo(String name, String description){
        this.name = name;
        this.description = description;
    }

    public String name(){ return name; }
    public String description(){ return description; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof CommandInfo other)) return false;
        return Objects.equals(name, other.name) && Objects.equals(description, other.description);
    }

    @Override
    public int hashCode(){
        return Objects.hash(name, description);
    }

    @Override
    public String toString(){
        return "CommandInfo[name=" + name + ", description=" + description + "]";
    }
}
