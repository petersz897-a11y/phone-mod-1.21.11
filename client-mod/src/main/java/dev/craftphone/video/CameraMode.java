package dev.craftphone.video;

/** A capture mode a camera really reports (width x height at frames per second). */
public record CameraMode(int width, int height, int fps) {
    @Override public String toString() { return width + "x" + height + "@" + fps; }
}
