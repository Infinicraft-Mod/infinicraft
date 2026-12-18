package net.spiralio.infinicraft.core;

/** Opaque compiled-script handle produced by a ScriptEngine. */
public final class CompiledScript {
    private final String source;
    private final Object nativeHandle;

    public CompiledScript(String source, Object nativeHandle) {
        this.source = source;
        this.nativeHandle = nativeHandle;
    }

    public String source() {
        return source;
    }

    public Object nativeHandle() {
        return nativeHandle;
    }
}
