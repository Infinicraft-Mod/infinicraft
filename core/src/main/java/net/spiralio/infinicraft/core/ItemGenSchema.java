package net.spiralio.infinicraft.core;

public final class ItemGenSchema {
    private ItemGenSchema() {
    }

    public static final String JSON = """
        {
          "type": "object",
          "additionalProperties": false,
          "required": ["item", "description", "kind", "color", "throwable", "nutritionalValue", "attack"],
          "properties": {
            "item": {"type": "string", "description": "The output item or block name in English."},
            "description": {"type": "string", "description": "A visual description of the result like alt text. Must include the item name in English. Describe only physical, visible features."},
            "kind": {"type": "string", "enum": ["item", "block"], "description": "block if the result is a placeable building material or full block, otherwise item."},
            "color": {"type": "string", "pattern": "^[a-z]+$", "description": "The main color as ONE lowercase word, e.g. blue, grey, cyan."},
            "throwable": {"type": "boolean", "description": "True if the result is a small physical object that makes sense to throw."},
            "nutritionalValue": {"type": "number", "minimum": 0, "maximum": 1, "description": "0 if not edible at all. A steak is near 1."},
            "attack": {"type": "number", "minimum": 0, "maximum": 1, "description": "Damage/hardness potential. Feathers near 0, rocks about 0.5."}
          }
        }
        """;
}
