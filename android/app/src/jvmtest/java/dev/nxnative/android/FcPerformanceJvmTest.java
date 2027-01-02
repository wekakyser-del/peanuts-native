package dev.nxnative.android;

public final class FcPerformanceJvmTest {
    private static final float NONE = Float.NaN;
    private final FcPerformance policy = new FcPerformance();
    private long time;
    private int live = 60, saved = 60;

    private void tick(float battery, int status, float headroom, float fps, int expected) {
        int change = policy.sample(time += 5000, true, saved, live + " 63 60 0 0", battery, status, headroom, fps, NONE, NONE, false);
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

    private static void scenes() {
        FcScene s = new FcScene();
        long[] w = new long[4];
        long now = 0;
        s.observe(now, w);
        assert s.menu();
        for (int i = 0; i < 2; i++) {
            w[0] += 15; w[1] += 315; w[2] += 3300; w[3] += 1110;
            s.observe(now += 500, w);
            assert s.menu() == (i == 0);
        }
        for (int i = 0; i < 6; i++) {
            w[0] += 30; w[1] += 30; w[2] += 90; w[3] += 1380;
            s.observe(now += 500, w);
            assert s.menu() == (i == 5);
        }
        // A busy transition in squad management can dispatch more than a match.
        for (int i = 0; i < 4; i++) {
            w[0] += 15; w[1] += 1500; w[2] += 300; w[3] += 4500;
            s.observe(now += 500, w);
            assert s.menu();
        }
        s.toggle();
        assert !s.menu() && !s.automatic();
        s.toggle();
        assert s.menu() && !s.automatic();
        for (int i = 0; i < 10; i++) { w[0] += 15; s.observe(now += 500, w); }
        assert s.menu();
        s.auto();
        assert s.automatic() && !s.menu(); // missing counters fail open
    }

    private static void limits() {
        FcPerformance p = new FcPerformance();
        assert p.sample(0, true, 60, "60 63 60", 37, 0, NONE, 60, .65f, 10, true) == 30;
        assert p.selection(30) == 60;
        assert p.sample(5000, true, 60, "30 63 60", 37, 0, NONE, 30, .65f, 10, false) == 60;
        assert p.sample(10000, true, 60, "60 63 60", 42, 0, NONE, 60, .4f, 10, true) == 30;
        assert p.sample(10500, true, 60, "30 63 60", 42, 0, NONE, 30, .4f, 10, false) == 40;
        assert p.sample(11000, true, 60, "40 63 60", 42, 0, NONE, 40, .4f, 10, true) == 30;
        assert p.sample(11500, true, 60, "30 63 60", 41.4f, 0, NONE, 30, .4f, 10, false) == 40;
        for (int i = 0; i < 12; i++) assert p.sample(12000 + 5000 * i, true, 60, "40 63 60", 41.3f, 0, NONE, 40, .4f, 14, false) == 0;
        assert p.sample(72000, true, 60, "40 63 60", 41.3f, 0, NONE, 40, .4f, 14, false) == 45;
        for (int i = 0; i < 12; i++) assert p.sample(77000 + 5000 * i, true, 60, "45 63 60", 40, 0, NONE, 45, .37f, 11, false) == 0;
        assert p.sample(137000, true, 60, "45 63 60", 44, 0, NONE, 45, .37f, 12, false) == 30;
        assert p.sample(138000, true, 60, "30 63 60", 44, 0, NONE, 30, .37f, 12, false) == 0;
        assert p.sample(139000, true, 30, "30 63 60", 38, 0, NONE, 30, .65f, 10, false) == 0;
        assert p.selection(30) == 30;
        assert p.sample(140000, true, 60, "60 32 60", 37, 0, NONE, 60, .65f, 10, true) == 0;
        assert p.sample(145000, true, 60, "45 63 60", 37, 0, NONE, 45, .65f, 10, true) == 0;
        for (int i = 0; i < 3; i++)
            assert p.sample(150000 + 5000 * i, true, 60, "60 63 60", 39.7f, 0, NONE, 55, .37f, 13, false) == (i == 2 ? 45 : 0);
    }

    private static void idleMenu() {
        for (int mask : new int[]{63, 61}) {
            FcPerformance p = new FcPerformance();
            assert p.sample(0, true, 60, "60 " + mask + " 60", 36, 0, NONE, 60, 1, 8, true) == 30;
            for (int i = 0; i <= 90; i++) assert p.menuSample(i * 500, true) == (i == 90);
            int low = mask == 63 ? 20 : 30;
            assert p.sample(45000, true, 60, "30 " + mask + " 60", 36, 0, NONE, 30, 1, 8, true) == (low == 20 ? 20 : 0);
            assert p.selection(low) == 60;
            assert p.input();
            assert !p.input();
            assert p.sample(45100, true, 60, low + " " + mask + " 60", 36, 0, NONE, low, 1, 8, true) == (low == 20 ? 30 : 0);
            for (int i = 0; i <= 89; i++) assert !p.menuSample(46000 + i*500, true);
            assert !p.menuSample(100000, true); // gap
            assert !p.menuSample(100500, false);
            p.scene.toggle();
            p.scene.toggle(); // manual menu
            for (int i = 0; i <= 91; i++) assert !p.menuSample(101000 + i*500, true);
            p.scene.auto();
            for (int i = 0; i <= 90; i++) assert p.menuSample(150000 + i*500, true) == (i == 90);
            p.sample(195000, true, 60, "30 " + mask + " 60", 44, 3, NONE, 30, 1, 8, true);
            assert p.menuSample(195500, false);
            assert p.sample(195500, true, 60, low + " " + mask + " 60", 44, 3, NONE, low, 1, 8, false) == (low == 20 ? 30 : 0);
            assert p.limit() == 30 && p.selection(30) == 60; // no thermal bypass
        }
        FcLoad load = new FcLoad();
        assert load.sample(0, 0, 20, true, true, 20, 16, 9, false) == FcLoad.MENU;
        for (int i = 1; i <= 3; i++)
            assert load.sample(i*500, i*18, 40, false, true, 37, 28, 12, true) == (i == 3 ? FcLoad.LINEAR : 0);
        assert load.sample(2000, 72, 40, false, true, 37, 28, 12, false) == 0;
    }

    private static void runqueue() {
        for (int scenario = 0; scenario < 7; scenario++) {
            Trial t = new Trial();
            for (int i = 0; i < 3; i++) {
                t.work[8] = scenario == 1 ? i + 1 : 99;
                t.work[9] = scenario == 2 ? -1 : scenario == 3 ? 1000000000L - i*95000000L : i*95000000L;
                if (scenario == 4) t.work[7] += 57000000;
                boolean placed = t.tick(true, 40, 38, scenario == 5 ? 20 : 19, 21, 15, scenario == 6 ? 22 : 13, 0);
                assert placed == (i == 2 && scenario == 0);
            }
            if (scenario == 0) {
                assert t.workers.mask() == 1 && t.workers.reason.equals("runqueue") && t.workers.queuedMs == 5;
                assert !t.tick(false, 40, 37, 19, 21, 15, 10, 1);
            }
        }
    }

    private static final class Trial {
        final FcWorkers workers = new FcWorkers();
        final long[] work = new long[11];
        long now;
        boolean tick(boolean allow, int cap, int fps, int frames, int recording, int cpu, int gpu, int count) {
            work[0] += frames;
            work[4] += recording * frames * 1000000L;
            work[5] += cpu * frames * 1000000L;
            return workers.sample(now += 500, cap, allow, fps, gpu, work, count);
        }
        boolean drop() { return tick(true, 40, 25, 13, 17, 10, 11, 2); }
        void start() {
            assert !drop() && !drop() && !drop() && drop();
            assert workers.placed();
        }
    }

    private static void checkStalls() {
        Trial t = new Trial();
        for (int i = 0; i < 3; i++) {
            t.work[6] += 416 * 7;
            assert t.tick(true, 40, 13, 7, 58, 24, 11, 0) == (i == 2);
        }
        assert t.workers.mask() == 1 && t.workers.reason.equals("stall");
        assert !t.tick(false, 40, 13, 7, 58, 24, 11, 1);
        t = new Trial();
        for (int i = 0; i < 3; i++) {
            t.work[7] += 100000000L;
            assert !t.tick(true, 40, 13, 7, 58, 24, 11, 0);
        }
        t.workers.reset();
        assert !t.tick(true, 40, 13, 7, 58, 24, 11, 0);
        assert !t.tick(true, 40, 13, 7, 58, 24, 11, 0);
        assert !t.tick(true, 40, 40, 20, 10, 8, 11, 0);
    }

    private static void checkHeavy() {
        Trial t = new Trial();
        for (int i = 0; i < 3; i++) {
            t.work[6] += 1442 * 16;
            assert t.tick(true, 40, 32, 16, 21, 19, 22, 0) == (i == 2);
        }
        assert t.workers.mask() == 1 && t.workers.drawsPerFrame == 1442;
        assert !t.tick(true, 40, 17, 9, 40, 27, 25, 1); // mixed pressure, GPU at budget
        assert t.workers.mask() == 0 && t.workers.reason.equals("gpu");
        for (int i = 0; i < 29; i++) assert !t.drop();
        t = new Trial();
        for (int i = 0; i < 8; i++) {
            t.work[6] += 1500 * 12;
            t.work[7] += 12 * 9000000L;
            assert !t.tick(true, 40, 24, 12, 20, 10, 12, 0); // slow encoder
        }
        t = new Trial(); t.start();
        assert t.workers.mask() == 3; // ordinary scene
        t.work[6] = -1;
        assert !t.drop() && t.workers.mask() == 0;
    }

    private static void guestWaits() {
        for (int scenario = 0; scenario < 10; scenario++) {
            Trial t = new Trial();
            for (int i = 0; i <= 2; i++) {
                t.work[6] += (scenario == 1 ? 1200 : 450) * 15;
                t.work[10] = scenario == 2 ? -1 : scenario == 3 ? 3 : i * 3;
                boolean placed = t.tick(true, 40, 30, 15, 11, 8, scenario == 4 ? 20 : 12, 0);
                assert placed == (i == 2 && (scenario == 0 || scenario >= 5));
            }
            if (!t.workers.placed()) continue;
            assert t.workers.mask() == 7 && t.workers.reason.equals("guest");
            if (scenario == 0) {
                for (int i = 0; i < 4; i++) {
                    t.work[6] += 450 * 15;
                    assert t.tick(true, 40, 30, 15, 11, 8, 12, 2) == (i < 3);
                }
                assert t.workers.reason.equals("no-gain");
            } else if (scenario == 9) {
                for (int i = 0; i < 3; i++) {
                    t.work[6] += 450 * 20;
                    assert t.tick(true, 40, 40, 20, 11, 8, 12, 2) == (i < 2);
                }
                assert t.workers.reason.equals("stable");
            } else {
                t.work[6] += 450 * 15;
                assert !t.tick(scenario != 5, 40, 30, 15, scenario == 6 ? 19 : 11,
                        8, scenario == 7 ? 21 : 12, scenario == 8 ? 1 : 2);
            }
            assert t.workers.mask() == 0;
        }
    }

    private static void sixty() {
        FcLoad l = new FcLoad();
        for (int i = 0; i < 15; i++) {
            int h = l.sample(i*500, i*25, 60, false, true, 50, 11, 10, true, 1, 1, 450);
            assert h == (i >= 3 && i < 9 ? FcLoad.EARLY : 0); // no gain, back off
        }
        l.reset();
        for (int i = 0; i <= 27; i++) {
            int h = l.sample(i*500, i*25 + Math.max(0, i-3)*3, 60, false, true,
                    i <= 3 ? 50 : 56, 11, 10, false, 1, 1, 450);
            assert h == (i >= 3 && i < 27 ? FcLoad.EARLY : 0);
        }
        for (int cause = 0; cause < 7; cause++) {
            l.reset();
            for (int i = 0; i <= 3; i++)
                assert l.sample(i*500, i*25, 60, false, true, 50, 11, 10, true, 1, 1, 450)
                        == (i == 3 ? FcLoad.EARLY : 0);
            int h = l.sample(2000, 100, cause == 0 ? 45 : 60, cause == 1, cause != 2, 50,
                    cause == 3 ? 16 : 11, 10, true, cause == 4 ? 4 : 1, cause == 5 ? 2 : 1, cause == 6 ? 900 : 450);
            assert (h & FcLoad.EARLY) == 0;
        }
        l.reset();
        for (int i = 0; i <= 5; i++)
            assert l.sample(i*500, i*30, 60, false, true, 60, 11, 8, true, 1, .6f, 430)
                    == (i >= 4 ? FcLoad.SHORT_WAIT : 0);
        assert l.sample(3000, 180, 60, false, true, 60, 11, 8, true, 1, 1.1f, 430) == 0;
    }

    private static void steadyPlay() {
        for (int cap : new int[]{40, 45, 60}) {
            for (int cause = 0; cause < 9; cause++) {
                FcLoad l = new FcLoad();
                int n = cap / 2;
                for (int i = 0; i <= 6; ++i) {
                    int h = l.sample(i*500, n*i, cap, false, true, cap, 11, 10, false, 1, 1, 460);
                    assert ((h & FcLoad.STEADY) != 0) == (i >= 4 && cap != 60);
                }
                int h = l.sample(3500, n*7 - (cause == 0 ? 5 : 0), cap, false, cause != 1,
                        cause == 2 ? 32 : cap, cause == 3 ? 19 : 11, cause == 4 ? 16 : 10,
                        true, cause == 5 ? 5 : cause == 6 ? -1 : 1, cause == 7 ? 3 : 1, cause == 8 ? 950 : 460);
                assert (h & FcLoad.STEADY) == 0;
                l.reset();
                assert l.sample(4000, n*8, cap, false, true, cap, 11, 10, false, 1, 1, 460) == 0;
            }
        }
    }

    private static void heavyCamera() {
        FcLoad l = new FcLoad();
        int expected = FcLoad.HEAVY | FcLoad.LINEAR;
        for (int i = 0; i <= 94; i++)
            assert l.sample(i*500, i*15, 40, false, true, 30, 21, 17, true, 1, 1, 1600)
                    == (i >= 2 && i < 92 ? expected : 0);
        // A large draw count alone must not extend the 15-second trial.
        l.reset();
        for (int i = 0; i <= 32; i++)
            assert l.sample(i*500, i*15, 40, false, true, i > 20 ? 40 : 30, 21, 17, true, 1, 1, 1600)
                    == (i >= 2 && i < 32 ? expected : 0);
        l.reset();
        for (int i = 0; i <= 40; i++)
            assert l.sample(i*500, i*15, 40, false, true, 30, 21, 17, i < 39, 1, 1, 1600)
                    == (i >= 2 && i < 39 ? expected : 0);
        for (int scenario = 0; scenario < 5; scenario++) {
            l.reset();
            for (int i = 0; i < 3; i++)
                assert l.sample(i*500, i*15, 40, false, true, 30, scenario == 1 ? 12 : 21,
                        17, scenario != 2, 1, 1, scenario == 3 ? 450 : 1600)
                        == (i == 2 && (scenario == 0 || scenario == 4) ? expected : 0);
            if (scenario == 0) for (int i = 3; i <= 5; i++)
                assert l.sample(i*500, i*15, 40, false, true, 30, 11, 12, true, 1, 1, 440)
                        == (i < 5 ? expected : 0);
            if (scenario == 4)
                assert l.sample(1500, 45, 30, true, true, 30, 21, 17, true, 1, 1, 1600) == FcLoad.MENU;
        }
    }

    private static void checkWorkers() {
        Trial t = new Trial();
        for (int i = 0; i < 8; i++) {
            assert !t.tick(true, 40, 24, 12, 28, 26, 29, 0); // GPU busy
            assert !t.tick(true, 40, 27, 14, 8, 7, 9, 0);   // light recording
            assert !t.tick(true, 40, 29, 20, 18, 11, 10, 0); // stale HUD
        }
        assert !t.drop() && !t.drop() && t.drop();
        for (int i = 0; i < 7; i++) assert t.drop();
        assert !t.drop() && t.workers.reason.equals("no-gain");
        for (int i = 0; i < 55; i++) assert !t.drop();
        t = new Trial(); t.start();
        for (int i = 0; i < 7; i++) assert t.tick(true, 40, 39, 20, 11, 10, 10, 2);
        assert !t.tick(true, 40, 40, 20, 11, 10, 10, 2) && t.workers.reason.equals("stable");
        t = new Trial(); t.start();
        assert !t.tick(false, 40, 25, 13, 17, 10, 11, 2); // menu, background or heat
        t = new Trial(); t.start();
        assert !t.tick(true, 45, 25, 13, 17, 10, 11, 2);
        t = new Trial(); t.start(); t.now += 5000;
        assert !t.drop();
        t = new Trial(); t.start();
        assert !t.tick(true, 40, 25, 13, 17, 10, 11, 0);
        t = new Trial(); t.start();
        for (int i = 0; i < 39; i++) assert t.tick(true, 40, 35, 17, 22, 20, -1, 1);
        assert !t.drop() && t.workers.reason.equals("timeout");
        t.workers.reset();
        t.start();
        assert !t.tick(true, 40, 25, 0, 0, 0, -1, 1);
    }

    public static void main(String[] args) {
        assert FcPerformance.Mode.forCap(30) == null;
        assert FcPerformance.Mode.forCap(-1) == null;
        assert FcPerformance.Mode.forCap(60) == FcPerformance.Mode.PERFORMANCE;
        assert FcPerformance.Mode.forCap(45) == FcPerformance.Mode.BALANCED;
        assert FcPerformance.Mode.forCap(40) == FcPerformance.Mode.COOL;
        for (FcPerformance.Mode mode : FcPerformance.Mode.values()) {
            FcPerformance p = new FcPerformance();
            int cap = mode.fps;
            assert p.sample(0, true, cap, cap + " 63 60", 35, 0, NONE, cap, 1, 9, true) == 30;
            assert p.selection(30) == cap;
            assert p.sample(500, true, cap, "30 63 60", 35, 0, NONE, 30, 1, 9, false) == cap;
            assert p.sample(5500, true, cap, cap + " 63 60", 44, 0, NONE, cap, 1, 9, false) == 30;
            assert p.selection(30) == cap;
        }
        FcLoad load = new FcLoad();
        for (int limit : new int[]{40, 45, 60}) {
            load.reset();
            for (int i = 0; i < 5; i++)
                assert load.sample(i*500, i*15, limit, false, true, 30, 12, 24, true, 6, 1)
                        == (i >= 2 ? FcLoad.BATCH : 0);
            assert load.sample(2500, 75, limit, false, true, 30, 12, 24, true, 6, 4) == 0;
            assert load.sample(3000, 90, limit, false, true, 30, 12, 24, true, 6, 1) == 0;
            assert load.sample(3500, 105, limit, false, true, 30, 12, 24, true, -1, 1) == 0;
            assert load.sample(4000, 120, limit, false, true, 30, 12, 24, true, 6, 1) == 0;
            assert load.sample(4500, 135, limit, false, true, limit, 12, 24, true, 6, 1) == 0;
            assert load.sample(5000, 150, limit, false, true, 30, 12, 24, true, 6, 1) == 0;
            assert load.sample(5500, 165, limit, false, false, 30, 12, 24, true, 6, 1) == 0;
            assert load.sample(6000, 180, 30, true, true, 30, 12, 24, true, 6, 1) == FcLoad.MENU;
        }
        load.reset();
        for (int i = 0; i <= 5; i++)
            assert load.sample(i*500, i*15, 40, false, true, 30, 25, 10, false) == 0;
        for (int i = 6; i <= 9; i++)
            assert load.sample(i*500, i*15, 40, false, true, 30, 12, 28, true) == 0;
        for (int i = 10; i <= 12; i++)
            assert load.sample(i*500, i*15, 40, false, true, 30, 25, 10, true) == (i == 12 ? FcLoad.LINEAR : 0);
        for (int i = 1; i <= 8; i++)
            assert load.sample(6000+i*500, 180+i*20, 40, false, true, 40, 16, 10, true) == (i < 8 ? FcLoad.LINEAR : 0);
        for (int i = 1; i <= 62; i++)
            assert load.sample(10000+i*500, 340+i*15, 40, false, true, 30, 25, 10, true)
                    == (i >= 42 && i < 62 ? FcLoad.LINEAR : 0);
        load.reset();
        for (int i = 0; i <= 3; i++)
            assert load.sample(i*500, i*15, 40, false, true, 30, 25, 10, true) == (i == 3 ? FcLoad.LINEAR : 0);
        assert load.sample(2000, 60, 30, true, true, 30, 25, 10, true) == FcLoad.MENU;
        load.reset();
        for (int i = 0; i <= 6; i++)
            assert load.sample(i*500, i*20, 40, false, true, 40, 10, 12, false) == (i == 6 ? FcLoad.LIGHT : 0);
        assert load.sample(3500, 134, 40, false, true, 40, 10, 12, false) == 0;
        assert load.sample(4000, 154, 30, true, true, 30, 10, 12, false) == FcLoad.MENU;
        assert load.sample(4500, 169, 30, true, false, 30, 10, 12, false) == 0;
        for (int i = 0; i <= 8; i++)
            assert load.sample(5000+i*500, 184+i*30, 60, false, true, 60, 6, 7, false) == 0;
        guestWaits();
        heavyCamera();
        steadyPlay();
        sixty();
        idleMenu();
        runqueue();
        checkWorkers();
        checkHeavy();
        checkStalls();
        scenes();
        limits();
        new FcPerformanceJvmTest().run();
        assert FcPerformance.scale(4, true) == 3 && FcPerformance.scale(2, true) == 2 && FcPerformance.scale(6, false) == 6;
        FcPerformance statusOnly = new FcPerformance();
        assert statusOnly.sample(0, true, 40, "40 63 40", NONE, 3, NONE, 40, NONE, NONE, false) == 30;
        for (int i = 1; i < 10; i++) assert statusOnly.sample(i * 5000, true, 40, "30 63 30", NONE, 0, NONE, 30, NONE, NONE, false) == 0;
        assert statusOnly.sample(50000, true, 40, "30 63 30", NONE, 0, NONE, 30, NONE, NONE, false) == 40;
        FcPerformance p = new FcPerformance();
        for (String status : new String[]{"", "bad cap data", "60 0 0", "60 32 60", "60 63 60 30 0", "60 63 60 0 1", "45 63 60", "0 63 60"})
            assert p.sample(0, true, 60, status, 45, 3, 1, 40, NONE, NONE, false) == 0;
        for (int cap : new int[]{-1, 0, 15, 20, 30})
            assert p.sample(0, true, cap, cap + " 63 30", 45, 3, 1, 30, NONE, NONE, false) == 0;
        assert p.sample(0, false, 60, "60 63 60", 44, 3, 1, 60, NONE, NONE, false) == 0;
        assert p.sample(0, false, 45, "45 63 45", 42, 0, NONE, 45, NONE, NONE, false) == 40;
        assert p.sample(5000, false, 45, "40 63 40", 40, 0, NONE, 40, NONE, NONE, false) == 45;
    }
}
