package im.openx.twinspace;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * TwinSpace Modern Design System & Vector Iconography Kit.
 */
public final class UiKit {
    public static final int BG_CANVAS = 0xFF090D16;
    public static final int BG_CARD = 0xFF121826;
    public static final int BG_ELEVATED = 0xFF192236;
    public static final int BG_NAV = 0xFF0D1320;
    public static final int BG_SHEET = 0xFF131B2E;

    public static final int STROKE_SUBTLE = 0xFF1E293B;
    public static final int STROKE_CARD = 0xFF24324A;

    public static final int TEXT_PRIMARY = 0xFFF8FAFC;
    public static final int TEXT_SECONDARY = 0xFF94A3B8;
    public static final int TEXT_MUTED = 0xFF64748B;

    public static final int ACCENT_BRAND = 0xFF3B82F6;
    public static final int ACCENT_CLONE = 0xFF10B981;
    public static final int ACCENT_WORK = 0xFF3B82F6;
    public static final int ACCENT_VAULT = 0xFF8B5CF6;
    public static final int ACCENT_DANGER = 0xFFEF4444;

    public static final int ICON_TAB_CLONES = 1;
    public static final int ICON_TAB_ADD = 2;
    public static final int ICON_TAB_SPACES = 3;
    public static final int ICON_TAB_AI = 4;
    public static final int ICON_SEARCH = 5;
    public static final int ICON_MORE_DOTS = 6;

    private UiKit() {}

    public static int dp(Context ctx, float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable shape(int fillArgb, int strokeArgb, int strokeWidthPx, float radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillArgb);
        gd.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0 && strokeArgb != 0) {
            gd.setStroke(strokeWidthPx, strokeArgb);
        }
        return gd;
    }

    public static GradientDrawable gradientShape(int startArgb, int endArgb, int strokeArgb, int strokeWidthPx, float radiusPx) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{startArgb, endArgb}
        );
        gd.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0 && strokeArgb != 0) {
            gd.setStroke(strokeWidthPx, strokeArgb);
        }
        return gd;
    }

    public static Drawable rippleSurface(int fillArgb, int strokeArgb, int strokeWidthPx, float radiusPx) {
        GradientDrawable content = shape(fillArgb, strokeArgb, strokeWidthPx, radiusPx);
        GradientDrawable mask = shape(Color.WHITE, 0, 0, radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(0x26FFFFFF), content, mask);
    }

    public static Drawable rippleGradient(int startArgb, int endArgb, float radiusPx) {
        GradientDrawable content = gradientShape(startArgb, endArgb, 0, 0, radiusPx);
        GradientDrawable mask = shape(Color.WHITE, 0, 0, radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, mask);
    }

    public static Drawable navIcon(Context ctx, int kind, int color, float sizeDp) {
        int px = dp(ctx, sizeDp);
        return new VectorCanvasDrawable(kind, color, px);
    }

    /**
     * Builds a sleek Android 16 bottom sheet dialog with rounded top corners and a drag handle.
     */
    public static SheetHandle createBottomSheet(Activity activity) {
        final Dialog dlg = new Dialog(activity);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout outer = new LinearLayout(activity);
        outer.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(BG_SHEET);
        float r = dp(activity, 24);
        sheetBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheetBg.setStroke(Math.max(1, dp(activity, 1)), STROKE_CARD);
        outer.setBackground(sheetBg);
        outer.setPadding(dp(activity, 18), dp(activity, 10), dp(activity, 18), dp(activity, 26));

        // Top drag indicator bar
        View grabber = new View(activity);
        grabber.setBackground(shape(0xFF475569, 0, 0, dp(activity, 3)));
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(dp(activity, 38), dp(activity, 4));
        gLp.gravity = Gravity.CENTER_HORIZONTAL;
        gLp.bottomMargin = dp(activity, 14);
        grabber.setLayoutParams(gLp);
        outer.addView(grabber);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        outer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dlg.setContentView(outer);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(shape(Color.TRANSPARENT, 0, 0, 0));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            WindowManager.LayoutParams attrs = w.getAttributes();
            attrs.dimAmount = 0.64f;
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setAttributes(attrs);
        }

        SheetHandle sh = new SheetHandle();
        sh.dialog = dlg;
        sh.body = body;
        return sh;
    }

    public static final class SheetHandle {
        public Dialog dialog;
        public LinearLayout body;
    }

    /**
     * Friendly category classification for instant app discovery in Add Clone tab.
     */
    public static String classifyAppCategory(String pkg, String label) {
        String p = pkg != null ? pkg.toLowerCase() : "";
        String l = label != null ? label.toLowerCase() : "";
        if (p.contains("tencent.mm") || p.contains("mobileqq") || p.contains("weibo")
                || p.contains("xingin.xhs") || p.contains("twitter") || p.contains("telegram")
                || p.contains("whatsapp") || p.contains("discord") || l.contains("微信")
                || l.contains("小红书") || l.contains("微博")) {
            return "社交聊天";
        }
        if (p.contains("wework") || p.contains("lark") || p.contains("dingtalk")
                || p.contains("wps") || p.contains("gm") || p.contains("work")
                || p.contains("meeting") || l.contains("办公") || l.contains("会议")
                || l.contains("飞书") || l.contains("钉钉") || l.contains("企微")) {
            return "办公协作";
        }
        if (p.contains("openai") || p.contains("claude") || p.contains("bard")
                || p.contains("gemini") || p.contains("openai") || p.contains("claude")
                || p.contains("deepseek") || p.contains("kimi") || p.contains("doubao")
                || l.contains("ai") || l.contains("gpt") || l.contains("智")) {
            return "AI 与工具";
        }
        if (p.contains("alipay") || p.contains("meituan") || p.contains("dianping")
                || p.contains("didi") || p.contains("ctrip") || p.contains("minimap")
                || p.contains("taobao") || p.contains("jingdong") || p.contains("pinduoduo")
                || l.contains("地图") || l.contains("支付") || l.contains("出行")) {
            return "生活消费";
        }
        if (p.contains("aweme") || p.contains("music") || p.contains("bilibili")
                || p.contains("lemon.lv") || p.contains("video") || p.contains("frame")
                || p.contains("ywapp") || l.contains("音乐") || l.contains("视频")
                || l.contains("抖音") || l.contains("剪映") || l.contains("相机")) {
            return "影音内容";
        }
        return "AI 与工具";
    }

    /**
     * Crisp anti-aliased custom vector icon drawable.
     */
    private static final class VectorCanvasDrawable extends Drawable {
        private final int kind;
        private final int color;
        private final int sizePx;
        private final Paint strokePaint;
        private final Paint fillPaint;

        VectorCanvasDrawable(int kind, int color, int sizePx) {
            this.kind = kind;
            this.color = color;
            this.sizePx = sizePx;

            strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setColor(color);
            strokePaint.setStrokeWidth(Math.max(2.2f, sizePx * 0.088f));
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);

            fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(color);
        }

        @Override
        public int getIntrinsicWidth() { return sizePx; }

        @Override
        public int getIntrinsicHeight() { return sizePx; }

        @Override
        public void draw(Canvas c) {
            float w = getBounds().width() > 0 ? getBounds().width() : sizePx;
            float h = getBounds().height() > 0 ? getBounds().height() : sizePx;
            float ox = getBounds().left;
            float oy = getBounds().top;

            if (kind == ICON_TAB_CLONES) {
                // Overlapping twin rounded squares
                float r = w * 0.16f;
                RectF back = new RectF(ox + w * 0.34f, oy + h * 0.14f, ox + w * 0.86f, oy + h * 0.66f);
                RectF front = new RectF(ox + w * 0.14f, oy + h * 0.34f, ox + w * 0.66f, oy + h * 0.86f);
                Paint backPaint = new Paint(strokePaint);
                backPaint.setAlpha(155);
                c.drawRoundRect(back, r, r, backPaint);
                // Clear overlap interior slightly with filled semi-opaque or crisp stroke
                c.drawRoundRect(front, r, r, strokePaint);
                c.drawCircle(front.centerX(), front.centerY(), w * 0.065f, fillPaint);
            } else if (kind == ICON_TAB_ADD) {
                // Rounded squircle with crisp '+' inside
                float r = w * 0.24f;
                RectF box = new RectF(ox + w * 0.15f, oy + h * 0.15f, ox + w * 0.85f, oy + h * 0.85f);
                c.drawRoundRect(box, r, r, strokePaint);
                c.drawLine(ox + w * 0.50f, oy + h * 0.33f, ox + w * 0.50f, oy + h * 0.67f, strokePaint);
                c.drawLine(ox + w * 0.33f, oy + h * 0.50f, ox + w * 0.67f, oy + h * 0.50f, strokePaint);
            } else if (kind == ICON_TAB_SPACES) {
                // Stacked 3-layer isometric diamond/shield planes
                Path top = new Path();
                top.moveTo(ox + w * 0.50f, oy + h * 0.15f);
                top.lineTo(ox + w * 0.86f, oy + h * 0.34f);
                top.lineTo(ox + w * 0.50f, oy + h * 0.52f);
                top.lineTo(ox + w * 0.14f, oy + h * 0.34f);
                top.close();
                c.drawPath(top, strokePaint);

                Path mid = new Path();
                mid.moveTo(ox + w * 0.15f, oy + h * 0.52f);
                mid.lineTo(ox + w * 0.50f, oy + h * 0.69f);
                mid.lineTo(ox + w * 0.85f, oy + h * 0.52f);
                c.drawPath(mid, strokePaint);

                Path bot = new Path();
                bot.moveTo(ox + w * 0.15f, oy + h * 0.68f);
                bot.lineTo(ox + w * 0.50f, oy + h * 0.85f);
                bot.lineTo(ox + w * 0.85f, oy + h * 0.68f);
                c.drawPath(bot, strokePaint);
            } else if (kind == ICON_TAB_AI) {
                // 4-point AI star-spark + mini companion spark
                drawSpark(c, ox + w * 0.46f, oy + h * 0.53f, w * 0.34f, fillPaint);
                Paint sub = new Paint(fillPaint);
                sub.setAlpha(190);
                drawSpark(c, ox + w * 0.77f, oy + h * 0.24f, w * 0.14f, sub);
            } else if (kind == ICON_SEARCH) {
                float cx = ox + w * 0.44f;
                float cy = oy + h * 0.44f;
                float rad = w * 0.26f;
                c.drawCircle(cx, cy, rad, strokePaint);
                c.drawLine(cx + rad * 0.72f, cy + rad * 0.72f, ox + w * 0.83f, oy + h * 0.83f, strokePaint);
            } else if (kind == ICON_MORE_DOTS) {
                float cy = oy + h * 0.50f;
                float dr = Math.max(2.2f, w * 0.075f);
                c.drawCircle(ox + w * 0.26f, cy, dr, fillPaint);
                c.drawCircle(ox + w * 0.50f, cy, dr, fillPaint);
                c.drawCircle(ox + w * 0.74f, cy, dr, fillPaint);
            }
        }

        private void drawSpark(Canvas c, float cx, float cy, float r, Paint p) {
            Path path = new Path();
            float k = r * 0.24f;
            path.moveTo(cx, cy - r);
            path.quadTo(cx + k, cy - k, cx + r, cy);
            path.quadTo(cx + k, cy + k, cx, cy + r);
            path.quadTo(cx - k, cy + k, cx - r, cy);
            path.quadTo(cx - k, cy - k, cx, cy - r);
            path.close();
            c.drawPath(path, p);
        }

        @Override
        public void setAlpha(int alpha) {
            strokePaint.setAlpha(alpha);
            fillPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            strokePaint.setColorFilter(colorFilter);
            fillPaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
