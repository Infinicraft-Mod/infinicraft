package net.spiralio.infinicraft.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Compact binary encoding of a GeneratedDefinition (magic "INF1", version 1).
 * Single carrier used by SavedData NBT byte arrays, sync payloads, and packs.
 */
public final class DefinitionCodec {
    private static final int MAGIC = 0x494E4631; // "INF1"
    private static final int VERSION = 1;

    private DefinitionCodec() {
    }

    public static byte[] encode(GeneratedDefinition def) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bos);
            out.writeInt(MAGIC);
            out.writeByte(VERSION);
            out.writeByte(def.kind().ordinal());
            writeString(out, def.id());
            writeString(out, def.name());
            writeString(out, def.description());
            out.writeInt(def.inputs().size());
            for (String input : def.inputs()) writeString(out, input);
            if (def.textureRgba() == null) {
                out.writeBoolean(false);
            } else {
                out.writeBoolean(true);
                out.writeInt(def.textureRgba().length);
                out.write(def.textureRgba());
            }
            writeString(out, def.color());
            Traits t = def.traits() == null ? Traits.NONE : def.traits();
            out.writeBoolean(t.throwable());
            out.writeDouble(t.nutritionalValue());
            out.writeDouble(t.attack());
            out.writeInt(t.lightLevel());
            writeNullableString(out, def.script());
            writeNullableString(out, def.scriptHash());
            Provenance p = def.provenance();
            writeString(out, p == null ? "" : p.providerId());
            writeString(out, p == null ? "" : p.modelId());
            writeString(out, p == null ? "" : p.promptVersion());
            out.writeLong(p == null ? 0L : p.createdEpochMs());
            out.writeInt(def.schemaVersion());
            out.flush();
            return bos.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("encode failed", e);
        }
    }

    public static GeneratedDefinition decode(byte[] data) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            int magic = in.readInt();
            if (magic != MAGIC) throw new IOException("bad magic");
            int version = in.readByte();
            if (version != VERSION) throw new IOException("unsupported codec version " + version);
            Kind kind = Kind.values()[in.readByte()];
            String id = readString(in);
            String name = readString(in);
            String description = readString(in);
            int inputCount = in.readInt();
            List<String> inputs = new ArrayList<>(inputCount);
            for (int i = 0; i < inputCount; i++) inputs.add(readString(in));
            byte[] texture = null;
            if (in.readBoolean()) {
                int len = in.readInt();
                texture = in.readNBytes(len);
                if (texture.length != len) throw new IOException("truncated texture");
            }
            String color = readString(in);
            Traits traits = new Traits(in.readBoolean(), in.readDouble(), in.readDouble(), in.readInt());
            String script = readNullableString(in);
            String scriptHash = readNullableString(in);
            Provenance provenance = new Provenance(readString(in), readString(in), readString(in), in.readLong());
            int schemaVersion = in.readInt();
            return new GeneratedDefinition(id, kind, name, description, inputs, texture, color,
                    traits, script, scriptHash, provenance, schemaVersion);
        } catch (IOException e) {
            throw new IllegalArgumentException("decode failed", e);
        }
    }

    /** Stable content hash ignoring the id; used for pack import collision checks. */
    public static String canonicalHash(GeneratedDefinition def) {
        return GeneratedDefinition.sha256Hex(encode(def.withId("")));
    }

    private static void writeString(DataOutputStream out, String s) throws IOException {
        byte[] bytes = (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static void writeNullableString(DataOutputStream out, String s) throws IOException {
        out.writeBoolean(s != null);
        if (s != null) writeString(out, s);
    }

    private static String readString(DataInputStream in) throws IOException {
        int len = in.readInt();
        byte[] bytes = in.readNBytes(len);
        if (bytes.length != len) throw new IOException("truncated string");
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String readNullableString(DataInputStream in) throws IOException {
        return in.readBoolean() ? readString(in) : null;
    }
}
