package dev.nxnative.android;

/** Classify FC's render workload, never the picture or the player's button presses.
 * The Vulkan encoder publishes cumulative counts. Use a short confirmation for play
 * and a longer one for menus so a transient cut cannot throttle the next attack. */
final class FcScene {
    private long frame, dispatch, sets, barrier, last = -1, missingSince = -1;
    private int playVotes, menuVotes;
    private boolean playing;
    private int bindingsPerFrame = -1;
    int bindingsPerFrame() { return bindingsPerFrame; }
    private int manual; // 0 auto, 1 menus, 2 match

    boolean menu() { return manual == 0 ? !playing : manual == 1; }
    boolean automatic() { return manual == 0; }
    void toggle() { manual = menu() ? 2 : 1; }
    void auto() { manual = 0; }

    // A missing encoder (e.g. direct recording) must not leave gameplay stuck at 30.
    void observe(long now, long[] counts) {
        long frames = counts[0] - frame;
        long d = counts[1] - dispatch, bindings = counts[2] - sets, b = counts[3] - barrier;
        frame = counts[0]; dispatch = counts[1]; sets = counts[2]; barrier = counts[3];
        boolean gap = last < 0 || now - last > 2000;
        last = now;
        if (gap || frames < 4 || d < 0 || bindings < 0 || b <= 0) {
            playVotes = menuVotes = 0;
            if (gap || missingSince < 0) missingSince = now;
            bindingsPerFrame = -1;
            if (frames >= 4 && now - missingSince >= 4000) playing = true;
            return;
        }
        missingSince = -1;
        bindingsPerFrame = (int) (bindings / frames);
        // FC 1.8d.6523 on Turnip: menus often have 3 sets + constants per frame,
        // stadium cameras over 120. A menu transition alone can spike dispatches.
        boolean match = bindings >= 75 * frames && (d >= 12 * frames || b >= 50 * frames);
        boolean menu = bindings <= 30 * frames;
        playVotes = match ? Math.min(2, playVotes + 1) : 0;
        menuVotes = menu ? Math.min(6, menuVotes + 1) : 0;
        if (playVotes == 2) playing = true;
        if (menuVotes == 6) playing = false;
    }
}
