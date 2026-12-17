package com.dogpound.railmap.big7;

import com.dogpound.railmap.ops6.SimCore;

import java.util.*;

/**
 * The Operator Training Simulator's lesson engine (batch 7 #114). Pure logic, stepped at 20 Hz by the cabinet, so the
 * self-test can drive it without a world. Four courses, five levels each; higher levels give less time, more tasks and
 * more injected faults:
 * <ul>
 *   <li>SIGNALS - read the aspect shown on the cabinet's signal head and answer PROCEED / PRELIM CAUTION / CAUTION /
 *       STOP; a DARK or flickering head (lamp failure, from level 2) must be treated as STOP and the signaller called;</li>
 *   <li>BREAKERS - a feeder of incomer A, bus-section B and feeder C with an earth switch: isolate for work, restore,
 *       reset after a trip; from level 3 breaker C may stick (isolate from B instead), from level 4 the fault may still
 *       be on (reclosing C trips it again). Earthing a live feeder or closing onto an earth fails the lesson at once;</li>
 *   <li>TRACTION - the batch-6 driver simulator (ops6 SimCore): station stop, signals + AWS, low adhesion, heavy freight,
 *       night run - one per level, graded by its own score;</li>
 *   <li>DISPATCH - a single-lead junction: two trains ask for routes, the higher priority must go first, the routes
 *       conflict; from level 2 points can fail to detect (hand-signal the train past at caution) and a track circuit can
 *       fail occupied.</li>
 * </ul>
 */
public final class Lessons {
    private Lessons() {}

    public static final String[] COURSE = {"SIGNALS", "BREAKERS", "TRACTION", "DISPATCH"};
    public static final String[][] KEYS = {
            {"PROCEED", "PRELIM CAUT", "CAUTION", "STOP", "CALL SIGNALLER", "-"},
            {"BKR A", "BKR B", "BKR C", "EARTH", "RESET C", "DONE"},
            {"POWER +", "POWER -", "BRAKE +", "BRAKE -", "AWS ACK", "DSD"},
            {"ROUTE MAIN", "ROUTE BRANCH", "CANCEL", "HAND SIGNAL", "-", "-"}};

    public static final class Run {
        public final int course, level;
        public final Random rng;
        public int task, tasks, score = 100, ticks, taskTicks, limit;
        public boolean done, passed, critical;
        public String prompt = "", result = "";
        public final Deque<String> log = new ArrayDeque<>();
        // signals: 0 red 1 yellow 2 double yellow 3 green 4 dark 5 flashing yellow (junction preliminary)
        public int aspect;
        // breakers
        public boolean aOpen, bOpen, cOpen, cTrip, earth, cStuck, faultOn;
        public int goal;                          // 0 isolate C for work, 1 restore C, 2 reset + restore after a trip
        // traction
        public SimCore sim;
        // dispatch
        public int waitA, waitB, route = -1, routeT, prioA;     // waitX: ticks it has waited (-1 = none); route 0 main 1 branch
        public boolean ptsFail, tcFail, firstServed;

        Run(int course, int level, long seed) {
            this.course = course; this.level = Math.max(1, Math.min(5, level)); rng = new Random(seed);
            tasks = course == 2 ? 1 : 4 + this.level * 2;
            if (course == 2) sim = new SimCore(this.level - 1);
            next();
        }

        void note(String s) { log.addFirst(String.format(Locale.ROOT, "%3ds %s", ticks / 20, s)); while (log.size() > 12) log.removeLast(); }

        boolean fault() { return rng.nextInt(100) < (level - 1) * 15; }

        void next() {
            if (task >= tasks && course != 2) { finish(""); return; }
            taskTicks = 0;
            limit = (int) ((course == 0 ? 12 : course == 1 ? 60 : 50) * (1.3 - level * 0.12) * 20);
            switch (course) {
                case 0 -> {
                    aspect = level >= 2 && fault() ? 4 : level >= 3 && rng.nextInt(5) == 0 ? 5 : rng.nextInt(4);
                    prompt = "SIGNAL " + (task + 1) + "/" + tasks + ": WHAT DO YOU DO";
                }
                case 1 -> {
                    goal = task == 0 ? 0 : rng.nextInt(3);
                    aOpen = bOpen = false; cOpen = goal == 1; earth = goal == 1; cTrip = goal == 2; cOpen |= cTrip;
                    cStuck = goal == 0 && level >= 3 && fault();
                    faultOn = goal == 2 && level >= 4 && fault();
                    prompt = new String[]{"ISOLATE + EARTH FEEDER C FOR WORK", "REMOVE EARTH + RESTORE FEEDER C", "C TRIPPED: RESET + RESTORE"}[goal];
                }
                case 3 -> {
                    waitA = 0; waitB = rng.nextInt(3) == 0 ? -1 : 0; route = -1; routeT = 0; firstServed = false;
                    prioA = rng.nextBoolean() ? 1 : 0;
                    ptsFail = level >= 2 && fault(); tcFail = !ptsFail && level >= 3 && fault();
                    prompt = waitB < 0 ? "TRAIN A WAITS AT THE JUNCTION" : prioA == 1 ? "A EXPRESS + B FREIGHT WAITING" : "A FREIGHT + B EXPRESS WAITING";
                }
                default -> prompt = sim.name;
            }
            note("TASK " + (task + 1) + ": " + prompt);
        }

        void good(String s) { note("OK " + s); task++; next(); }
        void bad(int pts, String s) { score = Math.max(0, score - pts); note("-" + pts + " " + s); }
        void crit(String s) { critical = true; score = 0; note("CRITICAL: " + s); finish(s); }

        void finish(String why) {
            if (done) return;
            done = true;
            if (course == 2 && sim != null) { score = (int) Math.round(sim.score); passed = sim.passed; why = sim.result; }
            else passed = !critical && score >= 70;
            result = String.format(Locale.ROOT, "%s L%d %s %d/100 GRADE %s%s", COURSE[course], level, passed ? "PASS" : "FAIL", score, grade(score, critical), why.isEmpty() ? "" : " (" + why + ")");
            note(result);
        }

        /** the cabinet's 20 Hz step */
        public void tick() {
            if (done) return;
            ticks++; taskTicks++;
            switch (course) {
                case 2 -> { sim.step(0.05); if (sim.finished) finish(""); }
                case 3 -> {
                    if (waitA >= 0 && waitA < 99999) waitA++;
                    if (waitB >= 0 && waitB < 99999) waitB++;
                    if (route >= 0 && ++routeT >= 100) {               // the train is through: route releases, the next one asks
                        if (route == 0) waitA = -1; else waitB = -1;
                        route = -1;
                        if (waitA < 0 && waitB < 0) good("both trains through");
                    }
                    if (taskTicks > limit) { bad(15, "trains held too long"); task++; next(); }
                }
                default -> { if (taskTicks > limit) { bad(course == 0 ? 10 : 20, "too slow"); task++; next(); } }
            }
        }

        /** a response key 0..5 */
        public String press(int k) {
            if (done) return "Lesson over - " + result;
            switch (course) {
                case 0 -> {
                    int want = aspect == 3 ? 0 : aspect == 2 || aspect == 5 ? 1 : aspect == 1 ? 2 : aspect == 0 ? 3 : 4;
                    if (k == want || aspect == 0 && k == 4) { good(KEYS[0][k]); return "Correct"; }
                    if (want >= 3 && k < 3) { crit("PROCEEDED PAST A SIGNAL AT DANGER (" + (aspect == 4 ? "DARK HEAD" : "RED") + ")"); return "SPAD - lesson failed"; }
                    bad(15, "answered " + KEYS[0][k]); task++; next(); return "Wrong";
                }
                case 1 -> { return breaker(k); }
                case 2 -> { String[] c = {"pu", "pd", "bu", "bd", "aws", "vig"}; String r = sim.input(c[k]); return r == null ? KEYS[2][k] : r; }
                default -> { return dispatch(k); }
            }
        }

        boolean cLive() { return !aOpen && !bOpen && !cOpen; }

        String breaker(int k) {
            switch (k) {
                case 0 -> { aOpen = !aOpen; note("A " + (aOpen ? "OPEN" : "CLOSED")); }
                case 1 -> { bOpen = !bOpen; note("B " + (bOpen ? "OPEN" : "CLOSED")); }
                case 2 -> {
                    if (!cOpen && cStuck) { note("C FAILED TO OPEN"); return "C did not open - mechanism stuck"; }
                    if (cOpen && cTrip) return "C is TRIPPED - reset it first";
                    if (cOpen && earth) { crit("CLOSED FEEDER C ONTO ITS EARTH"); return "Closed onto earth - lesson failed"; }
                    cOpen = !cOpen;
                    note("C " + (cOpen ? "OPEN" : "CLOSED"));
                    if (!cOpen && faultOn && cLive()) { cOpen = true; cTrip = true; bad(10, "reclosed onto a standing fault - C tripped again"); faultOn = false; return "C tripped again: the fault was still on"; }
                }
                case 3 -> {
                    if (!earth && cLive()) { crit("EARTHED A LIVE FEEDER"); return "Earthed a live feeder - lesson failed"; }
                    if (!earth && !cOpen && (aOpen || bOpen)) note("earth applied (feeder dead upstream)");
                    earth = !earth;
                    note("EARTH " + (earth ? "ON" : "OFF"));
                }
                case 4 -> { if (!cTrip) return "Nothing to reset"; cTrip = false; note("C RESET (open)"); }
                default -> {
                    boolean ok = switch (goal) {
                        case 0 -> earth && (cOpen || bOpen || aOpen);
                        default -> !earth && cLive();
                    };
                    if (ok) { good(prompt); return "Task complete"; }
                    bad(10, "DONE with the job not done"); return "Not done yet";
                }
            }
            return null;
        }

        String dispatch(int k) {
            int want = k == 0 ? 0 : 1;
            switch (k) {
                case 0, 1 -> {
                    if ((want == 0 ? waitA : waitB) < 0) return "No train waiting there";
                    if (route >= 0) { bad(5, "route request refused - conflicts with the set route"); return "Interlocking: conflicts with the route set"; }
                    if (ptsFail || tcFail) { bad(5, "route would not set - " + (ptsFail ? "points not detected" : "track circuit failed")); return ptsFail ? "Points not detected - route won't lock" : "Track circuit shows occupied - route won't clear"; }
                    if (!firstServed && waitA >= 0 && waitB >= 0 && (want == 0) != (prioA == 1)) bad(15, "lower priority train sent first");
                    firstServed = true; route = want; routeT = 0;
                    note("ROUTE " + (want == 0 ? "MAIN (A)" : "BRANCH (B)") + " SET");
                    return "Route set";
                }
                case 2 -> { if (route < 0) return "No route set"; note("ROUTE CANCELLED"); route = -1; return "Route cancelled"; }
                case 3 -> {
                    if (!ptsFail && !tcFail) { bad(10, "hand signalled past a working signal"); return "Signal is working - use the route"; }
                    int t = waitA >= 0 && (waitB < 0 || prioA == 1) ? 0 : 1;
                    if (route >= 0) return "Wait for the route to clear";
                    note("HAND SIGNAL train " + (t == 0 ? "A" : "B") + " past at caution");
                    route = t; routeT = 40; firstServed = true;
                    return "Train " + (t == 0 ? "A" : "B") + " authorised past at caution";
                }
                default -> { return "-"; }
            }
        }
    }

    public static Run start(int course, int level, long seed) { return new Run(course, level, seed); }

    public static String grade(int score, boolean critical) { return critical ? "F" : score >= 95 ? "A+" : score >= 88 ? "A" : score >= 78 ? "B" : score >= 70 ? "C" : score >= 55 ? "D" : "F"; }

    /** drives every course with right answers (and one deliberate safety error): the failures */
    public static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        Run s = start(0, 1, 1);
        for (int i = 0; i < 40 && !s.done; i++) { int a = s.aspect; s.press(a == 3 ? 0 : a == 2 || a == 5 ? 1 : a == 1 ? 2 : a == 0 ? 3 : 4); }
        if (!s.passed || s.score != 100) bad.add("signals: perfect answers scored " + s.score);
        s = start(0, 5, 7);
        s.aspect = 4;
        s.press(0);
        if (!s.critical || s.passed) bad.add("signals: proceeding at a dark head is not a SPAD");
        Run b = start(1, 1, 3);
        if (b.goal != 0) bad.add("breakers: first task is not an isolation");
        b.press(3);
        if (!b.critical) bad.add("breakers: earthing a live feeder passes");
        b = start(1, 1, 3);
        b.press(2); b.press(3); b.press(5);
        if (b.task != 1) bad.add("breakers: open C, earth, DONE did not complete the isolation");
        Run t = start(2, 1, 5);
        if (t.sim == null || t.tasks != 1) bad.add("traction: no driver sim");
        t.press(0);
        if (t.sim.notch != 1) bad.add("traction: POWER + did not notch up");
        Run d = start(3, 1, 11);
        d.waitA = 0; d.waitB = 0; d.prioA = 1; d.ptsFail = d.tcFail = false;
        d.press(1);
        if (d.score >= 100) bad.add("dispatch: sending the low-priority train first costs nothing");
        if (d.press(0).startsWith("Route set")) bad.add("dispatch: conflicting route was set");
        if (!grade(96, false).equals("A+") || !grade(99, true).equals("F")) bad.add("grades");
        return bad;
    }
}
