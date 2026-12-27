/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Repacks an unsigned APK so its native libraries ship deflated: the Gradle build's foss useLegacyPackaging, which
 * the Kotlin Toolchain has no setting for.
 *
 * <p>usage: {@code java scripts/RepackNativeLibs.java <in.apk> <out.apk> [<abi>]}
 *
 * <p>Flips the manifest's extractNativeLibs to true and deflates every lib/&#42;/&#42;.so; every other entry is copied
 * byte for byte, in order, with its timestamp. With an ABI it keeps only lib/&lt;abi&gt;/, for a per-ABI APK. Stored
 * entries are 4-byte aligned, which {@code zipalign -p 4} leaves unchanged, and the output is unsigned. Run it with the
 * Toolchain's JDK: its bundled zlib deflates byte-identically on every host, where a system zlib (or zlib-ng) does not,
 * and a reproducible rebuild has to match these bytes.
 */
public final class RepackNativeLibs {
    private static final int EXTRACT_NATIVE_LIBS = 0x010104EA;
    private static final int TYPE_BOOLEAN = 0x12;
    private static final int LOCAL = 0x04034B50;
    private static final int CENTRAL = 0x02014B50;
    private static final int END = 0x06054B50;
    private static final short ALIGNMENT_EXTRA = (short) 0xD935;

    private record Entry(String name, int flags, int method, int time, int date, int crc, byte[] raw, int size) {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) fail("usage: RepackNativeLibs <in.apk> <out.apk> [<abi>]");
        String abi = args.length == 3 ? args[2] : null;
        List<Entry> entries = read(Files.readAllBytes(Path.of(args[0])));

        TreeSet<String> abis = new TreeSet<>();
        for (Entry e : entries) {
            String n = e.name();
            if (n.startsWith("META-INF/") && n.matches(".*\\.(SF|RSA|DSA|EC)")) {
                fail("the input carries a v1 signature (" + n + "): repack the unsigned APK");
            }
            if (n.startsWith("lib/") && n.indexOf('/', 4) > 0) abis.add(n.substring(4, n.indexOf('/', 4)));
        }
        if (abi != null && !abis.contains(abi)) fail("no lib/" + abi + "/ in the input (has " + abis + ")");

        List<Entry> kept = new ArrayList<>();
        for (Entry e : entries) {
            String n = e.name();
            if (abi != null && n.startsWith("lib/") && !n.startsWith("lib/" + abi + "/")) continue;
            if (n.equals("AndroidManifest.xml")) {
                byte[] xml = enableExtractNativeLibs(inflate(e));
                e = new Entry(n, e.flags(), e.method(), e.time(), e.date(), crc(xml),
                    e.method() == 8 ? deflate(xml) : xml, xml.length);
            } else if (n.startsWith("lib/") && n.endsWith(".so")) {
                byte[] so = inflate(e);
                e = new Entry(n, e.flags(), 8, e.time(), e.date(), e.crc(), deflate(so), so.length);
            }
            kept.add(e);
        }
        Files.write(Path.of(args[1]), write(kept));
    }

    // ---- binary AndroidManifest.xml ----

    private static byte[] enableExtractNativeLibs(byte[] xml) {
        ByteBuffer b = ByteBuffer.wrap(xml).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getShort(0) != 0x0003 || b.getInt(4) != xml.length) fail("AndroidManifest.xml is not binary XML");
        List<String> strings = List.of();
        int[] resIds = new int[0];
        int patched = 0;
        int off = b.getShort(2) & 0xFFFF;
        while (off < xml.length) {
            if (off + 8 > xml.length) fail("truncated chunk at " + off);
            int type = b.getShort(off) & 0xFFFF, header = b.getShort(off + 2) & 0xFFFF, size = b.getInt(off + 4);
            if (header < 8 || size < header || off + (long) size > xml.length) fail("bad chunk at " + off);
            if (type == 0x0001) {
                strings = stringPool(b, off, header);
            } else if (type == 0x0180) {
                resIds = new int[(size - header) / 4];
                for (int i = 0; i < resIds.length; i++) resIds[i] = b.getInt(off + header + 4 * i);
            } else if (type == 0x0102) {
                int ext = off + header;
                int element = b.getInt(ext + 4);
                int attrStart = b.getShort(ext + 8) & 0xFFFF, attrSize = b.getShort(ext + 10) & 0xFFFF;
                int attrCount = b.getShort(ext + 12) & 0xFFFF;
                if (attrSize < 20 || ext + attrStart + attrCount * attrSize > off + size) fail("bad attributes at " + off);
                for (int i = 0; i < attrCount; i++) {
                    int a = ext + attrStart + i * attrSize;
                    int name = b.getInt(a + 4);
                    if (name < 0 || name >= resIds.length || resIds[name] != EXTRACT_NATIVE_LIBS) continue;
                    if (!"application".equals(strings.get(element))) {
                        fail("extractNativeLibs on <" + strings.get(element) + ">, expected <application>");
                    }
                    if ((xml[a + 15] & 0xFF) != TYPE_BOOLEAN || b.getInt(a + 16) != 0) {
                        fail("extractNativeLibs is not boolean false");
                    }
                    b.putInt(a + 16, -1);
                    patched++;
                }
            }
            off += size;
        }
        if (patched != 1) fail("found " + patched + " extractNativeLibs attributes, expected 1");
        return xml;
    }

    private static List<String> stringPool(ByteBuffer b, int off, int header) {
        int count = b.getInt(off + 8), flags = b.getInt(off + 16), start = off + b.getInt(off + 20);
        boolean utf8 = (flags & 0x100) != 0;
        List<String> pool = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int p = start + b.getInt(off + header + 4 * i);
            if (utf8) {
                p += (b.get(p) & 0x80) != 0 ? 2 : 1;
                int n = b.get(p) & 0xFF;
                if ((n & 0x80) != 0) n = ((n & 0x7F) << 8) | (b.get(++p) & 0xFF);
                pool.add(new String(b.array(), p + 1, n, StandardCharsets.UTF_8));
            } else {
                int n = b.getShort(p) & 0xFFFF;
                if ((n & 0x8000) != 0) n = ((n & 0x7FFF) << 16) | (b.getShort(p += 2) & 0xFFFF);
                pool.add(new String(b.array(), p + 2, 2 * n, StandardCharsets.UTF_16LE));
            }
        }
        return pool;
    }

    // ---- zip ----

    private static List<Entry> read(byte[] apk) {
        ByteBuffer b = ByteBuffer.wrap(apk).order(ByteOrder.LITTLE_ENDIAN);
        int end = -1;
        for (int i = apk.length - 22; i >= Math.max(0, apk.length - 22 - 65535); i--) {
            if (b.getInt(i) == END) { end = i; break; }
        }
        if (end < 0) fail("no end of central directory");
        int count = b.getShort(end + 10) & 0xFFFF, p = b.getInt(end + 16);
        List<Entry> entries = new ArrayList<>(count);
        HashSet<String> names = new HashSet<>();
        for (int i = 0; i < count; i++) {
            if (b.getInt(p) != CENTRAL) fail("bad central directory entry at " + p);
            int flags = b.getShort(p + 8) & 0xFFFF, method = b.getShort(p + 10) & 0xFFFF;
            int time = b.getShort(p + 12) & 0xFFFF, date = b.getShort(p + 14) & 0xFFFF;
            int crc = b.getInt(p + 16), csize = b.getInt(p + 20), size = b.getInt(p + 24);
            int nlen = b.getShort(p + 28) & 0xFFFF, xlen = b.getShort(p + 30) & 0xFFFF;
            int clen = b.getShort(p + 32) & 0xFFFF, local = b.getInt(p + 42);
            String name = new String(apk, p + 46, nlen, StandardCharsets.UTF_8);
            p += 46 + nlen + xlen + clen;
            if (!names.add(name)) fail("duplicate entry " + name);
            if (method != 0 && method != 8) fail(name + " uses compression method " + method);
            if (b.getInt(local) != LOCAL) fail("bad local header for " + name);
            int data = local + 30 + (b.getShort(local + 26) & 0xFFFF) + (b.getShort(local + 28) & 0xFFFF);
            byte[] raw = new byte[csize];
            System.arraycopy(apk, data, raw, 0, csize);
            entries.add(new Entry(name, flags & 0x0800, method, time, date, crc, raw, size));
        }
        return entries;
    }

    private static byte[] write(List<Entry> entries) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream central = new ByteArrayOutputStream();
        for (Entry e : entries) {
            byte[] name = e.name().getBytes(StandardCharsets.UTF_8);
            int offset = out.size();
            byte[] extra = new byte[0];
            if (e.method() == 0) {
                int pad = Math.floorMod(-(offset + 30 + name.length + 6), 4);
                extra = ByteBuffer.allocate(6 + pad).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(ALIGNMENT_EXTRA).putShort((short) (2 + pad)).putShort((short) 4).array();
            }
            ByteBuffer local = header(30, LOCAL, e, name.length).putShort((short) extra.length);
            out.writeBytes(local.array());
            out.writeBytes(name);
            out.writeBytes(extra);
            out.writeBytes(e.raw());
            ByteBuffer c = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN).putInt(CENTRAL).putShort((short) 20);
            c.put(header(30, 0, e, name.length).array(), 4, 24); // version needed .. name length
            c.putShort((short) 0).putShort((short) 0).putShort((short) 0).putShort((short) 0).putInt(0).putInt(offset);
            central.writeBytes(c.array());
            central.writeBytes(name);
        }
        int cdOffset = out.size();
        out.writeBytes(central.toByteArray());
        out.writeBytes(ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN).putInt(END).putShort((short) 0)
            .putShort((short) 0).putShort((short) entries.size()).putShort((short) entries.size())
            .putInt(central.size()).putInt(cdOffset).putShort((short) 0).array());
        return out.toByteArray();
    }

    private static ByteBuffer header(int capacity, int signature, Entry e, int nameLength) {
        return ByteBuffer.allocate(capacity).order(ByteOrder.LITTLE_ENDIAN).putInt(signature).putShort((short) 20)
            .putShort((short) e.flags()).putShort((short) e.method()).putShort((short) e.time())
            .putShort((short) e.date()).putInt(e.crc()).putInt(e.raw().length).putInt(e.size())
            .putShort((short) nameLength);
    }

    private static byte[] inflate(Entry e) throws DataFormatException {
        byte[] data;
        if (e.method() == 0) {
            data = e.raw();
        } else {
            Inflater inflater = new Inflater(true);
            inflater.setInput(e.raw());
            data = new byte[e.size()];
            int n = 0;
            // A truncated stream returns 0 without ever finishing.
            for (int read = 1; read > 0 && n < data.length; n += read) read = inflater.inflate(data, n, data.length - n);
            inflater.end();
            if (n != data.length) fail(e.name() + " inflates to " + n + " bytes, expected " + data.length);
        }
        if (crc(data) != e.crc()) fail(e.name() + " fails its CRC");
        return data;
    }

    private static byte[] deflate(byte[] data) {
        Deflater deflater = new Deflater(9, true);
        deflater.setInput(data);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length / 2);
        byte[] buf = new byte[1 << 16];
        while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf));
        deflater.end();
        return out.toByteArray();
    }

    private static int crc(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return (int) crc.getValue();
    }

    private static void fail(String message) {
        System.err.println("RepackNativeLibs: " + message);
        System.exit(1);
    }
}
