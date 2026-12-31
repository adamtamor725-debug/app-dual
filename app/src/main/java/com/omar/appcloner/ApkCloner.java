package com.omar.appcloner;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.TypedValue;

import com.android.apksig.ApkSigner;

import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.security.auth.x500.X500Principal;

/** Builds an independently installable copy of an installed app: new package name, new signature. */
final class ApkCloner {
    interface Progress { void step(String text); }

    private static final String KEY = "clone_signing_key";
    private static final String SHELL_ICON = "res/drawable-nodpi-v4/copy_icon.png";
    private static final String MANIFEST = "AndroidManifest.xml", TABLE = "resources.arsc";
    private static final Pattern CLONE = Pattern.compile("(.+)\\.clone(\\d+)");

    private ApkCloner() {}

    static String suffix(int n) { return ".clone" + n; }

    /** Original package of a clone, or null if the name is not a clone's. */
    static String originalOf(String pkg) {
        Matcher m = CLONE.matcher(pkg);
        return m.matches() ? m.group(1) : null;
    }

    static int numberOf(String pkg) {
        Matcher m = CLONE.matcher(pkg);
        return m.matches() ? Integer.parseInt(m.group(2)) : 0;
    }

    static int nextFree(PackageManager pm, String pkg) {
        for (int n = 1; ; n++) {
            try {
                pm.getPackageInfo(pkg + suffix(n), 0);
            } catch (PackageManager.NameNotFoundException e) {
                return n;
            }
        }
    }

    static List<String> apkPaths(ApplicationInfo app) {
        List<String> paths = new ArrayList<>();
        paths.add(app.sourceDir);
        if (app.splitSourceDirs != null) Collections.addAll(paths, app.splitSourceDirs);
        return paths;
    }

    static List<File> build(Context c, ApplicationInfo app, int n, String label, byte[] iconPng, File outDir,
                            Progress progress) throws Exception {
        List<String> sources = apkPaths(app);
        long need = 0;
        for (String s : sources) need += new File(s).length();
        // Unsigned + signed copy here, plus the installer's own copy.
        if (outDir.getUsableSpace() < need * 3) throw new IOException("المساحة الفارغة غير كافية");

        Set<String> declared;
        Map<String, byte[]> files = new HashMap<>();
        int iconId = 0;
        try (ZipFile base = new ZipFile(app.sourceDir)) {
            ManifestEditor manifest = new ManifestEditor(read(base, base.getEntry(MANIFEST)));
            declared = manifest.declaredPermissions();
            try {
                IconInjector icon = new IconInjector(read(base, base.getEntry(TABLE)), manifest.icon());
                files.put(TABLE, icon.table);
                files.put(IconInjector.PNG_PATH, iconPng);
                files.put(IconInjector.XML_PATH, IconInjector.retarget(iconTemplate(c), icon.pngId));
                iconId = icon.iconId;
            } catch (IOException | RuntimeException e) {
                // An unusual resource table must not prevent the copy itself; it keeps the original icon.
                android.util.Log.w("AppCloner", "icon not changed", e);
            }
        }

        List<File> result = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            String part = sources.size() > 1 ? String.format(Locale.US, " (%d/%d)", i + 1, sources.size()) : "";
            File unsigned = new File(outDir, i + "-unsigned.apk"), signed = new File(outDir, i + ".apk");
            progress.step("تجهيز الملفات" + part);
            repack(new File(sources.get(i)), unsigned, app.packageName, suffix(n), declared, label, iconId,
                    i == 0 ? files : Collections.emptyMap());
            progress.step("توقيع النسخة" + part);
            sign(unsigned, signed);
            unsigned.delete();
            result.add(signed);
        }
        return result;
    }

    /** Builds a web copy: the embedded shell app with its own package, name, icon and address. */
    static File buildWeb(Context c, String basePkg, int n, String label, byte[] iconPng, WebSites.Site site, File outDir)
            throws Exception {
        File template = new File(outDir, "shell.apk"), unsigned = new File(outDir, "web-unsigned.apk");
        File signed = new File(outDir, "web.apk");
        try (InputStream in = c.getAssets().open("webshell.apk"); OutputStream out = new FileOutputStream(template)) {
            copy(in, out, new byte[1 << 16]);
        }
        Map<String, byte[]> replace = new HashMap<>();
        replace.put("assets/site.json", new JSONObject().put("url", site.url).put("desktop", site.desktop)
                .toString().getBytes(StandardCharsets.UTF_8));
        replace.put(SHELL_ICON, iconPng);
        try (ZipFile z = new ZipFile(template)) {
            for (String name : replace.keySet()) {
                if (z.getEntry(name) == null) throw new IOException("ملف ناقص في القالب: " + name);
            }
        }
        repack(template, unsigned, WebSites.SHELL_PKG, basePkg.substring(WebSites.SHELL_PKG.length()) + suffix(n),
                Collections.emptySet(), label, 0, replace);
        sign(unsigned, signed);
        return signed;
    }

    private static void repack(File in, File out, String pkg, String suffix, Set<String> declared, String label,
                               int iconId, Map<String, byte[]> files) throws IOException {
        Map<String, byte[]> replace = new HashMap<>(files); // what is left at the end is new
        try (ZipFile zip = new ZipFile(in);
             ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out), 1 << 16))) {
            zos.setLevel(Deflater.BEST_SPEED);
            byte[] chunk = new byte[1 << 16];
            for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                ZipEntry src = e.nextElement();
                if (isSignature(src.getName())) continue;
                byte[] content = replace.remove(src.getName());
                if (src.getName().equals(MANIFEST)) {
                    content = new ManifestEditor(read(zip, src)).rewrite(pkg, suffix, declared, label, iconId);
                }
                ZipEntry dst = new ZipEntry(src.getName());
                dst.setTime(0);
                dst.setMethod(src.getMethod());
                if (src.getMethod() == ZipEntry.STORED) {
                    long size = src.getSize(), crc = src.getCrc();
                    if (content != null) {
                        CRC32 c = new CRC32();
                        c.update(content);
                        size = content.length;
                        crc = c.getValue();
                    }
                    dst.setSize(size);
                    dst.setCompressedSize(size);
                    dst.setCrc(crc);
                }
                zos.putNextEntry(dst);
                if (content != null) {
                    zos.write(content);
                } else {
                    try (InputStream is = zip.getInputStream(src)) { copy(is, zos, chunk); }
                }
                zos.closeEntry();
            }
            for (Map.Entry<String, byte[]> add : replace.entrySet()) {
                ZipEntry dst = new ZipEntry(add.getKey());
                dst.setTime(0);
                zos.putNextEntry(dst);
                zos.write(add.getValue());
                zos.closeEntry();
            }
        }
    }

    /** This app's own compiled adaptive icon, used as a pattern. */
    private static byte[] iconTemplate(Context c) throws IOException {
        TypedValue v = new TypedValue();
        c.getResources().getValue(R.drawable.copy_icon_template, v, true);
        try (ZipFile me = new ZipFile(c.getApplicationInfo().sourceDir)) {
            return read(me, me.getEntry(v.string.toString()));
        }
    }

    /** Address a web copy was made for, read back from the installed copy. */
    static WebSites.Site siteOf(ApplicationInfo webCopy) throws Exception {
        try (ZipFile z = new ZipFile(webCopy.sourceDir)) {
            JSONObject o = new JSONObject(new String(read(z, z.getEntry("assets/site.json")), StandardCharsets.UTF_8));
            return new WebSites.Site(o.getString("url"), o.getBoolean("desktop"));
        }
    }

    private static boolean isSignature(String name) {
        if (name.equals("stamp-cert-sha256")) return true;
        if (!name.startsWith("META-INF/") || name.indexOf('/', 9) >= 0) return false;
        String u = name.toUpperCase(Locale.US);
        return u.endsWith("/MANIFEST.MF") || u.endsWith(".SF") || u.endsWith(".RSA") || u.endsWith(".DSA") || u.endsWith(".EC");
    }

    private static void sign(File in, File out) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(KEY)) {
            KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore");
            g.initialize(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setCertificateSubject(new X500Principal("CN=App Clone"))
                    .setCertificateSerialNumber(BigInteger.ONE)
                    .setCertificateNotBefore(new Date(0))
                    .setCertificateNotAfter(new Date(4102444800000L)) // 2100
                    .build());
            g.generateKeyPair();
        }
        ApkSigner.SignerConfig signer = new ApkSigner.SignerConfig.Builder("clone",
                (PrivateKey) ks.getKey(KEY, null),
                Collections.singletonList((X509Certificate) ks.getCertificate(KEY))).build();
        new ApkSigner.Builder(Collections.singletonList(signer))
                .setInputApk(in)
                .setOutputApk(out)
                .setMinSdkVersion(29)
                .setV1SigningEnabled(false)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setV4SigningEnabled(false)
                .build().sign();
    }

    private static byte[] read(ZipFile zip, ZipEntry e) throws IOException {
        if (e == null) throw new IOException("ملف ناقص داخل التطبيق");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream is = zip.getInputStream(e)) { copy(is, out, new byte[8192]); }
        return out.toByteArray();
    }

    static void copy(InputStream in, OutputStream out, byte[] chunk) throws IOException {
        for (int r; (r = in.read(chunk)) > 0; ) out.write(chunk, 0, r);
    }
}
