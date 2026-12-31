package com.omar.appcloner;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Locale;

/** Draws the icons of copies: original or chosen picture, optional colour, and the copy number. */
final class IconMaker {
    /** Full adaptive layer (108dp at 4x); launchers show only the middle VISIBLE pixels of it. */
    static final int SIZE = 432, VISIBLE = 288;

    /** What the user chose for one copy. */
    static final class Look {
        Bitmap image;   // SIZE x SIZE, or null for the original icon
        int color;      // 0 for the original colours
        int corner;     // place of the number: 0 bottom right, 1 bottom left, 2 top right, 3 top left
        String name;    // null for the usual name with the copy number

        static Look load(Context c, String pkg) {
            Look l = new Look();
            l.color = prefs(c).getInt(pkg, 0);
            l.corner = prefs(c).getInt(pkg + "/corner", 0);
            l.name = prefs(c).getString(pkg + "/name", null);
            File f = file(c, pkg);
            if (f.exists()) l.image = BitmapFactory.decodeFile(f.getPath());
            return l;
        }

        void save(Context c, String pkg) throws IOException {
            prefs(c).edit().putInt(pkg, color).putInt(pkg + "/corner", corner).putString(pkg + "/name", name).apply();
            File f = file(c, pkg);
            if (image == null) {
                f.delete();
                return;
            }
            f.getParentFile().mkdirs();
            try (OutputStream o = new FileOutputStream(f)) { o.write(png(image)); }
        }

        private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("icon_colors", 0); }

        private static File file(Context c, String pkg) { return new File(c.getFilesDir(), "icons/" + pkg + ".png"); }
    }

    private IconMaker() {}

    /** @param n copy number for the badge, or 0 for no badge */
    static Bitmap render(Drawable icon, String title, Look look, int n) {
        Bitmap b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.WHITE); // never transparent, or launchers show black
        if (look.image != null) c.drawBitmap(look.image, 0, 0, null);
        else drawOriginal(c, icon, title);
        if (look.color != 0) recolor(b, look.color);
        if (n > 0) badge(c, n, look.corner);
        return b;
    }

    private static void drawOriginal(Canvas c, Drawable icon, String title) {
        Drawable d = icon == null || icon.getConstantState() == null ? icon : icon.getConstantState().newDrawable().mutate();
        if (d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable a = (AdaptiveIconDrawable) d;
            for (Drawable layer : new Drawable[]{a.getBackground(), a.getForeground()}) {
                if (layer == null) continue;
                layer.setBounds(0, 0, SIZE, SIZE);
                layer.draw(c);
            }
        } else if (d != null) {
            d.setBounds(90, 90, SIZE - 90, SIZE - 90);
            d.draw(c);
        } else {
            c.drawColor(0xFF0B7A66);
            Paint p = textPaint(170);
            String first = title.isEmpty() ? "•" : title.substring(0, title.offsetByCodePoints(0, 1));
            c.drawText(first.toUpperCase(Locale.ROOT), SIZE / 2f, 275, p);
        }
    }

    /** As far into the corner as a round launcher mask allows, to leave the picture clear. */
    private static void badge(Canvas c, int n, int corner) {
        Paint p = textPaint(n > 9 ? 44 : 56);
        float x = corner % 2 == 0 ? 288 : SIZE - 288, y = corner < 2 ? 288 : SIZE - 288;
        c.drawCircle(x, y, 45, p);
        p.setColor(0xFFD3212C);
        c.drawCircle(x, y, 38, p);
        p.setColor(Color.WHITE);
        c.drawText(String.valueOf(n), x, y - (p.ascent() + p.descent()) / 2, p);
    }

    private static Paint textPaint(float size) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(size);
        return p;
    }

    /** The icon's main colour becomes the new one while white and black stay; a black-and-white logo becomes white on colour. */
    private static void recolor(Bitmap b, int color) {
        int[] px = new int[SIZE * SIZE];
        b.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
        // Typical saturation and brightness of the coloured parts, weighted by how colourful they are.
        double chroma = 0, sat = 0, val = 0, light = 0;
        for (int c : px) {
            int hi = max(c), d = hi - min(c);
            light += hi;
            if (d == 0) continue;
            chroma += d;
            sat += d * (d / (double) hi);
            val += d * (hi / 255.0);
        }
        boolean gray = chroma / px.length < 12, invert = gray && light / px.length > 127;
        sat /= Math.max(chroma, 1);
        val /= Math.max(chroma, 1);
        int r = Color.red(color), g = Color.green(color), bl = Color.blue(color);
        for (int i = 0; i < px.length; i++) {
            int hi = max(px[i]);
            double tint, bright = 1;
            if (gray) {
                tint = (invert ? hi : 255 - hi) / 255.0;
            } else {
                tint = hi == 0 ? 0 : Math.min(1, (hi - min(px[i])) / (hi * sat));
                // Colours get the chosen brightness; greys keep their own.
                bright = Math.min(1, hi / 255.0 / (tint * val + 1 - tint));
            }
            px[i] = Color.rgb((int) (bright * (255 - (255 - r) * tint)), (int) (bright * (255 - (255 - g) * tint)),
                    (int) (bright * (255 - (255 - bl) * tint)));
        }
        b.setPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
    }
    private static int max(int c) { return Math.max(Color.red(c), Math.max(Color.green(c), Color.blue(c))); }

    private static int min(int c) { return Math.min(Color.red(c), Math.min(Color.green(c), Color.blue(c))); }

    /** Reads a picked picture so its middle square fills the visible part of the icon. */
    static Bitmap fromPicture(Context c, Uri uri) throws IOException {
        Bitmap src = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), uri), (d, info, s) -> {
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int side = Math.min(info.getSize().getWidth(), info.getSize().getHeight());
            d.setTargetSampleSize(Math.max(1, side / SIZE));
        });
        int side = Math.min(src.getWidth(), src.getHeight());
        Rect square = new Rect((src.getWidth() - side) / 2, (src.getHeight() - side) / 2,
                (src.getWidth() + side) / 2, (src.getHeight() + side) / 2);
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.drawColor(Color.WHITE);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(src, square, new Rect(0, 0, SIZE, SIZE), p); // bleed outside the visible part
        int m = (SIZE - VISIBLE) / 2 - 4;
        p.setColor(Color.WHITE);
        canvas.drawRect(m, m, SIZE - m, SIZE - m, p);
        canvas.drawBitmap(src, square, new Rect(m, m, SIZE - m, SIZE - m), p);
        return out;
    }

    /** The icon as a launcher shows it, for previews. */
    static Bitmap masked(Bitmap full, int px) {
        Bitmap out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Path shape = new Path();
        shape.addRoundRect(new RectF(0, 0, px, px), px * .28f, px * .28f, Path.Direction.CW);
        c.clipPath(shape);
        int m = (SIZE - VISIBLE) / 2;
        c.drawBitmap(full, new Rect(m, m, SIZE - m, SIZE - m), new Rect(0, 0, px, px), new Paint(Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    static byte[] png(Bitmap b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, out);
        return out.toByteArray();
    }
}
