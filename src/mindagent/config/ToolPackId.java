package mindagent.config;

public enum ToolPackId{
    CORE_INSPECT("core-inspect", true),
    LOGIC_STUDIO("logic-studio", true),
    GAMEPLAY_ASSIST("gameplay-assist", true),
    SERVER_ADMIN("server-admin", true),
    MEMORY("memory", true);

    private final String id;
    private final boolean defaultEnabled;

    ToolPackId(String id, boolean defaultEnabled){
        this.id = id;
        this.defaultEnabled = defaultEnabled;
    }

    public String id(){
        return id;
    }

    public boolean defaultEnabled(){
        return defaultEnabled;
    }

    public static ToolPackId fromId(String raw){
        if(raw == null) return null;
        String normalized = raw.trim().toLowerCase();
        for(ToolPackId pack : values()){
            if(pack.id.equals(normalized) || pack.name().equalsIgnoreCase(normalized)){
                return pack;
            }
        }
        return null;
    }
}
