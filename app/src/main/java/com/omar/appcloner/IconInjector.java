package com.omar.appcloner;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Adds a new icon to a compiled resource table (resources.arsc) without touching existing resources.
 *
 * Two entries are appended to one resource type: the PNG, and an adaptive icon that shows it.
 * The manifest is then pointed at the adaptive icon's id.
 */
final class IconInjector {
    static final String PNG_PATH = "res/clone_icon.png", XML_PATH = "res/clone_icon.xml";

    private static final int TABLE = 0x0002, POOL = 0x0001, PACKAGE = 0x0200, TYPE = 0x0201, TYPE_SPEC = 0x0202;
    private static final int XML_START = 0x0102, TYPE_REFERENCE = 1, TYPE_STRING = 3;
    private static final int CONFIG_SIZE = 64, DENSITY_NONE = 0xFFFF;

    /** The rewritten table, and the ids of the two new resources. */
    final byte[] table;
    final int pngId, iconId;

    /** @param currentIcon resource id of the app's icon now; its type is reused when it belongs to the app */
    IconInjector(byte[] arsc, int currentIcon) throws IOException {
        ByteBuffer b = le(arsc);
        if (arsc.length < 12 || u16(b, 0) != TABLE) throw new IOException("resources.arsc غير صالح");
        int pool = -1, pkg = -1;
        for (int p = u16(b, 2); p + 8 <= arsc.length; p += size(b, p)) {
            if (u16(b, p) == POOL && pool < 0) pool = p;
            if (u16(b, p) == PACKAGE && (pkg < 0 || b.getInt(p + 8) == currentIcon >>> 24)) pkg = p;
        }
        if (pool < 0 || pkg < pool) throw new IOException("resources.arsc غير مدعوم");

        int spec = -1, pkgEnd = pkg + size(b, pkg);
        boolean own = b.getInt(pkg + 8) == currentIcon >>> 24;
        for (int p = pkg + u16(b, pkg + 2); p + 8 <= pkgEnd; p += size(b, p)) {
            if (u16(b, p) != TYPE_SPEC) continue;
            if (spec < 0 || own && (arsc[p + 8] & 0xff) == (currentIcon >> 16 & 0xff)) spec = p;
        }
        if (spec < 0) throw new IOException("resources.arsc بلا موارد");
        int typeId = arsc[spec + 8] & 0xff, count = b.getInt(spec + 12), specEnd = spec + size(b, spec);
        if (count > 0xFFFF - 2) throw new IOException("جدول الموارد ممتلئ");
        // After the type's other chunks, so lookups by name still find the app's own resources first.
        int insertAt = specEnd;
        for (int p = specEnd; p + 8 <= pkgEnd; p += size(b, p)) {
            if (u16(b, p) == TYPE && (arsc[p + 8] & 0xff) == typeId) insertAt = p + size(b, p);
        }

        int firstString = b.getInt(pool + 8), poolEnd = pool + size(b, pool);
        byte[] newPool = ManifestEditor.appendStrings(arsc, pool, Arrays.asList(PNG_PATH, XML_PATH));
        byte[] type = typeChunk(typeId, count, firstString);
        int shift = newPool.length - (poolEnd - pool);

        ByteBuffer out = le(new byte[arsc.length + shift + 8 + type.length]);
        out.put(arsc, 0, pool).put(newPool).put(arsc, poolEnd, specEnd - poolEnd);
        out.putLong(0); // configuration flags of the two new entries
        out.put(arsc, specEnd, insertAt - specEnd).put(type).put(arsc, insertAt, arsc.length - insertAt);

        out.putInt(4, out.capacity());
        out.putInt(pkg + shift + 4, size(b, pkg) + 8 + type.length);
        int s = spec + shift;
        out.putInt(s + 4, specEnd - spec + 8);
        out.putInt(s + 12, count + 2);
        if (u16(b, spec + 10) != 0) out.putShort(s + 10, (short) (u16(b, spec + 10) + 1));

        table = out.array();
        pngId = b.getInt(pkg + 8) << 24 | typeId << 16 | count;
        iconId = pngId + 1;
    }

    private static byte[] typeChunk(int typeId, int count, int firstString) {
        int header = 20 + CONFIG_SIZE, entries = header + (count + 2) * 4;
        ByteBuffer t = le(new byte[entries + 32]);
        t.putShort((short) TYPE).putShort((short) header).putInt(t.capacity());
        t.putInt(typeId).putInt(count + 2).putInt(entries);
        t.putInt(20, CONFIG_SIZE);
        t.putShort(20 + 14, (short) DENSITY_NONE);
        t.position(header);
        for (int i = 0; i < count; i++) t.putInt(-1);
        t.putInt(0).putInt(16);
        for (int i = 0; i < 2; i++) {
            t.putShort((short) 8).putShort((short) 0).putInt(0);
            t.putShort((short) 8).put((byte) 0).put((byte) TYPE_STRING).putInt(firstString + i);
        }
        return t.array();
    }

    /** Points the app-resource references of a compiled XML file (the adaptive icon template) at the new PNG. */
    static byte[] retarget(byte[] xml, int pngId) {
        byte[] out = xml.clone();
        ByteBuffer b = le(out);
        for (int p = u16(b, 2); p + 8 <= out.length; p += size(b, p)) {
            if (u16(b, p) != XML_START) continue;
            int start = p + 16 + u16(b, p + 24), step = u16(b, p + 26), n = u16(b, p + 28);
            for (int a = start; a < start + n * step; a += step) {
                if (out[a + 15] == TYPE_REFERENCE && b.getInt(a + 16) >>> 24 == 0x7f) b.putInt(a + 16, pngId);
            }
        }
        return out;
    }

    private static ByteBuffer le(byte[] a) { return ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN); }

    private static int u16(ByteBuffer b, int p) { return b.getShort(p) & 0xffff; }

    private static int size(ByteBuffer b, int p) {
        int s = b.getInt(p + 4);
        if (s < 8 || s > b.capacity() - p) throw new IllegalStateException("ملف موارد تالف عند " + p);
        return s;
    }
}
