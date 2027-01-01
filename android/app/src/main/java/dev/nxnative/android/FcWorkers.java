package dev.nxnative.android;

/** Bounded trials on the shared performance cores. The replay worker publishes
 * wall and CPU totals for completed submissions. Their difference also includes
 * blocking, so only keep a placement when frame delivery improves. */
final class FcWorkers {
    private long last = -1, frames, wall, cpu, started, retry;
    private long draws, encoderWait, replayTid, runqueue = -1;
    private int queued;
    float queuedMs = -1;
    private int cap, misses, heavyMisses, stalled, recovered, samples;
    private boolean replayOnly, guestTrial;
    private int guestMisses;
    private long waits = -1;
    long longWaits;
    int drawsPerFrame;
    float encoderWaitMs;
    private float before, sum;
    private boolean placed;
    float recordMs, cpuMs;
    String reason = "idle";

    boolean placed() { return placed; }
    int mask() { return !placed ? 0 : guestTrial ? 7 : replayOnly ? 1 : 3; }

    void reset() {
        last = runqueue = waits = -1;
        guestMisses = 0;
        queuedMs = -1;
        retry = 0;
        misses = heavyMisses = queued = stalled = recovered = 0;
        placed = false;
    }

    private boolean release(long now, String why, long wait) {
        if (placed) retry = now + wait;
        reason = why;
        guestMisses = 0;
        placed = false;
        misses = heavyMisses = queued = stalled = recovered = 0;
        return false;
    }

    boolean sample(long now, int limit, boolean allowed, float fps, float gpuMs, long[] w, int count) {
        long dt = now - last, n = w[0] - frames, rec = w[4] - wall, busy = w[5] - cpu;
        long commands = w[6] - draws, waiting = w[7] - encoderWait;
        long tid = w.length >= 10 ? w[8] : 0, queue = w.length >= 10 ? w[9] : -1;
        long currentWaits = w.length >= 11 ? w[10] : -1;
        longWaits = waits >= 0 && currentWaits >= waits ? currentWaits - waits : -1;
        waits = currentWaits;
        boolean continuous = tid > 0 && replayTid == tid && runqueue >= 0 && queue >= runqueue
                && queue - runqueue <= (dt + 50) * 1000000L;
        queuedMs = continuous && n > 0 ? (queue - runqueue) / (n * 1e6f) : -1;
        replayTid = tid;
        runqueue = queue;
        draws = w[6]; encoderWait = w[7];
        drawsPerFrame = n > 0 ? (int) (commands / n) : 0;
        encoderWaitMs = n > 0 ? waiting / (n * 1e6f) : 0;
        boolean changed = last < 0 || limit != cap || dt < 200 || dt > 1500;
        last = now; cap = limit;
        frames = w[0]; wall = w[4]; cpu = w[5];
        recordMs = n > 0 ? rec / (n * 1e6f) : 0;
        cpuMs = n > 0 ? busy / (n * 1e6f) : 0;
        if (!allowed || limit <= 30 || changed || !(fps > 0) || n < 4 || rec <= 0 || busy <= 0 || commands < 0 || waiting < 0)
            return release(now, "reset", 2000);
        if (placed && count <= 0) return release(now, "unavailable", 30000);
        float budget = 1000f / limit;
        // Transient mixed load caused repeated placement changes on the
        // same camera cut. Wait for GPU headroom before trying again.
        if (gpuMs >= budget * .95f)
            return release(now, "gpu", 15000);
        // Long waits on another game thread can persist while replay and the
        // GPU finish early. Give game jobs more room on the fastest CPU tier
        // without changing any guest thread, lock or scheduler priority.
        boolean spare = gpuMs > 0 && gpuMs < budget * .75f && recordMs < budget * .70f
                && encoderWaitMs < budget * .10f && drawsPerFrame > 0 && drawsPerFrame < 800;
        if (placed && guestTrial && (!spare || count != 2))
            return release(now, "renderer", 5000);
        if (!placed) {
            boolean guest = now >= retry && spare && longWaits > 0 && longWaits <= n + 1
                    && fps < limit * .90f && n * 1000f < dt * limit * .90f;
            if (guest) {
                misses = heavyMisses = queued = stalled = 0;
                if (++guestMisses == 1) { sum = fps; return false; }
                before = (sum + fps) / 2;
                started = now;
                sum = 0;
                samples = recovered = guestMisses = 0;
                reason = "guest";
                placed = guestTrial = true;
                return true;
            }
            guestMisses = 0;
            guestTrial = false;
            // Require both observed frame progress and the HUD to show a drop.
            // After leaving a 30 fps menu the HUD can lag behind the new cap.
            // Waits for the encoder are part of recording time. Exclude them
            // before inferring possible scheduling pressure on replay.
            float gap = recordMs - cpuMs - encoderWaitMs;
            boolean heavy = drawsPerFrame >= 800 && recordMs >= budget * .70f
                    && encoderWaitMs < budget * .10f && gpuMs >= 0;
            // At 40 fps, 4 ms waiting to run can consume most of the spare
            // time. Intervene before a severe miss, only with two readings
            // showing lost frames, replay pressure and GPU headroom.
            boolean delayed = queuedMs >= budget * .16f && recordMs >= budget * .75f
                    && encoderWaitMs < budget * .10f && gpuMs > 0 && gpuMs < budget * .80f;
            float threshold = delayed ? .97f : heavy ? .94f : .90f;
            boolean slow = fps < limit * threshold && n * 1000f < dt * limit * (delayed ? .97f : .93f);
            boolean pressure = delayed || cpuMs >= budget * .65f || gap >= budget * .12f;
            if (now < retry || !slow || !pressure) { misses = heavyMisses = queued = stalled = 0; return false; }
            if (misses == 0) sum = 0;
            sum += fps;
            heavyMisses = heavy ? heavyMisses + 1 : 0;
            // Some long stalls occur with normal draw counts and a mostly
            // idle GPU. Give replay first access to the fast pool while the
            // encoder remains free to use any CPU allowed by Android.
            boolean starved = fps < limit * .75f && recordMs >= budget && gap >= budget * .25f
                    && encoderWaitMs < budget * .10f && gpuMs >= 0 && gpuMs < budget * .75f;
            stalled = starved ? stalled + 1 : 0;
            queued = delayed ? queued + 1 : 0;
            if (++misses < 3 && heavyMisses < 2 && stalled < 2 && queued < 2) return false;
            boolean early = queued >= 2;
            boolean rescue = stalled >= 2;
            // A sustained burst can start half a second earlier. Keep the
            // encoder free to run outside the replay worker's cluster.
            replayOnly = rescue || early || heavyMisses >= 2;
            before = sum / misses;
            started = now;
            sum = 0;
            samples = misses = heavyMisses = queued = stalled = recovered = 0;
            reason = rescue ? "stall" : early ? "runqueue" : replayOnly ? "heavy" : "trial";
            placed = true;
            return true;
        }
        long elapsed = now - started;
        sum += fps;
        samples++;
        recovered = fps >= limit * .97f ? recovered + 1 : 0;
        if (guestTrial) {
            if (recovered >= 3) return release(now, "stable", 5000);
            if (elapsed >= 2000 && sum / samples < before + limit * .03f)
                return release(now, "no-gain", 30000);
            if (elapsed >= 10000) return release(now, "timeout", 10000);
            return true;
        }
        if (recovered >= 8) return release(now, "stable", 5000);
        if (elapsed >= 4000 && sum / samples < before + limit * .03f)
            return release(now, "no-gain", 30000);
        if (elapsed >= 20000) return release(now, "timeout", 10000);
        return true;
    }
}
