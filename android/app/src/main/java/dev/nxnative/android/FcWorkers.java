package dev.nxnative.android;

/** Bounded trials on the shared performance cores. The replay worker publishes
 * wall and CPU totals for completed submissions. Their difference also includes
 * blocking, so only keep a placement when frame delivery improves. */
final class FcWorkers {
    private long last = -1, frames, wall, cpu, started, retry;
    private int cap, misses, recovered, samples;
    private float before, sum;
    private boolean placed;
    float recordMs, cpuMs;
    String reason = "idle";

    boolean placed() { return placed; }

    void reset() {
        last = -1;
        retry = 0;
        misses = recovered = 0;
        placed = false;
    }

    private boolean release(long now, String why, long wait) {
        if (placed) retry = now + wait;
        reason = why;
        placed = false;
        misses = recovered = 0;
        return false;
    }

    boolean sample(long now, int limit, boolean allowed, float fps, float gpuMs, long[] w, int count) {
        long dt = now - last, n = w[0] - frames, rec = w[4] - wall, busy = w[5] - cpu;
        boolean changed = last < 0 || limit != cap || dt < 200 || dt > 1500;
        last = now; cap = limit;
        frames = w[0]; wall = w[4]; cpu = w[5];
        recordMs = n > 0 ? rec / (n * 1e6f) : 0;
        cpuMs = n > 0 ? busy / (n * 1e6f) : 0;
        if (!allowed || limit <= 30 || changed || !(fps > 0) || n < 4 || rec <= 0 || busy <= 0)
            return release(now, "reset", 2000);
        if (placed && count <= 0) return release(now, "unavailable", 30000);
        float budget = 1000f / limit;
        if (gpuMs >= budget * .95f && gpuMs >= recordMs * .90f)
            return release(now, "gpu", 5000);
        if (!placed) {
            // Require both observed frame progress and the HUD to show a drop.
            // After leaving a 30 fps menu the HUD can lag behind the new cap.
            boolean slow = fps < limit * .90f && n * 1000f < dt * limit * .93f;
            boolean pressure = cpuMs >= budget * .65f || recordMs - cpuMs >= budget * .12f;
            if (now < retry || !slow || !pressure) { misses = 0; return false; }
            if (misses == 0) sum = 0;
            sum += fps;
            if (++misses < 3) return false;
            before = sum / misses;
            started = now;
            sum = 0;
            samples = misses = recovered = 0;
            reason = "trial";
            placed = true;
            return true;
        }
        long elapsed = now - started;
        sum += fps;
        samples++;
        recovered = fps >= limit * .97f ? recovered + 1 : 0;
        if (recovered >= 8) return release(now, "stable", 5000);
        if (elapsed >= 4000 && sum / samples < before + limit * .03f)
            return release(now, "no-gain", 30000);
        if (elapsed >= 20000) return release(now, "timeout", 10000);
        return true;
    }
}
