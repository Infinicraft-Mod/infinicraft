package net.spiralio.infinicraft.core;

/** Behavioral traits of a generated definition. Ranges enforced by DefinitionValidator. */
public record Traits(boolean throwable, double nutritionalValue, double attack, int lightLevel) {
    public static final Traits NONE = new Traits(false, 0.0, 0.0, 0);
}
