import movement.Motion;

public class MotionTest {
    public static void main(String[] args) {
        assert Motion.wrap(-358) == 2;
        assert Motion.wrap(358) == -2;
        assert Math.abs(Motion.bearing(1, 0) + 90) < 0.01;
        for (int fps : new int[]{15, 30, 60, 90, 144, 240}) {
            for (int angle : new int[]{1, 37, 90, 179, -179, 359}) {
                var hand = new Motion.Hand(0, 0);
                hand.aim(angle, 28, 1);
                double before = 0, peak = 0;
                int frame = 0;
                while (!hand.settled()) {
                    hand.advance(1.0 / fps);
                    double step = Math.abs(hand.yaw() - before);
                    assert step * fps <= 421 : step;
                    peak = Math.max(peak, step);
                    before = hand.yaw();
                    assert ++frame < fps * 1.3 : angle;
                }
                assert Math.abs(Motion.wrap(before - angle)) < .1;
                assert Math.abs(hand.pitch() - 28) < .1;
                assert peak > Math.abs(Motion.wrap(angle)) / frame;
            }
            var hand = new Motion.Hand(179, 85);
            hand.aim(-179, 90, 1);
            for (int i = 0; i < fps; i++) {
                hand.advance(1.0 / fps);
                assert hand.yaw() >= 179 && hand.yaw() < 182;
                assert hand.pitch() <= 90;
            }
            assert hand.settled();
            hand.aim(20, -65, 1);
            hand.advance(.05);
            double speed = hand.speed();
            hand.aim(-75, -10, 1);
            assert hand.speed() == speed;
            for (int i = 0; i < fps * 2; i++) hand.advance(1.0 / fps);
            assert hand.settled();
        }
        System.out.println("Motion checks passed");
    }
}
