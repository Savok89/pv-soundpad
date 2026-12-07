package dev.multitool.pvsoundpad;

import java.util.Locale;

final class Sound {

    final String name;
    final String path;
    final String format;
    final short[] pcm;
    final double seconds;

    Sound(String name, String path, String format, short[] pcm, double seconds) {
        this.name = name;
        this.path = path;
        this.format = format;
        this.pcm = pcm;
        this.seconds = seconds;
    }

    String durationLabel() {
        int total = (int) Math.round(seconds);
        return String.format(Locale.ROOT, "%d:%02d", total / 60, total % 60);
    }

    String tooltip() {
        return path + " · " + format + " · " + durationLabel();
    }
}
