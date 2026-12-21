package mindagent.agent;

import java.util.List;
import java.util.Objects;

public final class IntegrationInfo{
    private final String id;
    private final String name;
    private final boolean connected;
    private final int connectionCount;
    private final List<AuthMethodInfo> methods;

    public IntegrationInfo(
        String id,
        String name,
        boolean connected,
        int connectionCount,
        List<AuthMethodInfo> methods
    ){
        this.id = id;
        this.name = name;
        this.connected = connected;
        this.connectionCount = connectionCount;
        this.methods = methods;
    }

    public String id(){ return id; }
    public String name(){ return name; }
    public boolean connected(){ return connected; }
    public int connectionCount(){ return connectionCount; }
    public List<AuthMethodInfo> methods(){ return methods; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof IntegrationInfo other)) return false;
        return connected == other.connected
            && connectionCount == other.connectionCount
            && Objects.equals(id, other.id)
            && Objects.equals(name, other.name)
            && Objects.equals(methods, other.methods);
    }

    @Override
    public int hashCode(){
        return Objects.hash(id, name, connected, connectionCount, methods);
    }

    @Override
    public String toString(){
        return "IntegrationInfo[id=" + id + ", name=" + name
            + ", connected=" + connected + ", connectionCount=" + connectionCount
            + ", methods=" + methods + "]";
    }

    public static final class AuthMethodInfo{
        private final String id;
        private final String type;
        private final String label;

        public AuthMethodInfo(
            String id,
            String type,
            String label
        ){
            this.id = id;
            this.type = type;
            this.label = label;
        }

        public String id(){ return id; }
        public String type(){ return type; }
        public String label(){ return label; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof AuthMethodInfo other)) return false;
            return Objects.equals(id, other.id)
                && Objects.equals(type, other.type)
                && Objects.equals(label, other.label);
        }

        @Override
        public int hashCode(){
            return Objects.hash(id, type, label);
        }

        @Override
        public String toString(){
            return "AuthMethodInfo[id=" + id + ", type=" + type + ", label=" + label + "]";
        }
    }
}
