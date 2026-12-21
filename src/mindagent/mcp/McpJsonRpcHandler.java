package mindagent.mcp;

import arc.util.serialization.Jval;

public class McpJsonRpcHandler{
    public static final String PROTOCOL_VERSION = "2024-11-05";
    public static final String SERVER_NAME = "mindagent-mcp";
    public static final String SERVER_VERSION = "0.1.0";

    public record Response(int httpStatus, String body){}

    private final ToolRegistry registry;
    private final ToolContext context;

    public McpJsonRpcHandler(ToolRegistry registry, ToolContext context){
        this.registry = registry;
        this.context = context;
    }

    public Response handle(String rawBody){
        Jval req;
        try{
            if(rawBody == null || rawBody.isBlank()){
                return jsonRpcError(null, -32700, "Parse error: empty request body");
            }
            req = Jval.read(rawBody);
            if(req == null || !req.isObject()){
                return jsonRpcError(null, -32600, "Invalid Request: expected JSON object");
            }
        }catch(Exception e){
            return jsonRpcError(null, -32700, "Parse error: " + safeMessage(e));
        }

        boolean hasId = req.has("id") && !req.get("id").isNull();
        Jval id = hasId ? req.get("id") : null;
        String method = req.getString("method", "");
        Jval params = req.has("params") && req.get("params").isObject() ? req.get("params") : Jval.newObject();

        // Notifications (including notifications/initialized) do not expect a JSON-RPC body.
        if(!hasId || "notifications/initialized".equals(method)){
            return new Response(202, "");
        }

        return switch(method){
            case "initialize" -> handleInitialize(id);
            case "ping" -> jsonRpcResult(id, Jval.newObject());
            case "tools/list" -> jsonRpcResult(id, registry.buildToolsListJval());
            case "tools/call" -> handleToolsCall(id, params);
            default -> jsonRpcError(id, -32601, "Method not found: " + method);
        };
    }

    private Response handleInitialize(Jval id){
        Jval caps = Jval.newObject();
        caps.put("tools", Jval.newObject());

        Jval info = Jval.newObject();
        info.put("name", SERVER_NAME);
        info.put("version", SERVER_VERSION);

        Jval result = Jval.newObject();
        result.put("protocolVersion", PROTOCOL_VERSION);
        result.put("capabilities", caps);
        result.put("serverInfo", info);
        return jsonRpcResult(id, result);
    }

    private Response handleToolsCall(Jval id, Jval params){
        String name = params.getString("name", "");
        if(name == null || name.isBlank()){
            return jsonRpcError(id, -32602, "Invalid params: missing tool name");
        }

        McpTool tool = registry.findEnabled(name);
        if(tool == null){
            return jsonRpcError(id, -32602, "Unknown or disabled tool: " + name);
        }

        Jval args = (params.has("arguments") && params.get("arguments").isObject())
            ? params.get("arguments")
            : Jval.newObject();

        ToolResult toolResult;
        try{
            toolResult = tool.execute(args, context);
            if(toolResult == null){
                toolResult = ToolResult.error("EMPTY_RESULT", "Tool returned null");
            }
        }catch(Exception e){
            toolResult = ToolResult.error("TOOL_EXCEPTION", safeMessage(e));
        }

        Jval contentItem = Jval.newObject();
        contentItem.put("type", "text");
        contentItem.put("text", toolResult.text());

        Jval content = Jval.newArray();
        content.add(contentItem);

        Jval result = Jval.newObject();
        result.put("content", content);
        result.put("isError", toolResult.isError());
        return jsonRpcResult(id, result);
    }

    private static Response jsonRpcResult(Jval id, Jval result){
        Jval resp = Jval.newObject();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id == null ? Jval.NULL : id);
        resp.put("result", result == null ? Jval.newObject() : result);
        return new Response(200, resp.toString(Jval.Jformat.plain));
    }

    private static Response jsonRpcError(Jval id, int code, String message){
        Jval err = Jval.newObject();
        err.put("code", code);
        err.put("message", message == null ? "Unknown error" : message);

        Jval resp = Jval.newObject();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id == null ? Jval.NULL : id);
        resp.put("error", err);
        return new Response(200, resp.toString(Jval.Jformat.plain));
    }

    private static String safeMessage(Throwable t){
        String msg = t.getMessage();
        return (msg == null || msg.isBlank()) ? t.getClass().getSimpleName() : msg;
    }
}
