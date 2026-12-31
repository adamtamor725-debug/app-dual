package com.omar.appcloner;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Edits a compiled (binary) AndroidManifest.xml so the app installs under a different package name.
 *
 * Attribute values are patched in place to point at new strings, and the new strings are appended
 * to the string pool. Existing strings are never changed, because the pool shares them.
 */
final class ManifestEditor {
    private static final int CHUNK_XML = 0x0003, CHUNK_POOL = 0x0001, CHUNK_RES_MAP = 0x0180;
    private static final int CHUNK_START = 0x0102, CHUNK_END = 0x0103;
    private static final int UTF8_FLAG = 0x100, SORTED_FLAG = 1;
    private static final int TYPE_REFERENCE = 1, TYPE_STRING = 3;

    private static final Set<String> COMPONENTS = new HashSet<>(Arrays.asList(
            "application", "activity", "activity-alias", "service", "receiver", "provider", "instrumentation"));
    private static final Set<Integer> CLASS_ATTRS = new HashSet<>(Arrays.asList(
            android.R.attr.name, android.R.attr.targetActivity, android.R.attr.backupAgent,
            android.R.attr.manageSpaceActivity, android.R.attr.parentActivityName,
            android.R.attr.appComponentFactory, android.R.attr.zygotePreloadName));

    private final byte[] data;
    private final ByteBuffer buf;
    private final List<String> strings = new ArrayList<>();
    private final Map<String, Integer> added = new LinkedHashMap<>();
    private int[] resMap = new int[0];
    private int poolStart = -1, poolSize;

    ManifestEditor(byte[] xml) throws IOException {
        data = xml.clone();
        buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (data.length < 8 || u16(0) != CHUNK_XML) throw new IOException("AndroidManifest.xml غير صالح");
        for (int p = u16(2); p + 8 <= data.length; p += chunkSize(p)) {
            if (u16(p) == CHUNK_POOL && poolStart < 0) {
                poolStart = p;
                poolSize = chunkSize(p);
                readPool();
            } else if (u16(p) == CHUNK_RES_MAP) {
                resMap = new int[(chunkSize(p) - u16(p + 2)) / 4];
                for (int i = 0; i < resMap.length; i++) resMap[i] = buf.getInt(p + u16(p + 2) + i * 4);
            }
        }
        if (poolStart < 0) throw new IOException("لا يوجد جدول نصوص في الـ Manifest");
    }

    /** Names of permissions and permission groups this manifest defines (they must be unique per device). */
    Set<String> declaredPermissions() throws IOException {
        Set<String> out = new HashSet<>();
        for (int p = u16(2); p + 8 <= data.length; p += chunkSize(p)) {
            if (u16(p) != CHUNK_START) continue;
            String tag = str(buf.getInt(p + 20));
            if (!"permission".equals(tag) && !"permission-group".equals(tag) && !"permission-tree".equals(tag)) continue;
            for (int a : attrs(p)) {
                if (attrId(a) == android.R.attr.name && value(a) != null) out.add(value(a));
            }
        }
        // Platform permissions re-declared by some apps keep their name.
        out.removeIf(s -> s.startsWith("android.permission"));
        return out;
    }

    /** Resource id of the application icon, or 0. */
    int icon() {
        for (int p = u16(2); p + 8 <= data.length; p += chunkSize(p)) {
            if (u16(p) != CHUNK_START || !"application".equals(str(buf.getInt(p + 20)))) continue;
            for (int a : attrs(p)) {
                if (attrId(a) == android.R.attr.icon && data[a + 15] == TYPE_REFERENCE) return buf.getInt(a + 16);
            }
        }
        return 0;
    }

    /**
     * @param suffix   unique suffix, e.g. ".clone2"; the new package is oldPkg + suffix
     * @param declared permissions declared by the base APK (shared between base and splits)
     * @param label    new visible name, or null to keep it
     * @param iconId   resource id of the new icon, or 0 to keep the icon
     */
    byte[] rewrite(String oldPkg, String suffix, Set<String> declared, String label, int iconId) throws IOException {
        String newPkg = oldPkg + suffix;
        Deque<String> path = new ArrayDeque<>();
        int activityLabel = -1;

        for (int p = u16(2); p + 8 <= data.length; p += chunkSize(p)) {
            if (u16(p) == CHUNK_END) {
                if (!path.isEmpty()) path.pop();
                continue;
            }
            if (u16(p) != CHUNK_START) continue;

            String tag = str(buf.getInt(p + 20));
            boolean inQueries = path.contains("queries");
            path.push(tag == null ? "" : tag);
            boolean isActivity = "activity".equals(tag) || "activity-alias".equals(tag);
            if (isActivity) activityLabel = -1;

            for (int a : attrs(p)) {
                int id = attrId(a);
                if (id == android.R.attr.label && label != null) {
                    if ("application".equals(tag)) setString(a, label);
                    else if (isActivity) activityLabel = a;
                    continue;
                }
                if (iconId != 0 && (id == android.R.attr.icon || id == android.R.attr.roundIcon)
                        && ("application".equals(tag) || isActivity)) {
                    buf.putInt(a + 8, -1);
                    data[a + 15] = TYPE_REFERENCE;
                    buf.putInt(a + 16, iconId);
                    continue;
                }
                String v = value(a);
                if (v == null || inQueries) continue;

                if (id == 0) {
                    if ("manifest".equals(tag) && "package".equals(str(buf.getInt(a + 4)))) setString(a, newPkg);
                } else if (COMPONENTS.contains(tag) && CLASS_ATTRS.contains(id)) {
                    // Relative class names would otherwise resolve against the new package.
                    if (v.startsWith(".")) setString(a, oldPkg + v);
                    else if (!v.isEmpty() && v.indexOf('.') < 0) setString(a, oldPkg + "." + v);
                } else if (id == android.R.attr.authorities) {
                    StringBuilder sb = new StringBuilder();
                    for (String s : v.split(";")) {
                        if (sb.length() > 0) sb.append(';');
                        sb.append(rename(s, oldPkg, suffix));
                    }
                    setString(a, sb.toString());
                } else if (id == android.R.attr.sharedUserId) {
                    setString(a, v + suffix);
                } else if (id == android.R.attr.taskAffinity || id == android.R.attr.process) {
                    if (hasPrefix(v, oldPkg)) setString(a, rename(v, oldPkg, suffix));
                } else if (declared.contains(v) && (id == android.R.attr.name || id == android.R.attr.permission
                        || id == android.R.attr.readPermission || id == android.R.attr.writePermission
                        || id == android.R.attr.permissionGroup)) {
                    setString(a, rename(v, oldPkg, suffix));
                }
                // The icon label on the home screen comes from the launcher activity.
                if ("category".equals(tag) && activityLabel >= 0
                        && ("android.intent.category.LAUNCHER".equals(v) || "android.intent.category.LEANBACK_LAUNCHER".equals(v))) {
                    setString(activityLabel, label);
                }
            }
        }
        return assemble();
    }

    private static boolean hasPrefix(String s, String pkg) {
        return s.equals(pkg) || s.startsWith(pkg + ".") || s.startsWith(pkg + ":");
    }

    static String rename(String s, String oldPkg, String suffix) {
        return hasPrefix(s, oldPkg) ? oldPkg + suffix + s.substring(oldPkg.length()) : s + suffix;
    }

    // ---- binary access ----

    private int u16(int p) { return buf.getShort(p) & 0xffff; }

    private int chunkSize(int p) {
        int size = buf.getInt(p + 4);
        if (size < 8 || size > data.length - p) throw new IllegalStateException("Manifest تالف عند " + p);
        return size;
    }

    private int[] attrs(int p) {
        int start = p + 16 + u16(p + 24), size = u16(p + 26), n = u16(p + 28);
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = start + i * size;
        return out;
    }

    private int attrId(int a) {
        int name = buf.getInt(a + 4);
        return name >= 0 && name < resMap.length ? resMap[name] : 0;
    }

    /** String value of an attribute, or null when it is a resource reference / number. */
    private String value(int a) {
        int raw = buf.getInt(a + 8);
        if (raw >= 0) return str(raw);
        return (data[a + 15] & 0xff) == TYPE_STRING ? str(buf.getInt(a + 16)) : null;
    }

    private void setString(int a, String s) {
        Integer idx = added.get(s);
        if (idx == null) {
            idx = strings.size() + added.size();
            added.put(s, idx);
        }
        buf.putInt(a + 8, idx);
        data[a + 15] = TYPE_STRING;
        buf.putInt(a + 16, idx);
    }

    private String str(int i) { return i >= 0 && i < strings.size() ? strings.get(i) : null; }

    private void readPool() {
        int n = buf.getInt(poolStart + 8);
        boolean utf8 = (buf.getInt(poolStart + 16) & UTF8_FLAG) != 0;
        int base = poolStart + buf.getInt(poolStart + 20), offsets = poolStart + u16(poolStart + 2);
        for (int i = 0; i < n; i++) {
            int p = base + buf.getInt(offsets + i * 4);
            if (utf8) {
                p += (data[p] & 0x80) != 0 ? 2 : 1;
                int len = data[p++] & 0xff;
                if ((len & 0x80) != 0) len = (len & 0x7f) << 8 | data[p++] & 0xff;
                strings.add(new String(data, p, len, StandardCharsets.UTF_8));
            } else {
                int len = u16(p);
                p += 2;
                if ((len & 0x8000) != 0) { len = (len & 0x7fff) << 16 | u16(p); p += 2; }
                strings.add(new String(data, p, len * 2, StandardCharsets.UTF_16LE));
            }
        }
    }

    private byte[] assemble() throws IOException {
        byte[] pool = appendStrings(data, poolStart, added.keySet());
        ByteBuffer out = ByteBuffer.allocate(data.length - poolSize + pool.length).order(ByteOrder.LITTLE_ENDIAN);
        out.put(data, 0, poolStart).put(pool);
        out.put(data, poolStart + poolSize, data.length - poolStart - poolSize);
        out.putInt(4, out.capacity());
        return out.array();
    }

    /** Copy of the string pool chunk at poolStart with more strings at its end. */
    static byte[] appendStrings(byte[] data, int poolStart, Collection<String> extra) throws IOException {
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int hdr = buf.getShort(poolStart + 2) & 0xffff, poolSize = buf.getInt(poolStart + 4);
        int count = buf.getInt(poolStart + 8), styles = buf.getInt(poolStart + 12), flags = buf.getInt(poolStart + 16);
        int strStart = buf.getInt(poolStart + 20), styleStart = buf.getInt(poolStart + 24);
        int strEnd = styles > 0 ? styleStart : poolSize;
        if (count == 0) strStart = strEnd;
        boolean utf8 = (flags & UTF8_FLAG) != 0;

        ByteArrayOutputStream strData = new ByteArrayOutputStream(strEnd - strStart + 256);
        strData.write(data, poolStart + strStart, strEnd - strStart);
        int[] newOffsets = new int[extra.size()];
        int k = 0;
        for (String s : extra) {
            newOffsets[k++] = strData.size();
            if (utf8) {
                byte[] b = s.getBytes(StandardCharsets.UTF_8);
                writeLen8(strData, s.length());
                writeLen8(strData, b.length);
                strData.write(b);
                strData.write(0);
            } else {
                strData.write(s.length() & 0xff);
                strData.write(s.length() >> 8);
                strData.write(s.getBytes(StandardCharsets.UTF_16LE));
                strData.write(0);
                strData.write(0);
            }
        }
        while (strData.size() % 4 != 0) strData.write(0);

        int newStrStart = hdr + (count + newOffsets.length + styles) * 4;
        int styleBytes = styles > 0 ? poolSize - styleStart : 0;
        ByteBuffer out = ByteBuffer.allocate(newStrStart + strData.size() + styleBytes).order(ByteOrder.LITTLE_ENDIAN);
        out.put(data, poolStart, hdr);
        out.put(data, poolStart + hdr, count * 4);
        for (int o : newOffsets) out.putInt(o);
        out.put(data, poolStart + hdr + count * 4, styles * 4);
        out.put(strData.toByteArray());
        if (styleBytes > 0) out.put(data, poolStart + styleStart, styleBytes);

        out.putInt(4, out.capacity());
        out.putInt(8, count + newOffsets.length);
        out.putInt(16, flags & ~SORTED_FLAG);
        out.putInt(20, newStrStart);
        if (styles > 0) out.putInt(24, newStrStart + strData.size());
        return out.array();
    }
    private static void writeLen8(ByteArrayOutputStream o, int n) throws IOException {
        if (n > 0x7fff) throw new IOException("نص طويل جدًا");
        if (n > 0x7f) o.write(n >> 8 | 0x80);
        o.write(n & 0xff);
    }
}
