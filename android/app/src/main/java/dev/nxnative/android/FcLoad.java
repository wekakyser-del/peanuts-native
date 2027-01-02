package dev.nxnative.android;

/** Short-lived renderer hints. Sample at the same cadence as worker placement. */
final class FcLoad {
    static final int MENU = 1, LIGHT = 2, LINEAR = 4, BATCH = 8, HEAVY = 16, STEADY = 32, EARLY = 64, SHORT_WAIT = 128;
    private int slow, overloaded, recovered, heavy;
    private boolean heavyTrial;
    private long until, cooldown, hardEnd;
    private int steady, shortWait;
    private int cap, light, pressure;
    private long last = -1, frame;
    private int late, measured;
    private long earlyStart = -1, retry;
    private float baseline, delivered;

    private void stopEarly(long now) {
        if (earlyStart >= 0) retry = now + 20000;
        earlyStart = -1;
        late = 0;
    }

    // At 60 fps both stages can fit individually while their combined span
    // misses the deadline. Test an earlier first handoff at a pass boundary.
    private boolean earlier(long now, boolean room, boolean behind, float fps) {
        if (!room || now < retry) {
            stopEarly(now);
            return false;
        }
        if (earlyStart < 0) {
            if (!behind) { late = 0; return false; }
            if (late == 0) baseline = 0;
            baseline += fps;
            if (++late < 3) return false;
            baseline /= late;
            earlyStart = now;
            measured = 0;
            delivered = 0;
        } else {
            delivered += fps;
            measured++;
            long elapsed = now - earlyStart;
            if (elapsed >= 12000 || (elapsed >= 3000 && delivered / measured < baseline + 1.5f)) {
                stopEarly(now);
                return false;
            }
        }
        return true;
    }

    void reset() {
        last = earlyStart = -1;
        late = shortWait = steady = heavy = pressure = light = slow = overloaded = recovered = 0;
        retry = until = cooldown = 0;
    }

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
            stopEarly(now);
            shortWait = steady = heavy = pressure = light = slow = overloaded = recovered = 0;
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
            stopEarly(now);
            shortWait = steady = pressure = heavy = light = slow = overloaded = recovered = 0;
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
        boolean ordinary = limit == 60 && draws >= 250 && draws < 800
                && encoderWait >= 0 && encoderWait < 1.5f && queue >= 0 && queue < 3.5f;
        boolean early = earlier(now, ordinary && pressure == 0 && gpu < 15 && record < 14,
                fps < 57 && n * 1000 < dt * 57 && gpu + record > 18 && record >= 8, fps);
        if (pressure == 2) { shortWait = steady = light = 0; return BATCH; }
        if (early) { shortWait = steady = light = 0; return EARLY; }
        // At full speed, shorten active waits only with spare encoder time.
        boolean smooth = ordinary && fps >= 59 && n * 1000 >= dt * 58
                && gpu < 13 && record < 10 && encoderWait < .9f && queue < 2;
        shortWait = smooth ? Math.min(4, shortWait + 1) : 0;
        if (shortWait == 4) return SHORT_WAIT;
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
