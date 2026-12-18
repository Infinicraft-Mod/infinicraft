package net.spiralio.infinicraft.core;

import java.util.Locale;
import java.util.Objects;

/** Canonical identity of a two-ingredient combination: trimmed, casefolded, sorted. */
public record RecipeKey(String first, String second) {
    public RecipeKey {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        String a = normalize(first);
        String b = normalize(second);
        if (a.compareTo(b) > 0) {
            String tmp = a;
            a = b;
            b = tmp;
        }
        first = a;
        second = b;
    }

    public static RecipeKey of(String a, String b) {
        return new RecipeKey(a, b);
    }

    public static String normalize(String s) {
        return s.trim().toLowerCase(Locale.ROOT);
    }

    public String key() {
        return first + "+" + second;
    }

    @Override
    public String toString() {
        return key();
    }
}
