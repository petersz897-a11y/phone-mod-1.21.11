package dev.craftphone.record;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Checks on finished files with ffprobe/FFmpeg: stream facts, decodability, loudness and A/V sync. */
public final class MediaProbe {
    private MediaProbe() {}

    /** One ffprobe line per stream plus the container duration, e.g. "stream|codec_name=h264|width=3840|...". */
    public static String streams(Path ffprobe, Path file) throws IOException {
        return Ffmpeg.run(List.of(ffprobe.toString(), "-v", "error", "-show_entries",
                "stream=index,codec_type,codec_name,width,height,avg_frame_rate,r_frame_rate,nb_frames,pix_fmt,sample_rate,channels:stream_tags=title:format=duration:format_tags=comment",
                "-of", "compact", file.toString()), 30).out().strip();
    }

    public static double duration(Path ffprobe, Path file) throws IOException {
        String out = Ffmpeg.run(List.of(ffprobe.toString(), "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", file.toString()), 30).out().strip();
        try { return Double.parseDouble(out.lines().findFirst().orElse("0")); } catch (NumberFormatException e) { return -1; }
    }

    /** Decodes the whole file and returns how many video frames decoded (a cut-off last cluster after a crash is fine); -1 if none. */
    public static long decodeFrames(Path ffmpeg, Path file) throws IOException {
        Ffmpeg.Result r = Ffmpeg.run(List.of(ffmpeg.toString(), "-hide_banner", "-nostats", "-v", "error", "-i", file.toString(), "-map", "0:v:0",
                "-f", "null", "-progress", "pipe:2", "-"), 300);
        long frames = -1;
        for (Matcher m = Pattern.compile("frame=(\\d+)").matcher(r.out()); m.find(); ) frames = Long.parseLong(m.group(1));
        return frames;
    }

    /** mean and max volume in dB (volumedetect) of one audio stream. */
    public static double[] volume(Path ffmpeg, Path file, int audioStream) throws IOException {
        String out = Ffmpeg.run(List.of(ffmpeg.toString(), "-hide_banner", "-nostats", "-i", file.toString(), "-map", "0:a:" + audioStream,
                "-af", "volumedetect", "-f", "null", "-"), 120).out();
        return new double[]{num(out, "mean_volume: (-?[\\d.]+) dB"), num(out, "max_volume: (-?[\\d.]+) dB")};
    }

    /** Times (s) where the picture turns (almost) white: mean luma crosses 200 upwards (white is 235). */
    public static List<Double> flashOnsets(Path ffmpeg, Path file) throws IOException {
        String out = Ffmpeg.run(List.of(ffmpeg.toString(), "-hide_banner", "-nostats", "-i", file.toString(), "-an",
                "-vf", "signalstats,metadata=print:key=lavfi.signalstats.YAVG", "-f", "null", "-"), 300).out();
        List<Double> on = new ArrayList<>();
        Matcher m = Pattern.compile("pts_time:([\\d.]+)[\\s\\S]*?lavfi\\.signalstats\\.YAVG=([\\d.]+)").matcher(out);
        boolean bright = false;
        while (m.find()) {
            boolean b = Double.parseDouble(m.group(2)) > 200;
            if (b && !bright) on.add(Double.parseDouble(m.group(1)));
            bright = b;
        }
        return on;
    }

    /** Times (s) where sound starts after silence (silencedetect silence_end). */
    public static List<Double> soundOnsets(Path ffmpeg, Path file) throws IOException {
        String out = Ffmpeg.run(List.of(ffmpeg.toString(), "-hide_banner", "-nostats", "-i", file.toString(), "-vn",
                "-af", "silencedetect=n=-30dB:d=0.2", "-f", "null", "-"), 300).out();
        List<Double> on = new ArrayList<>();
        for (Matcher m = Pattern.compile("silence_end: ([\\d.]+)").matcher(out); m.find(); ) on.add(Double.parseDouble(m.group(1)));
        return on;
    }

    /** For each flash, the offset (ms) to the nearest sound onset; positive = sound later than picture. */
    public static List<Double> offsetsMs(List<Double> flashes, List<Double> sounds) {
        List<Double> out = new ArrayList<>();
        for (double f : flashes) {
            double best = Double.NaN;
            for (double s : sounds) if (Double.isNaN(best) || Math.abs(s - f) < Math.abs(best)) best = s - f;
            if (!Double.isNaN(best) && Math.abs(best) < 0.5) out.add(best * 1000);
        }
        return out;
    }

    private static double num(String s, String regex) {
        Matcher m = Pattern.compile(regex).matcher(s);
        return m.find() ? Double.parseDouble(m.group(1)) : Double.NaN;
    }
}
