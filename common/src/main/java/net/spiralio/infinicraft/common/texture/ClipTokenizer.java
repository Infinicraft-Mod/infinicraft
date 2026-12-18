// CLIP BPE tokenizer for pixy (MIT). See spikes/onnx-java-smoke.
package net.spiralio.infinicraft.common.texture;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * Minimal CLIP byte-level BPE tokenizer for pixy's custom tokenizer.json format:
 * {"tokens": [...], "merges": ["A B", ...], "bos": 49406, "eos": 49407, "pad": 49407, "max_len": 32}.
 * Pre-tokenization: GPT-2/CLIP-style split on word boundaries (sufficient for simple lowercase prompts).
 */
public final class ClipTokenizer {
    public static final class Encoded {
        public final long[] inputIds;
        public final long[] attentionMask;
        Encoded(long[] ids, long[] mask) { this.inputIds = ids; this.attentionMask = mask; }
    }

    private final List<String> tokens;
    private final Map<String, Integer> tokenToId = new HashMap<>();
    private final Map<String, Integer> mergeRank = new HashMap<>();
    private final int bos, eos, pad, maxLen;
    private final char[] byteToUnicodeChar = new char[256];
    private final Map<Character, Integer> unicodeCharToByte = new HashMap<>();

    public ClipTokenizer(Path tokenizerJson) throws Exception {
        String json = Files.readString(tokenizerJson, StandardCharsets.UTF_8);
        tokens = parseStringArray(json, "tokens");
        List<String> merges = parseStringArray(json, "merges");
        for (int i = 0; i < tokens.size(); i++) tokenToId.put(tokens.get(i), i);
        for (int i = 0; i < merges.size(); i++) {
            String mrg = merges.get(i);
            int sp = mrg.indexOf(' ');
            if (sp < 0) continue;
            mergeRank.put(mrg.substring(0, sp) + "\u0000" + mrg.substring(sp + 1), i);
        }
        bos = intField(json, "bos");
        eos = intField(json, "eos");
        pad = intField(json, "pad");
        maxLen = intField(json, "max_len");

        // GPT-2 bytes_to_unicode mapping.
        List<Integer> bs = new ArrayList<>();
        for (int b = 33; b <= 126; b++) bs.add(b);
        for (int b = 161; b <= 172; b++) bs.add(b);
        for (int b = 174; b <= 255; b++) bs.add(b);
        List<Integer> cs = new ArrayList<>(bs);
        int n = 0;
        for (int b = 0; b < 256; b++) {
            if (!bs.contains(b)) { bs.add(b); cs.add(256 + n); n++; }
        }
        for (int i = 0; i < bs.size(); i++) {
            byteToUnicodeChar[bs.get(i)] = (char) cs.get(i).intValue();
            unicodeCharToByte.put((char) cs.get(i).intValue(), bs.get(i));
        }
    }

    private static int intField(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(\\d+)").matcher(json);
        if (!m.find()) throw new IllegalStateException("missing field " + key);
        return Integer.parseInt(m.group(1));
    }

    /** Parse a JSON array of strings for the given key, handling standard escapes. */
    static List<String> parseStringArray(String json, String key) {
        int k = json.indexOf("\"" + key + "\"");
        if (k < 0) throw new IllegalStateException("missing key " + key);
        int i = json.indexOf('[', k);
        if (i < 0) throw new IllegalStateException("missing array for " + key);
        i++;
        List<String> out = new ArrayList<>();
        int len = json.length();
        while (i < len) {
            char c = json.charAt(i);
            if (c == ']') break;
            if (c == '"') {
                StringBuilder sb = new StringBuilder();
                i++;
                while (i < len) {
                    char d = json.charAt(i++);
                    if (d == '"') break;
                    if (d == '\\') {
                        char e = json.charAt(i++);
                        switch (e) {
                            case 'n' -> sb.append('\n');
                            case 't' -> sb.append('\t');
                            case 'r' -> sb.append('\r');
                            case 'b' -> sb.append('\b');
                            case 'f' -> sb.append('\f');
                            case '/' -> sb.append('/');
                            case '\\' -> sb.append('\\');
                            case '"' -> sb.append('"');
                            case 'u' -> {
                                int cp = Integer.parseInt(json.substring(i, i + 4), 16);
                                i += 4;
                                sb.append((char) cp);
                            }
                            default -> sb.append(e);
                        }
                    } else sb.append(d);
                }
                out.add(sb.toString());
            } else i++;
        }
        return out;
    }

    public Encoded encode(String text) {
        List<Integer> ids = new ArrayList<>();
        ids.add(bos);
        Matcher m = Pattern.compile(" ?[^\\s]+|\\s+").matcher(text);
        while (m.find()) {
            String pretok = m.group();
            byte[] bytes = pretok.getBytes(StandardCharsets.UTF_8);
            List<String> word = new ArrayList<>(bytes.length);
            for (byte b : bytes) word.add(String.valueOf(byteToUnicodeChar[b & 0xFF]));
            for (String sym : bpe(word)) {
                Integer id = tokenToId.get(sym);
                if (id != null) ids.add(id);
            }
        }
        ids.add(eos);
        long[] inputIds = new long[maxLen];
        long[] mask = new long[maxLen];
        for (int i = 0; i < maxLen; i++) {
            if (i < ids.size()) { inputIds[i] = ids.get(i); mask[i] = 1; }
            else inputIds[i] = pad;
        }
        return new Encoded(inputIds, mask);
    }

    private List<String> bpe(List<String> word) {
        if (word.size() <= 1) return word;
        while (word.size() > 1) {
            int bestRank = Integer.MAX_VALUE;
            for (int i = 0; i + 1 < word.size(); i++) {
                Integer r = mergeRank.get(word.get(i) + "\u0000" + word.get(i + 1));
                if (r != null && r < bestRank) bestRank = r;
            }
            if (bestRank == Integer.MAX_VALUE) break;
            List<String> next = new ArrayList<>();
            int i = 0;
            while (i < word.size()) {
                if (i + 1 < word.size()) {
                    Integer r = mergeRank.get(word.get(i) + "\u0000" + word.get(i + 1));
                    if (r != null && r == bestRank) {
                        next.add(word.get(i) + word.get(i + 1));
                        i += 2;
                        continue;
                    }
                }
                next.add(word.get(i));
                i++;
            }
            word = next;
        }
        return word;
    }

    /** Decode ids back to text (skips BOS/EOS/PAD); used as a tokenizer self-check. */
    public String decode(long[] ids) {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        for (long id : ids) {
            int idi = (int) id;
            if (idi == bos || idi == eos || idi == pad) continue;
            String tok = tokens.get(idi);
            for (int i = 0; i < tok.length(); i++) {
                Integer b = unicodeCharToByte.get(tok.charAt(i));
                if (b != null) bytes.write(b);
            }
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
