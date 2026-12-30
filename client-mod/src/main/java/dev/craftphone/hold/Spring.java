package dev.craftphone.hold;

/**
 * A critically damped spring, solved exactly, so motion looks the same at any frame rate. Position and speed never
 * jump, whatever moment the target changes. The phone in the hand steps once per tick and computes the frames in
 * between; the interface steps once per frame, with milliseconds as its unit.
 */
public final class Spring {
    private final double stiffness; // per tick; within 1 % of the target after about 6.6 / stiffness ticks
    private double fromX, fromV, target, time; // state at the last tick, and how long (in spring time) that tick lasted
    private double x, v;

    public Spring(double stiffness) { this.stiffness = stiffness; }

    public Spring(double stiffness, double at) { this(stiffness); snap(at); }

    public void tick(double newTarget, double speed) {
        if (speed <= 0) { snap(newTarget); return; } // reduced motion
        fromX = x; fromV = v; target = newTarget; time = speed;
        double e = Math.exp(-stiffness * time), c = fromV + stiffness * (fromX - target);
        x = target + (fromX - target + c * time) * e;
        v = (fromV - stiffness * c * time) * e;
    }

    public void snap(double to) { x = fromX = target = to; v = fromV = 0; }

    /** What it measures has moved by this much: the motion goes on from there. */
    public void shift(double by) { x += by; }

    public double now() { return x; }

    /** Within eps of the target, and too slow to leave that again. */
    public boolean settled(double eps) { return Math.abs(x - target) < eps && Math.abs(v) < eps * stiffness; }

    /** Position between the last two ticks. */
    float at(float tickDelta) {
        double t = time * tickDelta;
        return (float) (target + (fromX - target + (fromV + stiffness * (fromX - target)) * t) * Math.exp(-stiffness * t));
    }
}
