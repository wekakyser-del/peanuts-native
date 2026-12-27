package dev.nxnative.android;

/** Short-lived renderer hints. Sample at the same cadence as worker placement. */
final class FcLoad {
    static final int MENU = 1, LIGHT = 2, LINEAR = 4;
    private int slow, recovered;
    private long until, cooldown;
    private int cap, light;
    private long last = -1, frame;

    void reset() { last = -1; light = slow = recovered = 0; until = cooldown = 0; }

    int sample(long now, long frames, int limit, boolean menu, boolean active,
               float fps, float gpu, float record, boolean adaptive) {
        long dt = now - last, n = frames - frame;
        boolean valid = active && last >= 0 && dt >= 200 && dt <= 1500 && n >= 4 && cap == limit;
        last = now;
        frame = frames;
        cap = limit;
        if (menu || !valid || limit <= 30 || !(fps > 0 && gpu > 0 && record > 0)) {
            light = slow = recovered = 0;
            if (until != 0) cooldown = now + 20000;
            until = 0;
            return active && menu && limit == 30 ? MENU : 0;
        }
        float budget = 1000f / limit;
        // A low frame rate alone usually points to CPU work. Only try the
        // cheaper final copy after three GPU-bound samples. Bound the trial
        // even when it does not help, then leave time to measure SGSR again.
        if (until != 0) {
            recovered = fps >= limit * .98f && gpu < budget * .75f ? recovered + 1 : 0;
            if (adaptive && now < until && recovered < 8) return LINEAR;
            until = 0;
            cooldown = now + 20000;
        }
        slow = adaptive && now >= cooldown && fps < limit * .90f
                && n * 1000 < dt * limit * .95 && gpu >= budget * .95f ? slow + 1 : 0;
        if (slow >= 3) {
            light = slow = recovered = 0;
            until = now + 10000;
            return LINEAR;
        }
        if ((limit == 40 || limit == 45) && fps >= limit * .98f && n * 1000 >= dt * limit * .90
                && gpu < budget * .55f && record < budget * .65f)
            light = Math.min(6, light + 1);
        else light = 0;
        return light == 6 ? LIGHT : 0;
    }
}
