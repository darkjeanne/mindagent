package mindagent.mcp;

import arc.util.serialization.Jval;

public record ToolResult(boolean isError, String text, String errorCode){
    public static final int MAX_OUTPUT_CHARS = 24_000;

    public ToolResult{
        text = truncate(text == null ? "" : text);
    }

    public static ToolResult ok(Jval json){
        String raw = json == null ? "{}" : json.toString(Jval.Jformat.plain);
        return new ToolResult(false, raw, null);
    }

    public static ToolResult okText(String text){
        return new ToolResult(false, text == null ? "" : text, null);
    }

    public static ToolResult error(String code, String message){
        Jval err = Jval.newObject();
        err.put("error", code == null ? "ERROR" : code);
        err.put("message", message == null ? "Unknown error" : message);
        return new ToolResult(true, err.toString(Jval.Jformat.plain), code);
    }

    private static String truncate(String raw){
        if(raw.length() <= MAX_OUTPUT_CHARS) return raw;
        int dropped = raw.length() - MAX_OUTPUT_CHARS;
        return raw.substring(0, MAX_OUTPUT_CHARS) + "\n...[truncated " + dropped + " chars]";
    }
}
