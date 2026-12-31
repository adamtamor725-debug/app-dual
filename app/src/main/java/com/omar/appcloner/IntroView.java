package com.omar.appcloner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.util.List;

/**
 * Opening film: social apps drop into a cloning machine and numbered copies come out of it.
 * Drawn live on a 360x640 stage, so it is sharp on every screen and follows the light/dark theme.
 */
final class IntroView extends View {
    private static final float W = 360, H = 640, PER_APP = 1.45f, ENDING = 1.2f;
    private static final float[] SLOT_X = {260, 180, 100}; // right to left
    private static final float ICON = 52;

    /** bitmaps[app][0] is the original, [1..3] are its numbered copies. */
    private final Bitmap[][] bitmaps;
    private final Runnable onEnd;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF box = new RectF();
    private final Path hopper = new Path();
    private final int text, sub, accent, onAccent, bg, card;
    private long start;
    private boolean ended;

    /** @param originals full-size icons (IconMaker.SIZE), at least one */
    IntroView(Context c, List<Bitmap[]> originals, Runnable onEnd) {
        super(c);
        bitmaps = originals.toArray(new Bitmap[0][]);
        this.onEnd = onEnd;
        text = c.getColor(R.color.text);
        sub = c.getColor(R.color.sub);
        accent = c.getColor(R.color.accent);
        onAccent = c.getColor(R.color.on_accent);
        bg = c.getColor(R.color.bg);
        card = c.getColor(R.color.card);
        hopper.moveTo(122, 172);
        hopper.lineTo(238, 172);
        hopper.lineTo(218, 204);
        hopper.lineTo(142, 204);
        hopper.close();
        setContentDescription("جهاز يستنسخ تطبيقات التواصل ويخرج منها نسخًا مرقّمة");
    }

    /** Ends the film once, whether it finished or was skipped. */
    void finish() {
        if (ended) return;
        ended = true;
        post(onEnd);
    }

    /** Built-in pictures for phones without social apps: chat, people, camera. */
    static Bitmap sample(int kind) {
        int s = IconMaker.SIZE;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(new int[]{0xFF1FA855, 0xFF2563D9, 0xFFD6336C}[kind]);
        Paint w = new Paint(Paint.ANTI_ALIAS_FLAG);
        w.setColor(Color.WHITE);
        if (kind == 0) {
            c.drawRoundRect(134, 146, 298, 262, 36, 36, w);
            Path tail = new Path();
            tail.moveTo(160, 250);
            tail.lineTo(160, 304);
            tail.lineTo(216, 256);
            tail.close();
            c.drawPath(tail, w);
        } else if (kind == 1) {
            c.drawCircle(184, 176, 34, w);
            c.drawCircle(262, 188, 26, w);
            c.drawRoundRect(126, 222, 242, 292, 34, 34, w);
            c.drawRoundRect(252, 226, 312, 286, 26, 26, w);
        } else {
            w.setStyle(Paint.Style.STROKE);
            w.setStrokeWidth(18);
            c.drawRoundRect(138, 138, 294, 294, 44, 44, w);
            c.drawCircle(216, 216, 38, w);
            w.setStyle(Paint.Style.FILL);
            c.drawCircle(262, 170, 11, w);
        }
        return b;
    }

    @Override protected void onDraw(Canvas c) {
        if (start == 0) start = SystemClock.uptimeMillis();
        float t = (SystemClock.uptimeMillis() - start) / 1000f, total = bitmaps.length * PER_APP + ENDING;
        c.drawColor(bg);
        float scale = Math.min(getWidth() / W, getHeight() / H);
        c.save();
        c.translate((getWidth() - W * scale) / 2, (getHeight() - H * scale) / 2);
        c.scale(scale, scale);

        label(c, getContext().getString(R.string.app_name), 50, 25, text, true);
        boolean done = t > bitmaps.length * PER_APP;
        label(c, done ? "كل نسخة برقمها بين تطبيقاتك" : "ضع التطبيق في الجهاز، واستلم نسخه", 80, 15, sub, false);

        int now = Math.min(bitmaps.length - 1, (int) (t / PER_APP));
        float local = t - now * PER_APP;
        float scan = done ? 0 : span(local, .4f, .9f);
        boolean working = scan > 0 && scan < 1;

        for (int k = 0; k < bitmaps.length; k++) copies(c, k, t - k * PER_APP);
        if (!done) falling(c, bitmaps[now][0], span(local, 0, .4f));
        machine(c, t, working ? (float) Math.sin(t * 70) * 1.6f : 0, scan, working ? bitmaps[now][0] : null);
        c.restore();

        if (t >= total) finish();
        else if (!ended) postInvalidateOnAnimation();
    }

    private void falling(Canvas c, Bitmap b, float k) {
        if (k >= 1) return;
        c.save();
        c.clipRect(0, 0, W, 190); // disappears inside the hopper
        icon(c, b, 180, 122 + 100 * k * k, ICON, Math.min(1, k * 6));
        c.restore();
    }

    private void machine(Canvas c, float t, float shake, float scan, Bitmap inside) {
        c.save();
        c.translate(shake, 0);
        p.setColor(accent);
        p.setAlpha(170);
        c.drawPath(hopper, p);
        p.setColor(accent);
        c.drawRoundRect(70, 200, 290, 382, 26, 26, p);
        c.drawRoundRect(92, 376, 122, 394, 6, 6, p);
        c.drawRoundRect(238, 376, 268, 394, 6, 6, p);

        // Glass window with the app being scanned.
        box.set(132, 222, 228, 318);
        p.setColor(card);
        c.drawRoundRect(box, 18, 18, p);
        if (inside != null) {
            icon(c, inside, 180, 270, 62, 1);
            float x = box.left + 6 + (box.width() - 12) * (.5f - .5f * (float) Math.cos(scan * Math.PI * 4));
            p.setColor(accent);
            p.setAlpha(70);
            c.drawRect(Math.max(box.left, x - 12), box.top + 4, Math.min(box.right, x + 12), box.bottom - 4, p);
            p.setColor(accent);
            c.drawRect(x - 1.5f, box.top + 4, x + 1.5f, box.bottom - 4, p);
        }

        // Turning gear, and three lights that count the copies.
        gear(c, 101, 270, inside != null ? t * 260 : 0);
        for (int i = 0; i < 3; i++) {
            p.setColor(onAccent);
            p.setAlpha(scan > (i + 1) / 4f ? 255 : 80);
            c.drawCircle(259, 246 + i * 24, 7, p);
        }
        p.setColor(bg);
        c.drawRoundRect(104, 344, 256, 358, 7, 7, p);
        c.restore();
    }

    private void gear(Canvas c, float x, float y, float degrees) {
        c.save();
        c.rotate(degrees, x, y);
        p.setColor(onAccent);
        for (int i = 0; i < 8; i++) {
            c.drawRoundRect(x - 3.5f, y - 20, x + 3.5f, y - 10, 2, 2, p);
            c.rotate(45, x, y);
        }
        c.drawCircle(x, y, 14.5f, p);
        p.setColor(accent);
        c.drawCircle(x, y, 6, p);
        c.restore();
    }

    private void copies(Canvas c, int app, float t) {
        for (int i = 0; i < 3; i++) {
            float k = span(t, .85f + i * .12f, 1.3f + i * .12f);
            if (k <= 0) continue;
            float e = 1 - (1 - k) * (1 - k) * (1 - k);
            float x = 180 + (SLOT_X[i] - 180) * e, y = 360 + (436 + app * 68 - 360) * e;
            icon(c, bitmaps[app][i + 1], x, y, ICON * (.35f + .65f * e), 1);
        }
    }

    private void icon(Canvas c, Bitmap b, float x, float y, float size, float alpha) {
        p.setColor(Color.BLACK);
        p.setAlpha(Math.round(alpha * 255));
        box.set(x - size / 2, y - size / 2, x + size / 2, y + size / 2);
        c.drawBitmap(b, null, box, p);
        box.set(132, 222, 228, 318);
    }

    private void label(Canvas c, String s, float y, float size, int color, boolean bold) {
        p.setColor(color);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        p.setTextSize(size);
        c.drawText(s, W / 2, y, p);
    }

    private static float span(float t, float from, float to) {
        return Math.max(0, Math.min(1, (t - from) / (to - from)));
    }
}
