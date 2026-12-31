package dev.nxnative.android;

/** FC 27 only. Keep the thermal ceiling independent of the temporary menu limit.
 * All samples and manual selections run on the activity thread. */
final class FcPerformance {
    // Reuse the existing per-game cap so live changes and the settings page
    // cannot disagree. Opening the page never writes the recommended cap.
    enum Mode {
        PERFORMANCE(60, "Performance"), BALANCED(45, "Balanced"), COOL(40, "Cool");

        final int fps;
        final String label;
        Mode(int fps, String name) {
            this.fps = fps;
            this.label = name + " · " + fps + " fps";
        }
        static Mode forCap(int cap) {
            for (Mode mode : values()) if (mode.fps == cap) return mode;
            return null;
        }
    }

    private static final int[] STEPS = {30, 40, 45, 60};
    private int selected, applied, heat, pending;
    private long last, since, quietSince = -1, lastMenuSample = -1;
    private boolean idle;

    boolean input() {
        quietSince = -1;
        boolean wake = idle;
        idle = false;
        return wake;
    }

    // Only continuous evidence from the automatic menu classifier counts.
    // A paused app, a controller event or a missing sample restarts the timer.
    boolean menuSample(long now, boolean eligible) {
        boolean before = idle;
        if (!eligible || !scene.automatic() || !scene.menu()) input();
        else {
            if (quietSince < 0 || now - lastMenuSample > 1500 || now < lastMenuSample) quietSince = now;
            idle = now - quietSince >= 45000;
        }
        lastMenuSample = now;
        return before != idle;
    }
    private boolean batterySeen, wasMenu;
    private float recoveryStart;
    final FcScene scene = new FcScene();

    static int scale(int quarters, boolean sustained) {
        return sustained ? Math.min(quarters, 3) : quarters;
    }

    int selection(int live) { return applied != 0 && live == applied ? selected : live; }
    int limit() { return applied; }
    int heatLimit() { return heat; }

    private static boolean supported(int mask, int fps) {
        int bit = FrameRateCaps.rateBit(fps);
        return bit >= 0 && (mask & (1 << bit)) != 0;
    }

    private void reset(int saved) {
        selected = heat = saved;
        applied = pending = 0;
        wasMenu = false;
    }

    // A positive result is a new host command. A zero result leaves the host alone.
    int sample(long now, boolean sustained, int saved, String status, float battery, int thermal,
               float headroom, float fps, float cpuCap, float gpuMs, boolean menu) {
        if (selected != saved) reset(saved);
        if (saved != 60 && saved != 45 && saved != 40) return 0;
        if (now - last > 10000) pending = 0;   // suspended time cannot count as cooling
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
        if (live != applied) reset(saved);
        if ((live != saved && applied == 0) || !supported(mask, saved) || !supported(mask, live)) {
            pending = 0;
            return 0; // manual override or unsupported host
        }
        menu = menu && sustained && supported(mask, 30);
        if (!sustained) {
            if (saved == 45 && battery >= 42 && supported(mask, 40)) heat = 40;
            else if (battery < 40.5f || saved != 45) heat = saved;
            pending = 0;
        } else {
            if (wasMenu != menu) pending = 0;
            updateHeat(now, mask, live, battery, thermal, headroom, fps, cpuCap, gpuMs, menu);
        }
        wasMenu = menu;
        int menuLimit = idle && scene.automatic() && supported(mask, 20) ? 20 : 30;
        applied = menu ? menuLimit : heat;
        return applied == live ? 0 : applied;
    }

    private void updateHeat(long now, int mask, int live, float battery, int thermal, float headroom,
                            float fps, float cpuCap, float gpuMs, boolean menu) {
        if (!Float.isNaN(battery)) batterySeen = true;
        boolean cool = batterySeen ? battery < 40.5f : thermal >= 0 && thermal < 2;
        boolean severe = thermal >= 3 || battery >= 44;
        boolean hot = battery >= 42 || headroom >= 1;
        // A low CPU frequency limit alone is normal on this phone. Require actual
        // missed frames as well. Never treat 30 fps in the menu as a missed 60.
        boolean limited = cpuCap > 0 && cpuCap < .45f;
        boolean struggling = !menu && !wasMenu && fps > 0 && fps < live * (limited ? .95f : .90f);
        boolean warm = thermal >= 2 || battery >= 41.5f || headroom >= .90f
                || ((battery >= (limited ? 39.5f : 40f) || thermal >= 1) && struggling);
        int ceiling = severe ? 30 : hot ? 40 : warm ? 45 : 60;
        int next = 0;
        if (ceiling < heat) {
            for (int step : STEPS) if (step <= ceiling && supported(mask, step)) next = step;
        } else if (heat < selected && thermal < 2 && (Float.isNaN(headroom) || headroom < .80f)
                && fps >= live * .90f) {
            // Permit an intermediate recovery while the battery is still warm, if
            // rendering is stable with time to spare. Returning to 60 needs more margin.
            boolean stable = fps >= live * .97f && gpuMs >= 0 && gpuMs < 18;
            boolean ready = cool || (heat == 40 && battery <= 41.5f && stable);
            if (heat == 45 && limited && battery >= 39.5f) ready = false;
            if (ready) for (int step : STEPS) {
                if (step > heat && step <= selected && step <= ceiling && supported(mask, step)) { next = step; break; }
            }
        }
        if (pending != next || (next > heat && !cool && battery > recoveryStart)) {
            pending = next;
            since = now;
            recoveryStart = battery;
        }
        long delay = next > heat ? (cool ? 45000 : 60000) : 10000;
        if (next != 0 && (severe || (wasMenu && !menu && next < heat) || now - since >= delay)) {
            heat = next;
            pending = 0;
        }
    }
}
