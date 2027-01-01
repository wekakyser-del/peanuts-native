package dev.nxnative.android;

/** Short-lived renderer hints. Sample at the same cadence as worker placement. */
final class FcLoad {
    static final int MENU = 1, LIGHT = 2, LINEAR = 4, BATCH = 8, HEAVY = 16, STEADY = 32;
    private int slow, overloaded, recovered, heavy;
    private boolean heavyTrial;
    private long until, cooldown, hardEnd;
    private int steady;
    private int cap, light, pressure;
    private long last = -1, frame;

    void reset() { last = -1; steady = heavy = pressure = light = slow = overloaded = recovered = 0; until = cooldown = 0; }

    int sample(long now, long frames, int limit, boolean menu, boolean active,
               float fps, float gpu, float record, boolean adaptive) {
        return sample(now, frames, limit, menu, active, fps, gpu, record, adaptive, -1, -1);
    }

    int sample(long now, long frames, int limit, boolean menu, boolean active,
               float fps, float gpu, float record, boolean adaptive, float queue, float encoderWait) {
        return sample(now, frames, limit, menu, active, fps, gpu, record, adaptive, queue, encoderWait, 0);
    }

    int sample(long now, long frames, int limit, boolean menu, boolean active,
               float fps, float gpu, float record, boolean adaptive, float queue, float encoderWait, int draws) {
        long dt = now - last, n = frames - frame;
        boolean valid = active && last >= 0 && dt >= 200 && dt <= 1500 && n >= 4 && cap == limit;
        last = now;
        frame = frames;
        cap = limit;
        if (menu || !valid || limit <= 30 || !(fps > 0 && gpu > 0 && record > 0)) {
            steady = heavy = pressure = light = slow = overloaded = recovered = 0;
            if (until != 0) cooldown = now + 20000;
            until = 0;
            return active && menu && (limit == 30 || limit == 20) ? MENU : 0;
        }
        float budget = 1000f / limit;
        // Two successive draw-heavy misses can start before the GPU median
        // crosses the budget. Restore the normal path once the camera load
        // clears, even when an unrelated guest wait keeps the HUD low.
        boolean denseMiss = draws >= 1000 && fps < limit * .90f && gpu >= budget * .80f
                && n * 1000 < dt * limit * .95;
        if (until != 0) {
            // Continue only while the same expensive stretch is still missing
            // deadlines. Never revive a lapsed trial from a late sample.
            if (adaptive && heavyTrial && now < until) {
                heavy = denseMiss ? Math.min(2, heavy + 1) : 0;
                if (heavy == 2) until = Math.min(hardEnd, Math.max(until, now + 3000));
            }
            boolean clear = heavyTrial ? draws < 800 && gpu < budget * .75f
                    : fps >= limit * .98f && gpu < budget * .75f;
            recovered = clear ? recovered + 1 : 0;
            if (adaptive && now < until && recovered < (heavyTrial ? 3 : 8))
                return heavyTrial ? LINEAR | HEAVY : LINEAR;
            until = 0;
            cooldown = now + 20000;
        }
        boolean missing = adaptive && now >= cooldown && n * 1000 < dt * limit * .95;
        slow = missing && fps < limit * .90f && gpu >= budget * .95f ? slow + 1 : 0;
        overloaded = missing && fps < limit * .95f && gpu >= budget * 1.10f ? overloaded + 1 : 0;
        heavy = adaptive && now >= cooldown && denseMiss ? heavy + 1 : 0;
        if (slow >= 3 || overloaded >= 2 || heavy >= 2) {
            heavyTrial = heavy >= 2;
            steady = pressure = heavy = light = slow = overloaded = recovered = 0;
            hardEnd = now + 45000;
            until = now + (heavyTrial ? 15000 : 10000);
            return heavyTrial ? LINEAR | HEAVY : LINEAR;
        }
        // Reduce cross-core wakeups while replay is losing CPU time.
        // Stop immediately if the encoder falls behind or the queue clears.
        boolean delayed = queue >= budget * .16f && encoderWait >= 0 && encoderWait < budget * .10f
                && record >= budget * .70f && gpu < budget * .90f && fps < limit * .98f
                && n * 1000f < dt * limit * .98f;
        pressure = delayed ? Math.min(2, pressure + 1) : 0;
        if (pressure == 2) { steady = light = 0; return BATCH; }
        // A quiet replay queue is necessary but not sufficient. Check both
        // frame counters and allow small clock changes once settled.
        boolean holding = steady == 4;
        boolean room = (limit == 40 || limit == 45) && draws > 0 && draws < 800
                && queue >= 0 && queue < budget * .14f && encoderWait >= 0 && encoderWait < budget * .08f
                && fps >= limit * (holding ? .95f : .97f) && n * 1000 >= dt * limit * .94
                && gpu < budget * (holding ? .72f : .62f) && record < budget * .60f;
        steady = room ? Math.min(4, steady + 1) : 0;
        if ((limit == 40 || limit == 45) && fps >= limit * .98f && n * 1000 >= dt * limit * .90
                && gpu < budget * .55f && record < budget * .65f)
            light = Math.min(6, light + 1);
        else light = 0;
        return (light == 6 ? LIGHT : 0) | (steady == 4 ? STEADY : 0);
    }
}
