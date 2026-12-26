package dev.nxnative.android;

public final class FcPerformanceJvmTest {
    private static final float NONE = Float.NaN;
    private final FcPerformance policy = new FcPerformance();
    private long time;
    private int live = 60, saved = 60;

    private void tick(float battery, int status, float headroom, float fps, int expected) {
        int change = policy.sample(time += 5000, true, saved, live + " 63 60 0 0", battery, status, headroom, fps);
        if (change != 0) live = change;
        if (live != expected || policy.selection(live) != saved) throw new AssertionError(time + " ms: " + live + " vs " + expected);
    }

    private void cool(int expected) {
        for (int i = 0; i < 9; i++) tick(39, 0, .6f, live, live);
        tick(39, 0, .6f, live, expected);
    }

    private void run() {
        for (int i = 0; i < 360; i++) tick(39, 0, .6f, 60, 60);
        for (int i = 0; i < 5; i++) tick(38, 0, NONE, 36, 60); // a slow scene alone
        tick(42, 1, .8f, 58, 60);
        tick(39, 0, .7f, 60, 60);
        tick(40, 1, .8f, 52, 60);
        tick(40, 1, .8f, 50, 60);
        tick(40, 1, .8f, 53, 45);
        tick(42, 2, NONE, 45, 45);
        time += 60000;
        tick(42, 2, NONE, 45, 45);
        tick(42, 2, NONE, 45, 45);
        tick(42, 2, NONE, 45, 40);
        tick(42, 3, NONE, 40, 30);
        for (int i = 0; i < 12; i++) tick(NONE, -1, NONE, 30, 30);
        for (int i = 0; i < 12; i++) tick(40.5f, 0, NONE, 30, 30);
        for (int i = 0; i < 12; i++) tick(39, 0, NONE, 22, 30);
        cool(40);
        cool(45);
        cool(60);
        tick(37, 0, .92f, 60, 60);
        tick(37, 0, .93f, 60, 60);
        tick(37, 0, .94f, 60, 45);
        live = saved = 40; // manual change during a hold
        cool(40);
        tick(44, 1, NONE, 40, 30);
        cool(40);
        cool(40);
        live = saved = 45;
        tick(44, 1, NONE, 45, 30);
        cool(40);
        cool(45);
        cool(45);
    }

    public static void main(String[] args) {
        new FcPerformanceJvmTest().run();
        assert FcPerformance.scale(4, true) == 3 && FcPerformance.scale(2, true) == 2 && FcPerformance.scale(6, false) == 6;
        FcPerformance statusOnly = new FcPerformance();
        assert statusOnly.sample(0, true, 40, "40 63 40", NONE, 3, NONE, 40) == 30;
        for (int i = 1; i < 10; i++) assert statusOnly.sample(i * 5000, true, 40, "30 63 30", NONE, 0, NONE, 30) == 0;
        assert statusOnly.sample(50000, true, 40, "30 63 30", NONE, 0, NONE, 30) == 40;
        FcPerformance p = new FcPerformance();
        for (String status : new String[]{"", "bad cap data", "60 0 0", "60 32 60", "60 63 60 30 0", "60 63 60 0 1", "45 63 60", "0 63 60"})
            assert p.sample(0, true, 60, status, 45, 3, 1, 40) == 0;
        for (int cap : new int[]{-1, 0, 15, 20, 30})
            assert p.sample(0, true, cap, cap + " 63 30", 45, 3, 1, 30) == 0;
        assert p.sample(0, false, 60, "60 63 60", 44, 3, 1, 60) == 0;
        assert p.sample(0, false, 45, "45 63 45", 42, 0, NONE, 45) == 40;
        assert p.sample(5000, false, 45, "40 63 40", 40, 0, NONE, 40) == 45;
    }
}
