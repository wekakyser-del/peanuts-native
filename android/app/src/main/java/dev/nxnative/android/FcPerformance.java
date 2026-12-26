package dev.nxnative.android;

/** FC 27 only. Sample on the game activity's UI thread. A temporary cap never changes the saved choice. */
final class FcPerformance {
    private static final int[] STEPS = {30, 40, 45, 60};
    private int selected, held, pending;
    private long last, since;
    private boolean batterySeen;

    static int scale(int quarters, boolean sustained) {
        return sustained ? Math.min(quarters, 3) : quarters;
    }

    int selection(int live) { return held != 0 && live == held ? selected : live; }

    private static boolean supported(int mask, int fps) {
        int bit = FrameRateCaps.rateBit(fps);
        return bit >= 0 && (mask & (1 << bit)) != 0;
    }

    private int change(int target) {
        pending = 0;
        held = target == selected ? 0 : target;
        return target;
    }

    // Returns a positive target to apply, or zero to leave the host alone. Android severity 2 is
    // MODERATE, 3 is SEVERE. Headroom forecasts approach 1 at severe throttling. Battery is a
    // slower, separate signal, not a reading of chip temperature.
    int sample(long now, boolean sustained, int saved, String status, float battery, int thermal, float headroom, float fps) {
        if (selected != saved) {
            selected = saved;
            held = pending = 0;
        }
        if (saved != 60 && saved != 45 && saved != 40) return 0;
        if (now - last > 10000) pending = 0;   // time spent suspended never counts
        last = now;
        String[] f = status.split(" ");
        int live, mask;
        try {
            if (f.length < 3 || Integer.parseInt(f[2]) <= 0 || (f.length > 3 && !f[3].equals("0"))
                    || (f.length > 4 && !f[4].equals("0"))) {
                pending = 0;
                return 0;
            }
            live = Integer.parseInt(f[0]);
            mask = Integer.parseInt(f[1]);
        } catch (NumberFormatException e) {
            pending = 0;
            return 0;
        }
        if (held != 0 && held != live) held = pending = 0;
        if ((held == 0 && live != saved) || !supported(mask, saved) || !supported(mask, live)) {
            pending = 0;
            return 0;   // a manual override, unsupported rate or game-owned timing
        }
        if (!sustained) {   // retain the previous 45 fps protection when the mode is off
            if (saved == 45 && live == 45 && battery >= 42 && supported(mask, 40)) return change(40);
            if (held == 40 && battery < 40.5f) return change(45);
            return 0;
        }

        // Some devices never report battery temperature. Recover on a low Android status there.
        // Once the sensor has reported, a missing reading must not count as cooling.
        if (!Float.isNaN(battery)) batterySeen = true;
        boolean cool = batterySeen ? battery < 40.5f : thermal >= 0 && thermal < 2;
        boolean severe = thermal >= 3 || battery >= 44;
        boolean hot = battery >= 42 || headroom >= 1;
        boolean warm = thermal >= 2 || battery >= 41.5f || headroom >= .90f
                || ((battery >= 40 || thermal >= 1) && fps > 0 && fps < live * .90f);
        int ceiling = severe ? 30 : hot ? 40 : warm ? 45 : 60;
        int next = 0;
        if (ceiling < live) {
            for (int step : STEPS) if (step <= ceiling && supported(mask, step)) next = step;
        } else if (held != 0 && cool && thermal < 2 && (Float.isNaN(headroom) || headroom < .80f)
                && fps >= live * .90f) {
            for (int step : STEPS) if (step > live && step <= saved && supported(mask, step)) { next = step; break; }
        }
        if (pending != next) { pending = next; since = now; }
        if (next == 0 || (!severe && now - since < (next < live ? 10000 : 45000))) return 0;
        return change(next);
    }
}
