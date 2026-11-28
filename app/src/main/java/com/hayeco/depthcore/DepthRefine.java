package com.hayeco.depthcore;

import java.util.Arrays;

/**
 * 把模型输出的低分辨率相对深度变成可以直接给着色器用的全分辨率 [0,1] 深度。
 * 逻辑与桌面原型 depth3d/prototype.py 的 normalise + refine 一致：
 *
 *   百分位归一化(2/98) -> 低分辨率 3x3 高斯 -> 双线性放大
 *   -> 用图像亮度做引导滤波(r=6, eps=1e-3) 贴边
 *   -> 高频文字区改用大半径自引导滤波(r=12, eps=4e-3) 压平，避免字被"掰弯"
 *
 * 1.6.20：同一分辨率下，中间缓冲放在 [Scratch] 里复用。原来一次精修要新分配约 13 MB 的 float 数组，6~8 Hz 下每秒几十 MB，
 * ART 的 GC 会周期性卡一下（手机眼镜上看着就是画面每隔一两秒顿一下）；复用之后同一分辨率下不再分配，只有返回的 8 位深度
 * 每张新分配。
 */
public final class DepthRefine {

    private DepthRefine() {
    }

    /** 1.6.20：精修用的可复用缓冲。只在推理线程使用，不是线程安全的；分辨率不变时习惯后不再分配。 */
    public static final class Scratch {
        /** 1.6.25: [normalise]'s histogram, reused between maps. */
        int[] hist;
        float[] normalised;
        float[] gaussTmp;
        float[] luma;
        /** 1.6.38: [lumaOfLow]'s decimated luma, for [refineLow]'s model-res passes. */
        float[] lumaLow;
        float[] up;
        float[] merged;
        float[] mask;
        float[] energy;
        float[] guided1;
        float[] guided2;
        float[] mI, mP, mII, mIP, ii, ip, a, b, ma, mb;
        /** 1.6.22: the last mask's largest value; 0 or so means no text to flatten, so the second pass is skipped. */
        float maskMax;
        /**
         * 1.6.28: [normalise]'s 2 %/98 % points as last drawn, eased from map to map. Taken raw, every new map rescaled the
         * whole depth by a slightly different pair, so the picture's parallax pumped in and out on a still scene (the
         * glasses: "the depth itself moves"). NaN starts over, which [resetBounds] does after a cut.
         */
        float lo = Float.NaN;
        float hi = Float.NaN;
        /**
         * 1.6.31: the eased pair's spread as last used. A dark app page makes the model output nearly one value, and stretching
         * that by its own 2 %/98 % points turned INT8 noise into a map that flipped frame to frame (measured on the glasses:
         * the same menu's left side went 42 -> 104 of 255, the right 65 -> 41). Below [DepthRefine.FLAT_RANGE] the map is
         * not shown at all, so a menu keeps the depth it had.
         */
        public float range = 1f;
        final Box box = new Box();

        public void resetBounds() {
            lo = Float.NaN;
            hi = Float.NaN;
        }
    }

    /** 百分位归一化：p2/p98 映射到 0..1，超出部分截断。 */
    public static float[] normalise(float[] disp) {
        return normalise(disp, new Scratch());
    }

    static float[] normalise(float[] disp, Scratch s) {
        int n = disp.length;
        // 1.6.25: p2/p98 from a 512-bin histogram instead of sorting every depth value: at the highest detail the sort was
        // about a third of the refine (47-53 ms measured on the Edge S30), and the two points only set the contrast, where
        // a bin's width cannot be seen.
        float min = disp[0], max = disp[0];
        for (int i = 1; i < n; i++) {
            float v = disp[i];
            if (v < min) min = v;
            if (v > max) max = v;
        }
        float range = max - min;
        float lo = min, hi = min + 1e-4f;
        if (range >= 1e-4f) {
            int[] hist = s.hist;
            if (hist == null) {
                hist = new int[HIST_BINS];
                s.hist = hist;
            } else {
                Arrays.fill(hist, 0);
            }
            float k = (HIST_BINS - 1) / range;
            for (int i = 0; i < n; i++) hist[(int) ((disp[i] - min) * k)]++;
            lo = min + binAt(hist, (int) Math.floor(0.02 * (n - 1))) / k;
            hi = min + binAt(hist, (int) Math.ceil(0.98 * (n - 1))) / k;
            // 1.6.28: eased, not taken raw: each map's own pair rescaled the whole depth a little and the picture's parallax
            // pumped with it (the glasses: "the depth itself moves").
            if (Float.isNaN(s.lo)) {
                s.lo = lo;
                s.hi = hi;
            } else {
                s.lo += (lo - s.lo) * BOUNDS_LEAN;
                s.hi += (hi - s.hi) * BOUNDS_LEAN;
            }
            lo = s.lo;
            hi = s.hi;
        }
        if (hi - lo < 1e-4f) hi = lo + 1e-4f;
        s.range = hi - lo;
        float[] out = ensure(s.normalised, n);
        s.normalised = out;
        float inv = 1f / (hi - lo);
        for (int i = 0; i < n; i++) {
            float v = (disp[i] - lo) * inv;
            out[i] = v < 0f ? 0f : (v > 1f ? 1f : v);
        }
        return out;
    }

    /** 1.6.25: the bins of [normalise]'s histogram. */
    private static final int HIST_BINS = 512;

    /** 1.6.28: how much of a map's own 2 %/98 % points [normalise] takes over the eased pair, per map. */
    private static final float BOUNDS_LEAN = 0.12f;

    /**
     * 1.6.31: below this spread the model's output is one value plus noise (a dark app page), and a map made of it is noise:
     * PanelDepth keeps the map that is up instead of showing it.
     */
    public static final float FLAT_RANGE = 0.02f;

    /** The bin the [at]-th value (0-based, in ascending order) falls in. */
    private static int binAt(int[] hist, int at) {
        int seen = 0;
        for (int b = 0; b < hist.length; b++) {
            seen += hist[b];
            if (seen > at) return b;
        }
        return hist.length - 1;
    }

    /**
     * @param rgb   精修分辨率下的 ARGB 像素（行优先）
     * @param w,h   精修分辨率
     * @param disp  模型输出，mw*mh
     * @return 全分辨率深度 [0,1]，近=1
     */
    public static float[] refine(int[] rgb, int w, int h, float[] disp, int mw, int mh) {
        return refine(rgb, w, h, disp, mw, mh, new Scratch());
    }

    /**
     * 1.6.20：用 [s] 的缓冲做一次精修。返回的数组归 [s] 所有，下一次调用会覆盖它，调用方要在下一次之前用完
     * （PanelDepth 当场转成 8 位图，所以没问题）。
     */
    public static float[] refine(int[] rgb, int w, int h, float[] disp, int mw, int mh, Scratch s) {
        int n = w * h;
        float[] d01 = normalise(disp, s);
        gauss3(d01, mw, mh, s);

        float[] luma = lumaOf(rgb, w, h, s);
        float[] up = upsample(d01, mw, mh, w, h, s);
        float[] d = ensure(s.guided1, n);
        s.guided1 = d;
        d = guided(luma, up, w, h, 6, 1e-3f, s, d);
        float[] mask = textMask(luma, w, h, s);
        // 1.6.22: the text-flattening pass only shows where the mask is above zero (merged below multiplies it in). A
        // picture with no high-frequency text at all (most video) skips it, about 40 % of the refine, and looks the same.
        float[] flat = d;
        if (s.maskMax > 0.02f) {
            flat = ensure(s.guided2, n);
            s.guided2 = flat;
            flat = guided(d, d, w, h, 12, 4e-3f, s, flat);
        }

        float[] merged = ensure(s.merged, n);
        s.merged = merged;
        for (int i = 0; i < n; i++) {
            float v = d[i] * (1f - mask[i]) + flat[i] * mask[i];
            merged[i] = v < 0f ? 0f : (v > 1f ? 1f : v);
        }
        return merged;
    }

    /**
     * 1.6.38: the same refine, but the guided passes run at the model's own resolution and the result is not upsampled —
     * the warp shader's bilinear sampling does that. For a GPU map the CPU side then only normalises, blurs and guides
     * the model's output (a tenth of the readback-res refine), which is what lets the phone sustain 30 Hz maps. The
     * radii scale with the model width, so the filter covers the same part of the picture as [refine]'s.
     *
     * 1.6.47: the radii grew (mw/48 and mw/24 instead of mw/96 and mw/48): Depth-Anything is a ViT, and its depth comes
     * out as a grid of 14-pixel patches, which a radius of 2 could not smooth — the glasses read the map as "blocks
     * with mismatched depths". A radius of 5 now spans most of a patch, and the luma guide keeps the edges the picture
     * has. The cost stays small (a few ms at 280x154).
     *
     * 1.6.49: the radii are back to mw/96 and mw/48. On the glasses the wider guided pass flattened the map where the
     * picture's luma varies little (most of a video's background): its depth came out nearly one value, so the window
     * read flat — "no 3D at all, whatever the settings". The ViT's patch grid is still smoothed (a 3 px radius spans
     * most of a patch) and the luma guide still keeps the edges; the depth between them is the model's own.
     *
     * 1.6.50: the radii grow again, to mw/32 and mw/16. On the test phone's glasses the mw/96 map read as the model's
     * 14 px ViT patches — every patch a step in the picture's shift, which at full strength read as "the picture
     * bends, worse than before, and even at the least strength a little". The luma guide keeps the picture's edges;
     * the guided pass now spans most of a patch row so the shift reads smooth.
     */
    public static float[] refineLow(int[] rgb, int w, int h, float[] disp, int mw, int mh, Scratch s) {
        float[] d01 = normalise(disp, s);
        gauss3(d01, mw, mh, s);

        float[] luma = lumaOfLow(rgb, w, h, mw, mh, s);
        float[] d = ensure(s.guided1, mw * mh);
        s.guided1 = d;
        int r1 = Math.max(4, mw / 32);
        d = guided(luma, d01, mw, mh, r1, 1e-3f, s, d);
        float[] mask = textMask(luma, mw, mh, s);
        float[] flat = d;
        if (s.maskMax > 0.02f) {
            flat = ensure(s.guided2, mw * mh);
            s.guided2 = flat;
            int r2 = Math.max(8, mw / 16);
            flat = guided(d, d, mw, mh, r2, 4e-3f, s, flat);
        }

        int n = mw * mh;
        float[] merged = ensure(s.merged, n);
        s.merged = merged;
        for (int i = 0; i < n; i++) {
            float v = d[i] * (1f - mask[i]) + flat[i] * mask[i];
            merged[i] = v < 0f ? 0f : (v > 1f ? 1f : v);
        }
        return merged;
    }

    /**
     * 1.6.38: the readback's luma, decimated into the model's grid by point sampling. The guided filter then snaps the
     * depth to the picture's edges at the resolution the model saw them, which is what the warp shows anyway.
     */
    private static float[] lumaOfLow(int[] rgb, int w, int h, int mw, int mh, Scratch s) {
        int n = mw * mh;
        float[] luma = ensure(s.lumaLow, n);
        s.lumaLow = luma;
        float kx = (float) w / mw, ky = (float) h / mh;
        for (int y = 0; y < mh; y++) {
            int row = (int) (y * ky) * w;
            for (int x = 0; x < mw; x++) {
                int c = rgb[row + (int) (x * kx)];
                luma[y * mw + x] = (0.299f * ((c >> 16) & 0xFF) + 0.587f * ((c >> 8) & 0xFF) + 0.114f * (c & 0xFF)) / 255f;
            }
        }
        return luma;
    }

    /**
     * 1.6.39: the minimum a GPU map needs before the shader sees it: normalise (the eased 2 %/98 % points) and a small
     * blur, nothing else. The guided passes cost 10 ms of the 13 ms [refineLow] takes, and at 30 Hz the map is a frame
     * old, not a keyframe the picture moves under: the near-3 shader taps and the fade carry the edges between maps.
     * About 2 ms a map.
     */
    public static float[] refineFast(float[] disp, int mw, int mh, Scratch s) {
        float[] d01 = normalise(disp, s);
        gauss3(d01, mw, mh, s);
        return d01;
    }

    /** 深度转 8 位灰度纹理数据。8 位在一帧最多 25 px 的视差下只有 0.05 px 的台阶，看不出来。 */
    public static byte[] toLuma8(float[] d) {
        byte[] out = new byte[d.length];
        for (int i = 0; i < d.length; i++) {
            int v = (int) Math.round(d[i] * 255f);
            out[i] = (byte) (v < 0 ? 0 : (v > 255 ? 255 : v));
        }
        return out;
    }

    // ------------------------------------------------------------------ 基础滤波

    /** 缓冲按当前分辨率精确分配：同一分辨率下次次复用，换分辨率时重建（每个尺寸只发生一次）。 */
    private static float[] ensure(float[] a, int n) {
        return (a != null && a.length == n) ? a : new float[n];
    }

    static int mirror(int i, int n) {
        if (n == 1) return 0;
        if (i < 0) i = -i;
        if (i >= n) i = 2 * n - 2 - i;
        if (i < 0) i = 0;
        if (i >= n) i = n - 1;
        return i;
    }

    /** 可分离盒式滤波（reflect-101 边界），O(N)。允许 out 与 in 同一个数组。 */
    static final class Box {
        private float[] tmp;
        private float[] pad;

        void run(float[] in, float[] out, int w, int h, int r) {
            int k = 2 * r + 1;
            if (tmp == null || tmp.length < w * h) tmp = new float[w * h];
            int padW = w + 2 * r, padH = h + 2 * r;
            if (pad == null || pad.length < Math.max(padW, padH)) pad = new float[Math.max(padW, padH)];
            float inv = 1f / k;

            for (int y = 0; y < h; y++) {
                int row = y * w;
                for (int i = 0; i < padW; i++) pad[i] = in[row + mirror(i - r, w)];
                float sum = 0f;
                for (int i = 0; i < k; i++) sum += pad[i];
                tmp[row] = sum * inv;
                for (int x = 1; x < w; x++) {
                    sum += pad[x + k - 1] - pad[x - 1];
                    tmp[row + x] = sum * inv;
                }
            }

            for (int x = 0; x < w; x++) {
                for (int i = 0; i < padH; i++) pad[i] = tmp[mirror(i - r, h) * w + x];
                float sum = 0f;
                for (int i = 0; i < k; i++) sum += pad[i];
                out[x] = sum * inv;
                for (int y = 1; y < h; y++) {
                    sum += pad[y + k - 1] - pad[y - 1];
                    out[y * w + x] = sum * inv;
                }
            }
        }
    }

    /** 引导滤波：让 src 跟着 guide 的边沿走，而不是保留自己的块状边界。结果写进 [out]，返回它。 */
    static float[] guided(float[] guide, float[] src, int w, int h, int r, float eps, Scratch s, float[] out) {
        int n = w * h;
        float[] mI = ensure(s.mI, n);
        float[] mP = ensure(s.mP, n);
        float[] mII = ensure(s.mII, n);
        float[] mIP = ensure(s.mIP, n);
        s.mI = mI;
        s.mP = mP;
        s.mII = mII;
        s.mIP = mIP;
        Box bf = s.box;
        bf.run(guide, mI, w, h, r);
        bf.run(src, mP, w, h, r);
        float[] ii = ensure(s.ii, n);
        float[] ip = ensure(s.ip, n);
        s.ii = ii;
        s.ip = ip;
        for (int i = 0; i < n; i++) {
            ii[i] = guide[i] * guide[i];
            ip[i] = guide[i] * src[i];
        }
        bf.run(ii, mII, w, h, r);
        bf.run(ip, mIP, w, h, r);

        float[] a = ensure(s.a, n);
        float[] b = ensure(s.b, n);
        s.a = a;
        s.b = b;
        for (int i = 0; i < n; i++) {
            float var = mII[i] - mI[i] * mI[i];
            if (var < 0f) var = 0f;
            float cov = mIP[i] - mI[i] * mP[i];
            a[i] = cov / (var + eps);
            b[i] = mP[i] - a[i] * mI[i];
        }
        float[] ma = ensure(s.ma, n);
        float[] mb = ensure(s.mb, n);
        s.ma = ma;
        s.mb = mb;
        bf.run(a, ma, w, h, r);
        bf.run(b, mb, w, h, r);

        for (int i = 0; i < n; i++) out[i] = ma[i] * guide[i] + mb[i];
        return out;
    }

    /** 3x3 高斯 [1 2 1]，边界钳制。 */
    static void gauss3(float[] d, int w, int h, Scratch s) {
        float[] t = ensure(s.gaussTmp, w * h);
        s.gaussTmp = t;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int l = row + (x > 0 ? x - 1 : 0);
                int r = row + (x < w - 1 ? x + 1 : w - 1);
                t[row + x] = (d[l] + 2f * d[row + x] + d[r]) * 0.25f;
            }
        }
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                int u = (y > 0 ? y - 1 : 0) * w + x;
                int dn = (y < h - 1 ? y + 1 : h - 1) * w + x;
                d[y * w + x] = (t[u] + 2f * t[y * w + x] + t[dn]) * 0.25f;
            }
        }
    }

    /** 高频能量（拉普拉斯绝对值的盒式平均），再按 t0/t1 软阈值成 0..1 的"这里可能是字"掩膜。 */
    static float[] textMask(float[] luma, int w, int h, Scratch s) {
        int n = w * h;
        float[] e = ensure(s.energy, n);
        s.energy = e;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int up = (y > 0 ? y - 1 : 0) * w;
            int dn = (y < h - 1 ? y + 1 : h - 1) * w;
            for (int x = 0; x < w; x++) {
                int l = row + (x > 0 ? x - 1 : 0);
                int r = row + (x < w - 1 ? x + 1 : w - 1);
                float v = 4f * luma[row + x] - luma[l] - luma[r] - luma[up + x] - luma[dn + x];
                e[row + x] = Math.abs(v);
            }
        }
        s.box.run(e, e, w, h, 3);

        final float t0 = 0.012f, t1 = 0.050f;
        float[] m = ensure(s.mask, n);
        s.mask = m;
        float max = 0f;
        for (int i = 0; i < n; i++) {
            float v = (e[i] - t0) / (t1 - t0);
            v = v < 0f ? 0f : (v > 1f ? 1f : v);
            m[i] = v;
            if (v > max) max = v;
        }
        s.maskMax = max;
        return m;
    }

    private static float[] lumaOf(int[] rgb, int w, int h, Scratch s) {
        int n = w * h;
        float[] luma = ensure(s.luma, n);
        s.luma = luma;
        for (int i = 0; i < n; i++) {
            int c = rgb[i];
            luma[i] = (0.299f * ((c >> 16) & 0xFF) + 0.587f * ((c >> 8) & 0xFF) + 0.114f * (c & 0xFF)) / 255f;
        }
        return luma;
    }

    /** 双线性放大，像素中心对齐。 */
    static float[] upsample(float[] s0, int sw, int sh, int dw, int dh, Scratch s) {
        float[] o = ensure(s.up, dw * dh);
        s.up = o;
        for (int y = 0; y < dh; y++) {
            float fy = (y + 0.5f) * sh / dh - 0.5f;
            int y0 = (int) Math.floor(fy);
            float ty = fy - y0;
            int ya = clampI(y0, sh), yb = clampI(y0 + 1, sh);
            int ra = ya * sw, rb = yb * sw;
            for (int x = 0; x < dw; x++) {
                float fx = (x + 0.5f) * sw / dw - 0.5f;
                int x0 = (int) Math.floor(fx);
                float tx = fx - x0;
                int xa = clampI(x0, sw), xb = clampI(x0 + 1, sw);
                float v0 = s0[ra + xa] + (s0[ra + xb] - s0[ra + xa]) * tx;
                float v1 = s0[rb + xa] + (s0[rb + xb] - s0[rb + xa]) * tx;
                o[y * dw + x] = v0 + (v1 - v0) * ty;
            }
        }
        return o;
    }

    private static int clampI(int v, int n) {
        return v < 0 ? 0 : (v >= n ? n - 1 : v);
    }
}
