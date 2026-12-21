package mindagent.mcp;

import arc.util.serialization.Jval;
import mindagent.config.ToolPackId;

import java.util.Objects;

public final class ToolDefinition{
    private final String name;
    private final String description;
    private final ToolPackId pack;
    private final ToolTier tier;
    private final Jval inputSchema;

    public ToolDefinition(
        String name,
        String description,
        ToolPackId pack,
        ToolTier tier,
        Jval inputSchema
    ){
        this.name = name;
        this.description = description;
        this.pack = pack;
        this.tier = tier;
        this.inputSchema = inputSchema;
    }

    public String name(){ return name; }
    public String description(){ return description; }
    public ToolPackId pack(){ return pack; }
    public ToolTier tier(){ return tier; }
    public Jval inputSchema(){ return inputSchema; }

    public Jval toMcpSchema(){
        Jval obj = Jval.newObject();
        obj.put("name", name);
        obj.put("description", description);
        obj.put("inputSchema", inputSchema != null ? inputSchema : emptyObjectSchema());
        return obj;
    }

    public static Jval emptyObjectSchema(){
        Jval schema = Jval.newObject();
        schema.put("type", "object");
        schema.put("properties", Jval.newObject());
        schema.put("additionalProperties", false);
        return schema;
    }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof ToolDefinition other)) return false;
        return Objects.equals(name, other.name)
            && Objects.equals(description, other.description)
            && Objects.equals(pack, other.pack)
            && Objects.equals(tier, other.tier)
            && Objects.equals(inputSchema, other.inputSchema);
    }

    @Override
    public int hashCode(){
        return Objects.hash(name, description, pack, tier, inputSchema);
    }

    @Override
    public String toString(){
        return "ToolDefinition[name=" + name + ", description=" + description
            + ", pack=" + pack + ", tier=" + tier + ", inputSchema=" + inputSchema + "]";
    }
}
