package dev.multitool.pvsoundpad;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Reads WAV/MP3 (and anything Java Sound understands) and converts it to
 * mono 48 kHz 16-bit PCM — the format Plasmo Voice encodes and sends.
 */
final class AudioLoader {

    static final float TARGET_RATE = 48_000f;

    private static final float NORMALIZE_PEAK = 0.8f;
    private static final double MAX_SECONDS = 240.0;
    private static final double FADE_SECONDS = 0.005;

    private AudioLoader() {
    }

    static boolean isSupported(Path path) {
        return path != null && isSupportedName(path.getFileName().toString());
    }

    static boolean isSupportedName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".wav") || lower.endsWith(".mp3") || lower.endsWith(".mp2");
    }

    static String formatLabel(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "?" : name.substring(dot + 1).toUpperCase(Locale.ROOT);
    }

    static Loaded load(Path file) throws Exception {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        Decoded decoded = name.endsWith(".mp3") || name.endsWith(".mp2")
                ? Mp3Decoder.decode(file)
                : readJavaSound(file);

        if (decoded.isEmpty()) {
            throw new IOException("в файле нет звуковых данных");
        }

        short[] pcm = toMono48k(decoded);
        if (pcm.length == 0) {
            throw new IOException("не удалось привести звук к 48 кГц");
        }
        return new Loaded(pcm, pcm.length / (double) TARGET_RATE);
    }

    private static Decoded readJavaSound(Path file) throws Exception {
        try (AudioInputStream raw = AudioSystem.getAudioInputStream(file.toFile())) {
            AudioFormat source = raw.getFormat();
            AudioInputStream stream = raw;

            if (source.getEncoding() != AudioFormat.Encoding.PCM_SIGNED
                    || source.getSampleSizeInBits() != 16) {
                AudioFormat target = new AudioFormat(
                        AudioFormat.Encoding.PCM_SIGNED,
                        source.getSampleRate(),
                        16,
                        source.getChannels(),
                        source.getChannels() * 2,
                        source.getSampleRate(),
                        false
                );
                stream = AudioSystem.getAudioInputStream(target, raw);
            }

            AudioFormat format = stream.getFormat();
            int channels = format.getChannels();
            int frameSize = format.getFrameSize();
            int bytesPerSample = format.getSampleSizeInBits() / 8;
            if (channels <= 0 || frameSize <= 0 || bytesPerSample <= 0) {
                throw new IOException("неподдерживаемый формат файла");
            }

            byte[] data = stream.readAllBytes();
            int frames = data.length / frameSize;
            if (frames <= 0) {
                return new Decoded(new short[0], channels, format.getSampleRate());
            }

            short[] samples = new short[frames * channels];
            boolean bigEndian = format.isBigEndian();
            for (int frame = 0; frame < frames; frame++) {
                int base = frame * frameSize;
                for (int channel = 0; channel < channels; channel++) {
                    samples[frame * channels + channel] =
                            (short) readSample(data, base + channel * bytesPerSample, bytesPerSample, bigEndian);
                }
            }
            return new Decoded(samples, channels, format.getSampleRate());
        }
    }

    private static short[] toMono48k(Decoded decoded) {
        int channels = decoded.channels;
        int frames = decoded.samples.length / channels;
        if (frames <= 0 || decoded.rate <= 0f) return new short[0];

        float[] mono = new float[frames];
        float peak = 0f;
        for (int frame = 0; frame < frames; frame++) {
            int sum = 0;
            int base = frame * channels;
            for (int channel = 0; channel < channels; channel++) {
                sum += decoded.samples[base + channel];
            }
            float value = (sum / (float) channels) / 32768f;
            mono[frame] = value;
            float abs = Math.abs(value);
            if (abs > peak) peak = abs;
        }
        if (peak <= 0f) return new short[0];

        double step = decoded.rate / TARGET_RATE;
        long length = Math.round(frames * (TARGET_RATE / (double) decoded.rate));
        int outLength = (int) Math.min(length, Math.round(MAX_SECONDS * TARGET_RATE));
        if (outLength <= 0) return new short[0];

        float gain = NORMALIZE_PEAK / peak;
        short[] out = new short[outLength];
        for (int i = 0; i < outLength; i++) {
            double position = i * step;
            int index = (int) position;
            if (index >= frames) index = frames - 1;
            int next = Math.min(index + 1, frames - 1);
            double frac = position - index;
            float value = (float) (mono[index] * (1.0 - frac) + mono[next] * frac) * gain;
            int sample = Math.round(value * 32767f);
            if (sample > Short.MAX_VALUE) sample = Short.MAX_VALUE;
            if (sample < Short.MIN_VALUE) sample = Short.MIN_VALUE;
            out[i] = (short) sample;
        }

        applyFades(out);
        return out;
    }

    /** Short fades remove the click at the first and the last sample of a clip. */
    private static void applyFades(short[] samples) {
        int fade = Math.min(samples.length / 4, Math.max(1, (int) (FADE_SECONDS * TARGET_RATE)));
        for (int i = 0; i < fade; i++) {
            float factor = i / (float) fade;
            samples[i] = (short) Math.round(samples[i] * factor);
            int last = samples.length - 1 - i;
            samples[last] = (short) Math.round(samples[last] * factor);
        }
    }

    private static int readSample(byte[] data, int offset, int bytesPerSample, boolean bigEndian) {
        if (bytesPerSample == 1) {
            return data[offset] << 8;
        }
        if (bytesPerSample == 2) {
            int lo = data[offset] & 0xFF;
            int hi = data[offset + 1] & 0xFF;
            return (short) (bigEndian ? (hi << 8) | lo : (lo << 8) | hi);
        }
        if (bytesPerSample == 3) {
            int b0 = data[offset] & 0xFF;
            int b1 = data[offset + 1] & 0xFF;
            int b2 = data[offset + 2] & 0xFF;
            int value = bigEndian
                    ? (b0 << 16) | (b1 << 8) | b2
                    : (b2 << 16) | (b1 << 8) | b0;
            if ((value & 0x800000) != 0) value |= 0xFF000000;
            return value >> 8;
        }
        int b0 = data[offset] & 0xFF;
        int b1 = data[offset + 1] & 0xFF;
        int b2 = data[offset + 2] & 0xFF;
        int b3 = data[offset + 3] & 0xFF;
        int value = bigEndian
                ? (b0 << 24) | (b1 << 16) | (b2 << 8) | b3
                : (b3 << 24) | (b2 << 16) | (b1 << 8) | b0;
        return value >> 16;
    }

    static final class Decoded {

        final short[] samples;
        final int channels;
        final float rate;

        Decoded(short[] samples, int channels, float rate) {
            this.samples = samples;
            this.channels = channels;
            this.rate = rate;
        }

        boolean isEmpty() {
            return samples.length == 0 || channels <= 0 || rate <= 0f;
        }
    }

    static final class Loaded {

        final short[] pcm;
        final double seconds;

        Loaded(short[] pcm, double seconds) {
            this.pcm = pcm;
            this.seconds = seconds;
        }
    }
}
