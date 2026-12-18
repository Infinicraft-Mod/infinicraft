// Minimal PNG encoder utility, from spikes/onnx-java-smoke.
package net.spiralio.infinicraft.common.texture;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.zip.*;

/** Minimal RGBA PNG encoder (color type 6, filter 0 scanlines). No image libraries. */
public final class PngWriter {
    private PngWriter() {}

    /** rgba: packed RGBA bytes, row-major, length w*h*4. */
    public static void write(Path path, byte[] rgba, int w, int h) throws IOException {
        if (rgba.length != w * h * 4) throw new IllegalArgumentException("rgba length " + rgba.length + " != " + w * h * 4);
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        for (int y = 0; y < h; y++) {
            raw.write(0);
            raw.write(rgba, y * w * 4, w * 4);
        }
        Deflater def = new Deflater(Deflater.BEST_COMPRESSION);
        def.setInput(raw.toByteArray());
        def.finish();
        ByteArrayOutputStream comp = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        while (!def.finished()) {
            int n = def.deflate(buf);
            comp.write(buf, 0, n);
        }
        def.end();

        try (OutputStream out = Files.newOutputStream(path)) {
            out.write(new byte[]{(byte) 137, 80, 78, 71, 13, 10, 26, 10});
            ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
            writeIntBE(ihdr, w);
            writeIntBE(ihdr, h);
            ihdr.write(8);  // bit depth
            ihdr.write(6);  // color type RGBA
            ihdr.write(0); ihdr.write(0); ihdr.write(0);
            writeChunk(out, "IHDR", ihdr.toByteArray());
            writeChunk(out, "IDAT", comp.toByteArray());
            writeChunk(out, "IEND", new byte[0]);
        }
    }

    private static void writeIntBE(OutputStream out, int v) throws IOException {
        out.write((v >>> 24) & 0xFF); out.write((v >>> 16) & 0xFF);
        out.write((v >>> 8) & 0xFF); out.write(v & 0xFF);
    }

    private static void writeChunk(OutputStream out, String type, byte[] data) throws IOException {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        writeIntBE(out, data.length);
        out.write(typeBytes);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        writeIntBE(out, (int) crc.getValue());
    }
}
