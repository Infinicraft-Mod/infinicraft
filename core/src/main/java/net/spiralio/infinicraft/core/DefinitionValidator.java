package net.spiralio.infinicraft.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Structural validation shared by generation, storage, sync, and pack import. */
public final class DefinitionValidator {
    public static final Pattern COLOR_PATTERN = Pattern.compile("^[a-z]+$");

    private DefinitionValidator() {
    }

    /**
     * Validate a definition. When allowMissingTexture is true, a null texture is
     * accepted (pre-texture generation stage); persisted definitions must pass
     * with false.
     */
    public static List<String> validate(GeneratedDefinition def, boolean allowMissingTexture) {
        List<String> errors = new ArrayList<>();
        if (def == null) {
            errors.add("definition is null");
            return errors;
        }
        if (def.id() == null || def.id().isBlank()) errors.add("id is blank");
        if (def.kind() == null) errors.add("kind is null");
        if (def.name() == null || def.name().isBlank()) errors.add("name is blank");
        if (def.description() == null || def.description().isBlank()) errors.add("description is blank");
        if (def.inputs() == null || def.inputs().size() != 2) errors.add("inputs must contain exactly 2 ingredients");
        if (def.color() == null || !COLOR_PATTERN.matcher(def.color()).matches()) {
            errors.add("color must be a single lowercase word");
        }
        Traits t = def.traits();
        if (t == null) {
            errors.add("traits is null");
        } else {
            if (!(t.nutritionalValue() >= 0.0 && t.nutritionalValue() <= 1.0)) {
                errors.add("nutritionalValue out of range 0..1");
            }
            if (!(t.attack() >= 0.0 && t.attack() <= 1.0)) {
                errors.add("attack out of range 0..1");
            }
            if (t.lightLevel() < 0 || t.lightLevel() > 15) {
                errors.add("lightLevel out of range 0..15");
            }
        }
        if (def.textureRgba() != null) {
            if (!RgbaImage.isValid(def.textureRgba())) {
                errors.add("textureRgba must be 16*16*4 bytes");
            }
        } else if (!allowMissingTexture) {
            errors.add("textureRgba is missing");
        }
        if (def.script() != null) {
            String expected = GeneratedDefinition.sha256Hex(def.script().getBytes(StandardCharsets.UTF_8));
            if (!expected.equals(def.scriptHash())) {
                errors.add("scriptHash does not match script");
            }
        } else if (def.scriptHash() != null) {
            errors.add("scriptHash set without script");
        }
        if (def.provenance() == null) {
            errors.add("provenance is null");
        }
        return errors;
    }
}
