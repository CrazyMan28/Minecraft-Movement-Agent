import movement.Motion;
import java.util.Random;

public class MotionTest {
    public static void main(String[] args) {
        assert Motion.wrap(-358) == 2;
        assert Motion.wrap(358) == -2;
        assert Math.abs(Motion.bearing(1, 0) + 90) < 0.01;
        // After the initial sweep, following a level target must not replay
        // the original arc each time it moves away from the crosshair.
        var random = new Random(301);
        var pursuit = new Motion.Hand(0, 10, random);
        pursuit.aim(90, 10, 1);
        for (int frame = 1; frame <= 180; frame++) {
            if (frame > 60) pursuit.track(90 + (frame - 60) * .6, 10);
            pursuit.advance(1.0 / 60);
            if (frame > 90) {
                assert Math.abs(pursuit.pitch()-10) < .05 : pursuit.pitch();
                assert Math.abs(pursuit.speed()-36) < 1;
            }
        }
        for (int fps : new int[]{15, 30, 60, 90, 144, 240}) {
            for (int angle : new int[]{1, 37, 90, 179, -179, 359}) {
                var hand = new Motion.Hand(0, 0, random);
                hand.aim(angle, 28, 1);
                double before = 0, peak = 0;
                int frame = 0;
                while (!hand.settled()) {
                    hand.advance(1.0 / fps);
                    double step = Math.abs(hand.yaw() - before);
                    assert step * fps <= 760 : step;
                    peak = Math.max(peak, step);
                    before = hand.yaw();
                    assert ++frame < fps * 1.3 : angle;
                }
                assert Math.abs(Motion.wrap(before - angle)) < .1;
                assert Math.abs(hand.pitch() - 28) < .1;
                assert peak > Math.abs(Motion.wrap(angle)) / frame;
                // A quick turn should slow into a short correction, never
                // spend half a second easing through the last few degrees.
                assert frame <= Math.ceil(fps * .76) : frame + " frames at " + fps;
            }
            var hand = new Motion.Hand(179, 85, random);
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
        // Repeat a deliberate horizontal look at irregular frame intervals.
        // The path should vary, the endpoint should not.
        double up = 0, down = 0;
        for (int i = 0; i < 256; i++) {
            var hand = new Motion.Hand(0, 0, random);
            hand.aim(125, 0, 1);
            double before = 0;
            for (int n = 0; !hand.settled(); n++) {
                assert n < 95;
                hand.advance(random.nextDouble(.008, .026));
                assert hand.yaw() >= before - .01 && hand.yaw() <= 125.1;
                before = hand.yaw();
                assert Math.abs(hand.pitch()) < 3.3;
                up = Math.min(up, hand.pitch());
                down = Math.max(down, hand.pitch());
            }
            assert hand.distance() < .08;
        }
        assert up < -1 && down > 1;
        System.out.println("Motion checks passed");
    }
}
