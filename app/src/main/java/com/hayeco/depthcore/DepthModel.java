package com.hayeco.depthcore;

import android.content.res.AssetManager;
import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * Depth-Anything-V2-Small 的 ONNX 端侧封装，和桌面原型 depth3d/depth_net.py 同一套预处理：
 * 缩放到模型的固定尺寸 -> ImageNet 均值方差归一化 -> NCHW float32，输出 [1,H,W] 相对逆深度（越大越近）。
 *
 * 模型是 fp32 导出后再做 weight-only INT8 动态量化（MatMul/Gemm），34 MB，与 fp32 输出的相关系数约 0.998。
 */
public final class DepthModel implements AutoCloseable {

    private static final float[] MEAN = {0.485f, 0.456f, 0.406f};
    private static final float[] STD = {0.229f, 0.224f, 0.225f};

    public static final String PROVIDER_CPU = "cpu";
    public static final String PROVIDER_NNAPI = "nnapi";
    public static final String PROVIDER_XNNPACK = "xnnpack";

    public final int inW;
    public final int inH;
    public final String provider;
    /** ONNX Runtime 建会话（含算子优化、NNAPI 编译）花的时间。 */
    public final long loadMs;

    private final OrtEnvironment env;
    private final OrtSession session;
    private final String inputName;
    private final float[] buf;
    private final FloatBuffer fb;
    /** 1.6.22: reused by every run, so a map makes no 224x126 copies of its own. */
    private final int[] px;
    private final float[] out;

    /** 最近一次调用的计时（纳秒），分开记，好让基准测试知道时间花在哪。 */
    public volatile long lastPreNs;
    public volatile long lastRunNs;

    public static byte[] readAsset(AssetManager am, String name) throws IOException {
        try (InputStream in = am.open(name)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(36 * 1024 * 1024);
            byte[] chunk = new byte[1 << 16];
            int n;
            while ((n = in.read(chunk)) > 0) bos.write(chunk, 0, n);
            return bos.toByteArray();
        }
    }

    public DepthModel(byte[] onnx, int w, int h, String provider) throws Exception {
        this.inW = w;
        this.inH = h;
        this.provider = provider;
        this.buf = new float[3 * w * h];
        this.fb = FloatBuffer.wrap(buf);
        this.px = new int[w * h];
        this.out = new float[w * h];
        this.env = OrtEnvironment.getEnvironment();

        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        // NNAPI 前面挂着 CPU 兜底，让 ORT 自己融合太多反而会把算子推翻到 CPU，这里保守一点。
        opts.setOptimizationLevel(PROVIDER_NNAPI.equals(provider)
                ? OrtSession.SessionOptions.OptLevel.BASIC_OPT
                : OrtSession.SessionOptions.OptLevel.ALL_OPT);
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
        opts.setIntraOpNumThreads(threads);
        if (PROVIDER_NNAPI.equals(provider)) {
            opts.addNnapi();
        } else if (PROVIDER_XNNPACK.equals(provider)) {
            Map<String, String> cfg = new HashMap<>();
            cfg.put("intra_op_num_threads", String.valueOf(threads));
            opts.addXnnpack(cfg);
        }

        long t0 = System.nanoTime();
        this.session = env.createSession(onnx, opts);
        this.loadMs = (System.nanoTime() - t0) / 1_000_000L;
        this.inputName = session.getInputNames().iterator().next();
        opts.close();
    }

    /**
     * 1.6.22: [out] is reused between runs, so the returned array is only valid until the next [run] call (the app turns
     * it into a depth map straight away).
     */
    public float[] run(Bitmap src) {
        long t0 = System.nanoTime();
        Bitmap small = Bitmap.createScaledBitmap(src, inW, inH, true);
        small.getPixels(px, 0, inW, 0, 0, inW, inH);
        if (small != src) small.recycle();

        int plane = inW * inH;
        for (int i = 0; i < plane; i++) {
            int c = px[i];
            buf[i] = (((c >> 16) & 0xFF) / 255f - MEAN[0]) / STD[0];
            buf[plane + i] = (((c >> 8) & 0xFF) / 255f - MEAN[1]) / STD[1];
            buf[2 * plane + i] = ((c & 0xFF) / 255f - MEAN[2]) / STD[2];
        }
        lastPreNs = System.nanoTime() - t0;

        long[] shape = {1, 3, inH, inW};
        long t1 = System.nanoTime();
        fb.position(0);
        try (OnnxTensor in = OnnxTensor.createTensor(env, fb, shape);
             OrtSession.Result res = session.run(Collections.singletonMap(inputName, in))) {
            FloatBuffer ob = ((OnnxTensor) res.get(0)).getFloatBuffer();
            ob.rewind();
            ob.get(out);
        } catch (Exception e) {
            throw new RuntimeException("推理失败: " + e, e);
        }
        lastRunNs = System.nanoTime() - t1;
        return out;
    }

    @Override
    public void close() {
        try {
            session.close();
        } catch (Exception ignored) {
        }
    }
}
