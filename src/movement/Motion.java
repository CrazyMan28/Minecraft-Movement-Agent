package movement;

import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

public final class Motion {
    public static double wrap(double degrees) {
        return degrees - 360 * Math.floor((degrees + 180) / 360);
    }

    public static double bearing(double dx, double dz) {
        return Math.toDegrees(Math.atan2(-dx, dz));
    }

    public static double limit(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    // A continuous two-axis reach. Retargeting preserves velocity, including
    // across a change of block. Use short integration steps even on slow frames.
    public static final class Hand {
        private double yaw, pitch, vy, vp;
        private final RandomGenerator variation;
        private double targetYaw, targetPitch, bend, reach, remaining, skew, ramp;
        private double rate = 28, peak = 360;

        public Hand(double yaw, double pitch) {
            this(yaw, pitch, ThreadLocalRandom.current());
        }

        public Hand(double yaw, double pitch, RandomGenerator variation) {
            this.variation = variation;
            this.yaw = targetYaw = yaw;
            this.pitch = targetPitch = pitch;
        }

        public void aim(double y, double p, double tempo) {
            track(y, p);
            reach = distance();
            // Sample once per stroke. Keep fine work tight and give broad
            // turns more latitude in tempo, curvature and time to peak.
            double sweep = limit((reach - 6) / 74, 0, 1);
            double pace = limit(tempo * (1 + sweep * variation.nextDouble(-.10, .10)), .85, 1.15);
            rate = pace * (27 - 5 * sweep);
            peak = limit(pace * (240 + 1.4 * reach), 230, 415);
            bend = Math.min(3.2, Math.abs(wrap(y - yaw)) * .042)
                    * variation.nextDouble(-.72, 1.0);
            skew = variation.nextDouble(.02, .16) * sweep;
            remaining = 1;
            ramp = speed() < 3 ? 0 : 1;
        }

        public void track(double y, double p) {
            targetYaw = y;
            targetPitch = limit(p, -90, 90);
        }

        public double distance() {
            return Math.hypot(wrap(targetYaw - yaw), targetPitch - pitch);
        }

        public double speed() { return Math.hypot(vy, vp); }
        public double yaw() { return yaw; }
        public double pitch() { return pitch; }
        public boolean settled() { return distance() < .08 && speed() < 3; }

        public void advance(double seconds) {
            double dt = limit(seconds, 0, .065);
            int n = Math.max(1, (int)Math.ceil(dt * 240));
            double h = dt / n;
            for (int i = 0; i < n; i++) {
                double y = wrap(targetYaw - yaw);
                // Only the initial stroke curves. A moving target must never
                // restart that stroke as its distance from the aim increases.
                remaining = Math.min(remaining, limit((distance() - .1) / Math.max(1, reach), 0, 1));
                double fraction = remaining;
                double p = targetPitch - pitch - 4 * bend * fraction * (1 - fraction);
                double omega = rate;
                // Limit input acceleration, not the angle itself. The braking
                // part of a flick can then flow directly into fine tracking.
                double ay = omega * (omega * y - 2 * vy);
                double ap = .93 * omega * (.93 * omega * p - 2 * vp);
                ramp = Math.min(1, ramp + h / .038);
                double scale = Math.min(1, 5500 / Math.max(1, Math.hypot(ay, ap)))
                               * ramp * ramp * (3 - 2 * ramp);
                vy += h * ay * scale;
                vp += h * ap * scale;
                // A long turn reaches peak speed near its middle. A flat
                // velocity ceiling would make the central arc a constant pan.
                double phase = fraction - .5 - skew;
                double envelope = peak * (1 - 1.35 * phase * phase);
                double cap = Math.min(1, Math.min(envelope, Math.sqrt(8200 * Math.hypot(y, p))) /
                                      Math.max(.001, speed()));
                vy *= cap;
                vp *= cap;
                yaw += h * vy;
                pitch = limit(pitch + h * vp, -90, 90);
            }
        }
    }
}
