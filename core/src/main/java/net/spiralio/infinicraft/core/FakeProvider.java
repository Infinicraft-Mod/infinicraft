package net.spiralio.infinicraft.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic canned provider for development and tests. Parses the
 * "Ingredient 1: X" / "Ingredient 2: Y" lines of the generation user prompt.
 * If either ingredient equals "block" (case-insensitive), kind is BLOCK.
 */
public final class FakeProvider implements InferenceProvider {
    private static final String[] COLORS = {"red", "blue", "green", "grey", "brown", "cyan", "gold", "white"};

    @Override
    public String id() {
        return "fake";
    }

    @Override
    public CompletionResult complete(CompletionRequest request) {
        long start = System.nanoTime();
        List<String> ingredients = new ArrayList<>(2);
        for (String line : request.userPrompt().split("\n")) {
            String t = line.trim();
            if (t.startsWith("Ingredient 1:")) ingredients.add(t.substring("Ingredient 1:".length()).trim());
            else if (t.startsWith("Ingredient 2:")) ingredients.add(t.substring("Ingredient 2:".length()).trim());
        }
        while (ingredients.size() < 2) ingredients.add("Stick");
        String a = ingredients.get(0);
        String b = ingredients.get(1);
        byte[] hash = GeneratedDefinition.sha256Hex((a + "+" + b).getBytes(StandardCharsets.UTF_8))
                .getBytes(StandardCharsets.US_ASCII);
        int h = (hash[0] & 0xFF) * 256 + (hash[1] & 0xFF);
        String color = COLORS[Math.abs(h) % COLORS.length];
        String name = title(a) + " " + title(b);
        boolean block = a.equalsIgnoreCase("block") || b.equalsIgnoreCase("block");
        double nutrition = h % 4 == 0 ? 0.5 : 0.0;
        double attack = ((h % 6) + 1) / 10.0;
        boolean throwable = h % 2 == 0;
        String description = "A " + color + " " + name + " made from " + a + " and " + b + ".";
        String json = "{"
                + "\"item\":\"" + esc(name) + "\","
                + "\"description\":\"" + esc(description) + "\","
                + "\"kind\":\"" + (block ? "block" : "item") + "\","
                + "\"color\":\"" + color + "\","
                + "\"throwable\":" + throwable + ","
                + "\"nutritionalValue\":" + nutrition + ","
                + "\"attack\":" + attack
                + "}";
        long wallMs = (System.nanoTime() - start) / 1_000_000;
        return CompletionResult.ok(json, "fake-1", wallMs);
    }

    static String title(String s) {
        StringBuilder sb = new StringBuilder();
        boolean cap = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (cap && Character.isLetter(c)) {
                sb.append(Character.toUpperCase(c));
                cap = false;
            } else {
                sb.append(c);
                if (c == ' ') cap = true;
            }
        }
        return sb.toString();
    }

    static String esc(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.toString();
    }
}
