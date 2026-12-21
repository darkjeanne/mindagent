package mindagent.mcp;

import arc.util.serialization.Jval;
import mindagent.config.AgentConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ToolRegistry{
    private final AgentConfig config;
    private final Map<String, McpTool> tools = new LinkedHashMap<>();

    public ToolRegistry(AgentConfig config){
        this.config = config;
    }

    public synchronized void register(McpTool tool){
        if(tool == null || tool.definition() == null) return;
        tools.put(tool.definition().name(), tool);
    }

    public synchronized McpTool findEnabled(String name){
        if(name == null) return null;
        McpTool tool = tools.get(name);
        if(tool == null) return null;
        return config.isPackEnabled(tool.definition().pack()) ? tool : null;
    }

    public synchronized List<McpTool> listEnabled(){
        List<McpTool> out = new ArrayList<>();
        for(McpTool tool : tools.values()){
            if(config.isPackEnabled(tool.definition().pack())){
                out.add(tool);
            }
        }
        return out;
    }

    public synchronized int sizeEnabled(){
        int count = 0;
        for(McpTool tool : tools.values()){
            if(config.isPackEnabled(tool.definition().pack())){
                count++;
            }
        }
        return count;
    }

    public synchronized Jval buildToolsListJval(){
        Jval arr = Jval.newArray();
        for(McpTool tool : tools.values()){
            if(config.isPackEnabled(tool.definition().pack())){
                arr.add(tool.definition().toMcpSchema());
            }
        }
        Jval result = Jval.newObject();
        result.put("tools", arr);
        return result;
    }
}
