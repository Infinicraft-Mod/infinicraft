package net.spiralio.infinicraft.client;

/** Server policy values as received on join; drives config-screen read-only state on clients. */
public final class ClientPolicy {
    private static volatile boolean allowScripts = true;
    private static volatile boolean allowBlocks = true;
    private static volatile boolean generationEnabled = true;
    private static volatile int perPlayerCooldownSeconds = 10;
    private static volatile boolean synchronizedFromServer = false;

    private ClientPolicy() {
    }

    public static void set(boolean allowScriptsValue, boolean allowBlocksValue,
                           int cooldownSeconds, boolean generationEnabledValue) {
        allowScripts = allowScriptsValue;
        allowBlocks = allowBlocksValue;
        perPlayerCooldownSeconds = cooldownSeconds;
        generationEnabled = generationEnabledValue;
        synchronizedFromServer = true;
    }

    public static boolean allowScripts() { return allowScripts; }
    public static boolean allowBlocks() { return allowBlocks; }
    public static boolean generationEnabled() { return generationEnabled; }
    public static int perPlayerCooldownSeconds() { return perPlayerCooldownSeconds; }
    public static boolean synchronizedFromServer() { return synchronizedFromServer; }
}
