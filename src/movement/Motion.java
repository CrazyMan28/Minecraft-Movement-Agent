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
        private double targetYaw, targetPitch, rate = 28;
        private Stroke stroke;
        private double strokeY, strokeP;

        // A mouse swipe from rest has a finite length. Leave some of it to
        // the fingers, which can finish the correction as the wrist slows.
        private static final class Stroke {
            final double y, p, arc, duration, trim, delay, skew;
            double time, leftY, leftP;

            Stroke(double y, double p, double pace, RandomGenerator random) {
                this.y = leftY = y;
                this.p = leftP = p;
                double length = Math.hypot(y, p);
                duration = Math.max(length / 365, (.125 + length * .00225) / pace);
                trim = Math.min(4.5 / length, random.nextDouble(.008, .06));
                delay = random.nextDouble(.68, .94);
                arc = Math.min(3.1, Math.abs(y) * .045) * random.nextDouble(-.8, 1);
                skew = random.nextDouble(.04, .26);
            }

            private static double ease(double t) {
                t = limit(t, 0, 1);
                return t * t * t * (10 + t * (6 * t - 15));
            }

            void advance(double dt) {
                time += dt;
                double t = Math.min(1, time / duration);
                double gross = ease(t + skew * t * (1 - t));
                double fine = ease((time - delay * duration) / .134);
                double remaining = (1 - gross) * (1 - trim) + (1 - fine) * trim;
                leftY = y * remaining;
                leftP = p * remaining + arc * 4 * gross * (1 - gross);
            }
        }

        public Hand(double yaw, double pitch) {
            this(yaw, pitch, ThreadLocalRandom.current());
        }

        public Hand(double yaw, double pitch, RandomGenerator variation) {
            this.variation = variation;
            this.yaw = targetYaw = yaw;
            this.pitch = targetPitch = pitch;
        }

        public void aim(double y, double p, double tempo) {
            vy += strokeY;
            vp += strokeP;
            strokeY = strokeP = 0;
            stroke = null;
            track(y, p);
            double reach = distance();
            // Sample once per stroke. Keep fine work tight and give broad
            // turns more latitude in tempo, curvature and time to peak.
            double sweep = limit((reach - 6) / 74, 0, 1);
            double pace = limit(tempo * (1 + sweep * variation.nextDouble(-.10, .10)), .85, 1.15);
            rate = pace * (27 - 5 * sweep);
            if (reach >= 8 && speed() < 3)
                stroke = new Stroke(wrap(y - yaw), targetPitch - pitch, pace, variation);
        }

        public void track(double y, double p) {
            targetYaw = y;
            targetPitch = limit(p, -90, 90);
        }

        public double distance() {
            return Math.hypot(wrap(targetYaw - yaw), targetPitch - pitch);
        }

        public double speed() { return Math.hypot(vy + strokeY, vp + strokeP); }
        public double yaw() { return yaw; }
        public double pitch() { return pitch; }
        public boolean settled() { return distance() < .08 && speed() < 3; }

        public void advance(double seconds) {
            double dt = limit(seconds, 0, .065);
            int n = Math.max(1, (int)Math.ceil(dt * 240));
            double h = dt / n;
            for (int i = 0; i < n; i++) {
                // Pursue only what changed since the swipe began. Walking
                // moves the target without extending the original swipe.
                double leftY = stroke == null ? 0 : stroke.leftY;
                double leftP = stroke == null ? 0 : stroke.leftP;
                double y = wrap(targetYaw - yaw - leftY);
                double p = targetPitch - pitch - leftP;
                double ay = rate * (rate * y - 2 * vy);
                double ap = .93 * rate * (.93 * rate * p - 2 * vp);
                double scale = Math.min(1, 5500 / Math.max(1, Math.hypot(ay, ap)));
                vy += h * ay * scale;
                vp += h * ap * scale;
                double cap = Math.min(1, Math.min(400, Math.sqrt(8200 * Math.hypot(y, p))) /
                                      Math.max(.001, Math.hypot(vy, vp)));
                vy *= cap;
                vp *= cap;
                strokeY = strokeP = 0;
                if (stroke != null && h > 0) {
                    stroke.advance(h);
                    strokeY = (leftY - stroke.leftY) / h;
                    strokeP = (leftP - stroke.leftP) / h;
                    if (stroke.leftY == 0 && stroke.leftP == 0) stroke = null;
                }
                yaw += h * (vy + strokeY);
                pitch = limit(pitch + h * (vp + strokeP), -90, 90);
            }
        }
    }
}
