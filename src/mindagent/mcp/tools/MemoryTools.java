package mindagent.mcp.tools;

import arc.util.serialization.Jval;
import mindagent.config.ToolPackId;
import mindagent.mcp.McpTool;
import mindagent.mcp.ToolContext;
import mindagent.mcp.ToolDefinition;
import mindagent.mcp.ToolRegistry;
import mindagent.mcp.ToolResult;
import mindagent.mcp.ToolTier;
import mindustry.Vars;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.regex.Pattern;

/**
 * Registers the 4 {@code memory} MCP tools storing durable markdown notes
 * scoped to global, map, or server under MindAgent's memory directory.
 */
public final class MemoryTools{
    public static final int MAX_CONTENT_CHARS = 20_000;
    private static final Pattern SAFE_KEY = Pattern.compile("^[a-zA-Z0-9._-]{1,64}$");

    private MemoryTools(){}

    public static void registerAll(ToolRegistry registry){
        registry.register(new MemoryListTool());
        registry.register(new MemoryReadTool());
        registry.register(new MemoryWriteTool());
        registry.register(new MemoryDeleteTool());
    }

    private static File canonicalize(File f){
        try{
            return f.getCanonicalFile();
        }catch(IOException ignored){
            return f.getAbsoluteFile();
        }
    }

    private static File resolveRoot(ToolContext ctx){
        if(Vars.dataDirectory != null){
            return canonicalize(Vars.dataDirectory.child("mindagent/memories").file());
        }
        return canonicalize(new File(new File(ctx.config().workspaceDir(), ".mindagent"), "memories"));
    }

    private static File resolveMemoryFile(File root, String scope, String key) throws IllegalArgumentException{
        if(scope == null) throw new IllegalArgumentException("scope is required (global, map, or server).");
        String normScope = scope.trim().toLowerCase();
        File target;
        switch(normScope){
            case "global" -> target = new File(root, "global.md");
            case "map" -> {
                validateKey(key);
                target = new File(new File(root, "maps"), key + ".md");
            }
            case "server" -> {
                validateKey(key);
                target = new File(new File(root, "servers"), key + ".md");
            }
            default -> throw new IllegalArgumentException("Invalid scope '" + scope + "'. Must be global, map, or server.");
        }
        File normalized = canonicalize(target);
        String rootPath = root.getPath();
        String rootPrefix = rootPath.endsWith(File.separator) ? rootPath : rootPath + File.separator;
        String normPath = normalized.getPath();
        if(!normPath.equals(rootPath) && !normPath.startsWith(rootPrefix)){
            throw new IllegalArgumentException("Resolved memory path escapes storage root.");
        }
        return normalized;
    }

    private static String readUtf8File(File file) throws IOException{
        try(FileInputStream in = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream()){
            byte[] buf = new byte[8192];
            int n;
            while((n = in.read(buf)) != -1){
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void writeUtf8File(File file, String content, boolean append) throws IOException{
        try(FileOutputStream out = new FileOutputStream(file, append)){
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void validateKey(String key){
        if(key == null || !SAFE_KEY.matcher(key).matches() || key.contains("..")){
            throw new IllegalArgumentException("Invalid memory key. Must match ^[a-zA-Z0-9._-]{1,64}$ and not contain '..'.");
        }
    }

    private static void addStringProp(Jval props, String name, String desc){
        Jval p = Jval.newObject();
        p.put("type", "string");
        p.put("description", desc);
        props.put(name, p);
    }

    private static void addBoolProp(Jval props, String name, String desc){
        Jval p = Jval.newObject();
        p.put("type", "boolean");
        p.put("description", desc);
        props.put(name, p);
    }

    private static Jval schema(Jval props, String... required){
        Jval schema = Jval.newObject();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("additionalProperties", false);
        if(required.length > 0){
            Jval req = Jval.newArray();
            for(String r : required) req.add(r);
            schema.put("required", req);
        }
        return schema;
    }

    private static final class MemoryListTool implements McpTool{
        private final ToolDefinition def = new ToolDefinition(
            "memory_list",
            "Lists all global, map-scoped, and server-scoped persistent MindAgent memory files.",
            ToolPackId.MEMORY,
            ToolTier.TIER_0_READ,
            ToolDefinition.emptyObjectSchema()
        );

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            File root = resolveRoot(ctx);
            Jval entries = Jval.newArray();
            File global = new File(root, "global.md");
            if(global.isFile()){
                addEntry(entries, "global", "global", global);
            }
            listSubdir(entries, "map", new File(root, "maps"));
            listSubdir(entries, "server", new File(root, "servers"));

            Jval out = Jval.newObject();
            out.put("count", entries.asArray().size);
            out.put("entries", entries);
            return ToolResult.ok(out);
        }

        private static void listSubdir(Jval entries, String scope, File dir){
            if(!dir.isDirectory()) return;
            File[] files = dir.listFiles();
            if(files == null) return;
            Arrays.sort(files, Comparator.comparing(File::getName));
            for(File p : files){
                if(!p.isFile()) continue;
                String fileName = p.getName();
                if(!fileName.endsWith(".md")) continue;
                String key = fileName.substring(0, fileName.length() - 3);
                addEntry(entries, scope, key, p);
            }
        }

        private static void addEntry(Jval entries, String scope, String key, File file){
            Jval obj = Jval.newObject();
            obj.put("scope", scope);
            obj.put("key", key);
            obj.put("bytes", file.length());
            obj.put("lastModifiedMs", file.lastModified());
            entries.add(obj);
        }
    }

    private static final class MemoryReadTool implements McpTool{
        private final ToolDefinition def;

        MemoryReadTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "scope", "Memory scope: global, map, or server.");
            addStringProp(props, "key", "Memory key (required for map/server scope).");
            this.def = new ToolDefinition(
                "memory_read",
                "Reads a persistent MindAgent memory markdown file (capped at 20,000 chars).",
                ToolPackId.MEMORY,
                ToolTier.TIER_0_READ,
                schema(props, "scope")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            String scope = args.getString("scope", "");
            String key = args.getString("key", "");
            File file;
            try{
                file = resolveMemoryFile(resolveRoot(ctx), scope, key);
            }catch(IllegalArgumentException e){
                return ToolResult.error("INVALID_MEMORY_PATH", e.getMessage());
            }

            if(!file.isFile()){
                return ToolResult.error("NOT_FOUND", "Memory file not found for scope=" + scope + (key.isEmpty() ? "" : ", key=" + key));
            }

            try{
                String content = readUtf8File(file);
                boolean truncated = false;
                if(content.length() > MAX_CONTENT_CHARS){
                    content = content.substring(0, MAX_CONTENT_CHARS);
                    truncated = true;
                }
                Jval out = Jval.newObject();
                out.put("scope", scope.trim().toLowerCase());
                out.put("key", "global".equalsIgnoreCase(scope.trim()) ? "global" : key);
                out.put("content", content);
                out.put("truncated", truncated);
                return ToolResult.ok(out);
            }catch(IOException e){
                return ToolResult.error("MEMORY_IO_ERROR", e.getMessage());
            }
        }
    }

    private static final class MemoryWriteTool implements McpTool{
        private final ToolDefinition def;

        MemoryWriteTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "scope", "Memory scope: global, map, or server.");
            addStringProp(props, "key", "Memory key (required for map/server scope).");
            addStringProp(props, "content", "Markdown content to write (max 20,000 chars).");
            addBoolProp(props, "append", "Append to existing file instead of overwriting (default false).");
            this.def = new ToolDefinition(
                "memory_write",
                "Creates or updates a persistent MindAgent memory markdown file.",
                ToolPackId.MEMORY,
                ToolTier.TIER_1_REVERSIBLE_GAME,
                schema(props, "scope", "content")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            String scope = args.getString("scope", "");
            String key = args.getString("key", "");
            if(!args.has("content") || !args.get("content").isString()){
                return ToolResult.error("INVALID_ARGS", "Required string argument: content.");
            }
            String content = args.getString("content", "");
            boolean append = args.getBool("append", false);

            if(content.length() > MAX_CONTENT_CHARS){
                return ToolResult.error("CONTENT_TOO_LARGE", "Memory content exceeds " + MAX_CONTENT_CHARS + " chars.");
            }

            File file;
            try{
                file = resolveMemoryFile(resolveRoot(ctx), scope, key);
            }catch(IllegalArgumentException e){
                return ToolResult.error("INVALID_MEMORY_PATH", e.getMessage());
            }

            try{
                File parent = file.getParentFile();
                if(parent != null && !parent.isDirectory() && !parent.mkdirs()){
                    return ToolResult.error("MEMORY_IO_ERROR", "Failed to create directory: " + parent.getPath());
                }
                if(append && file.isFile()){
                    long existingSize = file.length();
                    String toAppend = content;
                    if(existingSize > 0 && !toAppend.startsWith("\n")){
                        toAppend = "\n" + toAppend;
                    }
                    if(existingSize + toAppend.getBytes(StandardCharsets.UTF_8).length > MAX_CONTENT_CHARS * 4L){
                        return ToolResult.error("CONTENT_TOO_LARGE", "Appending would exceed maximum memory file size.");
                    }
                    writeUtf8File(file, toAppend, true);
                }else{
                    writeUtf8File(file, content, false);
                }

                Jval out = Jval.newObject();
                out.put("written", true);
                out.put("scope", scope.trim().toLowerCase());
                out.put("key", "global".equalsIgnoreCase(scope.trim()) ? "global" : key);
                out.put("bytes", file.length());
                return ToolResult.ok(out);
            }catch(IOException e){
                return ToolResult.error("MEMORY_IO_ERROR", e.getMessage());
            }
        }
    }

    private static final class MemoryDeleteTool implements McpTool{
        private final ToolDefinition def;

        MemoryDeleteTool(){
            Jval props = Jval.newObject();
            addStringProp(props, "scope", "Memory scope: global, map, or server.");
            addStringProp(props, "key", "Memory key (required for map/server scope).");
            this.def = new ToolDefinition(
                "memory_delete",
                "Deletes a persistent MindAgent memory file if it exists.",
                ToolPackId.MEMORY,
                ToolTier.TIER_1_REVERSIBLE_GAME,
                schema(props, "scope")
            );
        }

        @Override
        public ToolDefinition definition(){ return def; }

        @Override
        public ToolResult execute(Jval args, ToolContext ctx){
            String scope = args.getString("scope", "");
            String key = args.getString("key", "");
            File file;
            try{
                file = resolveMemoryFile(resolveRoot(ctx), scope, key);
            }catch(IllegalArgumentException e){
                return ToolResult.error("INVALID_MEMORY_PATH", e.getMessage());
            }

            boolean deleted = file.exists() && file.delete();
            Jval out = Jval.newObject();
            out.put("deleted", deleted);
            out.put("scope", scope.trim().toLowerCase());
            out.put("key", "global".equalsIgnoreCase(scope.trim()) ? "global" : key);
            return ToolResult.ok(out);
        }
    }
}
