# Infinicraft Project

Thank you to everyone who has contributed to the mod!

The Minecraft Infinicraft mod from the Blucubed video. Feel free to use this code as long as you credit Blucubed (Spiralio).
Blucubed Discord Server (for answering setup questions or crediting): [https://discord.gg/TveN5TTE7J](https://discord.gg/TveN5TTE7J)

## Setup

### Mod Setup

IMPORTANT: THIS MOD IS IN A DEVELOPMENT BUILD! IF YOU AREN'T FAMILIAR WITH PROGRAMMING/MODDING CONCEPTS, IT IS RECOMMENDED TO WAIT FOR A STABLE RELEASE BUILD.

Download the mod's jar from the [website](https://infinicraft.org) or in `Releases`. The mod requires OWO lib and Mod Menu. You can change its settings by clicking `Mods` on the main menu, then `Infinicraft`, then the little icon in the top right.

Everything is embedded: no separate backend to install. On the first launch the mod automatically downloads what it needs (see below), which takes a while — later launches are instant.

### Embedded Generation

Both AIs run locally, started and stopped with the game:

- **Items/recipes (text)**: a llama.cpp server is downloaded and run with the bundled LLM (port `17706`).
- **Textures (images)**: the [Faience](https://github.com/LeChatOTapas/faience-ai) diffusion model. The mod downloads `faience.pth` (~277 MB) into `infinicraft-models/` in your Minecraft instance folder, installs a portable Python (with CPU torch) into `infinicraft-python/`, and runs Faience's `generate.py` through a small local server (port `17707`).

By default everything runs on CPU so it works everywhere. If you have an NVIDIA GPU, enable `USE_GPU` in the mod config to generate textures on it (one-time ~2.5 GB CUDA download instead of ~200 MB; automatic CPU fallback when no compatible driver is found). macOS always uses the GPU through Metal.

The `INFINICRAFT_SERVER` config option still exists: if you point it at anything other than localhost, the mod skips the embedded texture generator and talks to your remote backend instead (same `GET /img?itemColor=&itemDescription=` API).

## Credits

Blucubed; original mod base

PatelRahil; a few tooltips

timaaos; deprecated fork (integrated script into mod!)

Chara; bitross

Brian Dean Ullery (NonzeroCornet34); a _lot_.

BookCatKid; bug fixes

## Basic Structure

### Minecraft Mod (Fabric 1.20.4)

The mod has two items: infinicraft:infinite and infinicraft:infinicrafter. The first acts as a "universal item" and can take on any texture. Textures are stored in a 256-length array of integers representing colors (in decimal form) of a 16x16 sprite, with -1 representing transparency. The infinicrafter block takes two items and attempts to find a cached recipe for them.

If a recipe is not cached, the mod asks the embedded LLM (llama.cpp) for the resulting item and adds it into `items.json`. Then it asks the embedded [Faience](https://github.com/LeChatOTapas/faience-ai) diffusion model to generate a 16x16 texture for the item.
