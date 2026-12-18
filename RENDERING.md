# Rendering generated textures on Minecraft 26.3

## Decision: dynamic special item models + standalone textures (no resource pack)

Item sprites and placed blocks both render from standalone `DynamicTexture`s
registered in the `TextureManager` by `DefTextureManager`
(`infinicraft:deftex/<definitionId>`, plus `infinicraft:deftex/white`), with
source alpha preserved for items (cutout render types discard transparent
pixels); BLOCK definitions are flattened to opaque faces (`RgbaImage.opaqueForBlock`)
and their texture caption is prefixed with "block texture".

- `items/infinite_item.json`: `minecraft:special`, base
  `infinicraft:item/infinite_item`, model type `infinicraft:definition`
  (`DefinitionSpecialRenderer`, flat item quad).
- `items/infinite_block.json`: `minecraft:special`, base
  `infinicraft:block/infinite_block` (block display transforms), model type
  `infinicraft:definition_block` (`DefinitionBlockSpecialRenderer`, 3D cube).
- Both renderers read the `infinicraft:definition_id` component and draw with
  `SubmitNodeCollector.submitCustomGeometry` (`RenderTypes.itemCutout`).
- `InfiniteBlockRenderer` draws the placed block cube with
  `RenderTypes.armorCutoutNoCull` and the same standalone texture.
- Cube vertices are shared in `CubeGeometry` and populate every element a
  26.3 vertex format can declare (position, color, UV0, UV1/overlay, UV2/light,
  UV3, normal, line width); setters for absent elements are no-ops.

Textures are created/updated on definition sync (`DefTextureManager.refreshAll`
from `DefinitionSyncHooks`) entirely at runtime. There is **no generated
resource pack and no resource reload**.

## Type registration

- NeoForge: `RegisterSpecialModelRendererEvent` (mod bus) in
  `InfinicraftNeoForgeClient` for both types.
- Fabric: no public API exists for special model renderer types, so
  `FabricSpecialModelRendererRegistrar` extends `SpecialModelRenderers.ID_MAPPER`
  reflectively. The mapper's codec resolves ids at parse time, so entries added
  after static initialization are picked up.

(Legacy `resourcepacks/infinicraft-generated` packs and their options entry are
removed automatically on first sync.)

## Why the previous F3 pack approach was replaced

The generated pack was rejected at load time (`pack.mcmeta` format fields were
invalid for 26.3), so every item fell back to the white placeholder, and it
forced a `reloadResourcePacks()` after each sync burst. The special model path
binds textures directly with no reload and no on-disk pack.

## Verification status

Verified headless: both loaders build; dedicated servers boot. Cube/quad vertex
completeness is enforced by populating all format elements. Visual verification
(item in hand/inventory, block placement, block item cube, second client on a
dedicated server) requires a graphical client and remains the manual
acceptance test.
