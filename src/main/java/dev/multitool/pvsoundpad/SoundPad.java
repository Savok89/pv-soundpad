package dev.multitool.pvsoundpad;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import su.plo.voice.api.client.PlasmoVoiceClient;
import su.plo.voice.api.client.audio.device.AlContextOutputDevice;
import su.plo.voice.api.client.audio.source.LoopbackSource;
import su.plo.voice.api.client.event.audio.capture.AudioCaptureEvent;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.awt.Desktop;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Keeps the loaded sounds, mixes them into the captured microphone frames
 * and plays them locally through a loopback source.
 */
final class SoundPad {

    private static final Logger LOG = SoundpadAddon.LOGGER;

    /** Sounds are stored at 48 kHz, Plasmo Voice reads 20 ms frames. */
    private static final int SOURCE_FRAME = 960;
    private static final int MAX_MONITOR_FAILURES = 3;
    static final float MAX_VOLUME = 2.0f;
    private static final int MAX_ERRORS = 100;
    private static final int STOP_FADE_SAMPLES = 480;

    private final PlasmoVoiceClient client;
    private final Object lock = new Object();
    private final List<Sound> sounds = new ArrayList<>();
    private final List<Playback> active = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();

    private Path directory;
    private Path settingsFile;
    private LoopbackSource monitor;
    private int monitorFailures;
    private boolean monitorDisabled;

    private volatile float volume = 1.0f;
    private volatile boolean monitoring = true;
    private volatile boolean overlapping = true;

    private volatile boolean loading;
    private boolean reloadQueued;
    private volatile boolean closed;
    private volatile long revision;
    private volatile long folderSignature = -1L;
    private volatile String lastStatus = "";

    SoundPad(PlasmoVoiceClient client) {
        this.client = client;
    }

    void init() {
        directory = FabricLoader.getInstance().getConfigDir().resolve("pv-soundpad");
        settingsFile = directory.resolve("settings.properties");
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            LOG.error("Failed to create {}", directory, e);
        }

        loadSettings();
        ensureExampleSound();
        reloadAsync();
    }

    void shutdown() {
        closed = true;
        saveVolume();
        stopAll();
        reset();
    }

    void openMenu() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gui.screen() instanceof SoundpadScreen) return;

        minecraft.execute(() -> {
            try {
                minecraft.setScreenAndShow(new SoundpadScreen(this));
                LOG.info("Soundpad menu opened");
            } catch (Throwable t) {
                LOG.error("Failed to open the soundpad menu", t);
            }
        });
    }

    List<Sound> sounds() {
        synchronized (lock) {
            return Collections.unmodifiableList(new ArrayList<>(sounds));
        }
    }

    int activeCount() {
        synchronized (lock) {
            int count = 0;
            for (Playback playback : active) {
                if (!playback.stopping) count++;
            }
            return count;
        }
    }

    float volume() {
        return volume;
    }

    void setVolume(float value) {
        volume = Math.max(0.0f, Math.min(MAX_VOLUME, value));
    }

    /** Writes the volume to disk; the slider calls it when the drag ends, not on every pixel. */
    void saveVolume() {
        saveSettings();
    }

    boolean isMonitoring() {
        return monitoring;
    }

    void setMonitoring(boolean value) {
        monitoring = value;
        if (value) {
            monitorDisabled = false;
            monitorFailures = 0;
        }
        saveSettings();
    }

    boolean isOverlapping() {
        return overlapping;
    }

    void setOverlapping(boolean value) {
        overlapping = value;
        saveSettings();
    }

    boolean isLoading() {
        return loading;
    }

    /** Bumped whenever the sound list or the load status changes. */
    long revision() {
        return revision;
    }

    String lastStatus() {
        return lastStatus;
    }

    int errorCount() {
        synchronized (lock) {
            return errors.size();
        }
    }

    List<String> lastErrors() {
        synchronized (lock) {
            return Collections.unmodifiableList(new ArrayList<>(errors));
        }
    }

    /** Opens config/pv-soundpad in the system file manager. */
    void openFolder() {
        if (directory == null) return;
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            LOG.warn("Failed to create {}", directory, e);
        }

        Path target = directory.toAbsolutePath();
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(target.toFile());
                LOG.info("Opened sound folder {}", target);
                return;
            }
        } catch (Throwable t) {
            LOG.warn("Desktop.open failed, falling back to a system command", t);
        }

        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                new ProcessBuilder("explorer.exe", target.toString()).start();
            } else if (os.contains("mac")) {
                new ProcessBuilder("open", target.toString()).start();
            } else {
                new ProcessBuilder("xdg-open", target.toString()).start();
            }
            LOG.info("Opened sound folder {} via a system command", target);
        } catch (Throwable t) {
            LOG.error("Failed to open {}", target, t);
        }
    }

    /**
     * Copies dropped audio files (or the audio files of a dropped folder) into the
     * sound folder and reloads. Files are never overwritten: duplicates get " (2)".
     */
    void importFiles(List<Path> paths) {
        if (directory == null || paths == null || paths.isEmpty()) return;

        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            LOG.warn("Failed to create {}", directory, e);
            return;
        }

        int copied = 0;
        String problem = null;

        for (Path path : paths) {
            if (path == null) continue;
            try {
                if (Files.isDirectory(path)) {
                    try (Stream<Path> stream = Files.list(path)) {
                        for (Path child : stream.filter(Files::isRegularFile).filter(AudioLoader::isSupported)
                                .collect(Collectors.toList())) {
                            copyInto(child);
                            copied++;
                        }
                    }
                } else if (AudioLoader.isSupported(path)) {
                    copyInto(path);
                    copied++;
                } else if (problem == null) {
                    problem = path.getFileName() + " — не .wav/.mp3";
                }
            } catch (Throwable t) {
                if (problem == null) problem = path.getFileName() + ": " + describe(t);
                LOG.warn("Failed to import {}", path, t);
            }
        }

        if (copied > 0) {
            LOG.info("Imported {} file(s) into {}", copied, directory);
            reloadAsync();
            return;
        }

        synchronized (lock) {
            lastStatus = problem == null ? "перетащите .wav или .mp3" : problem;
            revision++;
        }
    }

    private void copyInto(Path source) throws IOException {
        Files.copy(source, uniqueTarget(source.getFileName().toString()));
    }

    private Path uniqueTarget(String name) {
        Path target = directory.resolve(name);
        if (!Files.exists(target)) return target;

        int dot = name.lastIndexOf('.');
        String base = dot < 0 ? name : name.substring(0, dot);
        String extension = dot < 0 ? "" : name.substring(dot);

        for (int i = 2; i < 1000; i++) {
            Path candidate = directory.resolve(base + " (" + i + ")" + extension);
            if (!Files.exists(candidate)) return candidate;
        }
        return directory.resolve(base + "-" + System.currentTimeMillis() + extension);
    }

    /** Cheap poll used by the menu to notice files dropped into the folder. */
    boolean folderChanged() {
        if (directory == null || loading || folderSignature < 0L) return false;

        try (Stream<Path> stream = Files.walk(directory)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(AudioLoader::isSupported)
                    .sorted(Comparator.comparing(path -> path.toString().toLowerCase(Locale.ROOT)))
                    .collect(Collectors.toList());
            return signatureOf(directory, files) != folderSignature;
        } catch (IOException e) {
            return false;
        }
    }

    private static long signatureOf(Path root, List<Path> files) {
        long signature = 17L;
        for (Path file : files) {
            signature = signature * 31 + root.relativize(file).toString().hashCode();
            try {
                signature = signature * 31 + Files.size(file);
            } catch (IOException ignored) {
            }
        }
        return signature;
    }

    private void ensureExampleSound() {
        try (Stream<Path> stream = Files.list(directory)) {
            boolean hasSounds = stream.anyMatch(AudioLoader::isSupported);
            if (hasSounds) return;
        } catch (IOException e) {
            LOG.error("Failed to list {}", directory, e);
            return;
        }

        Path file = directory.resolve("example-beep.wav");
        AudioFormat format = new AudioFormat(48000f, 16, 1, true, false);
        int frames = 14400;
        double duration = frames / 48000.0;
        byte[] data = new byte[frames * 2];

        for (int i = 0; i < frames; i++) {
            double time = i / 48000.0;
            double envelope = Math.min(1.0, Math.min(time / 0.01, (duration - time) / 0.05));
            short value = (short) (Math.sin(2 * Math.PI * 660 * time) * 12000 * Math.max(0.0, envelope));
            data[i * 2] = (byte) (value & 0xFF);
            data[i * 2 + 1] = (byte) ((value >> 8) & 0xFF);
        }

        try (AudioInputStream input = new AudioInputStream(new ByteArrayInputStream(data), format, frames)) {
            AudioSystem.write(input, AudioFileFormat.Type.WAVE, file.toFile());
            LOG.info("Created example sound {}", file);
        } catch (Exception e) {
            LOG.warn("Failed to create example sound", e);
        }
    }

    /**
     * Rescans the sound folder on a background thread. The game thread only swaps the
     * finished result in, so playing and rendering never stall on disk I/O.
     */
    void reloadAsync() {
        synchronized (lock) {
            if (loading) {
                reloadQueued = true;
                return;
            }
            loading = true;
            lastStatus = "читаю папку…";
            errors.clear();
            revision++;
        }

        Thread thread = new Thread(() -> {
            ScanResult result;
            try {
                result = scan();
            } catch (Throwable t) {
                LOG.error("Failed to scan {}", directory, t);
                result = new ScanResult();
                result.errors.add("сканирование: " + describe(t));
            }

            ScanResult finished = result;
            try {
                Minecraft.getInstance().execute(() -> apply(finished));
            } catch (Throwable t) {
                LOG.error("Failed to publish the loaded sounds", t);
                synchronized (lock) {
                    loading = false;
                    lastStatus = "не удалось применить загруженные звуки";
                    revision++;
                }
            }
        }, "pv-soundpad-loader");
        thread.setDaemon(true);
        thread.start();
    }

    private ScanResult scan() {
        ScanResult result = new ScanResult();
        if (directory == null) {
            result.errors.add("папка конфигурации недоступна");
            return result;
        }

        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(directory)) {
            files.addAll(stream
                    .filter(Files::isRegularFile)
                    .filter(AudioLoader::isSupported)
                    .collect(Collectors.toList()));
        } catch (IOException e) {
            LOG.error("Failed to scan {}", directory, e);
            result.errors.add("сканирование: " + describe(e));
        }

        files.sort(Comparator.comparing(path -> path.toString().toLowerCase(Locale.ROOT)));
        result.signature = signatureOf(directory, files);

        for (Path file : files) {
            String relative = relativeName(file);
            try {
                AudioLoader.Loaded loaded = AudioLoader.load(file);
                String name = stripExtension(relative);
                result.sounds.add(new Sound(
                        name,
                        relative,
                        AudioLoader.formatLabel(file),
                        loaded.pcm,
                        loaded.seconds
                ));
            } catch (Throwable t) {
                String message = relative + ": " + describe(t);
                result.errors.add(message);
                if (result.errors.size() <= MAX_ERRORS) {
                    LOG.warn("Failed to load {}: {}", file, describe(t));
                }
            }
        }
        return result;
    }

    private void apply(ScanResult result) {
        boolean again;
        synchronized (lock) {
            if (closed) {
                loading = false;
                return;
            }
            sounds.clear();
            sounds.addAll(result.sounds);
            if (!overlapping) active.clear();

            folderSignature = result.signature;

            errors.clear();
            int limit = Math.min(result.errors.size(), MAX_ERRORS);
            errors.addAll(result.errors.subList(0, limit));

            loading = false;
            again = reloadQueued;
            reloadQueued = false;
            lastStatus = buildStatus(result);
            revision++;
        }

        LOG.info("Loaded {} sound(s) from {}, {} error(s)", result.sounds.size(), directory, result.errors.size());

        if (again) reloadAsync();
    }

    private static String buildStatus(ScanResult result) {
        StringBuilder status = new StringBuilder("обновлено: ").append(plural(result.sounds.size()));
        if (!result.errors.isEmpty()) {
            status.append(" · ошибок: ").append(result.errors.size());
        }
        return status.toString();
    }

    private static String plural(int count) {
        int mod10 = count % 10;
        int mod100 = count % 100;
        if (mod10 == 1 && mod100 != 11) return count + " звук";
        if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return count + " звука";
        return count + " звуков";
    }

    private String relativeName(Path file) {
        if (directory == null) return file.getFileName().toString();
        return directory.relativize(file).toString().replace('\\', '/');
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) {
            return error.getClass().getSimpleName();
        }
        return message;
    }

    void play(Sound sound) {
        if (sound == null) return;

        synchronized (lock) {
            if (!overlapping) fadeOutAll();
            active.add(new Playback(sound));
        }
    }

    void play(int index) {
        synchronized (lock) {
            if (index < 0 || index >= sounds.size()) return;
            Sound sound = sounds.get(index);
            if (!overlapping) fadeOutAll();
            active.add(new Playback(sound));
        }
    }

    boolean isPlaying(Sound sound) {
        return playProgress(sound) >= 0f;
    }

    /** -1 when the sound is not playing, otherwise playback progress in 0..1. */
    float playProgress(Sound sound) {
        if (sound == null) return -1f;

        synchronized (lock) {
            for (Playback playback : active) {
                if (playback.sound == sound && !playback.stopping) {
                    if (playback.pcm.length == 0) return 0f;
                    return (float) Math.min(1.0, playback.position / playback.pcm.length);
                }
            }
            return -1f;
        }
    }

    void stopAll() {
        synchronized (lock) {
            fadeOutAll();
        }
    }

    /** Stops a single sound; it fades out over a few milliseconds instead of clicking. */
    void stop(Sound sound) {
        if (sound == null) return;

        synchronized (lock) {
            for (Playback playback : active) {
                if (playback.sound == sound) playback.stopping = true;
            }
        }
    }

    private void fadeOutAll() {
        for (Playback playback : active) {
            playback.stopping = true;
        }
    }

    void reset() {
        synchronized (lock) {
            active.clear();
        }
        closeMonitor();
        monitorFailures = 0;
    }

    void onCapture(AudioCaptureEvent event) {
        try {
            short[] samples = event.getSamples();
            if (samples == null || samples.length == 0) return;

            int channels = 1;
            try {
                AudioFormat format = event.getDevice().getFormat();
                if (format != null && format.getChannels() > 0) channels = format.getChannels();
            } catch (Throwable ignored) {
            }

            int perChannel = samples.length / channels;
            if (perChannel <= 0) return;

            short[] extra = nextFrame(perChannel);
            if (extra == null) return;

            for (int i = 0; i < perChannel; i++) {
                int add = extra[i];
                if (add == 0) continue;
                for (int channel = 0; channel < channels; channel++) {
                    int index = i * channels + channel;
                    int value = samples[index] + add;
                    if (value > Short.MAX_VALUE) value = Short.MAX_VALUE;
                    if (value < Short.MIN_VALUE) value = Short.MIN_VALUE;
                    samples[index] = (short) value;
                }
            }

            writeMonitor(extra);
        } catch (Throwable t) {
            LOG.error("Failed to mix soundpad audio", t);
        }
    }

    private short[] nextFrame(int length) {
        synchronized (lock) {
            if (active.isEmpty()) return null;

            double step = SOURCE_FRAME / (double) length;
            float fadeStep = 1f / STOP_FADE_SAMPLES;
            int[] accumulator = new int[length];
            float gain = volume;

            for (Iterator<Playback> iterator = active.iterator(); iterator.hasNext(); ) {
                Playback playback = iterator.next();
                boolean finished = false;

                for (int i = 0; i < length; i++) {
                    double position = playback.position;
                    int index = (int) position;
                    if (index >= playback.pcm.length) {
                        finished = true;
                        break;
                    }
                    int next = Math.min(index + 1, playback.pcm.length - 1);
                    double frac = position - index;
                    double sample = playback.pcm[index] * (1.0 - frac) + playback.pcm[next] * frac;

                    if (playback.stopping) {
                        sample *= Math.max(0f, playback.fade);
                        playback.fade -= fadeStep;
                        if (playback.fade <= 0f) {
                            finished = true;
                            break;
                        }
                    }

                    accumulator[i] += (int) Math.round(sample);
                    playback.position += step;
                }

                if (finished || playback.position >= playback.pcm.length) iterator.remove();
            }

            short[] frame = new short[length];
            for (int i = 0; i < length; i++) {
                int value = Math.round(accumulator[i] * gain);
                if (value > Short.MAX_VALUE) value = Short.MAX_VALUE;
                if (value < Short.MIN_VALUE) value = Short.MIN_VALUE;
                frame[i] = (short) value;
            }
            return frame;
        }
    }

    private void writeMonitor(short[] frame) {
        if (monitorDisabled || !monitoring) return;

        try {
            AlContextOutputDevice output = client.getDeviceManager().getOutputDevice().orElse(null);
            if (output == null || !output.isOpen()) {
                // No open output device (not in a voice channel yet): monitoring simply waits,
                // this is not a failure of the soundpad itself.
                return;
            }

            LoopbackSource source = monitor;
            if (source == null) {
                source = client.getSourceManager().createLoopbackSource(true);
                monitor = source;
            }
            if (source.isClosed()) source.initialize(false);
            source.write(frame);
            monitorFailures = 0;
        } catch (Throwable t) {
            closeMonitor();
            monitorFailures++;
            if (monitorFailures >= MAX_MONITOR_FAILURES) {
                monitorDisabled = true;
                LOG.warn("Local sound monitoring disabled after {} failures", monitorFailures, t);
            }
        }
    }

    private void closeMonitor() {
        LoopbackSource source = monitor;
        monitor = null;
        if (source != null) {
            try {
                source.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void loadSettings() {
        if (settingsFile == null || !Files.isRegularFile(settingsFile)) return;

        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(settingsFile)) {
            properties.load(input);
            volume = clampVolume(Float.parseFloat(properties.getProperty("volume", "1.0")));
            monitoring = Boolean.parseBoolean(properties.getProperty("monitoring", "true"));
            overlapping = Boolean.parseBoolean(properties.getProperty("overlapping", "true"));
        } catch (Exception e) {
            LOG.warn("Failed to read {}", settingsFile, e);
        }
    }

    private void saveSettings() {
        if (settingsFile == null) return;

        Properties properties = new Properties();
        properties.setProperty("volume", Float.toString(volume));
        properties.setProperty("monitoring", Boolean.toString(monitoring));
        properties.setProperty("overlapping", Boolean.toString(overlapping));

        try (OutputStream output = Files.newOutputStream(settingsFile)) {
            properties.store(output, "PV Soundpad");
        } catch (IOException e) {
            LOG.warn("Failed to write {}", settingsFile, e);
        }
    }

    private static float clampVolume(float value) {
        return Math.max(0.0f, Math.min(MAX_VOLUME, value));
    }

    private static final class ScanResult {

        private final List<Sound> sounds = new ArrayList<>();
        private final List<String> errors = new ArrayList<>();
        private long signature = -1L;
    }

    private static final class Playback {

        private final Sound sound;
        private final short[] pcm;
        private double position;
        private boolean stopping;
        private float fade = 1f;

        private Playback(Sound sound) {
            this.sound = sound;
            this.pcm = sound.pcm;
        }
    }
}
