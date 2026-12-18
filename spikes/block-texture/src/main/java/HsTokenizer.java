import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Port of Hypersniper/pixel-sprite-diffusion's CLIP BPE tokenizer (from merges.txt only). */
public final class HsTokenizer {
    private static final int SOT = 49406;
    private static final int EOT = 49407;
    private static final String[] CONTRACTIONS = {"'s", "'t", "'re", "'ve", "'m", "'ll", "'d"};

    private final Map<String, Integer> ids = new HashMap<>();
    private final Map<String, Integer> rank = new HashMap<>();
    private final int[] byteToCodePoint = new int[256];
    private final Map<String, List<String>> cache = new HashMap<>();

    public HsTokenizer(Path mergesPath) throws IOException {
        List<String> lines = Files.readAllLines(mergesPath, StandardCharsets.UTF_8);
        List<String[]> merges = new ArrayList<>();
        for (String line : lines) {
            if (line.isEmpty()) continue;
            String[] parts = line.trim().split("\\s+");
            if (parts.length == 2) merges.add(parts);
        }
        List<Integer> bs = new ArrayList<>();
        for (int b = 33; b < 127; b++) bs.add(b);
        for (int b = 161; b < 173; b++) bs.add(b);
        for (int b = 174; b < 256; b++) bs.add(b);
        List<Integer> cs = new ArrayList<>(bs);
        int n = 0;
        for (int b = 0; b < 256; b++) {
            if (!bs.contains(b)) {
                bs.add(b);
                cs.add(256 + n);
                n++;
            }
        }
        for (int i = 0; i < bs.size(); i++) byteToCodePoint[bs.get(i)] = cs.get(i);

        List<String> vocab = new ArrayList<>();
        for (int b = 0; b < 256; b++) vocab.add(codePoint(byteToCodePoint[b]));
        int byteCount = vocab.size();
        for (int b = 0; b < byteCount; b++) vocab.add(vocab.get(b) + "</w>");
        for (String[] merge : merges) vocab.add(merge[0] + merge[1]);
        vocab.add("<|startoftext|>");
        vocab.add("<|endoftext|>");
        for (int i = 0; i < vocab.size(); i++) ids.put(vocab.get(i), i);
        for (int i = 0; i < merges.size(); i++) rank.put(merges.get(i)[0] + "\u0001" + merges.get(i)[1], i);
    }

    private static String codePoint(int cp) {
        return new String(Character.toChars(cp));
    }

    private static boolean isNumberCat(char c) {
        int type = Character.getType(c);
        return type == Character.DECIMAL_DIGIT_NUMBER || type == Character.LETTER_NUMBER || type == Character.OTHER_NUMBER;
    }

    static List<String> words(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFC);
        String[] collapsed = normalized.trim().split("\\s+");
        String lower = String.join(" ", collapsed).toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        int i = 0;
        int length = lower.length();
        while (i < length) {
            char c = lower.charAt(i);
            String hit = null;
            for (String k : CONTRACTIONS) {
                if (lower.startsWith(k, i)) {
                    hit = k;
                    break;
                }
            }
            if (hit != null) {
                out.add(hit);
                i += hit.length();
            } else if (Character.isWhitespace(c)) {
                i++;
            } else if (isNumberCat(c)) {
                out.add(String.valueOf(c));
                i++;
            } else {
                boolean letter = Character.isLetter(c);
                int j = i + 1;
                while (j < length && !Character.isWhitespace(lower.charAt(j))
                        && !isNumberCat(lower.charAt(j))
                        && Character.isLetter(lower.charAt(j)) == letter) {
                    j++;
                }
                out.add(lower.substring(i, j));
                i = j;
            }
        }
        return out;
    }

    private List<String> bpe(String word) {
        List<String> cached = cache.get(word);
        if (cached != null) return cached;
        byte[] bytes = word.getBytes(StandardCharsets.UTF_8);
        List<String> parts = new ArrayList<>();
        for (byte b : bytes) parts.add(codePoint(byteToCodePoint[b & 0xFF]));
        if (!parts.isEmpty()) parts.set(parts.size() - 1, parts.get(parts.size() - 1) + "</w>");
        while (parts.size() > 1) {
            int best = Integer.MAX_VALUE;
            int at = -1;
            for (int k = 0; k < parts.size() - 1; k++) {
                Integer r = rank.get(parts.get(k) + "\u0001" + parts.get(k + 1));
                if (r != null && r < best) {
                    best = r;
                    at = k;
                }
            }
            if (at < 0) break;
            String a = parts.get(at);
            String b = parts.get(at + 1);
            List<String> merged = new ArrayList<>();
            int k = 0;
            while (k < parts.size()) {
                if (k < parts.size() - 1 && parts.get(k).equals(a) && parts.get(k + 1).equals(b)) {
                    merged.add(a + b);
                    k += 2;
                } else {
                    merged.add(parts.get(k));
                    k++;
                }
            }
            parts = merged;
        }
        cache.put(word, parts);
        return parts;
    }

    /** Returns {inputIds[maxLen], attentionMask[maxLen]}, padded with EOT. */
    public long[][] encode(String text, int maxLen) {
        List<Integer> tokens = new ArrayList<>();
        for (String word : words(text)) {
            for (String piece : bpe(word)) tokens.add(ids.getOrDefault(piece, EOT));
        }
        long[] inputIds = new long[maxLen];
        long[] mask = new long[maxLen];
        int pos = 0;
        inputIds[pos++] = SOT;
        for (int i = 0; i < Math.min(tokens.size(), maxLen - 2); i++) inputIds[pos++] = tokens.get(i);
        inputIds[pos++] = EOT;
        for (int i = 0; i < pos; i++) mask[i] = 1;
        for (int i = pos; i < maxLen; i++) inputIds[i] = EOT;
        return new long[][]{inputIds, mask};
    }
}
