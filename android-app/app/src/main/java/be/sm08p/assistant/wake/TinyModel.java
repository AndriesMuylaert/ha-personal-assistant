package be.sm08p.assistant.wake;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Runs the small streaming TensorFlow Lite models that microWakeWord makes.
 * It only knows the operations those models use, so the app needs no native library.
 */
public final class TinyModel {
    private static final int INT32 = 2;
    private static final int UINT8 = 3;
    private static final int INT8 = 9;

    private static final int CONCATENATION = 2;
    private static final int CONV_2D = 3;
    private static final int DEPTHWISE_CONV_2D = 4;
    private static final int FULLY_CONNECTED = 9;
    private static final int LOGISTIC = 14;
    private static final int RESHAPE = 22;
    private static final int STRIDED_SLICE = 45;
    private static final int SPLIT_V = 102;
    private static final int QUANTIZE = 114;
    private static final int CALL_ONCE = 129;
    private static final int VAR_HANDLE = 142;
    private static final int READ_VARIABLE = 143;
    private static final int ASSIGN_VARIABLE = 144;

    private static final class Tensor {
        int type;
        int[] shape;
        int size = 1;
        float[] scale = {1f};
        int zero;
        byte[] data;
        int[] ints;
        String variable;
    }

    private static final class Op {
        int code;
        Tensor[] in;
        Tensor[] out;
        int axis;
        int strideH = 1;
        int strideW = 1;
        int activation;
        int beginMask;
        String variable;
        float[] multiplier;
    }

    private final ByteBuffer fb;
    private final Op[] run;
    private final Op[] init;
    private final Map<String, byte[]> variables = new HashMap<String, byte[]>();
    private final Tensor input;
    private final Tensor output;
    private int[] sums = new int[0];

    public TinyModel(byte[] file) {
        fb = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        if (file.length < 8 || fb.getInt(4) != 0x334C4654) { // "TFL3"
            throw new IllegalArgumentException("Not a TensorFlow Lite model");
        }
        int model = fb.getInt(0);
        int graphs = vector(model, 2);
        int main = element(graphs, 0);
        Tensor[] tensors = tensors(model, main);
        run = ops(model, main, tensors);
        input = tensors[fb.getInt(vector(main, 1) + 4)];
        output = tensors[fb.getInt(vector(main, 2) + 4)];
        if (input.type != INT8 || (output.type != UINT8 && output.type != INT8)
                || input.size % MicroFrontend.CHANNELS != 0 || output.size != 1) {
            throw new IllegalArgumentException("Not a microWakeWord model");
        }
        if (fb.getInt(graphs) > 1) {
            int once = element(graphs, 1);
            init = ops(model, once, tensors(model, once));
        } else {
            init = new Op[0];
        }
        reset();
    }

    /** How many 10 ms steps one call of {@link #invoke} needs. */
    public int stride() {
        return input.size / MicroFrontend.CHANNELS;
    }

    /** Forgets all earlier audio. */
    public void reset() {
        variables.clear();
        execute(init);
    }

    /** Returns the probability between 0 and 1. */
    public float invoke(float[] features) {
        for (int i = 0; i < input.size; i++) {
            input.data[i] = clamp((int) Math.rint(features[i] / input.scale[0] + input.zero));
        }
        execute(run);
        int q = output.type == UINT8 ? output.data[0] & 0xFF : output.data[0];
        return (q - output.zero) * output.scale[0];
    }

    private void execute(Op[] ops) {
        for (Op op : ops) {
            Tensor out = op.out.length > 0 ? op.out[0] : null;
            switch (op.code) {
                case VAR_HANDLE:
                    out.variable = op.variable;
                    break;
                case ASSIGN_VARIABLE:
                    byte[] kept = variables.get(op.in[0].variable);
                    if (kept == null) {
                        variables.put(op.in[0].variable, op.in[1].data.clone());
                    } else {
                        System.arraycopy(op.in[1].data, 0, kept, 0, kept.length);
                    }
                    break;
                case READ_VARIABLE:
                    System.arraycopy(variables.get(op.in[0].variable), 0, out.data, 0, out.size);
                    break;
                case RESHAPE:
                    System.arraycopy(op.in[0].data, 0, out.data, 0, out.size);
                    break;
                case CONCATENATION:
                    concatenate(op, out);
                    break;
                case STRIDED_SLICE:
                    slice(op, out);
                    break;
                case SPLIT_V:
                    split(op);
                    break;
                case CONV_2D:
                    convolve(op, out);
                    break;
                case DEPTHWISE_CONV_2D:
                    depthwise(op, out);
                    break;
                case FULLY_CONNECTED:
                    fullyConnected(op, out);
                    break;
                case LOGISTIC:
                    for (int i = 0; i < out.size; i++) {
                        double x = (op.in[0].data[i] - op.in[0].zero) * op.in[0].scale[0];
                        double y = 1 / (1 + Math.exp(-x));
                        out.data[i] = clamp((int) Math.rint(y / out.scale[0]) + out.zero);
                    }
                    break;
                case QUANTIZE:
                    for (int i = 0; i < out.size; i++) {
                        float x = (op.in[0].data[i] - op.in[0].zero) * op.in[0].scale[0];
                        int q = (int) Math.rint(x / out.scale[0]) + out.zero;
                        out.data[i] = out.type == UINT8
                                ? (byte) Math.max(0, Math.min(255, q)) : clamp(q);
                    }
                    break;
                default: // CALL_ONCE: done by reset().
                    break;
            }
        }
    }

    private static byte clamp(int v) {
        return (byte) Math.max(-128, Math.min(127, v));
    }

    private static int product(int[] shape, int from, int to) {
        int n = 1;
        for (int i = from; i < to; i++) {
            n *= shape[i];
        }
        return n;
    }

    private static void concatenate(Op op, Tensor out) {
        int outer = product(out.shape, 0, op.axis);
        int inner = product(out.shape, op.axis + 1, out.shape.length);
        int at = 0;
        for (int o = 0; o < outer; o++) {
            for (Tensor t : op.in) {
                int n = t.shape[op.axis] * inner;
                if (t.scale[0] == out.scale[0] && t.zero == out.zero) {
                    System.arraycopy(t.data, o * n, out.data, at, n);
                } else {
                    float m = t.scale[0] / out.scale[0];
                    for (int i = 0; i < n; i++) {
                        out.data[at + i] = clamp(
                                (int) Math.rint((t.data[o * n + i] - t.zero) * m) + out.zero);
                    }
                }
                at += n;
            }
        }
    }

    private static void slice(Op op, Tensor out) {
        Tensor in = op.in[0];
        int dims = in.shape.length;
        int[] begin = new int[dims];
        int[] index = new int[dims];
        for (int d = 0; d < dims; d++) {
            int b = op.in[1].ints[d];
            begin[d] = (op.beginMask & (1 << d)) != 0 ? 0 : b < 0 ? b + in.shape[d] : b;
        }
        for (int i = 0; i < out.size; i++) {
            int at = 0;
            for (int d = 0; d < dims; d++) {
                at = at * in.shape[d] + begin[d] + index[d] * op.in[3].ints[d];
            }
            out.data[i] = in.data[at];
            for (int d = dims - 1; d >= 0 && ++index[d] == out.shape[d]; d--) {
                index[d] = 0;
            }
        }
    }

    private static void split(Op op) {
        Tensor in = op.in[0];
        int axis = op.in[2].ints[0];
        axis = axis < 0 ? axis + in.shape.length : axis;
        int outer = product(in.shape, 0, axis);
        int inner = product(in.shape, axis + 1, in.shape.length);
        int at = 0;
        for (int o = 0; o < outer; o++) {
            for (Tensor t : op.out) {
                int n = t.shape[axis] * inner;
                System.arraycopy(in.data, at, t.data, o * n, n);
                at += n;
            }
        }
    }

    private static byte requantize(int sum, float multiplier, Tensor out, int activation) {
        int q = (int) Math.rint(sum * multiplier) + out.zero;
        if (activation == 1) { // RELU
            q = Math.max(q, out.zero);
        }
        return clamp(q);
    }

    private static void convolve(Op op, Tensor out) {
        Tensor in = op.in[0];
        Tensor filter = op.in[1];
        int[] bias = op.in.length > 2 && op.in[2] != null ? op.in[2].ints : null;
        int kh = filter.shape[1];
        int kw = filter.shape[2];
        int depth = in.shape[3];
        int width = in.shape[2];
        int at = 0;
        for (int y = 0; y < out.shape[1]; y++) {
            for (int x = 0; x < out.shape[2]; x++) {
                for (int c = 0; c < out.shape[3]; c++) {
                    int f = c * kh * kw * depth;
                    int sum = bias == null ? 0 : bias[c];
                    for (int j = 0; j < kh; j++) {
                        int s = ((y * op.strideH + j) * width + x * op.strideW) * depth;
                        for (int i = kw * depth; i > 0; i--) {
                            sum += filter.data[f++] * (in.data[s++] - in.zero);
                        }
                    }
                    out.data[at++] = requantize(sum, op.multiplier[c], out, op.activation);
                }
            }
        }
    }

    private void depthwise(Op op, Tensor out) {
        Tensor in = op.in[0];
        Tensor filter = op.in[1];
        int[] bias = op.in.length > 2 && op.in[2] != null ? op.in[2].ints : null;
        int kh = filter.shape[1];
        int kw = filter.shape[2];
        int depth = in.shape[3];
        int width = in.shape[2];
        if (sums.length < depth) {
            sums = new int[depth];
        }
        int at = 0;
        for (int y = 0; y < out.shape[1]; y++) {
            for (int x = 0; x < out.shape[2]; x++) {
                for (int c = 0; c < depth; c++) {
                    sums[c] = bias == null ? 0 : bias[c];
                }
                int f = 0;
                for (int j = 0; j < kh; j++) {
                    int s = ((y * op.strideH + j) * width + x * op.strideW) * depth;
                    for (int i = 0; i < kw; i++) {
                        for (int c = 0; c < depth; c++) {
                            sums[c] += filter.data[f++] * (in.data[s++] - in.zero);
                        }
                    }
                }
                for (int c = 0; c < depth; c++) {
                    out.data[at++] = requantize(sums[c], op.multiplier[c], out, op.activation);
                }
            }
        }
    }

    private static void fullyConnected(Op op, Tensor out) {
        Tensor in = op.in[0];
        Tensor filter = op.in[1];
        int[] bias = op.in.length > 2 && op.in[2] != null ? op.in[2].ints : null;
        int n = filter.shape[1];
        for (int c = 0; c < filter.shape[0]; c++) {
            int sum = bias == null ? 0 : bias[c];
            for (int i = 0; i < n; i++) {
                sum += (filter.data[c * n + i] - filter.zero) * (in.data[i] - in.zero);
            }
            out.data[c] = requantize(sum, op.multiplier[c], out, op.activation);
        }
    }

    // ---- Reading the file. A .tflite file is a FlatBuffer: tables of offsets. ----

    /** Position of a field in a table, or 0 when it has its default value. */
    private int field(int table, int index) {
        int vtable = table - fb.getInt(table);
        int slot = 4 + 2 * index;
        int offset = slot < fb.getShort(vtable) ? fb.getShort(vtable + slot) : 0;
        return offset == 0 ? 0 : table + offset;
    }

    /** Position of a vector, table or string that a field points to, or 0. */
    private int vector(int table, int index) {
        int at = field(table, index);
        return at == 0 ? 0 : at + fb.getInt(at);
    }

    /** Position of one table in a vector of tables. */
    private int element(int vector, int i) {
        int at = vector + 4 + 4 * i;
        return at + fb.getInt(at);
    }

    private int number(int table, int index, int fallback) {
        int at = table == 0 ? 0 : field(table, index);
        return at == 0 ? fallback : fb.getInt(at);
    }

    private int small(int table, int index, int fallback) {
        int at = table == 0 ? 0 : field(table, index);
        return at == 0 ? fallback : fb.get(at);
    }

    private int[] ints(int vector) {
        int[] r = new int[vector == 0 ? 0 : fb.getInt(vector)];
        for (int i = 0; i < r.length; i++) {
            r[i] = fb.getInt(vector + 4 + 4 * i);
        }
        return r;
    }

    private Tensor[] tensors(int model, int graph) {
        int list = vector(graph, 0);
        int buffers = vector(model, 4);
        Tensor[] r = new Tensor[fb.getInt(list)];
        for (int i = 0; i < r.length; i++) {
            int table = element(list, i);
            Tensor t = r[i] = new Tensor();
            t.shape = ints(vector(table, 0));
            t.size = product(t.shape, 0, t.shape.length);
            t.type = small(table, 1, 0);
            int quant = vector(table, 4);
            int scales = quant == 0 ? 0 : vector(quant, 2);
            if (scales != 0 && fb.getInt(scales) > 0) {
                t.scale = new float[fb.getInt(scales)];
                for (int k = 0; k < t.scale.length; k++) {
                    t.scale[k] = fb.getFloat(scales + 4 + 4 * k);
                }
                int zeros = vector(quant, 3);
                t.zero = zeros == 0 ? 0 : (int) fb.getLong(zeros + 4);
            }
            int data = vector(element(buffers, number(table, 2, 0)), 0);
            boolean filled = data != 0 && fb.getInt(data) > 0;
            if (t.type == INT32) {
                t.ints = new int[t.size];
                for (int k = 0; filled && k < t.size; k++) {
                    t.ints[k] = fb.getInt(data + 4 + 4 * k);
                }
            } else if (t.type == INT8 || t.type == UINT8) {
                t.data = new byte[t.size];
                for (int k = 0; filled && k < t.size; k++) {
                    t.data[k] = fb.get(data + 4 + k);
                }
            }
        }
        return r;
    }

    private Tensor[] pick(Tensor[] all, int vector) {
        int[] ids = ints(vector);
        Tensor[] r = new Tensor[ids.length];
        for (int i = 0; i < ids.length; i++) {
            r[i] = ids[i] < 0 ? null : all[ids[i]];
        }
        return r;
    }

    private Op[] ops(int model, int graph, Tensor[] tensors) {
        int codes = vector(model, 1);
        int list = vector(graph, 3);
        Op[] r = new Op[fb.getInt(list)];
        for (int i = 0; i < r.length; i++) {
            int table = element(list, i);
            int code = element(codes, number(table, 0, 0));
            Op op = r[i] = new Op();
            op.code = Math.max(small(code, 0, 0), number(code, 3, 0));
            op.in = pick(tensors, vector(table, 1));
            op.out = pick(tensors, vector(table, 2));
            int options = vector(table, 4);
            readOptions(op, options);
        }
        return r;
    }

    private void readOptions(Op op, int options) {
        switch (op.code) {
            case CONCATENATION:
                op.axis = number(options, 0, 0);
                op.axis = op.axis < 0 ? op.axis + op.out[0].shape.length : op.axis;
                break;
            case STRIDED_SLICE:
                op.beginMask = number(options, 0, 0);
                break;
            case CONV_2D:
            case DEPTHWISE_CONV_2D:
                op.strideW = number(options, 1, 1);
                op.strideH = number(options, 2, 1);
                op.activation = small(options, op.code == CONV_2D ? 3 : 4, 0);
                int[] in = op.in[0].shape;
                int[] filter = op.in[1].shape;
                int[] out = op.out[0].shape;
                boolean padded = (out[1] - 1) * op.strideH + filter[1] > in[1]
                        || (out[2] - 1) * op.strideW + filter[2] > in[2];
                if (padded || (op.code == DEPTHWISE_CONV_2D && in[3] != out[3])) {
                    throw new IllegalArgumentException("Unsupported convolution");
                }
                setMultiplier(op, out[3]);
                break;
            case FULLY_CONNECTED:
                op.activation = small(options, 0, 0);
                setMultiplier(op, op.in[1].shape[0]);
                break;
            case VAR_HANDLE:
                int name = vector(options, 1);
                byte[] chars = new byte[name == 0 ? 0 : fb.getInt(name)];
                for (int i = 0; i < chars.length; i++) {
                    chars[i] = fb.get(name + 4 + i);
                }
                op.variable = Arrays.toString(chars);
                break;
            case LOGISTIC:
            case RESHAPE:
            case SPLIT_V:
            case QUANTIZE:
            case CALL_ONCE:
            case READ_VARIABLE:
            case ASSIGN_VARIABLE:
                break;
            default:
                throw new IllegalArgumentException("Unsupported operation " + op.code);
        }
    }

    private static void setMultiplier(Op op, int channels) {
        if (op.activation > 1) {
            throw new IllegalArgumentException("Unsupported activation");
        }
        op.multiplier = new float[channels];
        float[] filter = op.in[1].scale;
        for (int c = 0; c < channels; c++) {
            op.multiplier[c] = op.in[0].scale[0] * filter[filter.length == 1 ? 0 : c]
                    / op.out[0].scale[0];
        }
    }
}
