import java.util.List;

/** Fixed prompt set for the block-texture spike (keep in sync with prompts.jsonl). */
public final class Prompts {
    public record Entry(String text, boolean block) {
    }

    public static final List<Entry> ALL = List.of(
            new Entry("minecraft block texture: stone", true),
            new Entry("minecraft block texture: oak planks", true),
            new Entry("minecraft block texture: redstone ore", true),
            new Entry("minecraft block texture: deepslate bricks", true),
            new Entry("minecraft block texture: sand", true),
            new Entry("minecraft block texture: mossy cobblestone", true),
            new Entry("minecraft block texture: netherrack", true),
            new Entry("minecraft block texture: iron block", true),
            new Entry("Emberstone", true),
            new Entry("Frostwood", true),
            new Entry("Mossy Rune Brick", true),
            new Entry("Cinder Glass", true),
            new Entry("iron sword", false),
            new Entry("blue potion", false),
            new Entry("red dragon", false),
            new Entry("treasure chest", false),
            new Entry("knight with sword", false),
            new Entry("green slime", false));

    private Prompts() {
    }
}
