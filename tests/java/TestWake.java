import be.sm08p.assistant.wake.MicroFrontend;
import be.sm08p.assistant.wake.TinyModel;
import be.sm08p.assistant.wake.WakeDetector;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;

/** Usage: compare model audio, or detect model cutoff window audio. Audio is raw 16 kHz PCM. */
public class TestWake {
    public static void main(String[] args) throws Exception {
        byte[] model = Files.readAllBytes(Paths.get(args[1]));
        byte[] raw = Files.readAllBytes(Paths.get(args[args.length - 1]));
        short[] samples = new short[raw.length / 2];
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
        if (args[0].equals("detect")) {
            WakeDetector detector = new WakeDetector();
            detector.setWords(Collections.singletonList(new WakeDetector.Word("word", model,
                    Float.parseFloat(args[2]), Integer.parseInt(args[3]))));
            int hits = 0;
            for (int i = 0; i + 160 <= samples.length; i += 160) {
                hits += detector.process(samples, i) == null ? 0 : 1;
            }
            System.out.println(hits);
            return;
        }
        MicroFrontend frontend = new MicroFrontend();
        TinyModel tiny = new TinyModel(model);
        float[] step = new float[MicroFrontend.CHANNELS];
        float[] input = new float[step.length * tiny.stride()];
        int filled = 0;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i + 160 <= samples.length; i += 160) {
            if (!frontend.process(samples, i, step)) {
                continue;
            }
            for (float f : step) {
                out.append(Math.round(f / 0.0390625f)).append(' ');
            }
            System.arraycopy(step, 0, input, filled, step.length);
            filled += step.length;
            if (filled == input.length) {
                out.append(tiny.invoke(input));
                filled = 0;
            }
            out.append('\n');
        }
        System.out.print(out);
    }
}
