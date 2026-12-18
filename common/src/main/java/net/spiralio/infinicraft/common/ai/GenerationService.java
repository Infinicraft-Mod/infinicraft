package net.spiralio.infinicraft.common.ai;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.minecraft.server.level.ServerLevel;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.common.network.DefinitionPayloads;
import net.spiralio.infinicraft.common.storage.InfinicraftSavedData;
import net.spiralio.infinicraft.common.texture.ProceduralTextures;
import net.spiralio.infinicraft.core.*;

import java.io.StringReader;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Single-flight generation pipeline on one worker thread. Callbacks always run
 * on the server thread. Successful definitions are stored and broadcast before
 * callbacks fire. One validation retry with the named failure fed back.
 */
public final class GenerationService {
    private static final GenerationService INSTANCE = new GenerationService();

    public static GenerationService get() {
        return INSTANCE;
    }

    private record ParsedItem(String item, String description, Kind kind, String color,
                              boolean throwable, double nutritionalValue, double attack) {
    }

    private static final class Pending {
        final List<Consumer<GeneratedDefinition>> successes = new ArrayList<>();
        final List<Consumer<String>> failures = new ArrayList<>();
    }

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(16),
            runnable -> {
                Thread t = new Thread(runnable, "infinicraft-generation");
                t.setDaemon(true);
                return t;
            });

    private final Map<String, Pending> inFlight = new HashMap<>();
    private final ManagedLlamaProvider managed = new ManagedLlamaProvider();
    private final RemoteProvider remote = new RemoteProvider();
    private volatile InferenceProvider provider = new FakeProvider();
    private volatile boolean allowScripts = true;
    private volatile boolean allowBlocks = true;
    public void setAllowScripts(boolean v) { this.allowScripts = v; }
    public void setAllowBlocks(boolean v) { this.allowBlocks = v; }
    private volatile int perPlayerCooldownSeconds = 0;
    private final java.util.Map lastGenerationByPlayer = new java.util.concurrent.ConcurrentHashMap();
    public void setPerPlayerCooldownSeconds(int seconds) { this.perPlayerCooldownSeconds = Math.max(0, seconds); }
    private volatile TextureProvider textureProvider =
            (caption, colorWord, seed) -> ProceduralTextures.generate(colorWord, seed);

    private GenerationService() {
    }

    public void setProvider(InferenceProvider provider) {
        this.provider = provider;
    }

    public InferenceProvider provider() {
        return provider;
    }

    public ManagedLlamaProvider managedProvider() {
        return managed;
    }

    public RemoteProvider remoteProvider() {
        return remote;
    }

    public void setTextureProvider(TextureProvider textureProvider) {
        this.textureProvider = textureProvider;
    }

    private volatile TextureProvider blockTextureProvider;

    /** Optional block-only texture provider (dev/testing); items keep textureProvider. */
    public void setBlockTextureProvider(TextureProvider provider) {
        this.blockTextureProvider = provider;
    }

    public int inFlightCount() {
        synchronized (inFlight) {
            return inFlight.size();
        }
    }

    public void generate(ServerLevel level, RecipeKey key, String nameA, String nameB, UUID playerId,
                         Consumer<GeneratedDefinition> onSuccess, Consumer<String> onFailure) {
        if (playerId != null && perPlayerCooldownSeconds > 0) {
            long now = System.currentTimeMillis();
            Long last = (Long) lastGenerationByPlayer.get(playerId);
            long remaining = last == null ? -1 : perPlayerCooldownSeconds * 1000L - (now - last.longValue());
            if (last != null && remaining > 0) {
                String msg = "cooldown: wait " + ((remaining + 999) / 1000) + "s";
                level.getServer().execute(() -> onFailure.accept(msg));
                return;
            }
            lastGenerationByPlayer.put(playerId, now);
        }
        Pending pending;
        synchronized (inFlight) {
            pending = inFlight.get(key.key());
            if (pending != null) {
                pending.successes.add(onSuccess);
                pending.failures.add(onFailure);
                return;
            }
            pending = new Pending();
            pending.successes.add(onSuccess);
            pending.failures.add(onFailure);
            inFlight.put(key.key(), pending);
        }
        final Pending task = pending;
        try {
            executor.submit(() -> runGeneration(level, key, nameA, nameB, task));
        } catch (RuntimeException rejected) {
            fail(level, key, task, "generation queue full");
        }
    }

    private void runGeneration(ServerLevel level, RecipeKey key, String nameA, String nameB, Pending pending) {
        GeneratedDefinition built;
        try {
            built = generateDefinition(key, nameA, nameB);
        } catch (Throwable e) {
            Infinicraft.LOGGER.warn("Generation failed for " + key, e);
            fail(level, key, pending, e.getMessage() == null ? e.toString() : e.getMessage());
            return;
        }
        level.getServer().execute(() -> {
            Infinicraft.LOGGER.debug("generation dispatch: storing {}", built.id());
            GeneratedDefinition stored = InfinicraftSavedData.get(level).put(built);
            DefinitionPayloads.broadcast(level.getServer(), stored);
            List<Consumer<GeneratedDefinition>> callbacks;
            synchronized (inFlight) {
                inFlight.remove(key.key());
                callbacks = List.copyOf(pending.successes);
            }
            for (Consumer<GeneratedDefinition> cb : callbacks) cb.accept(stored);
        });
    }

    private void fail(ServerLevel level, RecipeKey key, Pending pending, String error) {
        level.getServer().execute(() -> {
            List<Consumer<String>> callbacks;
            synchronized (inFlight) {
                inFlight.remove(key.key());
                callbacks = List.copyOf(pending.failures);
            }
            for (Consumer<String> cb : callbacks) cb.accept(error);
        });
    }

    private GeneratedDefinition generateDefinition(RecipeKey key, String nameA, String nameB) {
        String system = GenerationPrompts.SYSTEM_PROMPT + "\n\nJSON SCHEMA:\n" + ItemGenSchema.JSON;
        String baseUser = "Ingredient 1: " + nameA + "\nIngredient 2: " + nameB;
        Exception lastError = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            String user = attempt == 1 ? baseUser
                    : baseUser + "\nPrevious response failed validation: " + lastError.getMessage()
                    + ". Output ONLY the corrected JSON object.";
            CompletionRequest request = new CompletionRequest(system, user, ItemGenSchema.JSON,
                    attempt == 1 ? 0.8 : 0.4, 220, 42L);
            try {
                CompletionResult result = provider.complete(request);
                if (result.error() != null) {
                    throw new IllegalStateException("provider error: " + result.error());
                }
                Infinicraft.LOGGER.debug("generation stage: item parsed");
                ParsedItem parsed = parseItemJson(result.text());
                byte[] texture = null;
                try {
                    // Texture models are item-sprite generators; for blocks steer the
                    // caption toward a full-frame block face (alpha is also flattened
                    // for BLOCK definitions when the texture is registered).
                    String caption = parsed.kind() == Kind.BLOCK
                            ? "block texture " + parsed.description()
                            : parsed.description();
                    TextureProvider blockProvider = parsed.kind() == Kind.BLOCK ? blockTextureProvider : null;
                    texture = (blockProvider != null ? blockProvider : textureProvider)
                            .generateRgba(caption, parsed.color(), (long) key.key().hashCode());
                } catch (RuntimeException e) {
                    Infinicraft.LOGGER.warn("Texture provider failed, using procedural: {}", e.toString());
                }
                if (!RgbaImage.isValid(texture)) {
                    texture = ProceduralTextures.generate(parsed.color(), (long) key.key().hashCode());
                }
                GeneratedDefinition def = new GeneratedDefinition(
                        GeneratedDefinition.idFor(parsed.item(), key),
                        parsed.kind(),
                        parsed.item(),
                        parsed.description(),
                        List.of(nameA, nameB),
                        texture,
                        parsed.color(),
                        new Traits(parsed.throwable(), parsed.nutritionalValue(), parsed.attack(), 0),
                        null, null,
                        new Provenance(provider.id(), result.modelId(), "v1", System.currentTimeMillis()),
                        1);
                if (!allowBlocks && def.kind() == Kind.BLOCK) {
                    Infinicraft.LOGGER.debug("allowBlocks=false: downgrading {} to item", def.id());
                    def = def.withKind(Kind.ITEM);
                }
                Infinicraft.LOGGER.debug("generation stage: texture done, starting script step");
                if (allowScripts && !"fake".equals(provider.id()) && !"off".equals(provider.id())) {
                    String script = net.spiralio.infinicraft.common.script.ScriptGenerator.generate(provider, def);
                    if (script != null) {
                        def = def.withScript(script);
                    }
                }
                List<String> errors = DefinitionValidator.validate(def, false);
                if (!errors.isEmpty()) {
                    throw new IllegalArgumentException("validation failed: " + String.join("; ", errors));
                }
                return def;
            } catch (Exception e) {
                lastError = e;
                if (e.getMessage() != null && e.getMessage().startsWith("provider error: provider disabled")) {
                    break;
                }
                Infinicraft.LOGGER.warn("Generation attempt {} failed for {}: {}", attempt, key, e.toString());
            }
        }
        throw new IllegalStateException(lastError == null ? "generation failed" : lastError.getMessage());
    }

    static ParsedItem parseItemJson(String text) {
        if (text == null) throw new IllegalArgumentException("empty provider response");
        JsonElement root;
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            root = JsonParser.parseReader(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IllegalArgumentException("trailing content after JSON object");
            }
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("unreadable JSON: " + e.getMessage());
        }
        if (!root.isJsonObject()) throw new IllegalArgumentException("response is not a JSON object");
        JsonObject obj = root.getAsJsonObject();
        String item = requiredString(obj, "item");
        String description = requiredString(obj, "description");
        String kindRaw = requiredString(obj, "kind");
        Kind kind;
        try {
            kind = Kind.valueOf(kindRaw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("invalid kind: " + kindRaw);
        }
        String color = requiredString(obj, "color");
        boolean throwable = requiredBoolean(obj, "throwable");
        double nutrition = requiredNumber(obj, "nutritionalValue");
        double attack = requiredNumber(obj, "attack");
        return new ParsedItem(item, description, kind, color, throwable, nutrition, attack);
    }

    private static String requiredString(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("missing or non-string field: " + field);
        }
        return el.getAsString();
    }

    private static boolean requiredBoolean(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("missing or non-boolean field: " + field);
        }
        return el.getAsBoolean();
    }

    private static double requiredNumber(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("missing or non-number field: " + field);
        }
        return el.getAsDouble();
    }

    public void shutdown() {
        executor.shutdownNow();
        managed.shutdown();
    }
}
