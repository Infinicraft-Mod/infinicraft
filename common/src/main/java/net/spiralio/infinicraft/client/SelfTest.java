package net.spiralio.infinicraft.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.client.texture.DefTextureManager;
import net.spiralio.infinicraft.common.particle.DefinitionParticleOptions;
import net.spiralio.infinicraft.core.GeneratedDefinition;
import net.spiralio.infinicraft.core.RgbaImage;

import java.nio.file.Path;

/** Dev-only automated checks; enabled with -Dinfinicraft.selftest=true. */
public final class SelfTest {
    private static int ticks;
    private static String defId;
    private static Identifier initialId;
    private static AbstractTexture initialTexture;
    private static net.minecraft.core.BlockPos nearbyBlock;
    private static boolean reloadStarted;
    private static double standX;
    private static double standY;
    private static double standZ;
    private static final java.util.List<String> SOUNDS = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static int expectedR;
    private static int expectedG;
    private static int expectedB;

    private SelfTest() {
    }

    public static void onTick(Minecraft mc) {
        if (!Boolean.getBoolean("infinicraft.selftest")) return;
        if (mc.level == null || mc.player == null) return;
        ticks++;
        if (ticks == 20) {
            for (GeneratedDefinition def : ClientDefinitions.all()) {
                if (RgbaImage.isValid(def.textureRgba())) {
                    defId = def.id();
                    expectedAverage(def.textureRgba());
                    break;
                }
            }
            if (defId == null) {
                Infinicraft.LOGGER.info("SELFTEST FAIL no definition with texture");
                return;
            }
            net.minecraft.core.BlockPos origin = mc.player.blockPosition();
            for (net.minecraft.core.BlockPos candidate : net.minecraft.core.BlockPos.betweenClosed(
                    origin.offset(-16, -8, -16), origin.offset(16, 8, 16))) {
                if (mc.level.getBlockEntity(candidate)
                        instanceof net.spiralio.infinicraft.common.blocks.entity.InfiniteBlockEntity be) {
                    nearbyBlock = candidate.immutable();
                    if (be.getDefinitionId() != null) {
                        defId = be.getDefinitionId();
                    }
                    break;
                }
            }
            if (nearbyBlock != null) {
                Infinicraft.LOGGER.info("SELFTEST nearby block definition {}", defId);
                for (GeneratedDefinition def : ClientDefinitions.all()) {
                    if (def.id().equals(defId) && RgbaImage.isValid(def.textureRgba())) {
                        expectedAverage(def.textureRgba());
                        break;
                    }
                }
            }
            if (nearbyBlock != null) {
                net.minecraft.world.level.block.SoundType sound = mc.level.getBlockState(nearbyBlock).getSoundType();
                Infinicraft.LOGGER.info("SELFTEST block break sound {} volume={} at {}",
                        sound.getBreakSound().location(), sound.getVolume(), nearbyBlock);
                net.minecraft.core.Direction[] directions = {
                        net.minecraft.core.Direction.NORTH, net.minecraft.core.Direction.SOUTH,
                        net.minecraft.core.Direction.EAST, net.minecraft.core.Direction.WEST,
                };
                boolean stood = false;
                for (net.minecraft.core.Direction dir : directions) {
                    net.minecraft.core.BlockPos stand = nearbyBlock.relative(dir, 2);
                    if (mc.level.getBlockState(stand).isAir()
                            && mc.level.getBlockState(stand.above()).isAir()
                            && mc.level.getBlockState(nearbyBlock.relative(dir, 1)).isAir()) {
                        standX = stand.getX() + 0.5;
                        standY = stand.getY();
                        standZ = stand.getZ() + 0.5;
                        mc.player.setPos(standX, standY, standZ);
                        mc.player.setDeltaMovement(0, 0, 0);
                        stood = true;
                        break;
                    }
                }
                double dx = nearbyBlock.getX() + 0.5 - mc.player.getX();
                double dy = nearbyBlock.getY() + 0.5 - (mc.player.getY() + mc.player.getEyeHeight());
                double dz = nearbyBlock.getZ() + 0.5 - mc.player.getZ();
                float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
                float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
                mc.player.setYRot(yaw);
                mc.player.setXRot(pitch);
                mc.player.setYHeadRot(yaw);
                Infinicraft.LOGGER.info("SELFTEST aimed at block stood={} distance={} yaw={} pitch={} expected=({},{},{})",
                        stood, Math.sqrt(dx * dx + dy * dy + dz * dz), yaw, pitch, expectedR, expectedG, expectedB);
                if (mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult blockHit) {
                    Infinicraft.LOGGER.info("SELFTEST crosshair block={} state={}",
                            blockHit.getBlockPos(), mc.level.getBlockState(blockHit.getBlockPos()));
                } else {
                    Infinicraft.LOGGER.info("SELFTEST crosshair {}", mc.hitResult == null ? "null" : mc.hitResult.getType());
                }
                try {
                    java.lang.reflect.Field field = net.minecraft.client.sounds.SoundManager.class
                            .getDeclaredField("soundEngine");
                    field.setAccessible(true);
                    net.minecraft.client.sounds.SoundEngine engine =
                            (net.minecraft.client.sounds.SoundEngine) field.get(mc.getSoundManager());
                    engine.addEventListener((instance, event, volume) ->
                            SOUNDS.add(instance.getSound().getLocation().toString()));
                } catch (Exception e) {
                    Infinicraft.LOGGER.warn("SELFTEST sound listener failed: {}", e.toString());
                }
            } else {
                Infinicraft.LOGGER.info("SELFTEST FAIL no infinite block nearby for sound check");
            }
            Identifier tex = DefTextureManager.textureIdFor(defId);
            initialId = tex;
            initialTexture = mc.getTextureManager().getTexture(tex);
            Infinicraft.LOGGER.info("SELFTEST initial texture id={} white={}", tex, tex.equals(DefTextureManager.WHITE_ID));
            Object particle = mc.particleEngine.createParticle(new DefinitionParticleOptions(defId),
                    mc.player.getX(), mc.player.getY() + 1, mc.player.getZ(), 0, 0, 0);
            Infinicraft.LOGGER.info("SELFTEST particle provider {}", particle != null ? "PASS" : "FAIL");
        } else if (ticks == 40) {
            Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> analyzeScreenshot("initial", image));
        } else if (ticks == 60) {
            mc.reloadResourcePacks();
            reloadStarted = true;
        } else if (reloadStarted && ticks == 180) {
            Identifier tex = DefTextureManager.textureIdFor(defId);
            AbstractTexture texture = mc.getTextureManager().getTexture(tex);
            boolean ok = !tex.equals(DefTextureManager.WHITE_ID)
                    && texture instanceof DynamicTexture dynamic && dynamic.getTexture() != null;
            Infinicraft.LOGGER.info("SELFTEST post-reload texture {} id={} initialId={} changed={} class={} object={}",
                    ok ? "PASS" : "FAIL", tex, initialId, !tex.equals(initialId),
                    texture.getClass().getName(), texture == initialTexture ? "SAME" : "DIFFERENT");
            Object particle = mc.particleEngine.createParticle(new DefinitionParticleOptions(defId),
                    mc.player.getX(), mc.player.getY() + 1, mc.player.getZ(), 0, 0, 0);
            Infinicraft.LOGGER.info("SELFTEST post-reload particle provider {}",
                    particle != null ? "PASS" : "FAIL");
            Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> analyzeScreenshot("post-reload", image));
        } else if (reloadStarted && ticks >= 200 && ticks < 600 && nearbyBlock != null) {
            if (mc.level.getBlockState(nearbyBlock).isAir()) {
                boolean ok = SOUNDS.stream().anyMatch(s -> s.toLowerCase().contains("dig/stone"));
                Infinicraft.LOGGER.info("SELFTEST observed break sound {} at tick {} distinct={}",
                        ok ? "PASS" : "FAIL", ticks, SOUNDS.stream().distinct().toList());
                nearbyBlock = null;
            } else {
                mc.player.setPos(standX, standY, standZ);
                mc.player.setDeltaMovement(0, 0, 0);
                double dx = nearbyBlock.getX() + 0.5 - standX;
                double dy = nearbyBlock.getY() + 0.5 - (standY + mc.player.getEyeHeight());
                double dz = nearbyBlock.getZ() + 0.5 - standZ;
                float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
                float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
                mc.player.setYRot(yaw);
                mc.player.setXRot(pitch);
                mc.player.setYHeadRot(yaw);
                if (ticks == 200) {
                    Infinicraft.LOGGER.info("SELFTEST mining creative={}", mc.player.isCreative());
                    mc.gameMode.startDestroyBlock(nearbyBlock, net.minecraft.core.Direction.UP);
                }
                boolean cont = mc.gameMode.continueDestroyBlock(nearbyBlock, net.minecraft.core.Direction.UP);
                if (ticks % 40 == 0) {
                    Infinicraft.LOGGER.info("SELFTEST mining tick={} cont={} state={}",
                            ticks, cont, mc.level.getBlockState(nearbyBlock));
                }
            }
        } else if (reloadStarted && ticks == 600) {
            Infinicraft.LOGGER.info("SELFTEST sound window ended");
        }
    }

    private static void expectedAverage(byte[] rgba) {
        long r = 0;
        long g = 0;
        long b = 0;
        int n = 0;
        for (int i = 0; i + 3 < rgba.length; i += 4) {
            if ((rgba[i + 3] & 0xFF) < 128) continue;
            r += rgba[i] & 0xFF;
            g += rgba[i + 1] & 0xFF;
            b += rgba[i + 2] & 0xFF;
            n++;
        }
        if (n > 0) {
            expectedR = (int) (r / n);
            expectedG = (int) (g / n);
            expectedB = (int) (b / n);
        }
    }

    private static void analyzeScreenshot(String label, NativeImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int[] pixels = image.getPixelsABGR();
        int cx = width / 2;
        int cy = height / 2;
        int radius = 80;
        long r = 0;
        long g = 0;
        long b = 0;
        int n = 0;
        int magenta = 0;
        int dark = 0;
        for (int y = cy - radius; y < cy + radius; y++) {
            for (int x = cx - radius; x < cx + radius; x++) {
                if (x < 0 || y < 0 || x >= width || y >= height) continue;
                int p = pixels[y * width + x];
                int rr = p & 0xFF;
                int gg = (p >> 8) & 0xFF;
                int bb = (p >> 16) & 0xFF;
                r += rr;
                g += gg;
                b += bb;
                n++;
                if (rr > 200 && gg < 60 && bb > 200) magenta++;
                if (rr < 12 && gg < 12 && bb < 12) dark++;
            }
        }
        Infinicraft.LOGGER.info("SELFTEST screenshot[{}] {} avg=({},{},{}) magenta={} dark={} sampled={}",
                label, magenta * 100 < n ? "PASS" : "FAIL", r / n, g / n, b / n, magenta, dark, n);
        try {
            image.writeToFile(Path.of("selftest-" + label + ".png"));
        } catch (Exception e) {
            Infinicraft.LOGGER.warn("SELFTEST screenshot write failed: {}", e.toString());
        }
    }
}
