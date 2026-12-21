package mindagent.mcp;

import arc.util.serialization.Jval;

import java.util.Objects;

public final class ToolResult{
    public static final int MAX_OUTPUT_CHARS = 24_000;

    private final boolean isError;
    private final String text;
    private final String errorCode;

    public ToolResult(boolean isError, String text, String errorCode){
        this.isError = isError;
        this.text = truncate(text == null ? "" : text);
        this.errorCode = errorCode;
    }

    public boolean isError(){ return isError; }
    public String text(){ return text; }
    public String errorCode(){ return errorCode; }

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

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof ToolResult other)) return false;
        return isError == other.isError
            && Objects.equals(text, other.text)
            && Objects.equals(errorCode, other.errorCode);
    }

    @Override
    public int hashCode(){
        return Objects.hash(isError, text, errorCode);
    }

    @Override
    public String toString(){
        return "ToolResult[isError=" + isError + ", text=" + text + ", errorCode=" + errorCode + "]";
    }
}
