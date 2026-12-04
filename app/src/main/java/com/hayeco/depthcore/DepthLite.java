package com.hayeco.depthcore;

import android.content.res.AssetManager;
import android.graphics.Bitmap;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.TensorBuffer;

import java.util.List;

/**
 * 1.6.36: Depth-Anything-V2-Small on the GPU, through LiteRT's GPU delegate (OpenCL on an Adreno) — the same runtime the
 * hands already use on the NPU. The model is the ONNX export run through onnx2tf (fp32, all 724 of its ops are TFLite
 * builtins the GPU delegate has a kernel for: BATCH_MATMUL, CONV_2D, the LayerNorm's MEAN/SUB/SQRT/DIV, GELU,
 * RESIZE_BILINEAR, TRANSPOSE_CONV), so on paper the graph is delegated whole and the CPU only reads the map back.
 * Measured on the test phone: 224x126 infer 25 ms against the ONNX CPU session's 62 ms, 280x154 about 40 ms against 95.
 *
 * The same preprocessing as [DepthModel]: scale to the model's input, ImageNet mean/std, and the flatbuffer takes it
 * NHWC (its own layout), unlike the ONNX session's NCHW.
 *
 * Anything that goes wrong (no OpenCL driver, a program that will not build, a driver fault) is thrown from the
 * constructor or from [run], and the caller stays on the ONNX CPU session.
 */
public final class DepthLite implements AutoCloseable {

    /**
     * The sizes that have a GPU export in the assets, and the assets for one. Each export is built for a fixed input, so
     * the size is part of the name (dav2s_280x154_fp32.tflite). Both sides are multiples of 14, so the map comes back
     * exactly that size. Measured on the test phone (Edge S30, Adreno 650): 224x126 fp32 25 ms, 280x154 fp32 about 40 ms
     * a map; the fp16 exports are the same graphs with fp16 tensors, which the Adreno's OpenCL can run about twice as
     * fast when the driver takes them.
     */
    private static final int[][] SIZES = {{196, 112}, {224, 126}, {280, 154}};

    public static boolean has(int w, int h) {
        for (int[] s : SIZES) {
            if (s[0] == w && s[1] == h) return true;
        }
        return false;
    }

    public static String asset(int w, int h) {
        return "dav2s_" + w + "x" + h + "_fp32.tflite";
    }

    /** 1.6.38: the fp16 export of the same graph; [PanelDepth] tries it first and falls back to the fp32 one. */
    public static String asset16(int w, int h) {
        return "dav2s_" + w + "x" + h + "_fp16.tflite";
    }

    private static final float[] MEAN = {0.485f, 0.456f, 0.406f};
    private static final float[] STD = {0.229f, 0.224f, 0.225f};

    public final int inW;
    public final int inH;
    public final String accelerator;
    public final boolean fp16;
    public final long loadMs;

    private final CompiledModel model;
    private final List<TensorBuffer> in;
    private final List<TensorBuffer> out;
    /** NHWC float32, reused between maps. */
    private final float[] buf;
    private final int[] px;

    public DepthLite(AssetManager am, String asset, int w, int h) throws Exception {
        this.inW = w;
        this.inH = h;
        this.accelerator = "gpu";
        this.fp16 = asset.contains("fp16");
        this.buf = new float[3 * w * h];
        this.px = new int[w * h];
        long t0 = System.nanoTime();
        // Only the GPU in the set: LiteRT then builds the delegate's program at load, which is where a driver that
        // cannot run it says so, instead of silently handing the graph back to the CPU mid-video.
        this.model = CompiledModel.create(am, asset, new CompiledModel.Options(Accelerator.GPU));
        this.in = model.createInputBuffers();
        this.out = model.createOutputBuffers();
        this.loadMs = (System.nanoTime() - t0) / 1_000_000L;
    }

    /** [out] is a new array each call (LiteRT's buffers read into one); the caller turns it into a map at once. */
    public float[] run(Bitmap src) {
        Bitmap small = Bitmap.createScaledBitmap(src, inW, inH, true);
        small.getPixels(px, 0, inW, 0, 0, inW, inH);
        if (small != src) small.recycle();

        int j = 0;
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            buf[j++] = (((c >> 16) & 0xFF) / 255f - MEAN[0]) / STD[0];
            buf[j++] = (((c >> 8) & 0xFF) / 255f - MEAN[1]) / STD[1];
            buf[j++] = ((c & 0xFF) / 255f - MEAN[2]) / STD[2];
        }
        try {
            in.get(0).writeFloat(buf);
            model.run(in, out);
            return out.get(0).readFloat();
        } catch (Throwable t) {
            throw new RuntimeException("GPU 推理失败: " + t, t);
        }
    }

    @Override
    public void close() {
        try {
            model.close();
        } catch (Throwable ignored) {
        }
    }
}
