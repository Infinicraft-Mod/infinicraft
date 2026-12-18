package net.spiralio.infinicraft.common.network;

/**
 * Client-only hook fired after definition sync updates the client cache.
 * Registered from loader client entrypoints; null on dedicated servers.
 */
public final class DefinitionSyncHooks {
    private static volatile Runnable changedHook;

    private DefinitionSyncHooks() {
    }

    public static void set(Runnable hook) {
        changedHook = hook;
    }

    public static void fire() {
        Runnable hook = changedHook;
        if (hook != null) {
            try {
                hook.run();
            } catch (RuntimeException e) {
                net.spiralio.infinicraft.Infinicraft.LOGGER.error("Definition sync hook failed", e);
            }
        }
    }
}
