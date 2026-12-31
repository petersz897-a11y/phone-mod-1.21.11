package dev.craftphone.hold;

/**
 * A critically damped spring, solved exactly, so motion looks the same at any frame rate. Position and speed never
 * jump, whatever moment the target changes. The phone in the hand and the interface step once per frame, the one with
 * ticks as its unit, the other with milliseconds.
 */
public final class Spring {
    private final double stiffness; // per tick; within 1 % of the target after about 6.6 / stiffness ticks
    private double target, x, v;

    public Spring(double stiffness) { this.stiffness = stiffness; }

    public Spring(double stiffness, double at) { this(stiffness); snap(at); }

    public void tick(double newTarget, double time) {
        if (time <= 0) { snap(newTarget); return; } // reduced motion
        target = newTarget;
        double e = Math.exp(-stiffness * time), c = v + stiffness * (x - target);
        x = target + (x - target + c * time) * e;
        v = (v - stiffness * c * time) * e;
    }

    public void snap(double to) { x = target = to; v = 0; }

    /** What it measures has moved by this much: the motion goes on from there. */
    public void shift(double by) { x += by; }

    public double now() { return x; }

    /** Within eps of the target, and too slow to leave that again. */
    public boolean settled(double eps) { return Math.abs(x - target) < eps && Math.abs(v) < eps * stiffness; }
}
