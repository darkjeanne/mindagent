package mindagent.config;

public enum PermissionProfile{
    SAFE_ASK,
    DEV_WORKSPACE,
    SANDBOX_AUTO;

    /**
     * Hard multiplayer safety invariant: SANDBOX_AUTO must always downgrade to SAFE_ASK
     * when connected as a remote multiplayer client.
     */
    public static PermissionProfile effective(PermissionProfile configured, boolean isRemoteMpClient){
        PermissionProfile base = configured == null ? SAFE_ASK : configured;
        if(base == SANDBOX_AUTO && isRemoteMpClient){
            return SAFE_ASK;
        }
        return base;
    }

    public static PermissionProfile fromName(String raw, PermissionProfile fallback){
        if(raw == null || raw.trim().isEmpty()) return fallback;
        String normalized = raw.trim().toUpperCase();
        for(PermissionProfile profile : values()){
            if(profile.name().equals(normalized)){
                return profile;
            }
        }
        return fallback;
    }
}
