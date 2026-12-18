package net.spiralio.infinicraft.fabric.client;

import net.minecraft.client.renderer.special.SpecialModelRenderers;

import net.spiralio.infinicraft.client.render.DefinitionBlockSpecialRenderer;
import net.spiralio.infinicraft.client.render.DefinitionSpecialRenderer;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Fabric has no public API for registering special model renderer types, so the
 * late-bound id mapper is extended reflectively. (NeoForge uses
 * RegisterSpecialModelRendererEvent instead.) The mapper's codec resolves ids
 * at parse time, so adding entries after static initialization is supported.
 */
final class FabricSpecialModelRendererRegistrar {
    private FabricSpecialModelRendererRegistrar() {
    }

    static void register() {
        try {
            Field mapperField = SpecialModelRenderers.class.getDeclaredField("ID_MAPPER");
            mapperField.setAccessible(true);
            Object mapper = mapperField.get(null);
            Method put = mapper.getClass().getMethod("put", Object.class, Object.class);
            put.invoke(mapper, DefinitionSpecialRenderer.TYPE_ID, DefinitionSpecialRenderer.Unbaked.MAP_CODEC);
            put.invoke(mapper, DefinitionBlockSpecialRenderer.TYPE_ID, DefinitionBlockSpecialRenderer.Unbaked.MAP_CODEC);

        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to register Infinicraft special model renderers on Fabric", e);
        }
    }
}
