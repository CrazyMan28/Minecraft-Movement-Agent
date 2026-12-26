import movement.Motion;

public class MotionTest {
    public static void main(String[] args) {
        assert Motion.wrap(-358) == 2;
        assert Motion.wrap(358) == -2;
        assert Math.abs(Motion.bearing(1, 0) + 90) < 0.01;
        for (int angle : new int[]{1, 37, 90, 179, -179}) {
            var turn = new Motion.Turn(0, 0, angle, 28);
            double before = 0, peak = 0;
            int ticks = 0;
            while (!turn.done()) {
                turn.advance();
                double step = Math.abs(turn.yaw() - before);
                assert step <= 15 : step;
                assert Math.abs(turn.yaw()) >= Math.abs(before);
                peak = Math.max(peak, step);
                before = turn.yaw();
                assert ++ticks <= 40;
            }
            assert Math.abs(before - angle) < 0.01;
            assert Math.abs(turn.pitch() - 28) < 0.01;
            assert ticks >= 5 && peak > Math.abs(angle) / (double) ticks;
        }
        System.out.println("Motion checks passed");
    }
}
