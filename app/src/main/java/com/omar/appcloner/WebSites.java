package com.omar.appcloner;

import android.net.Uri;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Services that can be copied through their website, and the package names used for those copies. */
final class WebSites {
    static final String SHELL_PKG = "com.omar.webshell";

    static final class Site {
        final String url;
        final boolean desktop;
        Site(String url, boolean desktop) { this.url = url; this.desktop = desktop; }
    }

    private static final Map<String, Site> SITES = new LinkedHashMap<>();
    static {
        Site wa = new Site("https://web.whatsapp.com/", true);
        SITES.put("com.whatsapp", wa);
        SITES.put("com.whatsapp.w4b", wa);
        SITES.put("com.facebook.katana", new Site("https://m.facebook.com/", false));
        SITES.put("com.facebook.lite", new Site("https://m.facebook.com/", false));
        SITES.put("com.facebook.orca", new Site("https://www.facebook.com/messages/", true));
        SITES.put("com.instagram.android", new Site("https://www.instagram.com/", false));
        SITES.put("org.telegram.messenger", new Site("https://web.telegram.org/k/", false));
        SITES.put("org.telegram.messenger.web", new Site("https://web.telegram.org/k/", false));
        SITES.put("com.twitter.android", new Site("https://x.com/", false));
        SITES.put("com.zhiliaoapp.musically", new Site("https://www.tiktok.com/", false));
        SITES.put("com.snapchat.android", new Site("https://web.snapchat.com/", true));
        SITES.put("com.linkedin.android", new Site("https://www.linkedin.com/", false));
        SITES.put("com.reddit.frontpage", new Site("https://www.reddit.com/", false));
        SITES.put("com.discord", new Site("https://discord.com/app", true));
        SITES.put("com.pinterest", new Site("https://www.pinterest.com/", false));
    }

    private WebSites() {}

    /** Supported apps, best known first. */
    static Set<String> packages() { return SITES.keySet(); }

    static Site forPackage(String pkg) { return SITES.get(pkg); }

    static boolean isWhatsApp(String pkg) { return pkg.equals("com.whatsapp") || pkg.equals("com.whatsapp.w4b"); }

    /** Package prefix of web copies of an app; ".cloneN" is added per copy. */
    static String basePackage(String pkg) { return SHELL_PKG + "." + pkg; }

    /** Same for a site the user typed. Every label is prefixed so it is a valid Java identifier. */
    static String basePackage(Uri url) {
        StringBuilder sb = new StringBuilder(SHELL_PKG + ".site");
        for (String s : url.getHost().toLowerCase(Locale.US).split("\\.")) {
            sb.append(".s").append(s.replaceAll("[^a-z0-9]", "_"));
        }
        return sb.toString();
    }

    static boolean isWebCopy(String pkg) { return pkg.startsWith(SHELL_PKG + "."); }
}