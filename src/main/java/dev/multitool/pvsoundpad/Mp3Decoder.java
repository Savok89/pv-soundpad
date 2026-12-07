package dev.multitool.pvsoundpad;

import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.BitstreamException;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.DecoderException;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Decodes MP3/MP2 into interleaved 16-bit PCM using JLayer.
 * Java Sound has no MP3 codec of its own, so the decoder ships inside the mod.
 */
final class Mp3Decoder {

    private static final double MAX_SECONDS = 240.0;
    private static final int MIN_BUFFER = 48_000 * 2;

    private Mp3Decoder() {
    }

    static AudioLoader.Decoded decode(Path file) throws IOException {
        Bitstream bitstream = null;
        try (InputStream raw = Files.newInputStream(file);
             BufferedInputStream input = new BufferedInputStream(raw, 64 * 1024)) {

            bitstream = new Bitstream(input);
            Decoder decoder = new Decoder();
            short[] buffer = new short[MIN_BUFFER];
            int length = 0;
            int channels = 0;
            float rate = 0f;
            boolean first = true;
            long maxSamples = Long.MAX_VALUE;

            while (true) {
                Header header;
                try {
                    header = bitstream.readFrame();
                } catch (BitstreamException e) {
                    if (first) throw new IOException("не удалось найти MP3-кадр", e);
                    break;
                }
                if (header == null) break;

                SampleBuffer samples;
                try {
                    samples = (SampleBuffer) decoder.decodeFrame(header, bitstream);
                } catch (DecoderException e) {
                    throw new IOException("ошибка декодирования MP3", e);
                } finally {
                    bitstream.closeFrame();
                }

                if (samples == null) continue;

                if (first) {
                    channels = samples.getChannelCount();
                    rate = samples.getSampleFrequency();
                    if (channels <= 0 || rate <= 0f) {
                        throw new IOException("MP3 без корректного заголовка");
                    }
                    maxSamples = Math.round(MAX_SECONDS * rate) * channels;
                    first = false;
                }

                short[] data = samples.getBuffer();
                int count = Math.min(samples.getBufferLength(), data.length);
                if (count <= 0) continue;

                if (length + count > buffer.length) {
                    long grown = Math.min(maxSamples, Math.max((long) buffer.length * 2, (long) length + count));
                    if (grown <= length) break;
                    buffer = Arrays.copyOf(buffer, (int) grown);
                }
                count = Math.min(count, buffer.length - length);
                if (count <= 0) break;
                System.arraycopy(data, 0, buffer, length, count);
                length += count;

                if (length >= maxSamples) break;
            }

            if (first) throw new IOException("в файле нет MP3-кадров");
            return new AudioLoader.Decoded(Arrays.copyOf(buffer, length), channels, rate);
        } finally {
            if (bitstream != null) {
                try {
                    bitstream.close();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
