package net.spiralio.infinicraft.common.ai;

import java.io.*;
import java.nio.file.*;
import java.util.zip.GZIPInputStream;

/** Minimal tar.gz extractor for llama.cpp release archives. Rejects path traversal. */
public final class TarGzExtractor {
    private TarGzExtractor() {
    }

    public static void extract(Path tarGz, Path destDir) throws IOException {
        Files.createDirectories(destDir);
        Path destCanonical = destDir.toAbsolutePath().normalize();
        try (InputStream in = new GZIPInputStream(new BufferedInputStream(Files.newInputStream(tarGz)))) {
            byte[] header = new byte[512];
            while (true) {
                int read = readFully(in, header);
                if (read < 512) break;
                if (isZeroBlock(header)) break;
                String name = cString(header, 0, 100);
                String prefix = cString(header, 345, 155);
                if (!prefix.isEmpty()) name = prefix + "/" + name;
                long size = parseOctal(header, 124, 12);
                byte type = header[156];
                if (type == '0' || type == 0) {
                    Path target = destCanonical.resolve(name).normalize();
                    if (!target.startsWith(destCanonical)) {
                        throw new IOException("tar entry escapes destination: " + name);
                    }
                    if (target.getParent() != null) Files.createDirectories(target.getParent());
                    copyNBytes(in, target, size);
                    tryMakeExecutable(target);
                } else {
                    skipFully(in, size);
                }
                long blocks = (size + 511) / 512;
                long padding = blocks * 512 - size;
                if (padding > 0) skipFully(in, padding);
            }
        }
    }

    private static void tryMakeExecutable(Path file) {
        try {
            var perms = new java.util.HashSet<java.nio.file.attribute.PosixFilePermission>(
                    Files.getPosixFilePermissions(file));
            perms.add(java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE);
            perms.add(java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE);
            perms.add(java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE);
            Files.setPosixFilePermissions(file, perms);
        } catch (Exception ignored) {
            // Non-POSIX filesystems (Windows) do not need the executable bit.
        }
    }

    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            int n = in.read(buf, total, buf.length - total);
            if (n < 0) break;
            total += n;
        }
        return total;
    }

    private static void copyNBytes(InputStream in, Path target, long size) throws IOException {
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(target))) {
            byte[] buf = new byte[8192];
            long remaining = size;
            while (remaining > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                if (n < 0) throw new IOException("unexpected end of tar archive");
                out.write(buf, 0, n);
                remaining -= n;
            }
        }
    }

    private static void skipFully(InputStream in, long size) throws IOException {
        long remaining = size;
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped <= 0) {
                if (in.read() < 0) throw new IOException("unexpected end of tar archive");
                skipped = 1;
            }
            remaining -= skipped;
        }
    }

    private static boolean isZeroBlock(byte[] header) {
        for (byte b : header) if (b != 0) return false;
        return true;
    }

    private static String cString(byte[] data, int offset, int length) {
        int end = offset;
        while (end < offset + length && data[end] != 0) end++;
        return new String(data, offset, end - offset, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static long parseOctal(byte[] data, int offset, int length) {
        String s = cString(data, offset, length).trim();
        if (s.isEmpty()) return 0L;
        try {
            return Long.parseLong(s, 8);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
