package net.spiralio.infinicraft.core;

/** Generates a 16x16 packed RGBA texture, or null when unavailable (caller falls back). */
@FunctionalInterface
public interface TextureProvider {
    byte[] generateRgba(String caption, String colorWord, long seed);
}
