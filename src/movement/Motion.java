package movement;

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
        private double targetYaw, targetPitch, bend, reach;
        private double rate = 28, peak = 360;

        public Hand(double yaw, double pitch) {
            this.yaw = targetYaw = yaw;
            this.pitch = targetPitch = pitch;
        }

        public void aim(double y, double p, double tempo) {
            track(y, p);
            reach = distance();
            rate = limit(tempo, .85, 1.15) * (reach > 70 ? 22 : 27);
            peak = limit(tempo * (240 + 1.4 * reach), 230, 415);
            // During broad sweeps the hand rises slightly before settling.
            bend = Math.min(3.2, Math.abs(wrap(y - yaw)) * .042);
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
                double fraction = limit(distance() / Math.max(1, reach), 0, 1);
                double p = targetPitch - pitch - 4 * bend * fraction * (1 - fraction);
                double omega = rate;
                // Limit input acceleration, not the angle itself. The braking
                // part of a flick can then flow directly into fine tracking.
                double ay = omega * (omega * y - 2 * vy);
                double ap = .93 * omega * (.93 * omega * p - 2 * vp);
                double scale = Math.min(1, 5500 / Math.max(1, Math.hypot(ay, ap)));
                vy += h * ay * scale;
                vp += h * ap * scale;
                // A long turn reaches peak speed near its middle. A flat
                // velocity ceiling would make the central arc a constant pan.
                double envelope = peak * (1 - 1.35 * (fraction - .5) * (fraction - .5));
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
