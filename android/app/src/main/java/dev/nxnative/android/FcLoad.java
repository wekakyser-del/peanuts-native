package dev.nxnative.android;

/** Short-lived renderer hints. Sample at the same cadence as worker placement. */
final class FcLoad {
    static final int MENU = 1, LIGHT = 2;
    private int cap, light;
    private long last = -1, frame;

    void reset() { last = -1; light = 0; }

    int sample(long now, long frames, int limit, boolean menu, boolean active,
               float fps, float gpu, float record) {
        long dt = now - last, n = frames - frame;
        boolean valid = active && last >= 0 && dt >= 200 && dt <= 1500 && n >= 4 && cap == limit;
        last = now;
        frame = frames;
        cap = limit;
        if (menu || !valid || limit <= 30 || !(fps > 0 && gpu > 0 && record > 0)) {
            light = 0;
            return active && menu && limit == 30 ? MENU : 0;
        }
        float budget = 1000f / limit;
        if ((limit == 40 || limit == 45) && fps >= limit * .98f && n * 1000 >= dt * limit * .90
                && gpu < budget * .55f && record < budget * .65f)
            light = Math.min(6, light + 1);
        else light = 0;
        return light == 6 ? LIGHT : 0;
    }
}
