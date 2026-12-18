package net.spiralio.infinicraft.client.texture;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.client.ClientDefinitions;
import net.spiralio.infinicraft.common.texture.ProceduralTextures;
import net.spiralio.infinicraft.core.GeneratedDefinition;
import net.spiralio.infinicraft.core.Kind;
import net.spiralio.infinicraft.core.RgbaImage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Standalone TextureManager textures for generated item sprites and BER block
 * rendering, keyed by definition id. Textures are DynamicTexture (not
 * ReloadableTexture). Live textures are updated in place; after a resource
 * reload a new generation id is registered so no cached render type can keep
 * pointing at an old GPU texture.
 */
public final class DefTextureManager {
    public static final Identifier WHITE_ID =
            Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "deftex/white");
    private static final String LEGACY_PACK_ID = "file/infinicraft-generated";

    private static final Map<String, DynamicTexture> TEXTURES = new ConcurrentHashMap<>();
    private static final Map<String, Identifier> IDS = new ConcurrentHashMap<>();
    private static final Map<String, Integer> GENERATIONS = new ConcurrentHashMap<>();
    private static final Set<String> ACTIVE = ConcurrentHashMap.newKeySet();
    private static volatile DynamicTexture whiteTexture;
    private static volatile boolean reloadPending;
    private static volatile boolean legacyPackCleaned;

    private DefTextureManager() {
    }

    /** Texture id for a definition, or the white fallback when not registered yet. */
    public static Identifier textureIdFor(String definitionId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && whiteTexture == null && mc.isSameThread()) {
            ensureWhite(mc);
        }
        if (definitionId == null || !ACTIVE.contains(definitionId) || !TEXTURES.containsKey(definitionId)) {
            return WHITE_ID;
        }
        return IDS.getOrDefault(definitionId, WHITE_ID);
    }

    /** Called by the client reload listener before refreshAll. */
    public static void markReloaded() {
        reloadPending = true;
    }

    private static Identifier defId(String definitionId) {
        return Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "deftex/" + definitionId);
    }

    /** Called from the client sync hook; safe from any thread. */
    public static void refreshAll() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        mc.execute(() -> refresh(mc));
    }

    private static void refresh(Minecraft mc) {
        ensureWhite(mc);
        cleanupLegacyPack(mc);
        boolean reloaded = reloadPending;
        reloadPending = false;
        Set<String> active = new HashSet<>();
        for (GeneratedDefinition def : ClientDefinitions.all()) {
            if (RgbaImage.isValid(def.textureRgba())) {
                active.add(def.id());
                byte[] texture = def.kind() == Kind.BLOCK ? RgbaImage.opaqueForBlock(def.textureRgba()) : def.textureRgba();
                if (reloaded) {
                    registerFresh(mc, def.id(), texture);
                } else {
                    register(mc, def.id(), texture);
                }
            }
        }
        ACTIVE.clear();
        ACTIVE.addAll(active);
        Infinicraft.LOGGER.info("Definition textures refreshed: {} definitions, {} active",
                ClientDefinitions.all().size(), active.size());
    }

    private static void ensureWhite(Minecraft mc) {
        byte[] rgba = ProceduralTextures.generate("white", 0L);
        DynamicTexture existing = whiteTexture;
        if (existing != null && isLive(mc, WHITE_ID, existing)) {
            fill(existing, rgba);
            return;
        }
        DynamicTexture texture = create(mc, WHITE_ID, rgba);
        if (texture != null) {
            whiteTexture = texture;
            mc.getTextureManager().register(WHITE_ID, texture);
        }
    }

    private static void register(Minecraft mc, String key, byte[] rgba) {
        Identifier id = IDS.getOrDefault(key, defId(key));
        DynamicTexture existing = TEXTURES.get(key);
        if (existing != null && isLive(mc, id, existing)) {
            // Update in place: the GPU texture handle (and any cached render
            // material referencing it) stays valid.
            fill(existing, rgba);
            return;
        }
        registerFresh(mc, key, rgba);
    }

    private static void registerFresh(Minecraft mc, String key, byte[] rgba) {
        int generation = GENERATIONS.getOrDefault(key, -1) + 1;
        GENERATIONS.put(key, generation);
        Identifier id = generation == 0 ? defId(key)
                : Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "deftex/" + key + "_g" + generation);
        DynamicTexture texture = create(mc, id, rgba);
        if (texture == null) return;
        TEXTURES.put(key, texture);
        IDS.put(key, id);
        mc.getTextureManager().register(id, texture);
        Infinicraft.LOGGER.info("Registered definition texture {} generation {}", id, generation);
    }

    private static boolean isLive(Minecraft mc, Identifier id, DynamicTexture texture) {
        try {
            return texture.getTexture() != null && mc.getTextureManager().getTexture(id) == texture;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    private static void fill(DynamicTexture texture, byte[] rgba) {
        NativeImage image;
        try {
            image = texture.getPixels();
        } catch (IllegalStateException e) {
            return;
        }
        if (image == null) return;
        write(image, rgba);
        texture.upload();
    }

    private static DynamicTexture create(Minecraft mc, Identifier id, byte[] rgba) {
        try {
            NativeImage image = new NativeImage(16, 16, false);
            write(image, rgba);
            return new DynamicTexture(() -> "infinicraft-def", image); // uploads in constructor
        } catch (Exception e) {
            Infinicraft.LOGGER.error("Failed to create definition texture {}", id, e);
            return null;
        }
    }

    private static void write(NativeImage image, byte[] rgba) {
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int o = (y * 16 + x) * 4;
                int r = rgba[o] & 0xFF;
                int g = rgba[o + 1] & 0xFF;
                int b = rgba[o + 2] & 0xFF;
                int a = rgba[o + 3] & 0xFF;
                image.setPixelABGR(x, y, (a << 24) | (b << 16) | (g << 8) | r);
            }
        }
    }

    private static void cleanupLegacyPack(Minecraft mc) {
        if (legacyPackCleaned) return;
        legacyPackCleaned = true;
        if (mc.options.resourcePacks.remove(LEGACY_PACK_ID)) {
            mc.options.save();
        }
        Path dir = mc.gameDirectory.toPath().resolve("resourcepacks").resolve("infinicraft-generated");
        if (Files.notExists(dir)) return;
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException e) {
            Infinicraft.LOGGER.warn("Failed to remove legacy generated resource pack: {}", e.toString());
        }
    }
}
