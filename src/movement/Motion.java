package movement;

public final class Motion {
    public static double wrap(double degrees) {
        return degrees - 360 * Math.floor((degrees + 180) / 360);
    }

    public static double bearing(double dx, double dz) {
        return Math.toDegrees(Math.atan2(-dx, dz));
    }

    // Minimum-jerk reach. Both speed and acceleration vanish at the endpoints.
    public static final class Turn {
        private final double startYaw, startPitch, dy, dp;
        private final int ticks;
        private int elapsed;
        private double progress;

        public Turn(double yaw, double pitch, double targetYaw, double targetPitch) {
            this(yaw, pitch, targetYaw, targetPitch, 5);
        }

        Turn(double yaw, double pitch, double targetYaw, double targetPitch, int minimumTicks) {
            startYaw = yaw;
            startPitch = pitch;
            dy = wrap(targetYaw - yaw);
            dp = targetPitch - pitch;
            ticks = Math.max(minimumTicks, (int)Math.ceil(Math.max(Math.abs(dy), Math.abs(dp)) / 8));
        }

        public void advance() {
            double t = Math.min(1, ++elapsed / (double) ticks);
            progress = t*t*t * (10 + t * (-15 + 6*t));
        }

        public float yaw() { return (float)(startYaw + dy * progress); }
        public float pitch() { return (float)(startPitch + dp * progress); }
        public boolean done() { return elapsed >= ticks; }
        public double remainingYaw() { return Math.abs(dy * (1 - progress)); }
    }
}
