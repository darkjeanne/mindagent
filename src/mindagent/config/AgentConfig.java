package mindagent.config;

import arc.Core;
import arc.Settings;

import java.security.SecureRandom;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Persisted mod configuration backed by {@link Core#settings}, with an in-memory fallback
 * when {@link Core#settings} is unavailable (e.g. standalone unit tests).
 */
public class AgentConfig{
    private static final String PREFIX = "mindagent.";
    private static final String KEY_MCP_PORT = PREFIX + "mcpPort";
    private static final String KEY_OPENCODE_URL = PREFIX + "openCodeUrl";
    private static final String KEY_OPENCODE_USER = PREFIX + "openCodeUsername";
    private static final String KEY_OPENCODE_PASS = PREFIX + "openCodePassword";
    private static final String KEY_OPENCODE_EXEC = PREFIX + "openCodeExecutable";
    private static final String KEY_AUTO_SPAWN = PREFIX + "autoSpawnOpenCode";
    private static final String KEY_DEFAULT_MODEL_PROVIDER = PREFIX + "defaultModelProvider";
    private static final String KEY_DEFAULT_MODEL_ID = PREFIX + "defaultModelId";
    private static final String KEY_DEFAULT_AGENT_ID = PREFIX + "defaultAgentId";
    private static final String KEY_WORKSPACE_DIR = PREFIX + "workspaceDir";
    private static final String KEY_PERMISSION_PROFILE = PREFIX + "permissionProfile";
    private static final String KEY_MAIN_THREAD_TIMEOUT_MS = PREFIX + "mainThreadTimeoutMs";
    private static final String KEY_TOGGLE_KEY = PREFIX + "toggleKey";
    private static final String KEY_SHOW_EDGE_HANDLE = PREFIX + "showEdgeHandle";
    private static final String KEY_COMPACT_POS_X = PREFIX + "compactPosX";
    private static final String KEY_COMPACT_POS_Y = PREFIX + "compactPosY";
    private static final String KEY_EXPANDED_POS_X = PREFIX + "expandedPosX";
    private static final String KEY_EXPANDED_POS_Y = PREFIX + "expandedPosY";
    private static final String KEY_PACK_PREFIX = PREFIX + "pack.";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Map<String, Object> fallback = new ConcurrentHashMap<>();
    private final EnumMap<ToolPackId, Boolean> packOverrides = new EnumMap<>(ToolPackId.class);
    private volatile String sessionToken;

    public AgentConfig(){
        this.sessionToken = generateToken();
    }

    public int mcpPort(){
        return getInt(KEY_MCP_PORT, 0);
    }

    public void setMcpPort(int port){
        int clamped = Math.max(0, Math.min(65535, port));
        put(KEY_MCP_PORT, clamped);
    }

    public String openCodeUrl(){
        return getString(KEY_OPENCODE_URL, "http://127.0.0.1:4096");
    }

    public void setOpenCodeUrl(String url){
        put(KEY_OPENCODE_URL, url == null ? "http://127.0.0.1:4096" : url.trim());
    }

    public String openCodeUsername(){
        return getString(KEY_OPENCODE_USER, "opencode");
    }

    public void setOpenCodeUsername(String username){
        put(KEY_OPENCODE_USER, (username == null || username.trim().isEmpty()) ? "opencode" : username.trim());
    }

    public String openCodePassword(){
        return getString(KEY_OPENCODE_PASS, "");
    }

    public void setOpenCodePassword(String password){
        put(KEY_OPENCODE_PASS, password == null ? "" : password);
    }

    public String openCodeExecutable(){
        return getString(KEY_OPENCODE_EXEC, "opencode");
    }

    public void setOpenCodeExecutable(String executable){
        put(KEY_OPENCODE_EXEC, (executable == null || executable.trim().isEmpty()) ? "opencode" : executable.trim());
    }

    public boolean autoSpawnOpenCode(){
        return getBool(KEY_AUTO_SPAWN, true);
    }

    public void setAutoSpawnOpenCode(boolean autoSpawn){
        put(KEY_AUTO_SPAWN, autoSpawn);
    }

    public String defaultModelProvider(){
        return getString(KEY_DEFAULT_MODEL_PROVIDER, "");
    }

    public void setDefaultModelProvider(String provider){
        put(KEY_DEFAULT_MODEL_PROVIDER, provider == null ? "" : provider.trim());
    }

    public String defaultModelId(){
        return getString(KEY_DEFAULT_MODEL_ID, "");
    }

    public void setDefaultModelId(String id){
        put(KEY_DEFAULT_MODEL_ID, id == null ? "" : id.trim());
    }

    public String defaultModelFull(){
        String prov = defaultModelProvider();
        String id = defaultModelId();
        if(prov.isEmpty() || id.isEmpty()) return "";
        return prov + "/" + id;
    }

    public void setDefaultModelFull(String full){
        if(full == null || full.trim().isEmpty()){
            setDefaultModelProvider("");
            setDefaultModelId("");
            return;
        }
        String trimmed = full.trim();
        int slash = trimmed.indexOf('/');
        if(slash <= 0 || slash >= trimmed.length() - 1){
            throw new IllegalArgumentException("Model must be in 'provider/modelId' format.");
        }
        setDefaultModelProvider(trimmed.substring(0, slash));
        setDefaultModelId(trimmed.substring(slash + 1));
    }

    public String defaultAgentId(){
        return getString(KEY_DEFAULT_AGENT_ID, "");
    }

    public void setDefaultAgentId(String agentId){
        put(KEY_DEFAULT_AGENT_ID, agentId == null ? "" : agentId.trim());
    }

    public String workspaceDir(){
        String defaultDir = System.getProperty("user.dir", ".");
        return getString(KEY_WORKSPACE_DIR, defaultDir);
    }

    public void setWorkspaceDir(String dir){
        put(KEY_WORKSPACE_DIR, dir == null || dir.trim().isEmpty() ? System.getProperty("user.dir", ".") : dir.trim());
    }

    public PermissionProfile permissionProfile(){
        String raw = getString(KEY_PERMISSION_PROFILE, PermissionProfile.DEV_WORKSPACE.name());
        return PermissionProfile.fromName(raw, PermissionProfile.DEV_WORKSPACE);
    }

    public void setPermissionProfile(PermissionProfile profile){
        put(KEY_PERMISSION_PROFILE, (profile == null ? PermissionProfile.SAFE_ASK : profile).name());
    }

    public PermissionProfile effectivePermissionProfile(boolean isRemoteMpClient){
        return PermissionProfile.effective(permissionProfile(), isRemoteMpClient);
    }

    public long mainThreadTimeoutMs(){
        long raw = getLong(KEY_MAIN_THREAD_TIMEOUT_MS, 3000L);
        return Math.max(250L, Math.min(30000L, raw));
    }

    public void setMainThreadTimeoutMs(long timeoutMs){
        long clamped = Math.max(250L, Math.min(30000L, timeoutMs));
        put(KEY_MAIN_THREAD_TIMEOUT_MS, clamped);
    }

    public String toggleKeyName(){
        String raw = getString(KEY_TOGGLE_KEY, "f9");
        return (raw == null || raw.trim().isEmpty()) ? "f9" : raw.trim();
    }

    public void setToggleKeyName(String keyName){
        put(KEY_TOGGLE_KEY, (keyName == null || keyName.trim().isEmpty()) ? "f9" : keyName.trim());
    }

    public boolean showEdgeHandle(){
        return getBool(KEY_SHOW_EDGE_HANDLE, true);
    }

    public void setShowEdgeHandle(boolean show){
        put(KEY_SHOW_EDGE_HANDLE, show);
    }

    public float compactPosX(){
        return getFloat(KEY_COMPACT_POS_X, -1f);
    }

    public float compactPosY(){
        return getFloat(KEY_COMPACT_POS_Y, -1f);
    }

    public void setCompactPos(float x, float y){
        put(KEY_COMPACT_POS_X, x);
        put(KEY_COMPACT_POS_Y, y);
    }

    public float expandedPosX(){
        return getFloat(KEY_EXPANDED_POS_X, -1f);
    }

    public float expandedPosY(){
        return getFloat(KEY_EXPANDED_POS_Y, -1f);
    }

    public void setExpandedPos(float x, float y){
        put(KEY_EXPANDED_POS_X, x);
        put(KEY_EXPANDED_POS_Y, y);
    }

    public void resetPanelPositions(){
        put(KEY_COMPACT_POS_X, -1f);
        put(KEY_COMPACT_POS_Y, -1f);
        put(KEY_EXPANDED_POS_X, -1f);
        put(KEY_EXPANDED_POS_Y, -1f);
    }

    public synchronized boolean isPackEnabled(ToolPackId pack){
        if(pack == null) return false;
        Boolean cached = packOverrides.get(pack);
        if(cached != null) return cached;
        return getBool(KEY_PACK_PREFIX + pack.id(), pack.defaultEnabled());
    }

    public synchronized void setPackEnabled(ToolPackId pack, boolean enabled){
        if(pack == null) return;
        packOverrides.put(pack, enabled);
        put(KEY_PACK_PREFIX + pack.id(), enabled);
    }

    public String sessionToken(){
        return sessionToken;
    }

    public String regenerateSessionToken(){
        String next = generateToken();
        this.sessionToken = next;
        return next;
    }

    private static String generateToken(){
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for(byte b : bytes){
            sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private Settings settings(){
        return Core.settings;
    }

    private void put(String key, Object value){
        Settings s = settings();
        if(s != null){
            s.put(key, value);
        }else{
            fallback.put(key, value);
        }
    }

    private int getInt(String key, int def){
        Settings s = settings();
        if(s != null){
            return s.getInt(key, def);
        }
        Object v = fallback.get(key);
        return v instanceof Number n ? n.intValue() : def;
    }

    private long getLong(String key, long def){
        Settings s = settings();
        if(s != null){
            return s.getLong(key, def);
        }
        Object v = fallback.get(key);
        return v instanceof Number n ? n.longValue() : def;
    }

    private float getFloat(String key, float def){
        Settings s = settings();
        if(s != null){
            return s.getFloat(key, def);
        }
        Object v = fallback.get(key);
        return v instanceof Number n ? n.floatValue() : def;
    }

    private boolean getBool(String key, boolean def){
        Settings s = settings();
        if(s != null){
            return s.getBool(key, def);
        }
        Object v = fallback.get(key);
        return v instanceof Boolean b ? b : def;
    }

    private String getString(String key, String def){
        Settings s = settings();
        if(s != null){
            return s.getString(key, def);
        }
        Object v = fallback.get(key);
        return v instanceof String str ? str : def;
    }
}
