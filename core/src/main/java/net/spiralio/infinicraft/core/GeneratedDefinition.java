package net.spiralio.infinicraft.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * One LLM-generated item or block definition. Immutable; textureRgba is packed
 * row-major RGBA (16*16*4) or null only before texture assignment.
 * Equality is by value including texture bytes.
 */
public record GeneratedDefinition(
        String id,
        Kind kind,
        String name,
        String description,
        List<String> inputs,
        byte[] textureRgba,
        String color,
        Traits traits,
        String script,
        String scriptHash,
        Provenance provenance,
        int schemaVersion) {

    public GeneratedDefinition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        inputs = inputs == null ? List.of() : List.copyOf(inputs);
        textureRgba = RgbaImage.copy(textureRgba);
    }

    /** Slug of the name plus 8 hex chars of sha256(key + "|" + name). */
    public static String idFor(String name, RecipeKey key) {
        String compact = sha256Hex((key.key() + "|" + name).getBytes(StandardCharsets.UTF_8));
        return slugify(name) + "-" + compact.substring(0, 8);
    }

    public static String slugify(String name) {
        String lower = name.toLowerCase(Locale.ROOT).trim();
        StringBuilder sb = new StringBuilder(40);
        boolean lastDash = true; // suppress leading dash
        for (int i = 0; i < lower.length() && sb.length() < 40; i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
                lastDash = false;
            } else if (!lastDash) {
                sb.append('-');
                lastDash = true;
            }
        }
        int len = sb.length();
        while (len > 0 && sb.charAt(len - 1) == '-') {
            sb.deleteCharAt(len - 1);
            len--;
        }
        return sb.length() == 0 ? "infinite" : sb.toString();
    }

    public static String sha256Hex(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public GeneratedDefinition withId(String newId) {
        return new GeneratedDefinition(newId, kind, name, description, inputs, textureRgba,
                color, traits, script, scriptHash, provenance, schemaVersion);
    }

    public GeneratedDefinition withTexture(byte[] newTexture) {
        return new GeneratedDefinition(id, kind, name, description, inputs, newTexture,
                color, traits, script, scriptHash, provenance, schemaVersion);
    }

    public GeneratedDefinition withScript(String newScript) {
        String hash = newScript == null ? null : sha256Hex(newScript.getBytes(StandardCharsets.UTF_8));
        return new GeneratedDefinition(id, kind, name, description, inputs, textureRgba,
                color, traits, newScript, hash, provenance, schemaVersion);
    }

    public GeneratedDefinition withKind(Kind newKind) {
        return new GeneratedDefinition(id, newKind, name, description, inputs, textureRgba,
                color, traits, script, scriptHash, provenance, schemaVersion);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GeneratedDefinition other)) return false;
        return schemaVersion == other.schemaVersion
                && id.equals(other.id)
                && kind == other.kind
                && Objects.equals(name, other.name)
                && Objects.equals(description, other.description)
                && inputs.equals(other.inputs)
                && Arrays.equals(textureRgba, other.textureRgba)
                && Objects.equals(color, other.color)
                && Objects.equals(traits, other.traits)
                && Objects.equals(script, other.script)
                && Objects.equals(scriptHash, other.scriptHash)
                && Objects.equals(provenance, other.provenance);
    }

    @Override
    public int hashCode() {
        int h = Objects.hash(id, kind, name, description, inputs, color, traits, script, scriptHash, provenance, schemaVersion);
        return 31 * h + Arrays.hashCode(textureRgba);
    }
}
