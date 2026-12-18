# Infinicraft

Combine any two ingredients in the Infinicrafter and an AI invents the result:
a new item or block with a generated name, description, traits, a 16x16 pixel-art
texture, and optionally behavior scripts written in sandboxed Lua.

Minecraft **26.3** on **Fabric** and **NeoForge** (single jar per loader,
Architectury-based). Java 25 required.

## How it works

- Put two ingredients in the Infinicrafter. The server generates a definition
  (schema-validated JSON from an inference provider), renders a texture with an
  ONNX model, optionally generates + sandboxed-verifies Lua hooks, stores the
  definition server-authoritatively (world SavedData), and syncs it to clients.
- Items carry only a definition-id data component; the name/description/traits
  come from the synced definition. Generated blocks are placed into the world
  as a single block type whose BlockEntity references the definition (texture
  rendered client-side by a block-entity renderer).
- Same recipe always yields the same definition (deterministic id from
  normalized ingredients + name).

## Inference providers

Configured in the in-game config screen (ModMenu on Fabric, mod config button
on NeoForge) or `config/infinicraft-common.json` on a dedicated server.

| Mode | What |
| --- | --- |
| Managed (default) | Downloads a pinned llama.cpp build + GGUF model (SHA-256 verified) into `config/infinicraft/` and spawns `llama-server` locally |
| Remote | Any OpenAI-compatible `/v1/chat/completions` endpoint (LM Studio, llama.cpp server, Ollama, cloud) |
| Off | Generation disabled |

Presets (managed): `qwen3.5-0.8b` (lite), `qwen3.5-2b` (balanced, default),
`bonsai-2-4b`, `bonsai-2-9b`, `qwen3.5-4b` (quality). First generation downloads
the model (~0.5-2.7 GB, one time).

## Textures

On-device ONNX pixel-art models (MiniPixelArt `mini-m-p1` default, or Pixy with
endesga32/minecraft palettes), downloaded once with SHA-256 pins into
`config/infinicraft/textures/`. A procedural fallback texture is always
available offline. Client-side, generated textures are served through a
generated resource pack (`infinicraft-generated`) plus standalone textures for
block rendering.

## Traits and Lua scripting

Generated items get traits (edible/nutrition, throwable, attack damage, light
level). Definitions may also carry Lua hooks: `onUse`, `onConsume`, `onPlace`,
`onInteract`, `onTick`, `onHit`. Scripts run in a sandboxed Lua VM (Cobalt,
vendored jar; no file/network/process access, instruction + wall-clock budgets)
with a small world API (`ctx.heal/harm/feed/launch/light/consume/say/spawnItem/setBlock`).
Server owners can disable scripts and/or generated blocks in the config.

## Commands (`/infinicraft`, gamemaster permission)

- `generate <a> + <b>` — generate a definition from the console/permission
- `status` — provider + definition-store status
- `purge <definition-id>` — remove a definition and resync clients
- `export-pack <file>` / `import-pack <file>` — definition packs (zip +
  `manifest.json`, paths stay inside the world folder)
- `migrate-legacy` — import legacy `config/infinicraft/items.json` +
  `recipes.json` from the pre-rewrite mod

## Development

```
./gradlew :core:test :fabric:build :neoforge:build   # build + core tests
./gradlew :fabric:runClient                          # dev client
./gradlew :fabric:runServer                          # dev dedicated server
```

Layout: `:core` is a plain-Java module (model, codecs, provider/script SPIs,
Lua engine adapter) with no Minecraft dependencies; `:common` holds the
loader-agnostic game code; `:fabric` and `:neoforge` are thin loader modules.
`spikes/` contains the pre-rewrite evidence (ONNX smoke tests, LLM bake-off,
Lua shootout) behind the technology choices.

## License

MIT. Lua scripting is powered by Cobalt (MIT, see
`core/src/main/resources/thirdparty/cobalt/`).
