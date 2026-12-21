package mindagent.mcp;

import arc.util.serialization.Jval;
import mindagent.config.ToolPackId;

public record ToolDefinition(
    String name,
    String description,
    ToolPackId pack,
    ToolTier tier,
    Jval inputSchema
){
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
}
