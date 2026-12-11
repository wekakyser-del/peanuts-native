package dev.nxnative.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Arrays;

/**
 * The on-screen controls over the game's SurfaceView: a virtual Pro Controller drawn by the launcher and driven by the host. The view lays the controls out in dp around
 * the letterboxed 16:9 picture, hands the layout to the host (nxhost_touch_controls_set) and passes every touch on (nxhost_input_touch); the host decides what each touch
 * drives, a control (its buttons and sticks go to the game as the handheld controller, dm_input_set) or the game's touchscreen, so a touch on a control never reaches the
 * touchscreen. The view reads back what each control holds to draw it and to give a haptic tick on each press.
 * The small button at the top centre (faint, its touch area larger than its drawing) shows or hides the controls; holding it opens the in-game panel. Settings ›
 * Show / hide button (and the panel's controls rows) turns it off: the controls then always show (in Auto, while no gamepad is connected). They hide by themselves
 * while a gamepad is connected and come back when the last one goes.
 * The "On-screen controls" setting (Settings, the in-game panel; for every game): Auto (the default) draws nothing while a gamepad is connected, not even the show /
 * hide button or the panel's handle (Back or the gamepad's Home button opens the panel), and everything comes back when the last one goes; On keeps them with a gamepad
 * too; Off never draws them, and every touch is the game's touchscreen.
 * FC Mobile buttons (EA SPORTS FC 27 only, title 0100C49025D3E000): five big thumb buttons per set in the shape of FC Mobile's, two sets (attack /
 * defense) at the same five positions, flipped by a small ATK / DEF toggle at the bottom centre (v13: rebuilt from scratch — the separate small
 * buttons are gone, every extra command is a gesture on one of the five: finesse under SHOOT, the forward run on a THROUGH swipe down, the
 * clearance and the dive on SLIDE, the pass on a SWITCH swipe up, the standing tackle on its own TACKLE button). Their size is the panel's "FC
 * button size" (70..130 %, 100 % the screenshots' size), and the layout editor drags each one on its own (kept per screen shape). A small +
 * button at the top centre opens the game's pause menu (v17: a small − button next to it sends Minus), a tactics D-pad below the left stick changes tactics / mentality and navigates menus,
 * and the panel's "FC Mobile buttons" switch turns the whole overlay off for the standard 6-group layout (menus). A small L·R trigger at the
 * top centre shows two plain L and R buttons for menus (tab switching, change player, teammate press); they hide 5 s later or when the finger
 * lifts. The host only ever sees plain controls: the visible buttons plus hidden helpers (R, L, X, Y, B, ZR, the right stick) that the
 * scripted gestures press. A swipe on a button is read here, in the overlay, and replayed as synthetic touches at the controls' centres
 * (Native.touch with ids the host has never seen: real Android ids are small). The game enforces what a player can do (skill stars, the
 * shot's power); the overlay only presses the buttons. The buttons are mapped to the user's OWN custom in-game settings (v17, from his
 * screenshots — NOT Classic): attack Y shoots, X is the through pass, A is the high pass / cross, B is the short pass, L is the player run
 * (Trigger Run), R sprints, ZR is the skill-shot (finesse) modifier, ZL shields the ball; defense A slides, X tackles, Y rushes the keeper,
 * B is the teammate press (2ND DEF), L switches player, ZR contains, ZL jostles, R sprints. The game itself switches a face button's meaning
 * by possession, so one button does the right thing in both phases — the overlay never tries to detect possession, it cannot. The pitch
 * gestures (tap = lobbed through, swipe up = Power Shot, swipe down = run) run only in a match: a menu latch (fcMenu — set by the (+) pause
 * button, cleared by the stick or a gameplay button going down) keeps them off in menus, where a tap must reach the game's touchscreen.
 */
final class TouchControls extends View {
    // DM_BTN_* (dm/host/dm_input.h, nn::hid::NpadButton order)
    private static final long A = 1, B = 1 << 1, X = 1 << 2, Y = 1 << 3, LS = 1 << 4, RS = 1 << 5, L = 1 << 6, R = 1 << 7, ZL = 1 << 8, ZR = 1 << 9,
            PLUS = 1 << 10, MINUS = 1 << 11, LEFT = 1 << 12, UP = 1 << 13, RIGHT = 1 << 14, DOWN = 1 << 15;
    private static final int BUTTON = 0, STICK = 1, DPAD = 2, MAX = 24;   // input_map.h NXT_*, NXT_MAX
    private static final int SHAPE_ROUND = 0, SHAPE_SHOULDER = 1;
    private static final String FC_TITLE_ID = "0100C49025D3E000";   // EA SPORTS FC 27: the only title the FC Mobile overlay is for
    static boolean isFcMobileGame(String titleId) { return FC_TITLE_ID.equals(titleId); }
    private static final int FC_LS = 0, FC_A = 1, FC_MID = 2, FC_LOW = 3, FC_BIG = 4, FC_PLUS = 5, FC_DPAD = 6, FC_LR = 7, FC_DRIBBLE = 8, FC_TOGGLE = 9, FC_X = 10, FC_MINUS = 11, FC_NONE = -1;   // a control's role in the FC layout (v13: five gameplay buttons per set at the same five places — FC_A top-right, FC_MID middle, FC_LOW low, FC_BIG big bottom-right, FC_DRIBBLE middle-right — plus the pause button, the tactics D-pad, the quick L / R buttons, the ATK / DEF toggle and the menu X button; the separate small buttons are gone — POWER, FINESSE, RUN, CLEAR, HEAD and the defense-only DIVE were all folded into gestures on the five main buttons, so the roles run FC_LS..FC_X); FC_LR is fixed, so it has no drag offset; v17 adds the Minus button (FC_MINUS), top centre next to (+) and L·R, so the roles run FC_LS..FC_MINUS
    private static final int FC_ROLES = 12;   // the fdx/fdy arrays run FC_LS..FC_MINUS (every loop bound uses this — the v2 crash was a size-8 array with the dive role = 8, so the count and the highest role must never drift apart again)
    private static final int FC_SWIPE_MIN_DP = 40;   // a move past this is a swipe, not a tap (was 28: a thumb pressing a big button rolls ~5 mm, which read as a swipe — every THROUGH tap drifted up and fired the lobbed through, so the tap never stayed a ground through; a deliberate flick is 15 mm+, so 40 dp still catches it)
    private static final int FC_TAP_HOLD_MS = 90;    // how long a scripted tap holds its button
    private static final int FC_POWER_MS = 800;   // the SHOOT hold that arms the power shot (the charge ring fills over this long)
    private static final int FC_SEQ_HOLD_MS = 120;   // how long a scripted hold (chip, driven pass, lob) holds
    private static final int FC_RUN_MIN_MS = 300;   // the run's L hold is at least this long, even on a quick lift — the v12 RUN auto-released after 250 ms and the game never registered it (v17: the run is a LONG PRESS on THROUGH down, L held for the full finger-down duration, at least 300 ms — the user corrected that Trigger Run is a long press, not a tap)
    private static final int FC_FINESSE_LEAD_MS = 120;   // the finesse modifier ZR leads Y by this long, so the game registers it before the shot (was 60: too short — the game still sampled Y first when the real finger had already held it; v14 defers the SHOOT press entirely, so ZR genuinely leads now)
    private static final int FC_FINESSE_HOLD_MS = 280;   // the finesse shot holds this long, so it has the power to lift and curl (the generic 120 ms hold is a weak low shot that stays on the ground)
    private static final int FC_DECIDE_MS = 250;   // the SHOOT / THROUGH decision window, shared (v15, was FC_SHOOT_DECIDE_MS = 80 for SHOOT only): on touch-down the button is NOT sent yet — 250 ms to tell a tap from a swipe from a hold, so the swipe's synthetic sequence (finesse: ZR leads Y; lob: L leads X; run: L alone) is never preceded by a real button the game already read (80 ms was too short: a deliberate swipe must travel 40 dp first, which typically takes longer than 80 ms, so the decision usually committed the real button before the swipe fired — every finesse came out a ground shot and every lob came out high). A tap's lift still fires its synthetic tap at once, so taps gain no latency; a hold past the window commits the real button.
    private static final int FC_EARLY_COMMIT_MS = 120;   // v17: a finger that has NOT moved at all commits early, at 120 ms instead of the full 250 ms — the shot fires sooner and the game sees a longer hold, so a long press is a strong shot (the user reported shots weak even on a long press: the 250 ms window ate the hold). Only a still finger commits early: a swipe moves the finger, so a swipe in progress (and the finesse, a swipe from touch-down) still gets the full 250 ms window — the early commit never fires for a moving finger.
    private static final int FC_STILL_MS = 60;   // v17: how long the finger must have been still (no MOVE in this long) to count as "not moved" for the early commit — a swipe in progress reports MOVEs every ~8-16 ms, so it never looks still; a hold settles after the thumb roll (~50 ms), so by 120 ms it has been still for ~70 ms.
    private static final int FC_POWER_RELEASE_MS = 80;   // after an armed power shot fires (Y released), L+R let go this much later, once the game has sampled the Power Shot
    private static final int FC_FLICK_MS = 90;       // a scripted stick flick's travel time
    private static final int FC_SKILL_HOLD_MS = 250;   // v17: how long the right stick stays held for the Lane Change (a HOLD, not a flick — the game reads L + RS held sideways)
    private static final int FC_GK_MAX_MS = 2000;    // the goalkeeper rush holds Y at most this long (the finger's lift ends it sooner)
    private static final int FC_GK_MIN_MS = 600;    // the goalkeeper rush holds Y at least this long, even on a quick swipe-down lift — a flick alone is too short for the keeper to visibly come out, which is why the v12 rush never seemed to work
    private static final int FC_GK_TICK_MS = 250;    // the keeper rush re-asserts its held Y this often (a synthetic MOVE on the helper), so the host never drops an idle synthetic hold
    private static final int FC_PITCH_TAP_MS = 300;   // a pitch touch is a tap (lobbed through) only if it lifts within this long and never crosses the swipe threshold; a slower lift is a hold the game should see
    private static final int FC_PITCH_RUN_CAP_MS = 10000;   // the pitch RUN's L hold never lasts longer than this, even if the finger stays down (a stuck L would run the player forever)
    private static final int FC_LR_SHOW_MS = 5000;  // the quick L / R pair hides this long after the trigger, unless a button is held
    private static final int FC_C_RED = 0xFFE53935, FC_C_GREEN = 0xFF43A047, FC_C_BLUE = 0xFF1E88E5, FC_C_AMBER = 0xFFF9A825, FC_C_ORANGE = 0xFFFB8C00, FC_C_TEAL = 0xFF00897B, FC_C_PURPLE = 0xFF7B1FA2, FC_C_PINK = 0xFFD81B60, FC_C_YELLOW = 0xFFFFCA28;   // the FC action buttons' ring colours, FC Mobile exact from the user's video (SHOOT/SLIDE red, THROUGH/2ND DEF amber, PASS/SWITCH blue, SPRINT/RUN green, DRIBBLE pink, TACKLE orange); the ATK/DEF toggle is green on attack, red on defense

    private final boolean input;   // the host takes touches (nxhost_input_touch)
    private SharedPreferences prefs() { return Prefs.open(getContext(), "touch_controls"); }   // read again when the other process wrote it (Prefs.open)
    private boolean available;     // the host takes a layout (nxhost_touch_controls_set): the controls can be drawn
    private boolean shown = true, gamepad;
    private boolean button = true;   // the show / hide button is there (toggleButton): without it the controls are never hidden by it
    private int mode = MODE_AUTO;   // the "On-screen controls" setting (setMode)
    private float opacity, scale;
    private float fcScale;   // the FC buttons' size, 70..130 % (the panel's "FC button size"; 100 % is the size in the FC Mobile screenshots)
    private boolean haptics;

    // The layout in pixels, as the host has it
    private int n;
    private final int[] kind = new int[MAX], stick = new int[MAX], shape = new int[MAX];
    private final long[] buttons = new long[MAX];
    private final float[] cx = new float[MAX], cy = new float[MAX], r = new float[MAX];
    private final String[] label = new String[MAX];
    private float tx, ty, tr;      // the show / hide button
    private float picX, picY, picW = 1, picH = 1;   // the game's picture in the view, normalized

    // The user's layout, one per screen shape (prof: the view's size in steps of 40 units, so a foldable's two screens keep one each): each group (the left stick with L3,
    // the D-pad, the face buttons, the right stick with R3, the left and the right shoulders with − / +) moved by (gdx, gdy) units and scaled by gsc around its centre,
    // and where the picture sits in the free space (placeX, placeY: 0 left / top, 0.5 centred, 1 right / bottom; nxhost_picture_place)
    private static final int GROUPS = 6;
    private static final String[] GROUP_NAME = {"left stick", "D-pad", "A B X Y", "right stick", "ZL L −", "ZR R +"};
    private String prof;
    private final float[] gdx = new float[GROUPS], gdy = new float[GROUPS], gsc = new float[GROUPS];
    private float placeX = 0.5f, placeY = 0.5f;
    private boolean stretch;   // the replay stretches the picture over the whole view (DM_VK_STRETCH)
    private int pictureSize = PictureFit.SIZE_MAX;   // the picture's share of its fitted or stretched size (DM_VK_PICTURE_SIZE), %
    /** Stretch to screen and the picture size (GameActivity: from the game's environment at start, and the in-game panel's Picture rows while it runs, which send the
     *  host the same values): touches map to the rectangle the present draws (PictureFit.rect) */
    private float aspect = 16f / 9f;   // the picture's shape when fitted (DM_VK_PICTURE_ASPECT: 4:3 with Game settings › Aspect ratio 4:3)
    void setAspect(float a) { if (a > 0 && a != aspect) { aspect = a; layout(getWidth(), getHeight()); invalidate(); } }
    void setPicture(boolean on, int sizePct) {
        int sz = PictureFit.size(sizePct);
        if (stretch == on && pictureSize == sz) return;
        stretch = on; pictureSize = sz;
        layout(getWidth(), getHeight()); invalidate();
    }
    private final RectF[] gbox = new RectF[GROUPS];
    // The layout editor (startEditLayout): touches move the groups and the picture instead of going to the host
    private boolean editing;
    private int dragG = -1, dragId = -1, pinchId = -1;   // dragG: a group, GROUPS for the picture
    private float lastX, lastY, pinchD0, pinchS0;
    private final RectF[] tool = new RectF[5];   // the editor's buttons: Top, Centre, Bottom, Reset, Done
    private static final String[] TOOL = {"Top", "Centre", "Bottom", "Reset", "Done"};

    private final long[] pressed = new long[MAX], prev = new long[MAX];
    private final float[] sticks = new float[4];
    private int toggleId = -1;
    private boolean toggleLong;
    private final Runnable longPress = () -> { toggleLong = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); settings(); };
    // ---- FC Mobile buttons (EA SPORTS FC 27 only) ----
    private boolean fcMobile;   // this game is FC 27: the FC Mobile overlay instead of the 6-group one
    private boolean fcAttack = true;   // the set showing now (kept per title)
    private boolean fcOn = true;   // the FC Mobile overlay is on (the panel's "FC Mobile buttons" switch); off: the standard 6-group layout, for menus
    private boolean fcMenu = true;   // v17: the game is showing a menu, so the pitch gestures are off (see the long comment below)
    // Whether the game is showing a menu (v17): the pitch gestures are OFF while a menu is up, so a tap / swipe on a menu item reaches the game's touchscreen instead of firing a lob / Power Shot / run. There is NO game-state signal in this file (the button layer cannot tell a menu from gameplay — see the X button's comment), so this is a latch on what the overlay CAN see: it starts true (the game opens on a menu — main menu, team select — until gameplay is proven), the (+) pause button sets it (the pause menu opens), and it clears only on gameplay proof — the left stick going down, or an FC gameplay button going down. The D-pad, the X button, the quick L / R buttons and the ATK / DEF toggle do NOT clear it: they are all used in menus too. The gap this leaves is a menu the game opens on its own (e.g. the post-match screen) with no (+) press and no stick / button input since — the first pitch tap there still fires a gesture; there is no signal to close that gap from the overlay alone.
    private final float[] fdx = new float[FC_ROLES], fdy = new float[FC_ROLES], fcSize = new float[FC_ROLES];   // an FC button's drag offset, layout units, kept per screen shape (the editor); size FC_ROLES for roles FC_LS..FC_X (the v2 code had size 8 with the dive role = 8, so placing the dive read fdx[8] out of bounds — the count and the highest role must never drift apart again)
    private int fcDragCtl = -1;   // the FC control the editor is dragging, -1 none
    private float fcPinchD0, fcPinchS0;
    private int fcPinchRole = -1;
    private boolean fcDragToggle = false;   // the editor is dragging the ATK / DEF toggle (it is not a control, so it has its own drag flag, not fcDragCtl)
    private final boolean[] fcHidden = new boolean[MAX];   // a control no real touch reaches (a helper the gestures press)
    private final int[] fcRole = new int[MAX];   // FC_LS / FC_A / FC_MID / FC_LOW / FC_BIG, FC_NONE for a helper
    private final int[] fcColor = new int[MAX];   // an FC action button's fill color (0 = the standard black fill); set in layoutFc()
    private final String[] fcArrow = new String[MAX];   // the swipe arrows drawn inside an FC button ("" = none); set in layoutFc(), flips with the set
    private int fcLs = -1, fcR = -1, fcL = -1, fcX = -1, fcY = -1, fcB = -1, fcZr = -1, fcRs = -1;   // the layout's indices: the left stick and the helpers (fcZr is the ZR helper, v17: the finesse modifier in the user's custom settings)
    private int fcShoot = -1;   // the SHOOT / SLIDE control (role FC_A): the FINESSE and POWER sequences press Y on it with a synthetic pointer, so they need its index
    private float fcTx, fcTy, fcTr, fcToggleSize = 1f;   // the attack / defense toggle
    private int fcToggleId = -1;
    private float fcTogX0, fcTogY0;   // where the toggle's finger went down (a left / right swipe past the threshold flips the set at once)
    private boolean fcTogFlipped;   // the toggle already flipped on this touch's swipe (so the lift does not flip it again)
    // The left stick across a set flip: the flip's relayout() makes the host release every pointer it held (input_map.c nxin_touch_set_layout releases
    // all pointers and zeroes the sticks unconditionally), so the stick finger is forgotten and the player stops. The flip saves the stick finger
    // here and, after the relayout, re-sends its DOWN (same pointer id, same place) so the host re-acquires it on the stick and the deflection
    // comes back. The real finger's lift ends it normally (fcUp), so it can never stick.
    private int fcStickSaveId = -1;   // the real pointer id holding the left stick across a flip, -1 none
    private float fcStickSaveX, fcStickSaveY, fcStickSaveX0, fcStickSaveY0;   // where that finger is / went down
    // The forward run on THROUGH (attack) is the DOWN swipe (v14, FC Mobile): a LONG PRESS, L held for the full finger-down duration, at least 300 ms (v17: the user corrected that Trigger Run is a long press on THROUGH down — the v16 swipe played a fixed 300 ms L hold and let go while the finger was still down, so the run stopped early; now the lift ends it, like the pitch RUN and the keeper rush). The v13 long-press run (fcRunSlot / fcRunLong, Y delayed until the lift) is gone — no run machinery of it survives anywhere in this file (only FC_RUN_MIN_MS, the hold length the down swipe still uses), so there is nothing left to remove.
    // The SHOOT and THROUGH presses are deferred (v15): on touch-down the button is NOT sent — the game must never see the button before the swipe's modifier, or every finesse becomes a ground shot and every lob comes out high/charged. The finger gets a 250 ms decision window (FC_DECIDE_MS, one shared constant): a swipe inside it runs its synthetic sequence (finesse: ZR leads Y by 120 ms; lob: L leads X; run: L alone, no X at all), a lift inside it is a synthetic tap, and a hold past it commits the real button (SHOOT: and starts the power-shot charge, its ring still timed from the touch-down). A finger that has not moved at all commits early, at 120 ms (FC_EARLY_COMMIT_MS, v17 — a still finger is a hold, not a swipe, so the shot fires sooner and holds longer; a swipe moves the finger, so it still gets the full window). THROUGH left / right is no action and leaves the window open. Defense SLIDE / 2ND DEF (same controls, other set) are NOT deferred — their buttons go out at once, as before.
    // Pending is per tracked-pointer slot, not one shared slot: SHOOT and THROUGH are different controls, so two fingers could both be deciding at once — one shared slot would lose the first press (its button never sent, its tap silently dropped on the lift). The decide runnable scans every slot and wakes again at the shortest remaining window, so each press commits on its own time.
    private final boolean[] fcPend = new boolean[10];   // the slot is inside its decision window: its button is NOT sent yet (false = not pending)
    private final long[] fcPendT0 = new long[10];   // when that finger went down (uptimeMillis) — the power-shot ring is timed from here, so the 800 ms arm is as before
    private final Runnable fcDecide = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis(), wait = Long.MAX_VALUE;
            for (int s = 0; s < fcPend.length; s++) {
                if (!fcPend[s]) continue;
                long el = now - fcPendT0[s];
                // v17: a finger that has not moved at all commits early, at FC_EARLY_COMMIT_MS — a still finger is a hold, so the shot fires sooner and the game sees a longer hold (a long press is a strong shot). A swipe moves the finger (MOVEs every ~8-16 ms), so a swipe in progress never looks still and still gets the full 250 ms window — the finesse, a swipe from touch-down, never commits early and its path is untouched. The early commit is a prediction: a swipe that starts only after 120 ms of stillness is already committed, and its sequence releases the real button first (fcRelease) before running — the same as a late swipe after the full window.
                boolean still = fcMoveT[s] == 0 || now - fcMoveT[s] >= FC_STILL_MS;
                long target = still ? FC_EARLY_COMMIT_MS : FC_DECIDE_MS;
                if (el < target) { wait = Math.min(wait, target - el); continue; }   // still deciding: wake again when its window ends (early for a still finger, full for a moving one)
                fcPend[s] = false;
                if (fcPid[s] < 0 || fcFired[s] || fcReleased[s]) continue;   // the finger lifted (a tap — fcUp already played it) or a swipe already took the touch over
                // A hold, no swipe in the window: commit the press — the real button goes down now, at the original touch-down point. The hold from here to the lift is one uninterrupted hold (no re-tap, no early release: fcMove forwards MOVEs for a sent slot and fcUp sends the single UP), so a long press is a strong shot.
                int ctl = fcCtl[s];
                send(MotionEvent.ACTION_DOWN, fcPid[s], fcX0[s], fcY0[s]);
                fcSent[s] = true;
                if (fcRole[ctl] == FC_A && fcAttack) { fcPowerStart(s); fcPowerT0 = fcPendT0[s]; }   // SHOOT only: the hold starts the power-shot charge, its ring timed from the touch-down, so it still arms at 800 ms from the press
                poll();
            }
            if (wait != Long.MAX_VALUE) postDelayed(fcDecide, wait);   // a window is still open: wake when the soonest one ends (a later post from a new press is a harmless duplicate scan — it finds nothing pending and stops)
        }
    };
    // The power shot on SHOOT (a long press, 800 ms): the press is committed at the decision (250 ms in — Y starts charging) and a ring fills; at 800 ms it arms (L and R held too, L+R+Y) and the button glows; the lift fires it. No cancel after arming: the ring is the warning.
    private int fcPowerSlot = -1;   // the tracked-pointer slot holding SHOOT for a power shot, -1 none
    private long fcPowerT0;   // when that finger went down (uptimeMillis)
    private boolean fcPowerArmed;   // the ring filled: L and R are held, the lift fires the power shot
    private int fcPowerSyn = -1;   // the synthetic-pointer block holding L and R while armed (2 consecutive slots), -1 none
    private final Runnable fcPowerTick = new Runnable() {
        @Override public void run() {
            if (fcPowerSlot < 0 || fcPowerArmed) return;
            if (SystemClock.uptimeMillis() - fcPowerT0 >= FC_POWER_MS) {
                fcPowerArm();
                if (!fcPowerArmed) postDelayed(fcPowerTick, 100);   // no synthetic pointer free yet: try again shortly (the lift still ends it)
                return;
            }
            fcInvalidateCtl(fcShoot);   // the ring animates — only SHOOT's rect, not the whole view (heat: a full redraw every 50 ms while charging)
            postDelayed(fcPowerTick, 50);
        }
    };
    private int fcPowerRelSyn = -1;   // the synthetic-pointer block whose L+R are waiting to be released after an armed power shot fired, -1 none
    /** The delayed L+R release after an armed power shot fires: A went up first (the shot fired as a Power Shot while L+R were still held), and L+R let go once the game has sampled it. */
    private final Runnable fcPowerRelease = new Runnable() {
        @Override public void run() {
            if (fcPowerRelSyn < 0) return;   // already released (a reset cleared it)
            fcSendSyn(MotionEvent.ACTION_UP, 100 + fcPowerRelSyn, fcL, 0, 0);
            fcSendSyn(MotionEvent.ACTION_UP, 100 + fcPowerRelSyn + 1, fcR, 0, 0);
            fcSynFree(fcPowerRelSyn, 2);
            fcPowerRelSyn = -1;
            poll();
        }
    };
    // Defense SPRINT & TACKLE (hold to sprint fast, tackle by swiping left or right): the finger holds R ONLY — a pure fast sprint, no X tap on the
    // press. The single X tap on the press was removed in v12: even one tackle lunge on the press broke the sprint stride (the lunge + recovery
    // left the defender tracking the carrier instead of running fast to win the ball — the same complaint as when the repeating B tap was the
    // cause), so the press is sprint-only now. Tackle with a swipe left or right (a single X tap — v17: X is the standing tackle in the user's custom settings, B is the teammate press) or with the TACKLE button (X).
    private int fcTackleSlot = -1;   // the tracked-pointer slot holding defense RUN (sprint), -1 none
    // The quick L / R buttons (plain L and R for menus: tab switching, change player, teammate press): hidden until the trigger shows them
    private boolean fcLrShown;
    private int fcQuickL = -1, fcQuickR = -1;   // the quick buttons' indices (visible), not the fcL / fcR helpers the gestures press
    private float fcQTx, fcQTy, fcQTr;   // the trigger's place (top centre, left of the show / hide button)
    private int fcQrTrigId = -1;
    private final Runnable fcLrHide = () -> fcLrMaybeHide();   // the 5 s timer: hides the pair unless a button is held (the lift hides it then)
    // One entry per real pointer the FC overlay tracks (at most 10 fingers)
    private final int[] fcPid = new int[10];
    private final int[] fcCtl = new int[10];
    private final float[] fcX0 = new float[10], fcY0 = new float[10], fcLX = new float[10], fcLY = new float[10];
    private final long[] fcMoveT = new long[10];   // v17: when this slot's finger last moved (uptimeMillis, 0 = never) — the early commit only fires for a finger still for FC_STILL_MS
    private final boolean[] fcSent = new boolean[10], fcFired = new boolean[10], fcReleased = new boolean[10];
    // Pitch gestures (v16): a touch on the pitch (fcHit finds no control) is watched in its own slot instead of going straight to the game —
    // it may become a tap (lobbed through), a swipe up (Power Shot) or a swipe down (run forward), and only a touch that is none of those is
    // forwarded to the game. The buttons, the stick, the D-pad and the toggle are untouched: a pitch touch is a slot whose fcCtl is -1, so no
    // button logic ever claims it, and the gestures run on synthetic pointers, so they never cancel a button the other thumb is holding.
    private final boolean[] fcPitch = new boolean[10];   // this slot is a pitch touch being watched (its DOWN has NOT gone to the game yet)
    private final long[] fcPitchT0 = new long[10];       // when the pitch touch went down (uptimeMillis — the tap test)
    private final boolean[] fcPitchFwd = new boolean[10]; // this pitch touch was forwarded to the game (a left/right swipe or a slow hold): its MOVEs and UP go to the game too
    private int fcPitchRunSyn = -1;   // the synthetic pointer holding L for a pitch RUN, -1 none (one RUN at a time, like the keeper rush)
    private int fcPitchRunOwner = -1; // the pitch slot whose finger started the RUN (only its lift ends it)
    private long fcPitchRunT0;        // when the pitch RUN's L went down (uptimeMillis — the 300 ms minimum hold)
    private boolean fcPitchRunEnding; // the minimum-hold delayed release is scheduled (so a second end does not post it twice)
    private final Runnable fcPitchRunCap = () -> fcPitchRunEndNow();   // the RUN cap: L never stays held past FC_PITCH_RUN_CAP_MS
    private final Runnable fcPitchRunMinUp = () -> fcPitchRunEndNow(); // the delayed release when the finger lifted before the 300 ms minimum
    // The forward run on THROUGH down (v17): a LONG PRESS, L held for the full finger-down duration, at least 300 ms — the user corrected that Trigger Run is a long press on THROUGH down, not a tap and not a fixed 300 ms burst (the v16 swipe played a fixed 300 ms L hold, then let go while the finger was still down). Same shape as the pitch RUN (synthetic L, owner slot, 300 ms minimum, 10 s cap, one RUN at a time): the lift ends it, the cap ends it, a reset ends it.
    private int fcRunSyn = -1;   // the synthetic pointer holding L for the THROUGH-down RUN, -1 none (one RUN at a time, like the keeper rush)
    private int fcRunOwner = -1; // the tracked-pointer slot whose finger started the RUN (only its lift ends it)
    private long fcRunT0;        // when the RUN's L went down (uptimeMillis — the 300 ms minimum hold)
    private boolean fcRunEnding; // the minimum-hold delayed release is scheduled (so a second end does not post it twice)
    private final Runnable fcRunCap = () -> fcRunEndNow();   // the RUN cap: L never stays held past FC_PITCH_RUN_CAP_MS (shared with the pitch RUN)
    private final Runnable fcRunMinUp = () -> fcRunEndNow(); // the delayed release when the finger lifted before the 300 ms minimum
    private int fcSeq = 0;   // a scripted sequence's generation: a newer one, a cancel or a set flip stops the chain
    private final boolean[] fcSyn = new boolean[8];   // synthetic pointer ids 100..107 in use
    // The goalkeeper rush on 2ND DEF (swipe down): Y is held as a SUSTAINED hold for the full finger-down duration, at least 600 ms even on
    // a quick swipe-down lift — a flick alone is too short for the keeper to visibly come out, which is why the v12 rush never seemed to work.
    // The hold is re-asserted with a synthetic MOVE every 250 ms, so the host never drops an idle synthetic hold. The cap (2 s) still ends it.
    private int fcGkOwner = -1;   // the tracked-pointer slot holding 2ND DEF while the keeper is out
    private int fcGkSyn = -1;     // the synthetic pointer slot holding Y for the goalkeeper rush, -1 none
    private long fcGkT0;   // when Y went down (uptimeMillis, for the 600 ms minimum hold)
    private boolean fcGkEnding;   // the minimum-hold delayed release is scheduled (so a second end does not post it twice)
    private final Runnable fcGkCap = () -> fcGkEndNow();
    private final Runnable fcGkTick = new Runnable() {
        @Override public void run() {
            if (fcGkSyn < 0 || fcY < 0) return;
            fcSendSyn(MotionEvent.ACTION_MOVE, 100 + fcGkSyn, fcY, 0, 0);   // re-assert the held Y: same place, same pointer, no new input
            postDelayed(fcGkTick, FC_GK_TICK_MS);
        }
    };
    private final Runnable fcGkMinUp = new Runnable() {
        @Override public void run() { fcGkEnding = false; fcGkEndNow(); }
    };

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);   // the power-shot charge ring (a stroked arc around SHOOT, its own paint so the button outlines keep their width)
    private final Path path = new Path();
    private final RectF rect = new RectF();
    // ---- Heat: the FC look must be cheap, not just pretty ----
    // The fork ran far hotter than the original (one match to 43 C battery, vs ~2 h): onDraw built ~30 new RadialGradient shaders a frame
    // (two per FC button) and set a shadow layer on the arrows, and poll() invalidated the WHOLE view on every stick move (touch-sample rate,
    // up to ~120 Hz) — so the expensive draw ran constantly, allocating and GC-churning the whole match, while upstream draws flat fills with
    // no allocation at all. The fix: (1) the shaders are cached here, built once per (radius, held, colour, opacity) and positioned by a
    // local matrix — never created in onDraw; (2) the chevrons are plain triangles on the shared Path, no shadow layer; (3) poll() invalidates only
    // the dirty rects (the controls that changed, the stick when it moved), not the whole view; (4) label lines and arrow glyphs are split
    // once, not on every draw. v14: the five gameplay buttons are flat FC Mobile (semi-transparent fill since v17, thin ring, chevrons outside) — cheaper still, no shaders at all; the toggle and the utility buttons keep the cached 3D neon.
    private final java.util.HashMap<Long, Shader> fcShaderCache = new java.util.HashMap<>();
    private final android.graphics.Matrix fcShaderMatrix = new android.graphics.Matrix();
    private final String[][] fcLabelLines = new String[MAX][];   // a control's label split into lines, once (not String.split in onDraw)
    private final String[][] fcArrowGlyphs = new String[MAX][];   // an FC button's arrows split into glyphs, once
    /** A cached black-fill shader for (radius, held): the 3D gradient, centred at the origin, positioned by a local matrix before its draw.
     *  The 3D is pronounced, not subtle: a bright top highlight fading through mid-grey to near-black at the bottom, so the button reads as a
     *  raised glossy dome even at a glance (v13: the user asked for a clear 3D shape). Four stops, still one cached shader — no per-frame cost. */
    private Shader fcBlackShader(float rr, boolean held, float aScale) {
        int r = Math.round(rr), op = Math.round(opacity * 100), sc = Math.round(aScale * 100);
        long key = ((long) r << 24) | ((long) op << 16) | ((long) sc << 8) | (held ? 1L : 0L);
        Shader sh = fcShaderCache.get(key);
        if (sh == null) {
            int top = Color.argb(alpha((held ? 1f : 0.98f) * aScale), held ? 0x88 : 0x66, held ? 0x88 : 0x66, held ? 0x88 : 0x66);
            int mid = Color.argb(alpha((held ? 0.95f : 0.92f) * aScale), held ? 0x44 : 0x2A, held ? 0x44 : 0x2A, held ? 0x44 : 0x2A);
            int low = Color.argb(alpha((held ? 0.92f : 0.88f) * aScale), held ? 0x22 : 0x10, held ? 0x22 : 0x10, held ? 0x22 : 0x10);
            int bot = Color.argb(alpha((held ? 0.90f : 0.85f) * aScale), held ? 0x12 : 0, held ? 0x12 : 0, held ? 0x12 : 0);
            sh = new RadialGradient(0, -r * 0.45f, r * 1.25f, new int[] { top, mid, low, bot }, new float[] { 0f, 0.45f, 0.75f, 1f }, Shader.TileMode.CLAMP);
            fcShaderCache.put(key, sh);
        }
        return sh;
    }
    /** A cached neon-halo shader for (radius, held, colour): the glow fade, centred at the origin, positioned by a local matrix. */
    private Shader fcHaloShader(float rr, boolean held, int colour) {
        int r = Math.round(rr), op = Math.round(opacity * 100);
        long key = ((long) (colour & 0xFFFFFF) << 32) | ((long) r << 16) | ((long) op << 8) | (held ? 1L : 0L);
        Shader sh = fcShaderCache.get(key);
        if (sh == null) {
            int glow = Color.argb(alpha(held ? 0.45f : 0.30f), Color.red(colour), Color.green(colour), Color.blue(colour));
            sh = new RadialGradient(0, 0, r * 1.18f, new int[] { glow, Color.argb(0, Color.red(colour), Color.green(colour), Color.blue(colour)) }, new float[] { 0.72f, 1f }, Shader.TileMode.CLAMP);
            fcShaderCache.put(key, sh);
        }
        return sh;
    }
    /** Invalidate one control's bounding rect only (plus a margin for its halo / glow), not the whole view. */
    private void fcInvalidateCtl(int ctl) {
        if (ctl < 0 || ctl >= n) return;
        float m = r[ctl] * 1.25f;
        invalidate((int) (cx[ctl] - m), (int) (cy[ctl] - m), (int) (cx[ctl] + m + 1), (int) (cy[ctl] + m + 1));
    }
    /** Invalidate the ATK/DEF toggle's rect only (its glow ring reaches 1.18x its radius). */
    private void fcInvalidateToggle() {
        float m = fcTr * 1.3f;
        invalidate((int) (fcTx - m), (int) (fcTy - m), (int) (fcTx + m + 1), (int) (fcTy + m + 1));
    }
    /** Invalidate the L/R trigger's rect only. */
    private void fcInvalidateQrTrig() {
        float m = fcQTr * 1.25f;
        invalidate((int) (fcQTx - m), (int) (fcQTy - m), (int) (fcQTx + m + 1), (int) (fcQTy + m + 1));
    }

    TouchControls(Context c, boolean input) {
        super(c);
        this.input = input;
        opacity = prefs().getFloat("opacity", 0.6f);
        scale = prefs().getFloat("scale", 1f);
        fcScale = prefs().getFloat("fc_scale", 1f);
        haptics = prefs().getBoolean("haptics", true);
        shown = prefs().getBoolean("shown", true);
        line.setStyle(Paint.Style.STROKE);
        ring.setStyle(Paint.Style.STROKE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
        setHapticFeedbackEnabled(true);
        Arrays.fill(fcPid, -1); Arrays.fill(fcCtl, -1);
    }


    /** A gamepad connected (the controls hide) or the last one gone (they come back, unless the user hid them) */
    void setGamepad(boolean connected) {
        if (gamepad == connected) return;
        gamepad = connected;
        Native.note("on-screen controls " + (active() ? "shown" : "hidden") + (connected ? ": a gamepad is connected" : ": no gamepad"));
        tell();
        apply();
    }

    /** FC 27 (title 0100C49025D3E000) gets the FC Mobile overlay instead of the 6-group one (GameActivity: right after the controls are made, before the first layout).
     *  A title-ID check in code, not a per-game profile value: the upstream preference is per-game values in dm/games/<id>/, and a general per-game
     *  layout setting would be the shape to take upstream — this fork keeps the one-game check to stay minimal. */
    void setFcMobile(boolean on) {
        if (fcMobile == on) return;
        fcMobile = on;
        fcAttack = prefs().getBoolean("fc_attack@" + FC_TITLE_ID, true);
        fcOn = prefs().getBoolean("fc_on@" + FC_TITLE_ID, true);
        fcResetGestures();
        if (getWidth() > 0 && getHeight() > 0) relayout();
        Native.note("on-screen controls: FC Mobile buttons " + (on ? "on (FC 27)" : "off"));
    }

    /** A set flip, a cancel or the mode going off stops every gesture in flight: the goalkeeper rush, the power shot, the defense sprint, the scripted sequences */
    private void fcResetGestures() {
        fcGkEndNow();   // the keeper rush ends at once (no minimum hold on a reset — a reset is a hard stop)
        fcPowerStop();   // a power-shot hold ends too (its modifiers must not stay held)
        fcPitchRunEndNow();   // a pitch RUN's L lets go too (a reset is a hard stop)
        fcRunEndNow();   // a Trigger Run's L lets go too (a reset is a hard stop)
        Arrays.fill(fcPitch, false); Arrays.fill(fcPitchFwd, false);   // pitch touches end too — their DOWN never went out, so nothing to release
        removeCallbacks(fcDecide); Arrays.fill(fcPend, false);   // a pending SHOOT / THROUGH decision ends too — its button was never sent, so nothing to release
        fcTackleStop();   // the defense sprint stops too (an X tap in flight must not stay held)
        // A delayed L+R release after an armed shot (fcPowerFirePending) is cancelled here and the modifiers let go now — the reset is a hard stop.
        removeCallbacks(fcPowerRelease);
        if (fcPowerRelSyn >= 0) {
            fcSendSyn(MotionEvent.ACTION_UP, 100 + fcPowerRelSyn, fcL, 0, 0);
            fcSendSyn(MotionEvent.ACTION_UP, 100 + fcPowerRelSyn + 1, fcR, 0, 0);
            fcSynFree(fcPowerRelSyn, 2);
            fcPowerRelSyn = -1;
        }
        fcSeq++;
        Arrays.fill(fcPid, -1); Arrays.fill(fcCtl, -1);
        Arrays.fill(fcSent, false); Arrays.fill(fcFired, false); Arrays.fill(fcReleased, false);
        Arrays.fill(fcSyn, false);
    }

    private boolean active() { return visible() && (shown || !button) && (mode == MODE_ON || !gamepad); }

    static final int MODE_AUTO = 0, MODE_ON = 1, MODE_OFF = 2;
    static final String[] MODE_NAMES = {"Auto", "On", "Off"};
    /** The "On-screen controls" setting, kept for every game: Auto (hidden while a gamepad is connected), On or Off */
    static int mode(Context c) { int m = Prefs.open(c, "touch_controls").getInt("mode", MODE_AUTO); return m >= 0 && m < MODE_NAMES.length ? m : MODE_AUTO; }
    static void mode(Context c, int m) { Prefs.open(c, "touch_controls").edit().putInt("mode", m).commit(); }
    /** Settings › Show / hide button: the small button at the top centre that shows or hides the controls (on by default), for every game */
    static boolean toggleButton(Context c) { return Prefs.open(c, "touch_controls").getBoolean("button", true); }
    static void toggleButton(Context c, boolean on) { Prefs.open(c, "touch_controls").edit().putBoolean("button", on).commit(); }
    /** The in-game panel's switch: kept, and applied at once */
    void setToggleButton(boolean on) {
        toggleButton(getContext(), on);
        button = on;
        Native.note("on-screen controls: show / hide button " + (on ? "on" : "off"));
        apply();
    }

    /** Whether anything is drawn, the show / hide button included; onSwitch gets each change (GameActivity: the panel's handle) */
    private boolean visible() { return available && (mode == MODE_ON || mode == MODE_AUTO && !gamepad); }
    java.util.function.Consumer<Boolean> onSwitch;
    private boolean told = true;
    private void tell() { boolean v = mode == MODE_ON || mode == MODE_AUTO && !gamepad; if (v != told) { told = v; if (onSwitch != null) onSwitch.accept(v); } }

    void setMode(int m) {
        mode = m;
        Native.note("on-screen controls: " + MODE_NAMES[m] + " (" + (active() ? "shown" : "hidden") + ")");
        tell();
        apply();
    }

    private void apply() {
        if (input) Native.touchControlsEnable(active() && !editing);   // off: every touch in the picture is the game's touchscreen
        Arrays.fill(pressed, 0); Arrays.fill(prev, 0); Arrays.fill(sticks, 0);
        invalidate();
    }

    private void toggle() {
        shown = !shown;
        prefs().edit().putBoolean("shown", shown).commit();
        Native.note("on-screen controls " + (active() ? "shown" : "hidden") + " by the user");
        apply();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        layout(w, h);
    }

    // ---- Layout: in units of 1/135 inch, scaled by the user's size, anchored to the screen's sides and its bottom, so the controls sit in the letterbox bars as far as they fit ----
    private int add(int k, long b, int s, int sh, float x, float y, float rad, String lb) {
        if (n >= MAX) return -1;
        kind[n] = k; buttons[n] = b; stick[n] = s; shape[n] = sh; cx[n] = x; cy[n] = y; r[n] = rad; label[n] = lb;
        fcLabelLines[n] = lb.split("\n", -1);   // split once, here — not on every draw (heat: String.split in onDraw allocated per button per frame)
        fcArrowGlyphs[n] = null;
        fcColor[n] = 0; fcArrow[n] = "";   // a fresh control starts with the standard black fill and no arrows; layoutFc() sets both for the FC action buttons
        return n++;
    }

    /** Pixels per layout unit: 1/135 inch from the screen's physical dpi, which is a dp on the phone the layout was tuned on (Honor PNM-N49's outer screen, 405 dpi at
     *  density 3), so the controls keep their physical size whatever the display size setting; the dp when the screen reports a dpi far from its density */
    private float unit() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float ppi = (dm.xdpi + dm.ydpi) / 2, u = ppi / 135f;
        return u > dm.density * 0.6f && u < dm.density * 1.6f ? u : dm.density;
    }

    /** Where the picture sits in the free space by default: the middle; in a portrait window (Settings › Screen rotation: Automatic) the top, so the controls have the free area below it */
    private float defY() { return getHeight() > getWidth() ? 0f : 0.5f; }

    private void layout(int w, int h) {
        if (w <= 0 || h <= 0) return;
        float dp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1, getResources().getDisplayMetrics()), u = unit();
        String key = Math.round(w / u / 40) + "x" + Math.round(h / u / 40);
        if (!key.equals(prof)) { prof = key; load(); }   // a new screen shape (a fold, an unfold): its own layout
        float[] p = PictureFit.rect(w, h, placeX, placeY, stretch, pictureSize, aspect);
        picX = p[0]; picY = p[1]; picW = p[2]; picH = p[3];
        if (input) { Native.picturePlace(placeX, placeY); Native.touchLayout(w, h, picX, picY, picW, picH); }
        // On a short screen (under 340 units high) everything shrinks with it
        float fit = Math.min(1f, h / u / 340f), d = u * scale * fit, m = 14 * u;
        // The controls take a band along the bottom no taller than a phone held in landscape (380 units, 2.8 inches): on a taller screen (a foldable's inner screen,
        // a tablet) they stay where the thumbs are, in the bottom corners, instead of spreading over its height
        float y0 = Math.max(0, h - 380 * d), bh = h - y0;
        float bar = picX * w;   // the width of each letterbox bar
        float rStick = 72 * d, rRight = 54 * d, rPad = 50 * d, rFace = 25 * d, rSh = 25 * d, rSmall = 17 * d, rClick = 17 * d, off = 1.65f * rFace;   // the stick base is bigger (72, was 60) so the transparent knob has room to move freely in all directions
        n = 0;
        fcQuickL = fcQuickR = -1;   // the quick buttons are only in the layout while shown (layoutFc below)
        Arrays.fill(fcRole, FC_NONE); Arrays.fill(fcHidden, false);
        if (fcMobile && fcOn) layoutFc(w, h, d, m, y0, bh, bar);
        else {
            // Shoulders in the band's top corners, ZL / ZR outside, L / R inside, minus / plus next to them
            float shY = y0 + m + 0.7f * rSh;
            add(BUTTON, ZL, 0, SHAPE_SHOULDER, m + rSh, shY, rSh, "ZL");
            add(BUTTON, L, 0, SHAPE_SHOULDER, m + 3 * rSh + 10 * d, shY, rSh, "L");
            add(BUTTON, ZR, 0, SHAPE_SHOULDER, w - m - rSh, shY, rSh, "ZR");
            add(BUTTON, R, 0, SHAPE_SHOULDER, w - m - 3 * rSh - 10 * d, shY, rSh, "R");
            add(BUTTON, MINUS, 0, SHAPE_ROUND, m + 4 * rSh + 22 * d + rSmall, shY, rSmall, "−");
            add(BUTTON, PLUS, 0, SHAPE_ROUND, w - m - 4 * rSh - 22 * d - rSmall, shY, rSmall, "+");
            // Left: the stick high, the D-pad low, centred in the bar when it is wide enough
            float top = shY + rSh + 10 * d;
            float lx = Math.max(m + rStick, bar / 2), ly = Math.max(y0 + bh * 0.45f, top + rStick);
            int ls = add(STICK, 0, 0, SHAPE_ROUND, lx, ly, rStick, "");
            add(DPAD, UP | DOWN | LEFT | RIGHT, 0, SHAPE_ROUND, Math.max(m + rPad, bar / 2), h - m - rPad, rPad, "");
            float diag = (rStick + rClick + 6 * d) * 0.7071f;
            add(BUTTON, LS, 0, SHAPE_ROUND, lx + diag, ly + diag, rClick, "L3");
            // Right: the face buttons high (A right, B bottom, X top, Y left, as on a Switch), the right stick low
            float fx = Math.min(w - m - rFace - off, w - bar / 2), fy = ly;
            add(BUTTON, A, 0, SHAPE_ROUND, fx + off, fy, rFace, "A");
            add(BUTTON, B, 0, SHAPE_ROUND, fx, fy + off, rFace, "B");
            add(BUTTON, X, 0, SHAPE_ROUND, fx, fy - off, rFace, "X");
            add(BUTTON, Y, 0, SHAPE_ROUND, fx - off, fy, rFace, "Y");
            float rx = Math.min(w - m - rRight, w - bar / 2), ry = h - m - rRight;
            add(STICK, 0, 1, SHAPE_ROUND, rx, ry, rRight, "");
            float diagR = (rRight + rClick + 6 * d) * 0.7071f;
            add(BUTTON, RS, 0, SHAPE_ROUND, rx - diagR, ry - diagR, rClick, "R3");
        }
        // Push apart what still overlaps (a large size on a small screen): the later control moves towards the middle
        for (int pass = 0; pass < 4; pass++)
            for (int j = 0; j < n; j++)
                for (int i = 0; i < j; i++) {
                    if (fcHidden[i] || fcHidden[j]) continue;   // the helpers sit far off the view, apart from each other
                    float dx = cx[j] - cx[i], dy = cy[j] - cy[i], need = r[i] + r[j] + 2 * d;
                    if (dx * dx + dy * dy >= need * need) continue;
                    float move = (float) Math.sqrt(Math.max(0, need * need - dy * dy)) - Math.abs(dx);
                    cx[j] += cx[j] < w / 2f ? move : -move;
                }
        groups(w, h, u);
        tr = 10 * u; tx = w / 2f; ty = m + tr;   // small and faint (onDraw); its touch area is larger (onToggle)
        if (fcMobile && fcOn) { fcTr = 26 * u * fcToggleSize; fcTx = w / 2f + fdx[FC_TOGGLE] * u; fcTy = h - m - fcTr + fdy[FC_TOGGLE] * u; fcTx = Math.max(fcTr, Math.min(w - fcTr, fcTx)); fcTy = Math.max(fcTr, Math.min(h - fcTr, fcTy)); }   // the set toggle, bottom centre by default (it was top centre, but the emulator's own buttons cover it there so the user cannot tap or drag it): 26u (was 21u) with a bright outer glow ring in the set colour, so the active set is obvious at a glance and the toggle is never missed; the open space between the stick and the cluster, clear of both and of the tactics D-pad (centre-to-centre 125u from PASS, so the bigger toggle still clears it by ~37u edge-to-edge at 100% size, and the glow ring by ~31u); the editor can drag it (fdx/fdy[FC_TOGGLE]), so its place is the default plus the user's drag offset, clamped inside the view
        if (fcMobile && fcOn) { fcQTr = 14 * u; fcQTx = tx - 110 * u; fcQTy = ty; }   // the L / R trigger, left of the show / hide button (the quick buttons flank it)
        // The host's units: centres normalized to the view, radii in units of its height; a stick's grab ring is its own (input_map.c)
        float[] f = new float[n * 6];
        for (int i = 0; i < n; i++) {
            f[6 * i] = kind[i]; f[6 * i + 1] = buttons[i]; f[6 * i + 2] = stick[i];
            f[6 * i + 3] = cx[i] / w; f[6 * i + 4] = cy[i] / h; f[6 * i + 5] = r[i] / h;
        }
        int kept = input ? Native.touchControlsSet(f) : -1;
        boolean was = available;
        available = kept == n;
        if (!available && was != available) Native.note("on-screen controls: this host takes no layout (" + kept + "): not drawn");
        if (!editing) Native.note(String.format(java.util.Locale.ROOT, "on-screen controls: %d in a %dx%d view (%.1f dp high, %.2f px a unit, band from y %.0f, screen %s%s), picture x %.3f y %.3f, size %.2f, opacity %.2f, %s",
                n, w, h, h / dp, u, y0, prof, custom() ? ", the user's layout" : "", picX, picY, scale, opacity, active() ? "shown" : "hidden")
                + (stretch || pictureSize < PictureFit.SIZE_MAX ? ", picture " + (stretch ? "stretched" : "fitted") + " at " + pictureSize + " %" : ""));
        apply();
    }

    /** The FC Mobile overlay for FC 27 (v13, rebuilt from scratch): the left stick and a right cluster of FIVE big buttons per set (attack or
     *  defense, the same five places), a pause (+) button at the top centre and a tactics D-pad below the left stick, plus the hidden helpers
     *  the scripted gestures press (R, L, X, Y, a second B, ZR, the right stick) far off the view. The quick L / R buttons sit at the top centre
     *  left of the show / hide button, but only while the trigger has shown them (fcLrShown). The five places: top-right SHOOT / SLIDE (Y / A),
     *  middle THROUGH / 2ND DEF (X / B), low PASS / SWITCH (B / L), big bottom-right SPRINT / RUN (R, hold to sprint), middle-right
     *  DRIBBLE / TACKLE (R hold / X hold). Every extra command is a gesture on one of the five — finesse on a SHOOT swipe down (SHOOT's Y is deferred 250 ms, so ZR leads — the finesse fix), the forward run
     *  on a THROUGH swipe down, the clearance on a SLIDE swipe up and the dive on a SLIDE swipe sideways (defense only, for penalties), the pass
     *  on a SWITCH swipe up, the standing tackle on a RUN swipe left or right (X); PASS and THROUGH keep every swipe they had. The middle-right button flips
     *  label and mask with the set (DRIBBLE / R in attack, TACKLE / X in defense), and the game itself switches a face button's meaning by
     *  possession (Y shoots with the ball and slides without it, B passes with it and tackles without it), so SLIDE also clears when the player
     *  has the ball and TACKLE also passes — the overlay never detects possession, it cannot. Positions follow the FC Mobile screenshots: the
     *  top-right button on the stick's row, the middle one left and below it, the low one and the big sprint button along the bottom. The
     *  button sizes are FC Mobile exact (v14, fractions of screen height, from the user's FC Mobile video): SHOOT and SPRINT the same size
     *  (diameter 19.5% of screen height), THROUGH 15.6%, PASS 16.9%; scaled by the panel's FC button size (70..130 %, 100 % the FC Mobile
     *  size) and by the user's pinch resize. The buttons are FC Mobile flat: an opaque near-black fill, a THIN ring in the button's FC colour,
     *  a white bold label, and SMALL chevrons outside the ring (one per swipe direction, in the ring's colour) so every swipe reads before the
     *  finger touches; pressed, a button depresses (0.88x), its fill brightens slightly, and a thin bright halo ring appears just outside it,
     *  with a light haptic tick. Each button also carries the user's drag offset from the layout editor, kept per screen shape. */
    private void layoutFc(int w, int h, float d, float m, float y0, float bh, float bar) {
        float u = unit();
        float rStick = 0.0975f * h, rBig = 0.0975f * h * fcScale, rMed = 0.078f * h * fcScale, rPass = 0.0845f * h * fcScale, rShoot = rBig;   // FC Mobile exact defaults (v16, fractions of screen height): SHOOT and SPRINT the same size (diameter 19.5% of h), THROUGH 15.6%, PASS 16.9%, and the stick base the SAME size as SHOOT (diameter 19.5% of h, radius 9.75% — v16, was 13.0%: the v15 base was still too small next to the buttons). The knob stays 0.60 of the base. The 1.08x SHOOT multiplier is gone. fcScale (the panel's size slider) still scales the buttons from these defaults; the stick is not scaled by fcScale, but it IS scaled by the user's pinch resize (fcSize[FC_LS], via fcPlace) — pinch the stick in the layout editor to grow or shrink it, like any button.
        float lx = Math.max(m + rStick, bar / 2), ly = Math.max(y0 + bh * 0.45f, y0 + m + rStick);
        fcLs = add(STICK, 0, 0, SHAPE_ROUND, lx, ly, rStick, "");
        fcPlace(fcLs, FC_LS, w, h, u);
        float bx = w - m - rBig, by = h - m - rBig;               // the big sprint button, bottom right
        float ax = w - m - rMed, ay = ly;                        // the top-right button, on the stick's row
        float mx = ax - 2.6f * rMed, my = ly + 1.1f * rMed;      // the middle button, left and below it
        float px = mx - 0.4f * rMed, py = h - m - rPass;         // the low button, on the sprint button's row (its bottom aligns with SPRINT's)
        int a, mid, low, big;
        if (fcAttack) {
            a = add(BUTTON, Y, 0, SHAPE_ROUND, ax, ay, rShoot, "SHOOT");   // v17: Y shoots in the user's custom settings (A is the high pass / cross)
            mid = add(BUTTON, X, 0, SHAPE_ROUND, mx, my, rMed, "THROUGH");   // v17: X is the through pass (Y is the shot)
            low = add(BUTTON, B, 0, SHAPE_ROUND, px, py, rPass, "PASS");
            big = add(BUTTON, R, 0, SHAPE_ROUND, bx, by, rBig, "SPRINT\n& SKILL");
        } else {
            a = add(BUTTON, A, 0, SHAPE_ROUND, ax, ay, rShoot, "SLIDE");
            mid = add(BUTTON, B, 0, SHAPE_ROUND, mx, my, rMed, "2ND DEF");   // v17: B is the teammate press (2ND DEF) in the user's custom settings (R is only the sprint)
            low = add(BUTTON, L, 0, SHAPE_ROUND, px, py, rPass, "SWITCH");
            big = add(BUTTON, R, 0, SHAPE_ROUND, bx, by, rBig, "SPRINT\n& TACKLE");   // R only (a fast sprint) while held — X is NOT in the mask, and no X tap fires on the press any more (even one lunge broke the sprint stride, so the defender only tracked the carrier). Tackle with a swipe left or right (a single X tap) or with the TACKLE button (X).
        }
        fcShoot = a;   // the SHOOT / SLIDE control (role FC_A): the SHOOT swipe-down finesse presses Y on it with a synthetic pointer, so it needs its index
        fcPlace(a, FC_A, w, h, u);
        fcPlace(mid, FC_MID, w, h, u);
        fcPlace(low, FC_LOW, w, h, u);
        fcPlace(big, FC_BIG, w, h, u);
        if (fcAttack) {
            fcStyle(a, FC_C_RED, "\u2191 \u2193 \u2190 \u2192");      // SHOOT: chip up, finesse down, fake shot L/R — chevrons up, down, left, right
            fcStyle(mid, FC_C_AMBER, "\u2191 \u2193");               // THROUGH: lob up, forward run down (FC Mobile: the run is the down swipe); tap = ground through — chevrons up, down
            fcStyle(low, FC_C_BLUE, "\u2191 \u2192 \u2193 \u2190");   // PASS: cross up, driven right, lofted down, pass and go left — UNCHANGED, exactly as it was (the user was explicit: same old settings, all its arrows, working)
            fcStyle(big, FC_C_GREEN, "\u2191 \u2192 \u2193 \u2190");  // SPRINT & SKILL: any swipe is a skill move — chevrons all four
        } else {
            fcStyle(a, FC_C_RED, "\u2191 \u2190 \u2192");            // SLIDE: deliberate clearance up (X), dive left / right (the right stick flicks that way, for penalties) — the swipe-down standing tackle is GONE (TACKLE is its own button now); the tap stays a slide tackle (A), and when the player has the ball the game reads A as a kick upfield, so the same button clears — chevrons up, left, right
            fcStyle(mid, FC_C_AMBER, "\u2191 \u2193");              // 2ND DEF: up = lobbed through (L+X), down = goalkeeper rush — chevrons up, down
            fcStyle(low, FC_C_BLUE, "\u2191");                      // SWITCH: pass up (B), for when the player has the ball — chevron up only (the flick has none)
            fcStyle(big, FC_C_GREEN, "\u2190");                     // RUN: standing tackle left or right (v15.1: either horizontal swipe tackles)
        }
        // The middle-right button, in both sets, on the right side near the cluster — two spacings left of SHOOT on the stick's row (ax - 5.2 radii), a main-button size (rMed, like SHOOT / THROUGH) with a clear gap: the nearest neighbour is THROUGH, 2.82 radii away (0.82 radii of clear space), SHOOT is 5.2 radii away, and the stick and the tactics D-pad are far to the left. It flips with the set: attack DRIBBLE (hold R only, standalone, for controlled-sprint dribbling with the left stick — it does NOT shoot and it does NOT finesse, the finesse shot is SHOOT swiped down, ZR+Y); defense TACKLE (an X hold, a standing tackle — the game switches the button by possession, so with the ball it is a through pass). It was not squeezed against the cluster: the spots tight to it (directly left of SHOOT, above SHOOT, below SHOOT, between PASS and SPRINT) all overlap a neighbour on a short screen, so it sits in the open middle-right instead — and the editor lets the user drag it closer if he wants. Draggable in the editor (role FC_DRIBBLE), a plain tap / hold with no swipe.
        int drib = add(BUTTON, fcAttack ? R : X, 0, SHAPE_ROUND, ax - 5.2f * rMed, ay, rMed, fcAttack ? "DRIBBLE" : "TACKLE");   // v17: TACKLE is X in the user's custom settings (B is the teammate press)
        fcPlace(drib, FC_DRIBBLE, w, h, u);
        if (fcAttack) fcStyle(drib, FC_C_PINK, "");   // DRIBBLE: hold R, no swipe, no arrows
        else fcStyle(drib, FC_C_ORANGE, "");   // TACKLE: hold X, no swipe, no arrows
        // The pause button (+), top centre below the show / hide button (the toggle left the top for the bottom, so the pause returns to the centre: exactly w/2 at the top row would cover the show / hide button at (w/2, 24u), so it sits below it, still top centre, clear of it and of the L·R trigger): a plain tap, no gestures
        float pr = 20 * d * fcScale;
        int plus = add(BUTTON, PLUS, 0, SHAPE_ROUND, w / 2f, m + pr + 32 * u, pr, "+");
        fcPlace(plus, FC_PLUS, w, h, u);
        // The X button, top centre right of the show / hide button (mirroring the L·R trigger on its left): a small utility button for menu navigation — X is the menu confirm / action button, and the FC cluster has no X, so menus were unreachable. It is NOT part of the ATK / DEF sets: the same button, same place, in both sets, and it never changes on a flip. A plain press sends X (the button's own mask); in gameplay X is the lobbed pass / cross input, in menus it is the menu X action — the button layer cannot tell which, and does not try to. Draggable in the editor (role FC_X), like the other FC buttons.
        int xBtn = add(BUTTON, X, 0, SHAPE_ROUND, w / 2f + 110 * u, m + 10 * u, 14 * u, "X");
        fcPlace(xBtn, FC_X, w, h, u);
        fcStyle(xBtn, 0xFFFFFFFF, "");   // X: white ring (no set colour), no swipe, no arrows
        // The Minus button (−), top centre right of the pause button (mirroring the X button's row, between the show / hide button and X): a small utility button — Minus is a real Switch button with game functions, and the FC cluster had no Minus, so those functions were unreachable. It is NOT part of the ATK / DEF sets: the same button, same place, in both sets, and it never changes on a flip. A plain press sends MINUS (the button's own mask), no gestures. Draggable in the editor (role FC_MINUS), like the other FC buttons.
        int minusBtn = add(BUTTON, MINUS, 0, SHAPE_ROUND, w / 2f + 64 * u, m + 10 * u, 14 * u, "−");
        fcPlace(minusBtn, FC_MINUS, w, h, u);
        fcStyle(minusBtn, 0xFFFFFFFF, "");   // Minus: white ring (no set colour), no swipe, no arrows
        // The tactics D-pad, below the left stick: the D-pad changes tactics / mentality in FC 27 and navigates menus. Above the stick has no room
        // on a short screen (the stick already sits high); below it the corner is empty. One cluster, dragged as a unit.
        float dr = 50 * d * fcScale;
        float rStickEff = rStick * Math.max(0.65f, Math.min(1.6f, fcSize[FC_LS]));   // the stick's actual radius after the user's pinch resize (fcPlace applies the same factor): the D-pad sits below the stick's real edge, so a pinched-bigger stick never overlaps it. At the default size (fcSize 1) this is exactly rStick, so nothing moves.
        int dpad = add(DPAD, UP | DOWN | LEFT | RIGHT, 0, SHAPE_ROUND, lx, ly + rStickEff + 20 * d + dr, dr, "Tactics");
        fcPlace(dpad, FC_DPAD, w, h, u);
        // The quick L / R buttons, top centre left of the show / hide button (L, the trigger, R in a row at y 24u): plain L and R for menus
        // (tab switching, change player, teammate press). Hidden until the trigger shows them; they auto-hide 5 s later or on release.
        // Fixed positions (no drag offset, no editor drag); the row mirrors the toggle at w/2 + 64u, so nothing overlaps the show / hide button.
        if (fcLrShown) {
            float qr = 20 * d * fcScale;   // the pause button's size
            fcQuickL = add(BUTTON, L, 0, SHAPE_ROUND, w / 2f - 156 * u, 24 * u, qr, "L");
            fcQuickR = add(BUTTON, R, 0, SHAPE_ROUND, w / 2f - 64 * u, 24 * u, qr, "R");
            for (int ctl : new int[] {fcQuickL, fcQuickR}) {
                if (ctl < 0) continue;
                fcRole[ctl] = FC_LR;
                cx[ctl] = Math.max(r[ctl], Math.min(w - r[ctl], cx[ctl]));
                cy[ctl] = Math.max(r[ctl], Math.min(h - r[ctl], cy[ctl]));
            }
        }
        // The helpers, far off the view (their radius is a few pixels: no real touch reaches them, and only a synthetic touch at their exact centre drives them)
        float hr = 0.005f * h, hx = -0.6f * w;
        fcR = add(BUTTON, R, 0, SHAPE_ROUND, hx, -0.5f * h, hr, "");
        fcL = add(BUTTON, L, 0, SHAPE_ROUND, hx - 0.1f * w, -0.5f * h, hr, "");
        fcX = add(BUTTON, X, 0, SHAPE_ROUND, hx - 0.2f * w, -0.5f * h, hr, "");
        fcY = add(BUTTON, Y, 0, SHAPE_ROUND, hx - 0.3f * w, -0.5f * h, hr, "");
        fcB = add(BUTTON, B, 0, SHAPE_ROUND, hx - 0.4f * w, -0.5f * h, hr, "");
        fcZr = add(BUTTON, ZR, 0, SHAPE_ROUND, hx - 0.6f * w, -0.5f * h, hr, "");   // v17: the ZR helper — the finesse modifier in the user's custom settings (the finesse sequence presses ZR, not R)
        fcRs = add(STICK, 0, 1, SHAPE_ROUND, hx - 0.5f * w, -0.5f * h, hr, "");
        for (int k : new int[] {fcR, fcL, fcX, fcY, fcB, fcZr, fcRs}) if (k >= 0) fcHidden[k] = true;
    }

    /** An FC action button's look: its ring colour and its swipe directions, drawn as small chevrons outside the ring (they belong to the action, so they flip with the set) */
    private void fcStyle(int ctl, int color, String arrows) {
        if (ctl < 0) return;
        fcColor[ctl] = color; fcArrow[ctl] = arrows;
        fcArrowGlyphs[ctl] = arrows.isEmpty() ? null : arrows.split(" ");   // split once, here — not on every draw (heat)
    }

    /** An FC button's place, with the user's drag offset from the layout editor (layout units, kept per screen shape), kept inside the view */
    private void fcPlace(int ctl, int role, int w, int h, float u) {
        if (ctl < 0) return;
        fcRole[ctl] = role;
        r[ctl] *= Math.max(0.65f, Math.min(1.6f, fcSize[role]));
        cx[ctl] += fdx[role] * u; cy[ctl] += fdy[role] * u;
        cx[ctl] = Math.max(r[ctl], Math.min(w - r[ctl], cx[ctl]));
        cy[ctl] = Math.max(r[ctl], Math.min(h - r[ctl], cy[ctl]));
    }

    // ---- The user's layout: groups moved and scaled, the picture placed, kept per screen shape ----
    private int groupOf(int i) {
        if (fcMobile && fcRole[i] != FC_NONE) return -1;   // an FC button belongs to no group: the editor drags it on its own, and no other game's group move touches it
        if (fcHidden[i]) return -1;   // a helper belongs to no group: the editor never moves it
        long b = buttons[i];
        if (kind[i] == STICK) return stick[i] == 0 ? 0 : 3;
        if (kind[i] == DPAD) return 1;
        if (b == LS) return 0;
        if (b == RS) return 3;
        if ((b & (A | B | X | Y)) != 0) return 2;
        if ((b & (ZL | L | MINUS)) != 0) return 4;
        return 5;
    }

    /** Moves and scales each group as the user left it, around the centre of where the automatic layout put it, kept inside the view; gbox gets each group's bounds */
    private void groups(int w, int h, float u) {
        for (int g = 0; g < GROUPS; g++) {
            float sx = 0, sy = 0; int k = 0;
            for (int i = 0; i < n; i++) if (groupOf(i) == g) { sx += cx[i]; sy += cy[i]; k++; }
            if (k == 0) { gbox[g] = null; continue; }
            float mx = sx / k, my = sy / k, sc = gsc[g];
            float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                if (groupOf(i) != g) continue;
                cx[i] = mx + (cx[i] - mx) * sc + gdx[g] * u; cy[i] = my + (cy[i] - my) * sc + gdy[g] * u; r[i] *= sc;
                x0 = Math.min(x0, cx[i] - r[i]); y0 = Math.min(y0, cy[i] - r[i]); x1 = Math.max(x1, cx[i] + r[i]); y1 = Math.max(y1, cy[i] + r[i]);
            }
            float ox = x0 < 0 ? -x0 : x1 > w ? w - x1 : 0, oy = y0 < 0 ? -y0 : y1 > h ? h - y1 : 0;   // off the view: back inside
            if (ox != 0 || oy != 0) for (int i = 0; i < n; i++) if (groupOf(i) == g) { cx[i] += ox; cy[i] += oy; }
            gbox[g] = new RectF(x0 + ox, y0 + oy, x1 + ox, y1 + oy);
        }
    }

    private boolean custom() {
        for (int g = 0; g < GROUPS; g++) if (gdx[g] != 0 || gdy[g] != 0 || gsc[g] != 1) return true;
        for (int k = 0; k < FC_ROLES; k++) if (fdx[k] != 0 || fdy[k] != 0 || Math.abs(fcSize[k] - 1f) > 0.001f) return true;
        if (Math.abs(fcToggleSize - 1f) > 0.001f) return true;   // an FC button dragged from its place
        return placeX != 0.5f || placeY != defY();
    }

    private void load() {
        button = toggleButton(getContext());
        for (int g = 0; g < GROUPS; g++) {
            String[] v = prefs().getString("group" + g + "@" + prof, "0 0 1").split(" ");
            try { gdx[g] = Float.parseFloat(v[0]); gdy[g] = Float.parseFloat(v[1]); gsc[g] = Float.parseFloat(v[2]); }
            catch (RuntimeException e) { gdx[g] = 0; gdy[g] = 0; gsc[g] = 1; }
        }
        String[] v = prefs().getString("picture@" + prof, "0.5 " + defY()).split(" ");
        try { placeX = Float.parseFloat(v[0]); placeY = Float.parseFloat(v[1]); } catch (RuntimeException e) { placeX = 0.5f; placeY = defY(); }
        fcToggleSize = 1f;
        try { fcToggleSize = Math.max(0.65f, Math.min(1.6f, prefs().getFloat("fcToggleSize13@" + prof, 1f))); } catch (RuntimeException e) { fcToggleSize = 1f; }
        for (int k = 0; k < FC_ROLES; k++) fcSize[k] = 1f;
        for (int k = 0; k < FC_ROLES; k++) {   // the FC buttons' drag offsets, one pair a role (FC_LS..FC_X); v13 keys ("fc13_") so v12 offsets for the removed / renumbered roles (DIVE, DRIBBLE, TOGGLE, X) never land on the wrong button
            String[] w = prefs().getString("fc13_" + k + "@" + prof, "0 0").split(" ");
            try { fdx[k] = Float.parseFloat(w[0]); fdy[k] = Float.parseFloat(w[1]); }
            catch (RuntimeException e) { fdx[k] = 0; fdy[k] = 0; }
            try { fcSize[k] = Math.max(0.65f, Math.min(1.6f, prefs().getFloat("fcSize13_" + k + "@" + prof, 1f))); } catch (RuntimeException e) { fcSize[k] = 1f; }
        }
    }

    private void saveLayout() {
        SharedPreferences.Editor e = prefs().edit();
        for (int g = 0; g < GROUPS; g++) e.putString("group" + g + "@" + prof, gdx[g] + " " + gdy[g] + " " + gsc[g]);
        for (int k = 0; k < FC_ROLES; k++) { e.putString("fc13_" + k + "@" + prof, fdx[k] + " " + fdy[k]); e.putFloat("fcSize13_" + k + "@" + prof, fcSize[k]); }
        e.putFloat("fcToggleSize13@" + prof, fcToggleSize);
        e.putString("picture@" + prof, placeX + " " + placeY).commit();   // commit: the game process may end right after (Stop)
    }

    private void relayout() { layout(getWidth(), getHeight()); }

    /** Where the picture sits vertically on this screen: 0 top, 0.5 centred, 1 bottom (the panel's Picture row); never scaled or cropped */
    float picturePosition() { return placeY; }
    void setPicturePosition(float y) {
        if (prof == null) return;   // not laid out yet
        placeY = Math.max(0, Math.min(1, y));
        relayout(); saveLayout();
        Native.note(String.format(java.util.Locale.ROOT, "picture placed at y %.2f of the free space on screen %s", placeY, prof));
    }

    /** Run when the editor opens, before it draws: closes what opened it (the in-game panel sets it to its close) and hides what lies over the controls (Paused) */
    Runnable onEditStart;
    /** Run when the editor closes (Done): shows again what onEditStart hid */
    Runnable onEditEnd;

    boolean editing() { return editing; }

    /** The layout editor: drag a group of controls to move it, pinch it to resize it, drag the picture to move it into the black bars; Done keeps it for this screen shape */
    void startEditLayout() {
        if (editing || prof == null) return;
        if (onEditStart != null) onEditStart.run();
        fcTackleStop();   // the defense tackling stops when the editor opens (an X tap in flight must not stay held while editing)
        editing = true; shown = true; gamepad = false;
        Native.note("on-screen controls: the layout editor is open (screen " + prof + ")");
        apply();
    }

    private void endEditLayout() {
        editing = false; dragG = -1; dragId = -1; pinchId = -1; fcPinchRole = -1; fcDragCtl = -1; fcDragToggle = false;
        saveLayout(); relayout();
        if (onEditEnd != null) onEditEnd.run();
    }

    private void resetLayout() {
        Arrays.fill(gdx, 0); Arrays.fill(gdy, 0); Arrays.fill(gsc, 1); Arrays.fill(fdx, 0); Arrays.fill(fdy, 0); Arrays.fill(fcSize, 1f); fcToggleSize = 1f; placeX = 0.5f; placeY = defY();
        relayout(); saveLayout();
    }

    /** The picture's position on this screen (the in-game panel's Picture rows): Top / Centre / Bottom of the free space */
    void positionRows(Context ctx, LinearLayout box) {
        TextView t = new TextView(ctx);
        t.setText("Position (this screen)");
        android.widget.RadioGroup rg = new android.widget.RadioGroup(ctx);
        rg.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"Top", "Centre", "Bottom"};
        float[] at = {0, 0.5f, 1};
        for (int i = 0; i < 3; i++) {
            android.widget.RadioButton b = new android.widget.RadioButton(ctx);
            b.setText(names[i]); b.setId(4100 + i);   // fixed: the panel is built again on each open and each look change (generateViewId would climb into the other rows' ids)
            rg.addView(b);
            if (Math.abs(placeY - at[i]) < 0.01f) b.setChecked(true);
            float y = at[i];
            b.setOnCheckedChangeListener((v, on) -> { if (on) setPicturePosition(y); });
        }
        box.addView(t); box.addView(rg);
    }

    // ---- The editor's touches ----
    private boolean editTouch(MotionEvent e) {
        int act = e.getActionMasked(), i = e.getActionIndex(), id = e.getPointerId(i);
        float x = e.getX(i), y = e.getY(i);
        switch (act) {
            case MotionEvent.ACTION_DOWN: {
                for (int k = 0; k < tool.length; k++) if (tool[k] != null && tool[k].contains(x, y)) { toolTap(k); return true; }
                if (fcMobile) {   // an FC button drags on its own (it belongs to no group: the group drag below cannot take it)
                    if (fcOn && onFcToggle(x, y)) { fcDragToggle = true; dragId = id; lastX = x; lastY = y; invalidate(); return true; }   // the ATK / DEF toggle drags like the other FC buttons (its offset is fdx/fdy[FC_TOGGLE]); the gameplay flip does not run in the editor
                    int fc = fcHit(x, y);
                    if (fc >= 0 && fcRole[fc] == FC_LR) return true;   // the quick L / R buttons stay fixed: the touch does nothing in the editor
                    if (fc >= 0 && fcRole[fc] != FC_NONE) { fcDragCtl = fc; dragId = id; lastX = x; lastY = y; invalidate(); return true; }
                }
                dragG = -1;
                float pad = 10 * unit();
                for (int g = 0; g < GROUPS; g++)
                    if (gbox[g] != null && x >= gbox[g].left - pad && x <= gbox[g].right + pad && y >= gbox[g].top - pad && y <= gbox[g].bottom + pad) { dragG = g; break; }
                if (dragG < 0 && x >= picX * getWidth() && x <= (picX + picW) * getWidth() && y >= picY * getHeight() && y <= (picY + picH) * getHeight()) dragG = GROUPS;
                dragId = id; lastX = x; lastY = y;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
                if ((fcDragCtl >= 0 || fcDragToggle) && pinchId < 0) {
                    int j = e.findPointerIndex(dragId);
                    if (j >= 0) { fcPinchRole = fcDragCtl >= 0 ? fcRole[fcDragCtl] : FC_TOGGLE; pinchId = id; fcPinchD0 = (float) Math.hypot(x - e.getX(j), y - e.getY(j)); fcPinchS0 = fcDragToggle ? fcToggleSize : fcSize[fcPinchRole]; }
                } else if (dragG >= 0 && dragG < GROUPS && pinchId < 0) {
                    int j = e.findPointerIndex(dragId);
                    if (j < 0) return true;
                    pinchId = id; pinchD0 = (float) Math.hypot(x - e.getX(j), y - e.getY(j)); pinchS0 = gsc[dragG];
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (fcDragToggle) {
                    if (pinchId >= 0) {
                        int q = e.findPointerIndex(pinchId), j = e.findPointerIndex(dragId);
                        if (q >= 0 && j >= 0 && fcPinchD0 > 0) { float dist = (float) Math.hypot(e.getX(j) - e.getX(q), e.getY(j) - e.getY(q)); fcToggleSize = Math.max(0.65f, Math.min(1.6f, fcPinchS0 * dist / fcPinchD0)); relayout(); }
                        return true;
                    }
                    // One finger moves the toggle.
                    int j = e.findPointerIndex(dragId);
                    if (j < 0) return true;
                    float mx = e.getX(j), my = e.getY(j), u = unit();
                    float nx = Math.max(fcTr, Math.min(getWidth() - fcTr, fcTx + (mx - lastX)));
                    float ny = Math.max(fcTr, Math.min(getHeight() - fcTr, fcTy + (my - lastY)));
                    fdx[FC_TOGGLE] += (nx - fcTx) / u; fdy[FC_TOGGLE] += (ny - fcTy) / u;
                    lastX = mx; lastY = my;
                    relayout();
                    return true;
                }
                if (fcDragCtl >= 0) {
                    if (pinchId >= 0 && fcPinchRole >= 0) {
                        int q = e.findPointerIndex(pinchId), j = e.findPointerIndex(dragId);
                        if (q >= 0 && j >= 0 && fcPinchD0 > 0) { float dist = (float) Math.hypot(e.getX(j) - e.getX(q), e.getY(j) - e.getY(q)); fcSize[fcPinchRole] = Math.max(0.65f, Math.min(1.6f, fcPinchS0 * dist / fcPinchD0)); relayout(); }
                        return true;
                    }
                    // A single finger moves the selected control.
                    int j = e.findPointerIndex(dragId);
                    if (j < 0) return true;
                    float mx = e.getX(j), my = e.getY(j), u = unit();
                    int role = fcRole[fcDragCtl], r = (int) this.r[fcDragCtl];
                    float nx = Math.max(r, Math.min(getWidth() - r, cx[fcDragCtl] + (mx - lastX)));
                    float ny = Math.max(r, Math.min(getHeight() - r, cy[fcDragCtl] + (my - lastY)));
                    fdx[role] += (nx - cx[fcDragCtl]) / u; fdy[role] += (ny - cy[fcDragCtl]) / u;
                    lastX = mx; lastY = my;
                    relayout();
                    return true;
                }
                int j = e.findPointerIndex(dragId);
                if (dragG < 0 || j < 0) return true;
                float mx = e.getX(j), my = e.getY(j), u = unit();
                if (pinchId >= 0) {
                    int q = e.findPointerIndex(pinchId);
                    if (q >= 0 && pinchD0 > 0) gsc[dragG] = Math.max(0.5f, Math.min(2f, pinchS0 * (float) Math.hypot(mx - e.getX(q), my - e.getY(q)) / pinchD0));
                } else if (dragG < GROUPS) {
                    gdx[dragG] += (mx - lastX) / u; gdy[dragG] += (my - lastY) / u;
                } else {
                    float fx = getWidth() * (1 - picW), fy = getHeight() * (1 - picH);
                    if (fx > 1) placeX = snap(placeX + (mx - lastX) / fx);
                    if (fy > 1) placeY = snap(placeY + (my - lastY) / fy);
                }
                lastX = mx; lastY = my;
                relayout();
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP:
                if (id == pinchId) { pinchId = -1; fcPinchRole = -1; saveLayout(); }
                else if (id == dragId) { dragG = -1; dragId = -1; pinchId = -1; if (fcDragCtl >= 0) { fcDragCtl = -1; saveLayout(); } if (fcDragToggle) { fcDragToggle = false; saveLayout(); } }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragG == GROUPS) { placeX = snapEnd(placeX); placeY = snapEnd(placeY); relayout(); }
                dragG = -1; dragId = -1; pinchId = -1; fcDragCtl = -1; fcDragToggle = false;
                saveLayout(); invalidate();
                return true;
            default:
                return true;
        }
    }

    // The picture's position: free while dragged (clamped), pulled to the top, the centre and the bottom near them
    private static float snap(float v) { return Math.max(0, Math.min(1, v)); }
    private static float snapEnd(float v) {
        for (float t : new float[] {0, 0.5f, 1}) if (Math.abs(v - t) < 0.06f) return t;
        return v;
    }

    private void toolTap(int k) {
        if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        if (k <= 2) { placeY = k * 0.5f; relayout(); saveLayout(); }
        else if (k == 3) resetLayout();
        else { endEditLayout(); Native.note("on-screen controls: layout kept for screen " + prof + (custom() ? "" : " (the automatic one)")); }
        invalidate();
    }

    // ---- Touches: the show / hide button is the launcher's; every other pointer goes to the host ----
    private void send(int action, int id, float x, float y) { if (input) Native.touch(action, id, x / getWidth(), y / getHeight()); }

    private boolean onToggle(float x, float y) { float dx = x - tx, dy = y - ty, g = tr * 2.4f; return button && visible() && dx * dx + dy * dy <= g * g; }   // 24 units: a 48 dp target

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (editing) return editTouch(e);
        if (fcMobile && fcOn && active()) return fcTouch(e);   // FC 27: the buttons, the toggle and the gestures are the overlay's
        int act = e.getActionMasked();
        switch (act) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int i = e.getActionIndex(), id = e.getPointerId(i);
                if (toggleId < 0 && onToggle(e.getX(i), e.getY(i))) {
                    toggleId = id; toggleLong = false;
                    postDelayed(longPress, 600);
                    if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    return true;
                }
                send(act, id, e.getX(i), e.getY(i));
                break;
            }
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) if (e.getPointerId(i) != toggleId) send(act, e.getPointerId(i), e.getX(i), e.getY(i));
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int i = e.getActionIndex(), id = e.getPointerId(i);
                if (id == toggleId) {
                    toggleId = -1;
                    removeCallbacks(longPress);
                    if (!toggleLong && onToggle(e.getX(i), e.getY(i))) toggle();
                    return true;
                }
                send(act, id, e.getX(i), e.getY(i));
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                toggleId = -1;
                removeCallbacks(longPress);
                send(act, 0, 0, 0);
                break;
            default:
                return true;
        }
        poll();
        return true;
    }

    /** What the controls hold after a touch: a tick for each new press, a redraw of ONLY what changed (dirty rects). The whole view used to
     *  invalidate on every stick move (touch-sample rate, up to ~120 Hz) — with the FC look's gradients that redrew every button constantly
     *  and ran the phone hot. Now a stick move redraws only the stick, a button press only that button; the toggle and the L/R trigger are
     *  invalidated where they change (fcTouch), not here. Stick-move redraws are throttled to 60 Hz on top of that (v13): the game runs
     *  30-40 fps, so redrawing the knob twice as often buys nothing — the state itself is read every poll, only the redraw is throttled, and
     *  the centred (lifted) state always redraws at once, so the knob can never look stuck deflected. */
    private long fcStickInvT;   // when the stick's rect was last invalidated (uptimeMillis)
    private void poll() {
        if (!active()) return;
        float s0 = sticks[0], s1 = sticks[1], s2 = sticks[2], s3 = sticks[3];
        Native.touchControlsState(pressed, sticks);
        boolean stickChanged = s0 != sticks[0] || s1 != sticks[1] || s2 != sticks[2] || s3 != sticks[3], tick = false;
        for (int i = 0; i < n; i++) {
            if (pressed[i] != prev[i]) fcInvalidateCtl(i);   // only this button's rect, not the whole view
            if ((pressed[i] & ~prev[i]) != 0) tick = true;
            prev[i] = pressed[i];
        }
        if (tick && haptics && !(fcMobile && fcOn)) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);   // the standard layout ticks here; FC mode ticks in fcDown (once, on touch-down), so poll() does not double it
        if (stickChanged) {
            boolean centred = sticks[0] == 0 && sticks[1] == 0 && sticks[2] == 0 && sticks[3] == 0;   // lifted: always redraw, so the knob never looks stuck
            long now = SystemClock.uptimeMillis();
            if (centred || now - fcStickInvT >= 16) {   // otherwise at most 60 Hz
                fcStickInvT = now;
                for (int i = 0; i < n; i++) if (kind[i] == STICK) fcInvalidateCtl(i);   // only the stick's rect: the knob moved, the buttons did not
            }
        }
    }

    // ---- FC Mobile touches: the gestures live here, in the overlay ----
    private boolean fcTouch(MotionEvent e) {
        int act = e.getActionMasked();
        switch (act) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int i = e.getActionIndex(), id = e.getPointerId(i);
                float x = e.getX(i), y = e.getY(i);
                if (fcToggleId < 0 && onFcToggle(x, y)) {
                    fcToggleId = id; fcTogX0 = x; fcTogY0 = y; fcTogFlipped = false;   // a left / right swipe past the threshold flips at once (fcToggleSwipe, on MOVE); a tap flips on the lift
                    if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    fcInvalidateToggle();   // the toggle depresses: redraw its rect only (poll no longer invalidates the whole view)
                    return true;
                }
                if (fcQrTrigId < 0 && onFcQrTrig(x, y)) {   // the L / R trigger, like the set toggle above
                    fcQrTrigId = id;
                    if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    fcInvalidateQrTrig();   // the trigger depresses: redraw its rect only
                    return true;
                }
                if (toggleId < 0 && onToggle(x, y)) {   // the show / hide button, as below
                    toggleId = id; toggleLong = false;
                    postDelayed(longPress, 600);
                    if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    return true;
                }
                fcDown(id, x, y);
                break;
            }
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int id = e.getPointerId(i);
                    if (id == fcToggleId) { fcToggleSwipe(e.getX(i), e.getY(i)); continue; }   // a swipe on the toggle flips the set at once
                    if (id == toggleId) continue;   // the show / hide button takes no moves
                    fcMove(id, e.getX(i), e.getY(i));
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int i = e.getActionIndex(), id = e.getPointerId(i);
                if (id == fcToggleId) {
                    fcToggleId = -1;
                    fcInvalidateToggle();   // the toggle lifts (and flips on a tap, via relayout below): redraw its rect
                    if (!fcTogFlipped && onFcToggle(e.getX(i), e.getY(i))) fcFlipSet();   // a tap flips on the lift; a swipe already flipped
                    return true;
                }
                if (id == fcQrTrigId) {
                    fcQrTrigId = -1;
                    fcInvalidateQrTrig();   // the trigger lifts: redraw its rect
                    if (onFcQrTrig(e.getX(i), e.getY(i))) fcQrShow();
                    return true;
                }
                if (id == toggleId) {
                    toggleId = -1;
                    removeCallbacks(longPress);
                    if (!toggleLong && onToggle(e.getX(i), e.getY(i))) toggle();
                    return true;
                }
                fcUp(id, e.getX(i), e.getY(i));
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                fcToggleId = -1; fcQrTrigId = -1; toggleId = -1;
                removeCallbacks(longPress);
                fcResetGestures();
                send(act, 0, 0, 0);
                break;
            default:
                return true;
        }
        poll();
        return true;
    }

    /** A finger down in FC mode: every button's press goes straight to the host at once (no double-tap window any more: PASS and THROUGH both respond instantly) — except TACKLE, which is a real hold now, not a single tap, and SHOOT and THROUGH (attack), whose buttons wait out a 250 ms decision window (v15: the game must never see the button before the swipe's modifier — Y before ZR made every finesse a ground shot, X before L made every lob high/charged) */
    private void fcDown(int id, float x, float y) {
        int ctl = fcHit(x, y);
        if (ctl < 0) {   // the pitch (v16 gestures): watch the touch in a slot instead of passing it to the game at once — it may become a tap (lobbed through), a swipe up (Power Shot) or a swipe down (run forward), and only a touch that is none of those is forwarded to the game. If no slot is free, pass it straight on (a gesture needs a slot to watch it). The stick is a control, so a touch that starts on it never reaches here. v17: while a menu is up (fcMenu) the touch goes straight to the game's touchscreen instead — no gesture watch, no hold-back — so a tap on a menu item reaches it at once.
            if (fcMenu) { send(MotionEvent.ACTION_DOWN, id, x, y); return; }   // a menu is up: straight to the game, untracked — fcMove / fcUp pass its moves and lift straight on too (no slot claims it)
            int s = fcSlot();
            if (s < 0) { send(MotionEvent.ACTION_DOWN, id, x, y); return; }
            fcPid[s] = id; fcCtl[s] = -1; fcX0[s] = x; fcY0[s] = y; fcLX[s] = x; fcLY[s] = y;
            fcSent[s] = false; fcFired[s] = false; fcReleased[s] = false;
            fcPitch[s] = true; fcPitchT0[s] = SystemClock.uptimeMillis(); fcPitchFwd[s] = false;
            return;   // nothing sent yet — the MOVE or the UP decides: a gesture, or forward to the game
        }
        if (fcTracked(ctl)) { send(MotionEvent.ACTION_DOWN, id, x, y); return; }   // one pointer per control: the host ignores the second
        int s = fcSlot();
        if (s < 0) { send(MotionEvent.ACTION_DOWN, id, x, y); return; }   // no free slot: pass it on, untracked
        fcPid[s] = id; fcCtl[s] = ctl; fcX0[s] = x; fcY0[s] = y; fcLX[s] = x; fcLY[s] = y;
        fcSent[s] = false; fcFired[s] = false; fcReleased[s] = false; fcMoveT[s] = 0;   // a fresh finger has never moved (the early commit only fires for a finger still for FC_STILL_MS)
        int role = fcRole[ctl];
        if (role == FC_PLUS) fcMenu = true;   // the pause button: the pause menu opens, so the pitch gestures go off until gameplay is proven again
        else if (role == FC_LS || role == FC_A || role == FC_MID || role == FC_LOW || role == FC_BIG || role == FC_DRIBBLE) fcMenu = false;   // the stick or a gameplay button going down: gameplay proof, the gestures come back (the D-pad, X, quick L / R and toggle do NOT clear it — they are all used in menus too)
        if (fcRole[ctl] == FC_LS) { send(MotionEvent.ACTION_DOWN, id, x, y); fcSent[s] = true; return; }
        if (role != FC_A && fcPowerSlot >= 0) fcPowerStop();   // a button pressed while SHOOT is charging / armed: L+R let go FIRST, so they cannot turn this press into a Power Shot or a lobbed / driven pass (the shot is cancelled — the pass is the intent now)
        // TACKLE (defense, FC_DRIBBLE): a real hold now, not a single tap (v15.1 — the single 90 ms tap did not work for the user, so the button holds X like a normal tackle button: press = X down, lift = X up; hold it to contain and challenge). No early return: it falls through to the normal DOWN below.
        if ((role == FC_A || role == FC_MID) && fcAttack) {   // SHOOT and THROUGH (attack): the button is NOT sent yet — the 250 ms decision window opens (a swipe inside it runs its synthetic sequence with its modifier leading; a lift inside it is a synthetic tap; a hold past it commits the real button, SHOOT starting the power-shot charge). The tick still fires at once, so the press feels instant; only the host's button waits. Defense SLIDE / 2ND DEF (same controls, other set) are NOT deferred — their buttons go out at once, as before.
            fcPend[s] = true; fcPendT0[s] = SystemClock.uptimeMillis();
            postDelayed(fcDecide, FC_DECIDE_MS);
            if (haptics) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            return;
        }
        send(MotionEvent.ACTION_DOWN, id, x, y);   // every other button: the press starts at once, no waiting
        fcSent[s] = true;
        if (haptics) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);   // a light tick on the press, FC Mobile feel: once, on touch-down (poll() does not tick in FC mode, so it never doubles)
        if (role == FC_BIG && !fcAttack) fcTackleStart(s);   // defense RUN: the finger holds R (a fast sprint), no X tap on the press
    }

    private void fcMove(int id, float x, float y) {
        int s = fcFind(id);
        if (s < 0) { send(MotionEvent.ACTION_MOVE, id, x, y); return; }   // a touchscreen finger
        if (fcPitch[s]) { fcPitchMove(s, x, y); return; }   // a pitch touch: the swipe decision lives there, not in the button logic below
        fcLX[s] = x; fcLY[s] = y;
        fcMoveT[s] = SystemClock.uptimeMillis();   // v17: the finger moved now — the early commit only fires for a finger still for FC_STILL_MS, so a swipe in progress (MOVEs every ~8-16 ms) never commits early; without this the field stayed 0 and every press looked still
        int ctl = fcCtl[s];
        if (fcRole[ctl] == FC_LS) { send(MotionEvent.ACTION_MOVE, id, x, y); return; }
        if (fcSent[s] && !fcReleased[s]) send(MotionEvent.ACTION_MOVE, id, x, y);   // a hold's moves go on; a taken-over pointer's do not
        if (fcRole[ctl] == FC_LR || fcRole[ctl] == FC_DRIBBLE || fcRole[ctl] == FC_X) return;   // the quick L / R buttons, DRIBBLE / TACKLE and X are plain holds / taps, no swipe: a slide must not mark the touch fired, or the lift would drop it without an UP and strand the input
        if (fcFired[s] || fcReleased[s]) return;
        float dx = x - fcX0[s], dy = y - fcY0[s];
        float min = FC_SWIPE_MIN_DP * getResources().getDisplayMetrics().density;
        if (dx * dx + dy * dy >= min * min) fcSwipe(s, dx, dy);
    }

    private void fcUp(int id, float x, float y) {
        int s = fcFind(id);
        if (s < 0) { send(MotionEvent.ACTION_UP, id, x, y); return; }   // a touchscreen finger
        if (fcPitch[s]) { fcPitchUp(s, x, y); return; }   // a pitch touch: the tap decision lives there (a lob, or forward to the game)
        if (fcGkOwner == s) fcGkEnd();
        if (s == fcRunOwner) fcRunEnd();   // a Trigger Run is holding L: let go (at least 300 ms from its start)
        if (s == fcTackleSlot) fcTackleStop();   // the defense sprint ends with the touch
        if (s == fcPowerSlot) {
            if (fcPowerArmed) fcPowerFirePending();   // armed: Y goes up FIRST (the shot fires as a Power Shot while L+R are still held), L+R let go shortly after
            else fcPowerStop();   // not armed: L+R let go now, before Y — the lift is a normal shot
        }
        int ctl = fcCtl[s];
        if (fcPend[s]) {   // the lift inside the decision window: a tap — the real button never went out, so the tap is synthetic (DOWN + a quick UP on the button), and the window closes. The shared decide runnable is NOT cancelled: it scans, finds this slot no longer pending, and stops on its own — cancelling it would also cancel another finger's still-open window.
            fcPend[s] = false;
            fcPendTap(ctl);
            fcDrop(s); fcInvalidateCtl(ctl);
            return;
        }
        if (fcReleased[s]) { fcDrop(s); return; }   // the gesture already let go in the host
        if (fcSent[s]) { send(MotionEvent.ACTION_UP, id, x, y); fcDrop(s); if (fcRole[ctl] == FC_LR) fcLrMaybeHide(); return; }
        if (fcFired[s]) { fcDrop(s); fcInvalidateCtl(ctl); return; }   // a swipe already acted for this touch (TACKLE's tap: the host never saw the DOWN, so poll() would not redraw it)
        fcDrop(s);   // a tap that was never sent (SHOOT and THROUGH in attack wait out the decision window: their taps are handled above)
    }

    /** A tap inside the decision window: the real button never went out, so the tap is a synthetic DOWN + quick UP on the button (the standard 90 ms tap hold — the same hold the scripted taps use, so the game reads it as a normal shot on SHOOT, a ground through on THROUGH) */
    private void fcPendTap(int ctl) {
        if (ctl < 0) return;
        fcPlay(new int[][] {
            {0, 0, MotionEvent.ACTION_DOWN, ctl, 0, 0},
            {FC_TAP_HOLD_MS, 0, MotionEvent.ACTION_UP, ctl, 0, 0},
        }, 1);
    }

    // ---- Pitch gestures (v16): an extra layer on top of the buttons, not a mode ----
    // The game accepts direct touchscreen input on the pitch, so a touch where fcHit finds no control can carry a gesture as well as the
    // buttons can. All three run only when the FC buttons are on (fcOn) — fcDown / fcMove / fcUp are only reached from fcTouch, which is
    // only called when fcMobile && fcOn && active(), and when the buttons are off the standard path passes every touch straight to the game.
    //   TAP on a spot: a lobbed through ball (L+X) toward the tap point, the stick aimed from the screen centre toward it.
    //   SWIPE UP (a forward line, toward the top): a Power Shot.
    //   SWIPE DOWN: the player runs forward (L held for the finger-down duration, at least 300 ms).
    // A touch that is none of those (a left/right swipe, a slow drag, a long hold) is forwarded to the game exactly as before. The gestures
    // never touch the buttons: they run on synthetic pointers, the pitch slot's fcCtl is -1 so no button logic claims it, and the stick is a
    // control, so a touch that starts on it is a stick touch, never a gesture. A gesture never cancels a button the other thumb is holding —
    // the Power Shot is fully synthetic (it does not use fcPowerStart / fcPowerSlot), the RUN holds only a synthetic L, and the lob only
    // tilts the stick when the other thumb is not already holding it. There is no mode switch and no either/or: buttons and gestures are
    // active at the same time, in a match.
    /** A move on a pitch touch: the swipe decision. Past the 40 dp threshold up or down it is a gesture (Power Shot / run); past it left or right it is not one, so the buffered DOWN and this MOVE go to the game and the rest of the touch follows. Under the threshold nothing is decided yet. */
    private void fcPitchMove(int s, float x, float y) {
        fcLX[s] = x; fcLY[s] = y;
        if (fcPitchFwd[s]) { send(MotionEvent.ACTION_MOVE, fcPid[s], x, y); return; }   // already forwarded: the game gets every move
        if (fcFired[s]) return;   // a gesture already fired for this touch (a RUN's L is held until the lift)
        float dx = x - fcX0[s], dy = y - fcY0[s];
        float min = FC_SWIPE_MIN_DP * getResources().getDisplayMetrics().density;
        if (dx * dx + dy * dy < min * min) return;   // not a swipe yet
        boolean vertical = Math.abs(dy) >= Math.abs(dx);
        if (vertical && dy < 0 && fcAttack) fcPitchPower(s);   // swipe up in attack: a Power Shot (attack only — in defense A is SLIDE, so a swipe up there is not a gesture and the game sees it)
        else if (vertical && dy > 0) fcPitchRun(s);   // swipe down: run forward
        else {   // a left/right swipe is not a gesture: forward the buffered DOWN and this MOVE to the game, and the rest of the touch too
            fcPitchFwd[s] = true;
            send(MotionEvent.ACTION_DOWN, fcPid[s], fcX0[s], fcY0[s]);
            send(MotionEvent.ACTION_MOVE, fcPid[s], x, y);
        }
    }

    /** The lift on a pitch touch: the tap decision. A RUN holding L lets go first (at least 300 ms from its start). A forwarded touch sends its UP to the game; a fired gesture needs nothing more; a quick still tap is the lob; anything else (a slow hold, a drag that never crossed the threshold) goes to the game as a DOWN + UP, as before. */
    private void fcPitchUp(int s, float x, float y) {
        if (s == fcPitchRunOwner) fcPitchRunEnd();   // a RUN is holding L: let go (at least 300 ms from its start)
        if (fcPitchFwd[s]) { send(MotionEvent.ACTION_UP, fcPid[s], x, y); fcPitchDrop(s); return; }   // forwarded: the game gets the UP too
        if (fcFired[s]) { fcPitchDrop(s); return; }   // a gesture already fired (Power Shot / RUN): nothing more to send
        long dt = SystemClock.uptimeMillis() - fcPitchT0[s];
        float dx = x - fcX0[s], dy = y - fcY0[s];
        float min = FC_SWIPE_MIN_DP * getResources().getDisplayMetrics().density;
        if (dt < FC_PITCH_TAP_MS && dx * dx + dy * dy < min * min) {
            fcPitchLob(s, x, y);   // a quick tap: lobbed through toward the tap point (the game never sees this tap — it would select a player)
        } else {   // a slow hold or a drag that never crossed the threshold: the game gets the DOWN and the UP (a tap / long press, as before)
            send(MotionEvent.ACTION_DOWN, fcPid[s], fcX0[s], fcY0[s]);
            send(MotionEvent.ACTION_UP, fcPid[s], x, y);
        }
        fcPitchDrop(s);
    }

    /** A pitch slot is done: clear its gesture flags and drop the slot (fcDrop also clears the shared sent / fired / released flags). */
    private void fcPitchDrop(int s) {
        fcPitch[s] = false; fcPitchFwd[s] = false;
        fcDrop(s);
    }

    /** A quick tap on the pitch: a lobbed through ball toward the tap point. The left stick aims from the screen centre toward the tap (approximate — the game reads the stick's tilt direction, so the pass goes roughly toward the tapped teammate), then L+X go down together and lift as a quick tap — never a held X, or the lob charges high (the v15 lesson: an X held before L made every lob high). The game never sees this tap (it would select a player). If the stick is already held by the other thumb, its direction stands and only L+X fire. */
    private void fcPitchLob(int s, float x, float y) {
        if (fcL < 0 || fcX < 0) return;
        if (fcLs >= 0 && !fcLsHeld()) {
            float dx = x - getWidth() / 2f, dy = y - getHeight() / 2f;
            float m = (float) Math.hypot(dx, dy);
            if (m < 1f) { fcCombo(s, fcL, fcX); return; }   // a tap dead on the screen centre has no direction: just the lob, no stick aim
            int ox = Math.round(dx / m * r[fcLs] * 0.8f), oy = Math.round(dy / m * r[fcLs] * 0.8f);
            fcPlay(new int[][] {
                {0, 0, MotionEvent.ACTION_DOWN, fcLs, ox, oy},
                {0, 1, MotionEvent.ACTION_DOWN, fcL, 0, 0},
                {0, 2, MotionEvent.ACTION_DOWN, fcX, 0, 0},
                {FC_SEQ_HOLD_MS, 2, MotionEvent.ACTION_UP, fcX, 0, 0},
                {0, 1, MotionEvent.ACTION_UP, fcL, 0, 0},
                {0, 0, MotionEvent.ACTION_UP, fcLs, 0, 0},
            }, 3);
        } else {
            fcCombo(s, fcL, fcX);   // the stick is held already: its direction stands, just the lob
        }
    }

    /** A swipe up on the pitch: a Power Shot. Fully synthetic — the pitch finger holds no button, so the sequence mirrors the SHOOT long-press (fcPowerStart / fcPowerArm) without using it: Y goes down and charges, L+R join it at 800 ms (FC_POWER_MS, the ring's arm time), Y lifts to fire while L+R are still held, and L+R let go 80 ms later (FC_POWER_RELEASE_MS). The game never sees the swipe. It does not touch fcPowerSlot, so a SHOOT charge the other thumb is holding is unaffected. (In defense fcShoot is the SLIDE control — a slide, not a shot — because fcShoot is the top button in either set.) */
    private void fcPitchPower(int s) {
        if (fcShoot < 0 || fcL < 0 || fcR < 0) return;
        fcFired[s] = true;
        fcPlay(new int[][] {
            {0, 0, MotionEvent.ACTION_DOWN, fcShoot, 0, 0},
            {FC_POWER_MS, 1, MotionEvent.ACTION_DOWN, fcL, 0, 0},
            {0, 2, MotionEvent.ACTION_DOWN, fcR, 0, 0},
            {FC_POWER_RELEASE_MS, 0, MotionEvent.ACTION_UP, fcShoot, 0, 0},
            {FC_POWER_RELEASE_MS, 1, MotionEvent.ACTION_UP, fcL, 0, 0},
            {0, 2, MotionEvent.ACTION_UP, fcR, 0, 0},
        }, 3);
    }

    /** A swipe down on the pitch: the player runs forward. L alone is held (the RUN trigger, same as THROUGH down) for the finger-down duration, at least 300 ms — the lift ends it (fcPitchUp), or the cap does. */
    private void fcPitchRun(int s) {
        if (fcL < 0 || fcPitchRunSyn >= 0) return;   // no L helper, or a RUN is already going (one at a time)
        int slot = fcSynAlloc(1);
        if (slot < 0) return;   // no synthetic pointer free: no run this time
        fcPitchRunSyn = slot; fcPitchRunOwner = s; fcPitchRunT0 = SystemClock.uptimeMillis(); fcPitchRunEnding = false;
        fcFired[s] = true;
        fcSendSyn(MotionEvent.ACTION_DOWN, 100 + slot, fcL, 0, 0);
        postDelayed(fcPitchRunCap, FC_PITCH_RUN_CAP_MS);
        poll();
    }

    /** The lift ends the pitch RUN: L lets go once the 300 ms minimum hold is up (a delayed release if the finger lifted sooner — one only). */
    private void fcPitchRunEnd() {
        if (fcPitchRunSyn < 0) return;
        long el = SystemClock.uptimeMillis() - fcPitchRunT0;
        if (el >= FC_RUN_MIN_MS || fcPitchRunEnding) { fcPitchRunEndNow(); return; }
        fcPitchRunEnding = true;   // the minimum hold is not up yet: release when it is (one delayed end only)
        postDelayed(fcPitchRunMinUp, FC_RUN_MIN_MS - el);
    }

    /** The pitch RUN ends at once: the cap, the delayed minimum release and the held L all go now. A reset calls this too (a hard stop). */
    private void fcPitchRunEndNow() {
        removeCallbacks(fcPitchRunCap); removeCallbacks(fcPitchRunMinUp);
        if (fcPitchRunSyn < 0) return;
        fcSendSyn(MotionEvent.ACTION_UP, 100 + fcPitchRunSyn, fcL, 0, 0);
        fcSynFree(fcPitchRunSyn, 1); fcPitchRunSyn = -1; fcPitchRunOwner = -1; fcPitchRunEnding = false;
        poll();
    }

    // ---- Trigger Run (THROUGH swipe-down, v17): a LONG PRESS on THROUGH down, not a tap ----
    // The user corrected this explicitly: Trigger Run is a long press. The overlay's THROUGH swipe-down holds L (the "player run" button in
    // his custom settings) for the full finger-down duration, so the teammate keeps running while the finger stays down. The machinery mirrors
    // the pitch RUN (fcPitchRun*): one synthetic pointer holds L, a 300 ms minimum hold, a 10 s cap, and the lift ends it. The difference is
    // the owner is a button slot, not a pitch slot — so the release is wired into fcUp (fcRunEnd) instead of fcPitchUp, and the start releases
    // the real finger first (after the decision window committed X, the finger's X must let go: the run is L alone, no through ball fires first).
    /** Start the Trigger Run: the real finger lets go (a no-op inside the decision window — nothing was ever sent), then a synthetic pointer holds L for the finger-down duration. One run at a time. */
    private void fcRunStart(int s) {
        if (fcL < 0 || fcRunSyn >= 0) return;   // no L helper, or a run is already going (one at a time)
        fcRelease(s);   // the real finger's X lets go if it was already sent (a late swipe, after the decision committed); inside the window nothing was sent, so this is a no-op
        int slot = fcSynAlloc(1);
        if (slot < 0) return;   // no synthetic pointer free: no run this time
        fcRunSyn = slot; fcRunOwner = s; fcRunT0 = SystemClock.uptimeMillis(); fcRunEnding = false;
        fcSendSyn(MotionEvent.ACTION_DOWN, 100 + slot, fcL, 0, 0);
        postDelayed(fcRunCap, FC_PITCH_RUN_CAP_MS);
        poll();
    }

    /** The lift ends the Trigger Run: L lets go once the 300 ms minimum hold is up (a delayed release if the finger lifted sooner — one only). */
    private void fcRunEnd() {
        if (fcRunSyn < 0) return;
        long el = SystemClock.uptimeMillis() - fcRunT0;
        if (el >= FC_RUN_MIN_MS || fcRunEnding) { fcRunEndNow(); return; }
        fcRunEnding = true;   // the minimum hold is not up yet: release when it is (one delayed end only)
        postDelayed(fcRunMinUp, FC_RUN_MIN_MS - el);
    }

    /** The Trigger Run ends at once: the cap, the delayed minimum release and the held L all go now. A reset calls this too (a hard stop). */
    private void fcRunEndNow() {
        removeCallbacks(fcRunCap); removeCallbacks(fcRunMinUp);
        if (fcRunSyn < 0) return;
        fcSendSyn(MotionEvent.ACTION_UP, 100 + fcRunSyn, fcL, 0, 0);
        fcSynFree(fcRunSyn, 1); fcRunSyn = -1; fcRunOwner = -1; fcRunEnding = false;
        poll();
    }

    /** A swipe past the threshold on a button: the direction picks the scripted action. The swipe fires once per touch — except THROUGH left / right, which is no action and leaves the decision window open (below). */
    private void fcSwipe(int s, float dx, float dy) {
        int ctl = fcCtl[s], role = fcRole[ctl];
        boolean vertical = Math.abs(dy) >= Math.abs(dx);
        boolean up = vertical && dy < 0, down = vertical && dy > 0;
        boolean right = !vertical && dx > 0, left = !vertical && dx < 0;
        if (role == FC_MID && fcAttack && (left || right)) return;   // THROUGH left / right: no action — the run moved to the down swipe. The window stays open on purpose (the pending flag is NOT cleared, the touch is NOT marked fired): a lift is still a synthetic ground-through tap, a hold past the window still commits the real X, and a later move can still resolve up or down. Returning before fcFired is set is what keeps all three true.
        if (fcPend[s]) fcPend[s] = false;   // an action swipe inside the decision window: the deferred button is never sent — the swipe's own synthetic sequence sends it (finesse: ZR leads Y by 120 ms; lob: L leads X; run: L alone)
        if (s == fcPowerSlot) fcPowerStop();   // a swipe takes the touch over (fake shot / finesse / chip): the power shot is off, so its modifiers must not stay held
        if (s == fcTackleSlot) fcTackleStop();   // a swipe takes the touch over: the defense sprint stops (the swipe-left tackle is a single X tap)
        fcFired[s] = true;
        if (role == FC_A && fcAttack) {
            if (left || right) fcFakeShot(s, ctl, dx, dy);   // a fake shot in that direction: Y then B quickly, the stick toward the swipe
            else if (down) fcFinesse(s, ctl);            // finesse: ZR leads Y by 120 ms, the shot holds 280 ms so it lifts and curls
            else fcCombo(s, fcL, ctl);                   // chip: L+Y
        } else if (role == FC_LOW && fcAttack) {
            if (up) fcTapCtl(s, fcX);                    // cross: X
            else if (right) fcCombo(s, fcR, ctl);        // driven ground pass: R+B
            else if (down) fcDoublePress(s, ctl);        // lofted ground pass: B twice, scripted (not a user double-tap) — VERIFY by testing
            else fcCombo(s, fcL, ctl);                   // pass and go: L+B
        } else if (role == FC_MID && fcAttack) {
            if (up) fcCombo(s, fcL, ctl);                // THROUGH up: lobbed through (L+X) — X was never held before the swipe (the press is deferred), so no charged lob can leak in first; L and X go down together
            else if (down) fcRunStart(s);   // THROUGH down: Trigger Run — a LONG PRESS on THROUGH down (v17: the user corrected this — it is not a tap). L alone, held for the full finger-down duration (min 300 ms), released on the finger's lift (fcUp / fcRunEnd) or the 10 s cap. The press is deferred, so no X was ever sent before L: the run is L alone, no through ball fires first; after the window committed X, the real finger's X lets go first (fcRunStart releases the slot).
            // left/right: no action — handled at the top of fcSwipe (the window stays open, the lift taps)
        } else if (role == FC_MID) {
            if (up) fcCombo(s, fcL, fcX);                // 2ND DEF up: lobbed through (L+X)
            else if (down) fcGkRush(s);                 // 2ND DEF down: the keeper comes out
        } else if (role == FC_LOW) {
            if (up) fcTapCtl(s, fcB);                    // SWITCH up: a pass (B) — the user asked that SWITCH pass when his player has the ball (in defense B is a tackle, in possession the game reads it as a pass)
            else fcFlick(s, dx, dy);                     // SWITCH: the right stick flicks that way
        } else if (role == FC_BIG && fcAttack) {
            fcSkill(s, dx, dy);                         // SPRINT: a skill move in the swipe's direction (R stays held by the finger)
        } else if (role == FC_BIG) {
            if (left || right) fcTapCtl(s, fcX);         // RUN: a standing tackle — an X tap (v15.1: left OR right — the user swipes right and it did nothing, so either horizontal swipe tackles)
        } else if (role == FC_A) {
            if (up) fcTapCtl(s, fcX);                    // SLIDE up: a deliberate lobbed clearance (X) — hoofed far upfield
            else fcFlick(s, dx, dy);                     // SLIDE sideways / down: DIVE — the right stick flicks that way (a dive, for penalties); a tap with no swipe stays central
        }
        // SLIDE (defense): a tap completes on the finger's lift (slide tackle); a swipe up clears (X), a swipe sideways dives (the right stick flicks that way, for penalties)
    }

    /** A fake shot: Y then B quickly, the left stick toward the swipe (only when the stick is free: a thumb already on it keeps its own direction). The Y is synthetic now (the SHOOT press is deferred, so no real Y was ever sent): Y down, Y up after the standard tap hold, then B down and up — the same order as before, when the real finger's Y was the first half. Y and B run on their own synthetic pointers, so neither reuses the other's id. */
    private void fcFakeShot(int s, int ctl, float dx, float dy) {
        fcRelease(s);   // the real Y lets go if it was already sent (a late swipe, after the decision committed); inside the window nothing was sent, so this is a no-op
        if (fcLs >= 0 && !fcLsHeld()) {
            float m = (float) Math.hypot(dx, dy);
            int ox = Math.round(dx / m * r[fcLs] * 0.8f), oy = Math.round(dy / m * r[fcLs] * 0.8f);
            fcPlay(new int[][] {
                {0, 0, MotionEvent.ACTION_DOWN, fcLs, ox, oy},
                {0, 1, MotionEvent.ACTION_DOWN, ctl, 0, 0},
                {FC_TAP_HOLD_MS, 1, MotionEvent.ACTION_UP, ctl, 0, 0},
                {0, 2, MotionEvent.ACTION_DOWN, fcB, 0, 0},
                {FC_TAP_HOLD_MS, 2, MotionEvent.ACTION_UP, fcB, 0, 0},
                {0, 0, MotionEvent.ACTION_UP, fcLs, 0, 0},
            }, 3);
        } else {
            fcPlay(new int[][] {
                {0, 0, MotionEvent.ACTION_DOWN, ctl, 0, 0},
                {FC_TAP_HOLD_MS, 0, MotionEvent.ACTION_UP, ctl, 0, 0},
                {0, 1, MotionEvent.ACTION_DOWN, fcB, 0, 0},
                {FC_TAP_HOLD_MS, 1, MotionEvent.ACTION_UP, fcB, 0, 0},
            }, 2);
        }
    }

    /** Power Shot on SHOOT: the press was committed at the decision (250 ms in — Y is held, the normal shot is charging). L+R are held ONLY from 800 ms, when the ring fills
     *  and the shot arms — NOT from the press: holding them from the press made the game see L+R+Y at once, so every tap became a Power Shot and
     *  the normal shot was gone. A quick tap never holds L+R (a normal shot); a hold past the ring arms it (L+R held from 800 ms) and the lift
     *  fires it. On an armed lift, Y goes up FIRST while L+R are still held, then L+R let go 80 ms later (the game reads L+R+Y = Power Shot).
     *  On an unarmed lift (before 800 ms), it is a normal shot. There is no cancel after arming: the ring is the warning. The ring is timed from the original touch-down (fcPowerT0 is set by the caller), so the arm is at 800 ms from the press, not from the decision. */
    private void fcPowerStart(int s) {
        fcPowerSlot = s; fcPowerT0 = SystemClock.uptimeMillis(); fcPowerArmed = false; fcPowerSyn = -1;
        // L+R are NOT held yet: they are held only when the ring fills (fcPowerArm, 800 ms). Holding them from the press broke the normal shot —
        // the game saw L+R+Y at once and every tap became a Power Shot.
        postDelayed(fcPowerTick, 50);
    }
    private void fcPowerArm() {
        if (fcPowerSlot < 0 || fcPowerArmed) return;
        if (fcPowerSyn < 0) {
            // Hold L+R now, at 800 ms (the ring filled): the game must see L+R+Y from here for the Power Shot to register.
            if (fcL < 0 || fcR < 0) return;
            int base = fcSynAlloc(2);
            if (base < 0) return;   // still no synthetic pointer free: stay a normal shot (the tick retries shortly)
            fcPowerSyn = base;
            fcSendSyn(MotionEvent.ACTION_DOWN, 100 + base, fcL, 0, 0);
            fcSendSyn(MotionEvent.ACTION_DOWN, 100 + base + 1, fcR, 0, 0);
            poll();
        }
        // L+R are held now: the ring filling marks the shot as armed (the button glows).
        fcPowerArmed = true;
        fcInvalidateCtl(fcShoot);   // the button glows — only SHOOT's rect (heat)
    }
    /** Ends the power-shot state: the timer stops, L+R let go now, the slot clears. The real pointer's own UP is the caller's job.
     *  Used by a swipe and by a reset (the power shot is cancelled there, so L+R go at once). The armed lift does NOT use this — it uses fcPowerFirePending, which lets Y go up first. */
    private void fcPowerStop() {
        removeCallbacks(fcPowerTick);
        if (fcPowerSyn >= 0) {
            fcSendSyn(MotionEvent.ACTION_UP, 100 + fcPowerSyn, fcL, 0, 0);
            fcSendSyn(MotionEvent.ACTION_UP, 100 + fcPowerSyn + 1, fcR, 0, 0);
            fcSynFree(fcPowerSyn, 2);
        }
        fcPowerSyn = -1; fcPowerSlot = -1; fcPowerArmed = false;
        fcInvalidateCtl(fcShoot);   // the ring / glow goes away — only SHOOT's rect (heat)
    }
    /** The lift when the power shot is armed: Y is about to go up (the caller sends the real UP right after this returns), so L+R stay held for the shot and let go shortly after, once the game has sampled the Power Shot. The power slot clears now (the touch is ending); the delayed release frees the synthetic block. */
    private void fcPowerFirePending() {
        removeCallbacks(fcPowerTick);
        if (fcPowerSyn >= 0) {
            fcPowerRelSyn = fcPowerSyn;
            postDelayed(fcPowerRelease, FC_POWER_RELEASE_MS);
        }
        fcPowerSyn = -1; fcPowerSlot = -1; fcPowerArmed = false;
        fcInvalidateCtl(fcShoot);   // the ring / glow goes away — only SHOOT's rect (heat)
    }
    /** Defense SPRINT & TACKLE pressed: the finger holds R (a fast sprint — the button's mask is R only). NO X tap on the press any more:
     *  even one standing-tackle lunge on the press broke the sprint stride, so the defender only tracked the carrier instead of running fast
     *  to the ball. Tackle with a swipe left or right (a single X tap, fcSwipe) or with TACKLE (X). */
    private void fcTackleStart(int s) {
        fcTackleSlot = s;   // the hold is a pure R sprint; nothing else to start
    }
    /** Ends the defense sprint: the slot clears. The finger's own lift (R) is the caller's job. */
    private void fcTackleStop() {
        fcTackleSlot = -1;
    }


    /** A modifier held with a button (chip L+Y, driven pass R+B, through lob L+X): the real pointer lets go, the modifier goes down, the button taps, the modifier lets go. The modifier and the button go down together (fcStep sends consecutive zero-delay steps in one frame, then polls once) — the game never sees a lone L, so the lobbed through cannot trigger a forward run. */
    private void fcCombo(int s, int mod, int btn) {
        if (mod < 0 || btn < 0) return;
        fcRelease(s);
        fcPlay(new int[][] {
            {0, 0, MotionEvent.ACTION_DOWN, mod, 0, 0},
            {0, 1, MotionEvent.ACTION_DOWN, btn, 0, 0},
            {FC_SEQ_HOLD_MS, 1, MotionEvent.ACTION_UP, btn, 0, 0},
            {0, 0, MotionEvent.ACTION_UP, mod, 0, 0},
        }, 2);
    }

    /** Finesse shot (SHOOT swiped down, v17): ZR leads Y by 120 ms so the game registers the modifier before the shot, and the shot holds 280 ms so it has the power to lift and curl — the generic 120 ms hold is a weak low shot that stays on the ground. ZR is the finesse modifier in the user's custom settings (R was the modifier under Classic; R now sprints). The lead works now because the SHOOT press is deferred: no real Y was ever sent before ZR, so ZR genuinely goes down first (before the fix, the finger's Y was already held from touch-down and the game read a ground shot). SHOOT swipe-down only; there is no separate FINESSE button. */
    private void fcFinesse(int s, int btn) {
        if (fcZr < 0 || btn < 0) return;
        fcRelease(s);
        fcPlay(new int[][] {
            {0, 0, MotionEvent.ACTION_DOWN, fcZr, 0, 0},          // ZR first: the finesse modifier leads
            {FC_FINESSE_LEAD_MS, 1, MotionEvent.ACTION_DOWN, btn, 0, 0},   // 120 ms later, Y
            {FC_FINESSE_HOLD_MS, 1, MotionEvent.ACTION_UP, btn, 0, 0},     // 280 ms hold: the power to lift and curl
            {0, 0, MotionEvent.ACTION_UP, fcZr, 0, 0},
        }, 2);
    }

    /** A lone helper tap (cross X, the standing tackle B): the real pointer lets go, the helper taps */
    private void fcTapCtl(int s, int helper) {
        if (helper < 0) return;
        fcRelease(s);
        fcPlay(new int[][] {
            {0, 0, MotionEvent.ACTION_DOWN, helper, 0, 0},
            {FC_TAP_HOLD_MS, 0, MotionEvent.ACTION_UP, helper, 0, 0},
        }, 1);
    }

    /** A button pressed twice in a row (lofted ground pass B+B): the real pointer lets go, then the button taps twice with a short gap so the game sees two presses, not one long hold. This is the fork pressing twice — not a user double-tap, so there is no delay. VERIFY by testing. */
    private void fcDoublePress(int s, int btn) {
        if (btn < 0) return;
        fcRelease(s);
        fcPlay(new int[][] {
            {0, 0, MotionEvent.ACTION_DOWN, btn, 0, 0},
            {FC_TAP_HOLD_MS, 0, MotionEvent.ACTION_UP, btn, 0, 0},
            {50, 0, MotionEvent.ACTION_DOWN, btn, 0, 0},
            {FC_TAP_HOLD_MS, 0, MotionEvent.ACTION_UP, btn, 0, 0},
        }, 1);
    }

    /** Two modifiers held with a button (driven through L+R+X): the real pointer lets go, both modifiers go down, the button taps, both modifiers let go. All three go down together (same frame), so no lone L is sampled either. VERIFY by testing (three buttons at once). Currently uncalled — the driven through has no gesture since THROUGH left / right became no-action; the helper stays correct (L+R+X) for when one is wired back in. */
    private void fcCombo2(int s, int mod1, int mod2, int btn) {
        if (mod1 < 0 || mod2 < 0 || btn < 0) return;
        fcRelease(s);
        fcPlay(new int[][] {
            {0, 0, MotionEvent.ACTION_DOWN, mod1, 0, 0},
            {0, 1, MotionEvent.ACTION_DOWN, mod2, 0, 0},
            {0, 2, MotionEvent.ACTION_DOWN, btn, 0, 0},
            {FC_SEQ_HOLD_MS, 2, MotionEvent.ACTION_UP, btn, 0, 0},
            {0, 1, MotionEvent.ACTION_UP, mod2, 0, 0},
            {0, 0, MotionEvent.ACTION_UP, mod1, 0, 0},
        }, 3);
    }

    /** SWITCH swiped: the right stick flicks that way (the real pointer lets go of L first, so the flick alone switches) */
    private void fcFlick(int s, float dx, float dy) {
        if (fcRs < 0) return;
        fcRelease(s);
        float m = (float) Math.hypot(dx, dy);
        int ox = Math.round(dx / m * r[fcRs] * 0.8f), oy = Math.round(dy / m * r[fcRs] * 0.8f);
        fcPlay(new int[][] {
            {0, 0, MotionEvent.ACTION_DOWN, fcRs, 0, 0},
            {FC_FLICK_MS / 3, 0, MotionEvent.ACTION_MOVE, fcRs, ox, oy},
            {FC_FLICK_MS * 2 / 3, 0, MotionEvent.ACTION_UP, fcRs, 0, 0},
        }, 1);
    }

    /** SPRINT swiped: a FIXED skill move per direction (v17 — the user chose one skill per swipe, not a random flick and not a wheel):
     *  Up = Lane Change, Down = Heel to Heel, Left = Elastico, Right = Step Over. Each sends the standard FC right-stick input for that
     *  skill (the same fcPlay mechanism the old directional flick used — R held by the finger on SPRINT and by the scripted helper, so a lift
     *  mid-sequence still fires it, and the host ORs the two, so the helper letting go cannot cut the sprint). The sequences, right stick only
     *  (the stick's directions are the player's, forward = up on the screen):
     *    Lane Change (up): HOLD L + HOLD the right stick LEFT (the FC input is L1 + RS held left/right — the up swipe carries no lateral
     *      direction, so this is Lane Change LEFT; say if the right side is wanted instead). R stays held too (sprint + lane change is the
     *      normal way to do it). The stick holds left for FC_SKILL_HOLD_MS — a hold, not a flick.
     *    Heel to Heel (down): flick the right stick UP, then DOWN (no modifier — the sprint finger's R does not change it).
     *    Elastico (left): ROLL the right stick from RIGHT to LEFT along the bottom (right → down → left, a 180° roll).
     *    Step Over (right): ROLL the right stick from the TOP to the RIGHT (up → right, a quarter-circle).
     *  Skills are star-gated (Elastico 4★, Heel to Heel 3★, Lane Change 3★, Step Over 2★): if the player lacks the stars the skill fails
     *  (a basic move or nothing) — the overlay cannot know the player's stars, so there is no fallback and no substitution. */
    private void fcSkill(int s, float dx, float dy) {
        if (fcR < 0 || fcRs < 0) return;
        float m = (float) Math.hypot(dx, dy);
        if (m <= 0) return;
        boolean vertical = Math.abs(dy) >= Math.abs(dx);
        boolean up = vertical && dy < 0, down = vertical && dy > 0;
        boolean right = !vertical && dx > 0, left = !vertical && dx < 0;
        int r8 = (int) Math.round(r[fcRs] * 0.8f);   // the stick's reach, like the old single flick
        int step = FC_FLICK_MS / 3;   // the gap between the stick's stops (~30 ms)
        if (up) {   // Lane Change Left: hold L + hold the right stick left (the stick holds left for FC_SKILL_HOLD_MS, then lifts)
            if (fcL < 0) return;
            fcPlay(new int[][] {
                {0, 0, MotionEvent.ACTION_DOWN, fcR, 0, 0},
                {0, 1, MotionEvent.ACTION_DOWN, fcL, 0, 0},
                {0, 2, MotionEvent.ACTION_DOWN, fcRs, 0, 0},
                {step, 2, MotionEvent.ACTION_MOVE, fcRs, -r8, 0},
                {FC_SKILL_HOLD_MS, 2, MotionEvent.ACTION_UP, fcRs, 0, 0},
                {0, 1, MotionEvent.ACTION_UP, fcL, 0, 0},
                {0, 0, MotionEvent.ACTION_UP, fcR, 0, 0},
            }, 3);
        } else if (down) {   // Heel to Heel Flick: flick the right stick up, then down
            fcPlay(new int[][] {
                {0, 0, MotionEvent.ACTION_DOWN, fcR, 0, 0},
                {0, 1, MotionEvent.ACTION_DOWN, fcRs, 0, 0},
                {step, 1, MotionEvent.ACTION_MOVE, fcRs, 0, -r8},
                {step, 1, MotionEvent.ACTION_MOVE, fcRs, 0, r8},
                {step, 1, MotionEvent.ACTION_UP, fcRs, 0, 0},
                {0, 0, MotionEvent.ACTION_UP, fcR, 0, 0},
            }, 2);
        } else if (left) {   // Elastico: roll the right stick from right to left along the bottom (right → down → left)
            fcPlay(new int[][] {
                {0, 0, MotionEvent.ACTION_DOWN, fcR, 0, 0},
                {0, 1, MotionEvent.ACTION_DOWN, fcRs, r8, 0},
                {step, 1, MotionEvent.ACTION_MOVE, fcRs, 0, r8},
                {step, 1, MotionEvent.ACTION_MOVE, fcRs, -r8, 0},
                {step, 1, MotionEvent.ACTION_UP, fcRs, 0, 0},
                {0, 0, MotionEvent.ACTION_UP, fcR, 0, 0},
            }, 2);
        } else {   // Step Over Right: roll the right stick from the top to the right (up → right)
            fcPlay(new int[][] {
                {0, 0, MotionEvent.ACTION_DOWN, fcR, 0, 0},
                {0, 1, MotionEvent.ACTION_DOWN, fcRs, 0, -r8},
                {step, 1, MotionEvent.ACTION_MOVE, fcRs, r8, 0},
                {step, 1, MotionEvent.ACTION_UP, fcRs, 0, 0},
                {0, 0, MotionEvent.ACTION_UP, fcR, 0, 0},
            }, 2);
        }
    }

    /** 2ND DEF swiped down: the keeper comes out — Y held as a SUSTAINED hold for the full finger-down duration, at least 600 ms even
     *  on a quick swipe-down lift (a flick alone is too short for the keeper to visibly come out, which is why the v12 rush never seemed to
     *  work). The hold is re-asserted with a synthetic MOVE every 250 ms, so the host never drops an idle synthetic hold. The cap (2 s) still
     *  ends it. The finger's own B hold on 2ND DEF stays down throughout (teammate press + keeper out together). */
    private void fcGkRush(int s) {
        if (fcY < 0 || fcGkSyn >= 0) return;
        int slot = fcSynAlloc(1);
        if (slot < 0) return;
        fcGkSyn = slot; fcGkOwner = s; fcGkT0 = SystemClock.uptimeMillis(); fcGkEnding = false;
        fcSendSyn(MotionEvent.ACTION_DOWN, 100 + slot, fcY, 0, 0);
        postDelayed(fcGkCap, FC_GK_MAX_MS);
        postDelayed(fcGkTick, FC_GK_TICK_MS);   // re-assert the held Y while the rush lasts
        poll();
    }
    /** The finger lifted (or the 2 s cap fired, via fcGkEndNow): Y lets go, but not before the 600 ms minimum hold — a quick swipe-down
     *  still holds Y long enough for the keeper to visibly come out. A no-op when no rush is in flight. */
    private void fcGkEnd() {
        if (fcGkSyn < 0) return;
        long el = SystemClock.uptimeMillis() - fcGkT0;
        if (el >= FC_GK_MIN_MS || fcGkEnding) { fcGkEndNow(); return; }
        fcGkEnding = true;   // the minimum hold is not up yet: release when it is (one delayed end only)
        postDelayed(fcGkMinUp, FC_GK_MIN_MS - el);
    }
    /** Y goes up now, at once (the minimum hold already passed, or a reset takes priority): the tick and the cap stop, the slot clears. */
    private void fcGkEndNow() {
        removeCallbacks(fcGkCap); removeCallbacks(fcGkTick); removeCallbacks(fcGkMinUp);
        if (fcGkSyn < 0) return;
        fcSendSyn(MotionEvent.ACTION_UP, 100 + fcGkSyn, fcY, 0, 0);
        fcSynFree(fcGkSyn, 1); fcGkSyn = -1; fcGkOwner = -1; fcGkEnding = false;
        poll();
    }

    /** The gesture takes the pointer over: the host releases the button it held, and the overlay's scripted touches drive from here */
    private void fcRelease(int s) {
        if (fcReleased[s] || !fcSent[s]) return;
        send(MotionEvent.ACTION_UP, fcPid[s], fcLX[s], fcLY[s]);
        fcReleased[s] = true;
        poll();
    }

    /** Plays a scripted gesture: steps of {delay after the previous step, pointer slot, action, control, offset x, offset y (px from the control's centre)}.
     *  The steps run on the view's handler; a newer sequence, a cancel, a set flip or the controls hiding stops the chain (fcSeq). */
    private void fcPlay(int[][] steps, int nPtr) {
        int base = fcSynAlloc(nPtr);
        if (base < 0) { Native.note("[RED] FC Mobile: no synthetic pointer free for a scripted gesture"); return; }
        int gen = ++fcSeq;
        fcStep(steps, 0, base, nPtr, gen);
    }
    private void fcStep(int[][] steps, int i, int base, int nPtr, int gen) {
        if (gen != fcSeq || i >= steps.length) { fcSynFree(base, nPtr); return; }
        int[] st = steps[i];
        postDelayed(() -> {
            if (gen != fcSeq || !fcMobile || !active()) { fcSynFree(base, nPtr); return; }
            // This step and any following zero-delay steps go out together, then poll() runs once: a modifier and its button land in the same
            // frame, so the game never samples a lone modifier. A lone L is a run trigger — that is why the lobbed through (L+X) also made a
            // player run forward: L went down, poll() ran and the game saw L alone, and only then did X go down. A step with a real delay
            // (the 120 ms finesse lead, the 120 ms hold, the 50 ms double-press gap) still waits its own turn — only delay-0 steps coalesce.
            int j = i;
            while (true) {
                int[] cur = steps[j];
                int ctl = cur[3];
                if (ctl >= 0 && ctl < n) fcSendSyn(cur[2], 100 + base + cur[1], ctl, cur[4], cur[5]);
                j++;
                if (j >= steps.length || steps[j][0] != 0) break;
            }
            poll();
            fcStep(steps, j, base, nPtr, gen);
        }, i == 0 ? 0 : st[0]);
    }

    /** A synthetic touch at a control's centre (plus an offset in px, for a stick tilt): the host drives that control as if a finger were there */
    private void fcSendSyn(int action, int ptr, int ctl, int ox, int oy) {
        send(action, ptr, cx[ctl] + ox, cy[ctl] + oy);
    }

    /** Synthetic pointer ids 100..107, a block of n consecutive ones for one gesture (a sequence holds its block until its last step) */
    private int fcSynAlloc(int n) {
        for (int b = 0; b + n <= fcSyn.length; b++) {
            boolean free = true;
            for (int k = 0; k < n; k++) if (fcSyn[b + k]) free = false;
            if (!free) continue;
            for (int k = 0; k < n; k++) fcSyn[b + k] = true;
            return b;
        }
        return -1;
    }
    private void fcSynFree(int base, int n) { for (int k = 0; k < n && base + k < fcSyn.length; k++) fcSyn[base + k] = false; }

    /** Which control a touch hits, by the host's own rule (input_map.c hit: the smallest distance over radius among the circles that hold it) */
    private int fcHit(float x, float y) {
        int best = -1; float bd = 0;
        float h = getHeight();
        for (int i = 0; i < n; i++) {
            float dx = (x - cx[i]) / h, dy = (y - cy[i]) / h;   // the host's distance, in units of the view's height
            float d = (float) Math.hypot(dx, dy);
            float grab = kind[i] == STICK ? 1.4f : kind[i] == DPAD ? 1.3f : 1f;
            if (d <= r[i] / h * grab && (best < 0 || d / (r[i] / h) < bd)) { best = i; bd = d / (r[i] / h); }
        }
        return best;
    }
    private int fcSlot() { for (int s = 0; s < fcPid.length; s++) if (fcPid[s] < 0) return s; return -1; }
    private int fcFind(int id) { for (int s = 0; s < fcPid.length; s++) if (fcPid[s] == id) return s; return -1; }
    private boolean fcTracked(int ctl) { for (int s = 0; s < fcCtl.length; s++) if (fcCtl[s] == ctl) return true; return false; }
    private boolean fcLsHeld() { return fcLs >= 0 && fcTracked(fcLs); }
    private void fcDrop(int s) { fcPid[s] = -1; fcCtl[s] = -1; fcSent[s] = false; fcFired[s] = false; fcReleased[s] = false; }

    // ---- Drawing ----
    private int alpha(float a) { return Math.max(0, Math.min(255, Math.round(255 * a * opacity))); }

    @Override protected void onDraw(Canvas c) {
        if (!available || !visible() && !editing) return;
        float dp = getResources().getDisplayMetrics().density;
        line.setStrokeWidth(Math.max(1.5f, 1.6f * dp));
        if (editing) { drawControls(c); if (fcMobile && fcOn) drawFcToggle(c); drawEditor(c, dp); return; }   // the toggle is drawn in the editor too, so the user can see and drag it
        // The show / hide button (when it is on): a small pad outline, mostly transparent over the game, fainter still while the controls are hidden
        boolean on = active();
        if (button) {
            float ta = on ? 1f : 0.7f;
            fill.setColor(Color.argb(Math.round(255 * 0.15f * ta), 0, 0, 0));
            c.drawCircle(tx, ty, tr, fill);
            line.setColor(Color.argb(Math.round(255 * 0.4f * ta), 255, 255, 255));
            c.drawCircle(tx, ty, tr, line);
            rect.set(tx - tr * 0.6f, ty - tr * 0.3f, tx + tr * 0.6f, ty + tr * 0.35f);
            c.drawRoundRect(rect, tr * 0.3f, tr * 0.3f, line);
            if (!on) c.drawLine(tx - tr * 0.65f, ty + tr * 0.65f, tx + tr * 0.65f, ty - tr * 0.65f, line);
        }
        if (!on) return;
        drawControls(c);
        if (fcMobile && fcOn) drawFcToggle(c);
        if (fcMobile && fcOn) drawFcQrTrig(c);
    }

    /** An FC button's black 3D fill: a subtle radial gradient (dark grey at the top fading to near-black at the bottom) so the button looks raised, brighter when pressed. The shader is cached (fcBlackShader), never created here — a new RadialGradient per draw was ~30 short-lived shaders a frame and the GC churn that made the fork run hot. The cached shader is centred at the origin, so it is moved to this button by a local matrix before the draw. aScale scales the fill's alpha (v17: 0.5f for the (+) / X chrome circles, so the game's text shows through — the same 50% as the gameplay buttons; 1f for the ATK / DEF toggle, which keeps its opaque fill). */
    private void fcBlackFill(Canvas c, float x, float y, float rr, boolean held, float aScale) {
        Shader sh = fcBlackShader(rr, held, aScale);
        fcShaderMatrix.setTranslate(x, y);
        sh.setLocalMatrix(fcShaderMatrix);
        fill.setShader(sh);
        c.drawCircle(x, y, rr, fill);
        fill.setShader(null);
    }

    /** The neon halo behind an FC button's ring: a larger circle of the button's colour fading to transparent, so the ring glows even at rest (brighter when pressed). The shader is cached (fcHaloShader), never created here. */
    private void fcNeonHalo(Canvas c, float x, float y, float rr, int colour, boolean held) {
        Shader sh = fcHaloShader(rr, held, colour);
        fcShaderMatrix.setTranslate(x, y);
        sh.setLocalMatrix(fcShaderMatrix);
        fill.setShader(sh);
        c.drawCircle(x, y, rr * 1.18f, fill);
        fill.setShader(null);
    }

    /** FC Mobile's swipe chevrons (v14): small solid triangles just outside the button's ring, pointing outward, in the button's colour — one per swipe direction the button has (from its fcArrow glyphs: up U+2191, down U+2193, left U+2190, right U+2192). Unlike v13's large arrows inside the button, these sit outside it, so the label stays centred and the button reads clean. The shared Path is reused, never allocated here; no shadow layer. */
    private void fcChevrons(Canvas c, float cx, float cy, float rr, int colour, String[] glyphs) {
        if (glyphs == null || glyphs.length == 0) return;
        float size = rr * 0.14f;   // half-extent of a chevron triangle
        float gap = rr * 0.08f;    // gap from the ring edge to the chevron's base
        fill.setShader(null);
        fill.setColor(Color.argb(alpha(1f), Color.red(colour), Color.green(colour), Color.blue(colour)));
        for (String g : glyphs) {
            float ax = 0, ay = 0, bx1 = 0, by1 = 0, bx2 = 0, by2 = 0;   // the apex, then the two base corners
            if (g.equals("\u2191")) { ax = cx; ay = cy - rr - gap - size; bx1 = cx - size; by1 = cy - rr - gap; bx2 = cx + size; by2 = cy - rr - gap; }
            else if (g.equals("\u2193")) { ax = cx; ay = cy + rr + gap + size; bx1 = cx - size; by1 = cy + rr + gap; bx2 = cx + size; by2 = cy + rr + gap; }
            else if (g.equals("\u2190")) { ax = cx - rr - gap - size; ay = cy; bx1 = cx - rr - gap; by1 = cy - size; bx2 = cx - rr - gap; by2 = cy + size; }
            else if (g.equals("\u2192")) { ax = cx + rr + gap + size; ay = cy; bx1 = cx + rr + gap; by1 = cy - size; bx2 = cx + rr + gap; by2 = cy + size; }
            else continue;   // "↗" and anything else: no chevron
            path.reset();
            path.moveTo(ax, ay); path.lineTo(bx1, by1); path.lineTo(bx2, by2); path.close();
            c.drawPath(path, fill);
        }
    }

    /** The attack / defense toggle (bottom centre): a circle reading ATK or DEF, green on attack, red on defense. Black 3D neon, like the FC buttons: a black 3D fill, a thick coloured ring, a thin light inner rim, and a bright outer glow ring in the set colour, always on, so the active set is obvious at a glance and the toggle is never missed. Pressed, it depresses (0.88x), its fill brightens slightly, and the ring glows. The drag wiring is untouched (role FC_TOGGLE, fdx/fdy offset, editor drag, lift saves) — only the look changed. */
    private void drawFcToggle(Canvas c) {
        int tc = fcAttack ? FC_C_GREEN : FC_C_RED;
        boolean pressed = fcToggleId >= 0;
        float tr = pressed ? fcTr * 0.88f : fcTr;   // pressed: visibly depressed (0.88x, like the FC buttons; the touch area is unchanged — only the drawn circle shrinks)
        fcBlackFill(c, fcTx, fcTy, tr, pressed, 1f);   // the black 3D fill (the set colour lives in the ring and the glow ring, not in the fill) — the toggle keeps its opaque fill (v17 only thins the gameplay buttons and the (+) / X / L·R chrome)
        float ringW = pressed ? Math.max(5f, tr * 0.14f) : Math.max(4f, tr * 0.10f);   // pressed: thicker, it glows
        ring.setColor(Color.argb(alpha(pressed ? 1f : 0.95f), Color.red(tc), Color.green(tc), Color.blue(tc)));
        ring.setStrokeWidth(ringW);
        c.drawCircle(fcTx, fcTy, tr - ringW / 2, ring);
        line.setColor(Color.argb(alpha(0.6f), 255, 255, 255));
        c.drawCircle(fcTx, fcTy, tr - ringW - 2f, line);
        // a bright outer glow ring in the set colour, always on: the active set (green ATK / red DEF) is obvious at a glance
        ring.setColor(Color.argb(alpha(0.9f), Color.red(tc), Color.green(tc), Color.blue(tc)));
        ring.setStrokeWidth(Math.max(4f, fcTr * 0.10f));
        c.drawCircle(fcTx, fcTy, fcTr * 1.18f, ring);
        if (pressed) {   // a bright glow ring around the depressed toggle
            ring.setColor(Color.argb(alpha(0.85f), 255, 255, 255));
            ring.setStrokeWidth(Math.max(3f, fcTr * 0.07f));
            c.drawCircle(fcTx, fcTy, fcTr * 1.08f, ring);
        }
        text.setColor(Color.argb(alpha(1f), 255, 255, 255));
        text.setTextSize(tr * 0.95f);
        c.drawText(fcAttack ? "ATK" : "DEF", fcTx, fcTy - (text.descent() + text.ascent()) / 2, text);
    }
    private boolean onFcToggle(float x, float y) { float dx = x - fcTx, dy = y - fcTy, g = fcTr * 1.6f; return fcMobile && dx * dx + dy * dy <= g * g; }

    /** The L / R trigger (top centre, left of the show / hide button): a small circle reading L·R, brighter while the pair is out. FC Mobile style: dark fill, a thick white ring, a thin light inner rim. Pressed, it depresses (0.92x) and glows, like the buttons. */
    private void drawFcQrTrig(Canvas c) {
        boolean pressed = fcQrTrigId >= 0;
        float qtr = pressed ? fcQTr * 0.92f : fcQTr;   // pressed: visibly depressed (the touch area is unchanged — only the drawn circle shrinks)
        if (pressed) fill.setColor(Color.argb(alpha(0.55f), 255, 255, 255));
        else fill.setColor(Color.argb(alpha(0.5f), 0, 0, 0));   // v17: the L·R trigger's fill is 50% too (was 0.75f while the pair was out — the game's text shows through; the pair being out is still visible from the quick L / R buttons themselves)
        c.drawCircle(fcQTx, fcQTy, qtr, fill);
        float ringW = pressed ? Math.max(5f, qtr * 0.14f) : Math.max(4f, qtr * 0.10f);   // pressed: thicker, it glows
        ring.setColor(Color.argb(alpha(pressed ? 1f : 0.95f), 255, 255, 255));
        ring.setStrokeWidth(ringW);
        c.drawCircle(fcQTx, fcQTy, qtr - ringW / 2, ring);
        line.setColor(Color.argb(alpha(0.6f), 255, 255, 255));
        c.drawCircle(fcQTx, fcQTy, qtr - ringW - 2f, line);
        if (pressed) {   // a bright glow ring around the depressed trigger
            ring.setColor(Color.argb(alpha(0.85f), 255, 255, 255));
            ring.setStrokeWidth(Math.max(3f, fcQTr * 0.07f));
            c.drawCircle(fcQTx, fcQTy, fcQTr * 1.08f, ring);
        }
        text.setColor(Color.argb(alpha(1f), 255, 255, 255));
        text.setTextSize(qtr * 0.8f);
        c.drawText("L·R", fcQTx, fcQTy - (text.descent() + text.ascent()) / 2, text);
    }
    private boolean onFcQrTrig(float x, float y) { float dx = x - fcQTx, dy = y - fcQTy, g = fcQTr * 1.6f; return fcMobile && fcOn && dx * dx + dy * dy <= g * g; }
    /** A swipe on the set toggle (left or right past the threshold) flips ATK / DEF at once; a tap still flips on the lift */
    private void fcToggleSwipe(float x, float y) {
        if (fcTogFlipped) return;
        float dx = x - fcTogX0, dy = y - fcTogY0;
        float min = FC_SWIPE_MIN_DP * getResources().getDisplayMetrics().density;
        if (Math.abs(dx) >= min && Math.abs(dx) > Math.abs(dy)) { fcTogFlipped = true; fcFlipSet(); }
    }
    private void fcFlipSet() {
        fcAttack = !fcAttack;
        prefs().edit().putBoolean("fc_attack@" + FC_TITLE_ID, fcAttack).commit();
        // Save the left stick finger: the relayout below makes the host release every pointer it held (input_map.c nxin_touch_set_layout releases
        // all pointers and zeroes the sticks unconditionally), which would reset the stick to centre and stop the player.
        fcStickSaveId = -1;
        for (int s = 0; s < fcCtl.length; s++) {
            if (fcLs >= 0 && fcCtl[s] == fcLs) {   // the left stick is held: its real pointer id and place
                fcStickSaveId = fcPid[s]; fcStickSaveX = fcLX[s]; fcStickSaveY = fcLY[s]; fcStickSaveX0 = fcX0[s]; fcStickSaveY0 = fcY0[s];
                break;
            }
        }
        fcResetGestures();
        relayout();   // the host's layout changes, so it releases every pointer it held (input_map.c): a held sprint ends on the flip
        // Restore the stick finger: the host forgot it in the relayout (its pointer array was cleared), so re-send its DOWN with the same id and
        // place — the host re-acquires it on the stick and the deflection comes back, so the player keeps moving in the same direction. The View
        // tracks it again too, so the finger's moves steer and its lift ends it normally (fcUp): it can never stick.
        if (fcStickSaveId >= 0 && fcLs >= 0) {
            int s = fcSlot();
            if (s >= 0) {
                float dx = fcStickSaveX - cx[fcLs], dy = fcStickSaveY - cy[fcLs];
                float m = (float) Math.hypot(dx, dy), max = r[fcLs] * 1.3f;   // clamp inside the stick's grab ring (1.4x) so the DOWN always hits it
                if (m > max && m > 0) { dx = dx / m * max; dy = dy / m * max; }
                float rx = cx[fcLs] + dx, ry = cy[fcLs] + dy;
                fcPid[s] = fcStickSaveId; fcCtl[s] = fcLs; fcX0[s] = fcStickSaveX0; fcY0[s] = fcStickSaveY0; fcLX[s] = rx; fcLY[s] = ry;
                fcSent[s] = true; fcFired[s] = false; fcReleased[s] = false;
                send(MotionEvent.ACTION_DOWN, fcStickSaveId, rx, ry);
                poll();   // the host's stick deflection comes back; the knob redraws at it (a tap-to-flip returns before fcTouch's poll)
            }
            fcStickSaveId = -1;
        }
        Native.note("on-screen controls: FC Mobile set " + (fcAttack ? "attack" : "defense"));
    }

    /** Whether a quick L / R button is held right now (a tracked pointer on it) */
    private boolean fcLrHeld() { return (fcQuickL >= 0 && fcTracked(fcQuickL)) || (fcQuickR >= 0 && fcTracked(fcQuickR)); }

    /** Hides the quick L / R pair once no quick button is held any more: a tap hides on its lift (so the tap always registers), and a hold past
     *  the 5 s mark hides on its lift, never mid-hold. Showing or hiding rebuilds the layout, so the host releases every pointer it held — the
     *  same as a set flip — which is why the timer never fires while a button is held. */
    private void fcLrMaybeHide() {
        if (!fcLrShown || fcLrHeld()) return;
        removeCallbacks(fcLrHide);
        fcLrShown = false;
        relayout();
    }

    /** The trigger tapped: the pair shows (or the 5 s timer restarts if it is already out) */
    private void fcQrShow() {
        removeCallbacks(fcLrHide);
        if (!fcLrShown) { fcLrShown = true; relayout(); }
        postDelayed(fcLrHide, FC_LR_SHOW_MS);
    }

    private void drawControls(Canvas c) {
        // The power-shot ring: the SHOOT being held for a power shot (its tracked slot), and how full its 800 ms ring is
        int pc = fcPowerSlot >= 0 && fcPowerSlot < fcCtl.length ? fcCtl[fcPowerSlot] : -1;
        if (pc < 0 || pc >= n || fcRole[pc] != FC_A || !fcAttack) pc = -1;
        float pFrac = pc >= 0 ? Math.min(1f, (SystemClock.uptimeMillis() - fcPowerT0) / (float) FC_POWER_MS) : 0;
        for (int i = 0; i < n; i++) {
            if (fcHidden[i]) continue;   // a helper: drawn nowhere, pressed only by a scripted gesture
            boolean held = pressed[i] != 0;
            boolean isFc = fcRole[i] != FC_NONE;   // an FC Mobile button (the stick and D-pad set their own fill, so this only matters for the buttons below)
            // An FC button also reads held while a finger is on it (tracked), even before the host sees the DOWN: TACKLE is a tap with no real DOWN, so pressed[] alone would leave it
            // looking unpressed under the finger. The standard buttons keep pressed[] only.
            if (isFc && !held) held = fcTracked(i);
            // The fill colour for a standard button (dark at rest, bright toward white when held). An FC button's fill is the black 3D gradient — or the bright orange when the power shot is armed — set where its circle is drawn below, so nothing is set for it here.
            if (!isFc) fill.setColor(held ? Color.argb(alpha(0.55f), 255, 255, 255) : Color.argb(alpha(0.35f), 0, 0, 0));
            line.setColor(Color.argb(alpha(0.9f), 255, 255, 255));
            if (kind[i] == STICK) drawStick(c, i);
            else if (kind[i] == DPAD) drawDpad(c, i);
            else {
                // Pressed, the button visibly depresses (0.88x for an FC button, 0.92x for a standard one) and glows — the FC Mobile / eFootball feel. The touch area is unchanged: only the drawn button shrinks, and the label and arrows scale with it so they stay aligned and visible.
                boolean isFcBtn = fcRole[i] != FC_NONE;   // an FC Mobile button: the five gameplay ones are flat FC Mobile (semi-transparent fill since v17, thin ring, chevrons outside); the pause / X / quick L-R buttons keep the old 3D neon look (the standard buttons keep the plain black fill and white outline)
                boolean isFcGame = fcRole[i] == FC_A || fcRole[i] == FC_MID || fcRole[i] == FC_LOW || fcRole[i] == FC_BIG || fcRole[i] == FC_DRIBBLE;   // the five gameplay buttons (SHOOT/SLIDE, THROUGH/2ND DEF, PASS/SWITCH, SPRINT/RUN, DRIBBLE/TACKLE)
                float rr = held ? r[i] * (isFcBtn ? 0.88f : 0.92f) : r[i];
                int ringCol = fcColor[i] != 0 ? fcColor[i] : 0xFFFFFFFF;   // the ring colour: the button's FC colour, or white for the plain FC buttons (pause, quick L/R)
                if (shape[i] == SHAPE_SHOULDER) {
                    rect.set(cx[i] - rr, cy[i] - rr * 0.62f, cx[i] + rr, cy[i] + rr * 0.62f);
                    c.drawRoundRect(rect, rr * 0.5f, rr * 0.5f, fill);
                    c.drawRoundRect(rect, rr * 0.5f, rr * 0.5f, line);
                } else if (isFcBtn) {
                    if (isFcGame) {
                        // FC Mobile exact (v14): a flat semi-transparent near-black fill (v17: alpha 128, 50% — the game's text shows through; was 242 opaque) and a THIN ring in the button's colour. Pressed, the fill brightens slightly and a thin bright halo ring appears just outside it (drawn below, in the held block).
                        if (i == pc && fcPowerArmed) {   // power shot armed: the bright orange fill (the armed state indicator) instead of the flat black
                            fill.setColor(Color.argb(alpha(0.85f), 255, 109, 0));
                        } else {
                            fill.setColor(held ? Color.argb(128, 0x2E, 0x2E, 0x2E) : Color.argb(128, 0x14, 0x14, 0x14));
                        }
                        fill.setShader(null);
                        c.drawCircle(cx[i], cy[i], rr, fill);
                        float ringW = Math.max(3f, rr * 0.035f);   // thin, like FC Mobile (was 0.12-0.15x, thick neon)
                        ring.setColor(Color.argb(alpha(1f), Color.red(ringCol), Color.green(ringCol), Color.blue(ringCol)));
                        ring.setStrokeWidth(ringW);
                        c.drawCircle(cx[i], cy[i], rr - ringW / 2, ring);
                    } else {
                        // The pause / X / quick L-R buttons: the old 3D neon look, unchanged (v14 only restyles the five gameplay buttons).
                        // The 3D: a drop shadow first (a solid dark circle, offset down-right — no shader, no shadow layer, no allocation), then the
                        // neon halo, then the black 3D fill and a top gloss (a small solid ellipse — again no allocation), so the button reads as a
                        // raised glossy dome. The shadow and the gloss are plain fills with the shared Paint, so the pronounced 3D costs nothing per frame.
                        fill.setColor(Color.argb(alpha(0.35f), 0, 0, 0));
                        c.drawCircle(cx[i] + rr * 0.05f, cy[i] + rr * 0.08f, rr * 1.02f, fill);
                        fcNeonHalo(c, cx[i], cy[i], rr, ringCol, held);   // the neon halo behind the ring, so it glows even at rest
                        if (i == pc && fcPowerArmed) {   // power shot armed: the bright orange fill (the armed state indicator) instead of the black gradient
                            fill.setColor(Color.argb(alpha(0.85f), 255, 109, 0));
                            c.drawCircle(cx[i], cy[i], rr, fill);
                        } else fcBlackFill(c, cx[i], cy[i], rr, held, 0.5f);   // the black 3D fill at 50% (v17: the game's text shows through), brighter when pressed
                        fill.setColor(Color.argb(alpha(0.10f), 255, 255, 255));   // the top gloss: a soft highlight near the top of the dome
                        rect.set(cx[i] - rr * 0.55f, cy[i] - rr * 0.82f, cx[i] + rr * 0.55f, cy[i] - rr * 0.28f);
                        c.drawOval(rect, fill);
                        // The neon ring: thick, in the button's colour, just inside the edge; thicker and brighter when pressed
                        float ringW = held ? Math.max(6f, rr * 0.15f) : Math.max(5f, rr * 0.12f);
                        ring.setColor(Color.argb(alpha(held ? 1f : 0.95f), Color.red(ringCol), Color.green(ringCol), Color.blue(ringCol)));
                        ring.setStrokeWidth(ringW);
                        c.drawCircle(cx[i], cy[i], rr - ringW / 2, ring);
                    }
                } else {
                    c.drawCircle(cx[i], cy[i], rr, fill);
                    c.drawCircle(cx[i], cy[i], rr, line);
                }
                if (held) {   // a bright halo ring around the depressed button: FC Mobile's is a thin light-grey ring just outside the gameplay button's ring; the utility / standard buttons keep the old coloured glow ring
                    if (isFcGame) {
                        ring.setColor(Color.argb(alpha(0.9f), 0xE8, 0xE8, 0xE8));
                        ring.setStrokeWidth(Math.max(2.5f, rr * 0.025f));
                        c.drawCircle(cx[i], cy[i], rr * 1.05f, ring);
                    } else {
                        int glowCol = isFcBtn ? ringCol : 0xFFFFFFFF;
                        ring.setColor(Color.argb(alpha(isFcBtn ? 0.9f : 0.85f), Color.red(glowCol), Color.green(glowCol), Color.blue(glowCol)));
                        ring.setStrokeWidth(Math.max(3f, r[i] * 0.07f));
                        c.drawCircle(cx[i], cy[i], r[i] * 1.08f, ring);
                    }
                }
                text.setColor(isFcBtn ? Color.argb(alpha(1f), 255, 255, 255) : (held ? Color.argb(alpha(1f), 0, 0, 0) : Color.argb(alpha(1f), 255, 255, 255)));   // an FC button's label stays white (its fill is black even when held); a standard button's label goes black on its bright held fill
                // A label in lines, shrunk until its longest line fits the circle (lines split once in add(), not here); centred — v14's chevrons sit outside the button, so the label no longer lifts or shrinks for an arrow row
                String[] lines = fcLabelLines[i] != null ? fcLabelLines[i] : label[i].split("\n", -1);
                float ts = rr * (label[i].length() > 1 ? 0.72f : 0.95f);
                text.setTextSize(ts);
                float widest = 0; for (String ln : lines) widest = Math.max(widest, text.measureText(ln));
                while (widest > rr * 1.7f && ts > rr * 0.3f) { ts *= 0.9f; text.setTextSize(ts); widest = 0; for (String ln : lines) widest = Math.max(widest, text.measureText(ln)); }
                for (int k = 0; k < lines.length; k++) {
                    float yy = cy[i] + (k - (lines.length - 1) / 2f) * ts * 1.15f - (text.descent() + text.ascent()) / 2;
                    c.drawText(lines[k], cx[i], yy, text);
                }
                if (isFcGame && fcArrowGlyphs[i] != null && fcArrowGlyphs[i].length > 0) fcChevrons(c, cx[i], cy[i], rr, ringCol, fcArrowGlyphs[i]);   // FC Mobile's chevrons: small, outside the ring, one per swipe direction (DRIBBLE / TACKLE have none — their fcArrow is empty)
                if (i == pc) {   // the power-shot ring: fills over 800 ms, a full circle when armed
                    float prr = rr * 1.15f;
                    rect.set(cx[i] - prr, cy[i] - prr, cx[i] + prr, cy[i] + prr);
                    ring.setColor(Color.argb(alpha(0.95f), 255, 109, 0));
                    ring.setStrokeWidth(Math.max(3f, rr * 0.09f));
                    c.drawArc(rect, -90, (fcPowerArmed ? 360 : pFrac * 360), false, ring);
                }
            }
        }
    }

    /** The editor: the picture's outline, each group's frame (the one held filled), the buttons along the top and what to do */
    private void drawEditor(Canvas c, float dp) {
        int w = getWidth(), h = getHeight();
        float u = unit();
        line.setColor(Color.argb(200, 255, 210, 60));
        rect.set(picX * w, picY * h, (picX + picW) * w, (picY + picH) * h);
        if (dragG == GROUPS) { fill.setColor(Color.argb(50, 255, 210, 60)); c.drawRect(rect, fill); }
        c.drawRect(rect, line);
        for (int g = 0; g < GROUPS; g++) {
            if (gbox[g] == null) continue;
            line.setColor(g == dragG ? Color.argb(255, 255, 210, 60) : Color.argb(160, 255, 255, 255));
            rect.set(gbox[g]); rect.inset(-4 * u, -4 * u);
            if (g == dragG) { fill.setColor(Color.argb(60, 255, 210, 60)); c.drawRoundRect(rect, 8 * u, 8 * u, fill); }
            c.drawRoundRect(rect, 8 * u, 8 * u, line);
        }
        float bw = 74 * u, bh = 34 * u, gap = 8 * u, x = (w - (TOOL.length * bw + (TOOL.length - 1) * gap)) / 2, y = 14 * u;
        text.setTextSize(15 * u);
        for (int k = 0; k < TOOL.length; k++, x += bw + gap) {
            if (tool[k] == null) tool[k] = new RectF();
            tool[k].set(x, y, x + bw, y + bh);
            boolean cur = k <= 2 && Math.abs(placeY - k * 0.5f) < 0.01f;
            fill.setColor(k == 4 ? Color.argb(230, 255, 210, 60) : cur ? Color.argb(230, 255, 255, 255) : Color.argb(200, 40, 40, 40));
            c.drawRoundRect(tool[k], 8 * u, 8 * u, fill);
            line.setColor(Color.argb(220, 255, 255, 255));
            c.drawRoundRect(tool[k], 8 * u, 8 * u, line);
            text.setColor(k == 4 || cur ? Color.BLACK : Color.WHITE);
            c.drawText(TOOL[k], tool[k].centerX(), tool[k].centerY() - (text.descent() + text.ascent()) / 2, text);
        }
        text.setTextSize(13 * u);
        text.setColor(Color.argb(230, 255, 255, 255));
        String hint = fcDragToggle ? "ATK/DEF toggle: drag to move"
                : fcDragCtl >= 0 ? (label[fcDragCtl].isEmpty() ? "Left stick" : label[fcDragCtl].replace("\n", " ")) + ": drag to move"
                : dragG >= 0 && dragG < GROUPS ? GROUP_NAME[dragG] + ": drag to move, a second finger to resize (" + Math.round(gsc[dragG] * 100) + " %)"
                : dragG == GROUPS ? "picture: drag into the black bars" : "Drag a control or the picture; pinch a control to resize it";
        c.drawText(hint, w / 2f, y + bh + 22 * u, text);
    }

    /** The left stick (and the standard layout's right stick): a transparent base the pitch shows through, and a translucent knob that moves freely in all directions. The base is bigger than it was (72 units) and the knob is a little smaller relative to it (0.43 of the base), so the knob has room; its travel is eased (a smoothstep on the magnitude), so it ramps to the edge instead of slamming into it — the knob's edge reaches 0.55 + 0.43 = 0.98 of the base at full deflection, just inside the rim. The easing is only in the drawing: the stick value the host reads is unchanged, so the input range stays full. */
    /** The left stick (and the standard layout's right stick): the knob's travel is eased (a smoothstep on the magnitude), so it ramps to the edge instead of slamming into it — the easing is only in the drawing: the stick value the host reads is unchanged, so the input range stays full. */
    private void drawStick(Canvas c, int i) {
        float sx = sticks[2 * stick[i]], sy = sticks[2 * stick[i] + 1];
        boolean held = sx != 0 || sy != 0;
        float m = (float) Math.hypot(sx, sy);
        float e = m <= 0 ? 0 : m >= 1f ? 1f : m * m * (3 - 2 * m);   // smoothstep: gentle at the centre and at full deflection, full travel at the max
        if (fcRole[i] == FC_LS) {   // FC Mobile's stick (v14): a dark translucent filled base, a solid light-grey knob, and a white arc on the base edge in the tilt direction. The base radius is 9.75% of screen height (set in layoutFc, v16 — was 6.5% in v15, 4.9% in v14); the knob is 0.60 of the base (FC Mobile: knob 11.7% of screen height, base 19.5%). The base is further scaled by the user's pinch resize (fcSize[FC_LS]) — the knob and the arc derive from r[i], so they scale with it.
            fill.setShader(null);
            fill.setColor(Color.argb(alpha(0.85f), 0, 0, 0));   // the base: dark, filled (not just an outline) — 0.85, not 0.70: at the default 0.6 controls opacity the old fill was only 0.42 black and washed out against the grass, so the base read as a faint smudge; 0.85 (0.51 effective) stays clearly visible while the pitch still shows through
            c.drawCircle(cx[i], cy[i], r[i], fill);
            line.setColor(Color.argb(alpha(0.25f), 255, 255, 255));   // a faint light rim
            c.drawCircle(cx[i], cy[i], r[i], line);
            float k = r[i] * 0.38f, kx = cx[i], ky = cy[i];   // travel reduced so the bigger knob stays inside the base (0.38 + 0.60 = 0.98 of the base at full deflection)
            if (m > 0.001f) { kx = cx[i] + sx / m * e * k; ky = cy[i] - sy / m * e * k; }
            float kr = r[i] * 0.60f;   // the knob: solid light grey (FC Mobile's white knob)
            fill.setColor(Color.argb(235, 0xEA, 0xEA, 0xEA));
            c.drawCircle(kx, ky, kr, fill);
            line.setColor(Color.argb(200, 0x9A, 0x9A, 0x9A));   // a subtle mid-grey rim
            c.drawCircle(kx, ky, kr, line);
            if (m > 0.1f) {   // tilted: a white curved arc on the base edge, in the direction of movement (screen coords: x right, y down)
                float ang = (float) Math.toDegrees(Math.atan2(-sy, sx));
                ring.setColor(Color.argb(alpha(0.95f), 255, 255, 255));
                ring.setStrokeWidth(Math.max(3f, r[i] * 0.05f));
                rect.set(cx[i] - r[i], cy[i] - r[i], cx[i] + r[i], cy[i] + r[i]);
                c.drawArc(rect, ang - 30, 60, false, ring);
            }
            return;
        }
        // the standard layout's sticks: the old transparent base and translucent knob, unchanged
        fill.setColor(Color.argb(alpha(0.12f), 0, 0, 0));
        c.drawCircle(cx[i], cy[i], r[i] * 1.05f, fill);   // the soft outer shadow
        fill.setColor(Color.argb(alpha(0.07f), 255, 255, 255));
        c.drawCircle(cx[i], cy[i], r[i], fill);
        line.setColor(Color.argb(alpha(0.55f), 255, 255, 255));
        c.drawCircle(cx[i], cy[i], r[i], line);
        float k = r[i] * 0.55f, kx = cx[i], ky = cy[i];
        if (m > 0.001f) { kx = cx[i] + sx / m * e * k; ky = cy[i] - sy / m * e * k; }
        float kr = r[i] * 0.43f;   // the knob: translucent white, a little smaller relative to the bigger base (0.43, was 0.45 of a smaller base); more opaque when held, so the user sees the hold
        fill.setColor(Color.argb(alpha(held ? 0.45f : 0.25f), 255, 255, 255));
        c.drawCircle(kx, ky, kr, fill);
        line.setColor(Color.argb(alpha(0.65f), 255, 255, 255));
        c.drawCircle(kx, ky, kr, line);
        fill.setColor(Color.argb(alpha(0.18f), 255, 255, 255));   // a soft highlight, top-left of the knob, for the glossy look
        c.drawCircle(kx - kr * 0.25f, ky - kr * 0.3f, kr * 0.45f, fill);
    }

    private void drawDpad(Canvas c, int i) {
        float x = cx[i], y = cy[i], rr = r[i], w = rr * 0.36f;
        fill.setColor(Color.argb(alpha(0.25f), 0, 0, 0));
        c.drawCircle(x, y, rr, fill);
        c.drawCircle(x, y, rr, line);
        long[] dirs = {UP, RIGHT, DOWN, LEFT};
        for (int k = 0; k < 4; k++) {
            boolean held = (pressed[i] & dirs[k]) != 0;
            path.reset();
            // a triangle pointing away from the centre, rotated a quarter turn per direction
            float[] pts = {0, -rr * 0.82f, w, -rr * 0.38f, -w, -rr * 0.38f};
            for (int j = 0; j < 6; j += 2) {
                float px = pts[j], py = pts[j + 1];
                for (int t = 0; t < k; t++) { float q = px; px = -py; py = q; }
                if (j == 0) path.moveTo(x + px, y + py); else path.lineTo(x + px, y + py);
            }
            path.close();
            fill.setColor(held ? Color.argb(alpha(0.9f), 255, 255, 255) : Color.argb(alpha(0.35f), 255, 255, 255));
            c.drawPath(path, fill);
        }
    }

    // ---- Settings: opacity, size and the haptic tick, kept in the app's preferences ----
    /** What a long press on the show / hide button opens: GameActivity's in-game panel (SidePanel), which holds these rows (controlRows) */
    Runnable openSettings;
    private void settings() { if (openSettings != null) openSettings.run(); }

    /** The on-screen controls' rows of the in-game panel: Auto / On / Off, opacity, size, the haptic tick, the log over the game, Reset and the layout editor; each applies at once (kept for every game). FC 27 only: an "FC button size" row for the new buttons (70..130 %). */
    void controlRows(Context ctx, LinearLayout box) {
        RadioGroup mg = new RadioGroup(ctx);
        mg.setOrientation(RadioGroup.HORIZONTAL);
        for (int i = 0; i < MODE_NAMES.length; i++) { RadioButton b = new RadioButton(ctx); b.setId(4000 + i); b.setText(MODE_NAMES[i]); mg.addView(b); }
        mg.check(4000 + mode);
        mg.setOnCheckedChangeListener((g, id) -> { mode(ctx, id - 4000); setMode(id - 4000); });
        box.addView(mg);
        TextView ol = new TextView(ctx), sl = new TextView(ctx), fl = new TextView(ctx);
        SeekBar os = new SeekBar(ctx), ss = new SeekBar(ctx), fs = new SeekBar(ctx);
        CheckBox hb = new CheckBox(ctx), lb = new CheckBox(ctx), tb = new CheckBox(ctx), fb = new CheckBox(ctx);
        os.setMax(90); os.setProgress(Math.round(opacity * 100) - 10);   // 10..100 %
        ss.setMax(90); ss.setProgress(Math.round(scale * 100) - 60);     // 60..150 %
        fs.setMax(60); fs.setProgress(Math.round(fcScale * 100) - 70);   // FC 27 only: 70..130 %
        os.setKeyProgressIncrement(5); ss.setKeyProgressIncrement(5); fs.setKeyProgressIncrement(5);   // the D-pad's left / right: 5 % a press
        hb.setText("Vibrate on press"); hb.setChecked(haptics);
        lb.setText("Show the log over the game"); lb.setChecked(showLog(ctx));
        tb.setText("Show / hide button (top centre)"); tb.setChecked(button);
        tb.setOnCheckedChangeListener((b, v) -> setToggleButton(v));
        fb.setText("FC Mobile buttons"); fb.setChecked(fcOn);
        fb.setOnCheckedChangeListener((b, v) -> { fcOn = v; prefs().edit().putBoolean("fc_on@" + FC_TITLE_ID, v).commit(); fcLrShown = false; removeCallbacks(fcLrHide); fcResetGestures(); relayout(); Native.note("on-screen controls: FC Mobile buttons " + (v ? "on (FC 27)" : "off — the standard layout")); });
        Runnable labels = () -> { ol.setText("Opacity " + (os.getProgress() + 10) + " %"); sl.setText("Size " + (ss.getProgress() + 60) + " %"); fl.setText("FC button size " + (fs.getProgress() + 70) + " %"); };
        labels.run();
        SeekBar.OnSeekBarChangeListener live = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) {
                labels.run();
                opacity = (os.getProgress() + 10) / 100f;
                float ns = (ss.getProgress() + 60) / 100f;
                float nfs = (fs.getProgress() + 70) / 100f;
                if (ns != scale || nfs != fcScale) { scale = ns; fcScale = nfs; layout(getWidth(), getHeight()); }
                invalidate();
                save();
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        };
        os.setOnSeekBarChangeListener(live);
        ss.setOnSeekBarChangeListener(live);
        fs.setOnSeekBarChangeListener(live);
        hb.setOnCheckedChangeListener((b, v) -> { haptics = v; save(); });
        lb.setOnCheckedChangeListener((b, v) -> prefs().edit().putBoolean("log", v).commit());
        android.widget.Button reset = new android.widget.Button(ctx);
        reset.setText("Reset the controls");
        reset.setOnClickListener(v -> { os.setProgress(50); ss.setProgress(40); if (fcMobile) { fs.setProgress(30); fb.setChecked(true); } hb.setChecked(true); });   // 60 % opacity, 100 % size, the tick on
        box.addView(ol); box.addView(os); box.addView(sl); box.addView(ss);
        if (fcMobile) { box.addView(fl); box.addView(fs); box.addView(fb); }   // FC 27 only: the new buttons' own size and on/off
        box.addView(hb); box.addView(lb); box.addView(tb); box.addView(reset);
        android.widget.Button ed = new android.widget.Button(ctx);   // the layout editor (runs onEditStart); the picture's position is in the panel's Picture rows (positionRows)
        ed.setText("Edit the controls layout…");
        ed.setOnClickListener(v -> startEditLayout());
        box.addView(ed);
    }

    /** Whether GameActivity keeps the newest log lines over the picture once the game draws (off by default; the settings dialog's last box) */
    static boolean showLog(Context c) { return Prefs.open(c, "touch_controls").getBoolean("log", false); }

    private void save() { prefs().edit().putFloat("opacity", opacity).putFloat("scale", scale).putFloat("fc_scale", fcScale).putBoolean("haptics", haptics).commit(); }
}
