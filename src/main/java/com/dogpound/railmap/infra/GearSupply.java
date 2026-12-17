package com.dogpound.railmap.infra;

import com.dogpound.railmap.grid.Elec;

import java.util.HashMap;
import java.util.Map;

/**
 * The mains each piece of 12 V railway gear is built for (her rule 2026-10-26: every machine has its 12 V control
 * terminal AND a real grid supply at its proper voltage with a real load - no supply, it doesn't run - AND faults).
 * One table for all of it, keyed by block registry name: the {@link com.dogpound.railmap.wire.Terminal} every gear
 * carries looks its block up here once and, if it is listed, feeds a {@link Supply} from the grid cable touching it.
 * Gear with a supply of its own (DepotTile.usesMains, InfraTile with a Supply, GridFeed, Mains users, TilePowerPost)
 * is not listed.
 *
 * Levels: desks, screens, signals and small electronics 120 V single-phase (universal 120 / 240 V supplies, the mod's
 * desk convention); medium gear (point machines, barriers, doors, radio, lighting) 240 V; motors and heavy plant
 * 480 V 3-phase. Deliberately NOT listed: culvert (passive by design), ohle_tensioner (balance weights), ohle_magnet
 * (permanent magnet + sign), tram_pole (a pole; its section lamp is fed off the line it watches), assembly_point (sign +
 * battery roll-call box), buffer_stop (hydraulic ram), camera_tripod (battery broadcast camera), logic_* (12 V control
 * logic: the 12 V terminal already is its correct-voltage supply), commissioning_* / controller_changeover_panel / tbm
 * (they have their own Supply), the GridFeed users (tunnel_fan, bridge_control, turntable_control, yard_retarder,
 * coupling_point - GridFeed now has their fault path), signal_box / dispatcher_board (own 120 / 240 V desk supply).
 */
public final class GearSupply {
    private GearSupply() {}

    private static final Elec.Level[] DESK = {Elec.Level.AC120, Elec.Level.AC240};
    private static final Elec.Level[] MED = {Elec.Level.AC240, Elec.Level.AC208};
    private static final Elec.Level[] HEAVY = {Elec.Level.AC480};

    /** what a block needs: the levels it is built for, its running load (W) and how big a fault gets */
    public static final class Spec {
        public final Elec.Level[] levels;
        public final double watts;
        public final Faults.Size size;
        Spec(Elec.Level[] levels, double watts, Faults.Size size) { this.levels = levels; this.watts = watts; this.size = size; }
        public Supply supply() { Supply s = new Supply(levels); s.size = size; return s; }
    }

    private static final Map<String, Spec> T = new HashMap<>();

    private static void put(Elec.Level[] lv, double w, Faults.Size size, String... names) { for (String n : names) T.put(n, new Spec(lv, w, size)); }
    private static void desk(double w, String... names) { put(DESK, w, Faults.Size.SMALL, names); }
    private static void med(double w, String... names) { put(MED, w, Faults.Size.SMALL, names); }
    private static void heavy(double w, String... names) { put(HEAVY, w, Faults.Size.HEAVY, names); }

    static {
        // ---- desks, consoles, offices, screens (120 V, a PC + monitors) ----------------------------------------------
        desk(250, "admin_console", "approval_panel", "desk_controller", "insurance_desk", "planning_board",
                "port_berth", "regulator_office", "stock_exchange", "commodity_exchange", "company_hq", "container_terminal",
                "freight_office", "travel_centre", "crew_desk", "depot_office", "production_planner", "warehouse_office",
                "furniture_order_terminal", "incident_desk", "maint_terminal", "planning_desk", "formation_desk",
                "banking_board", "loco_changeover", "turnback_panel", "control_desk", "nx_desk", "ropeway_desk",
                "handover_terminal", "priority_selector", "radio_desk", "route_macro_panel", "train_describer",
                "reliability_dashboard", "facilities_panel", "platform_panel", "station_master", "loco_diag", "yard_panel",
                "single_line_control", "tunnel_control", "ohle_diagram", "microgrid_controller", "spectrum_meter",
                "permit_board", "pis_server", "fault_lab", "breakdown_depot", "retail_kiosk", "ticket_machine");
        desk(400, "arrivals_board", "pis_board", "display_panel");                 // LED / LCD boards
        desk(150, "annunciator", "event_recorder", "data_link", "channel_io", "field_rtu", "fire_panel", "axle_evaluator",
                "announce_unit", "pa_speaker", "help_point", "card_reader", "ticket_validator", "room_lock", "call_point",
                "emergency_plunger", "possession_switch", "signal_isolation", "sighting_checker", "relay_case",
                "rail_temp_monitor", "weather_station", "flood_sensor", "ohle_fault_locator", "fg_detector", "smoke_detector",
                "crossing_predictor", "structure_board", "track_circuit", "aei_reader", "defect_detector", "track_scale",
                "depot_stores", "tool_crib", "parcel_lockers", "asrs_io", "warehouse_rack", "coal_pit", "filter_bank");
        desk(60, "axle_counter_head", "balise", "train_stop", "banner_repeater", "exit_sign", "leaky_feeder", "evac_sign");
        // signal heads: lamps + the head's relay (120 V lineside supply)
        desk(80, "signal_color_light", "signal_searchlight", "signal_position_light", "signal_color_position", "signal_dwarf",
                "signal_semaphore", "signal_bridge", "crossing_signal", "crossing_cantilever");
        // road + tram street gear (field units: lamps + detector electronics)
        desk(120, "traffic_signal", "tram_signal", "ped_unit", "tram_loop", "tram_edge");
        desk(300, "ticket_gate", "station_toilet");

        // ---- medium gear: motors under ~3 kW, radio, lighting circuits (240 V) --------------------------------------
        med(1500, "point_machine", "crossing_gate", "station_doors", "ohle_isolator", "cross_passage", "brake_test");
        med(800, "radio_mast", "radio_repeater", "tunnel_light", "lighting_contactor", "lighting_controller");

        // ---- heavy plant (480 V 3-phase motors, heaters, conveyors, welders) -------------------------------------------
        heavy(18_000, "loading_silo", "unloading_pit", "asrs_bay");
        heavy(30_000, "maintenance_depot", "points_heater", "pump_station", "ropeway_tension");
        heavy(45_000, "ballast_tamper", "track_layer", "ballast_regulator", "rail_renewal_train", "rail_grinder");
        heavy(75_000, "rail_welder");                                                  // flash-butt welder: a big short-time load
        // fuel stores: their pumps are 480 V, and a bad fault there is an explosion
        put(HEAVY, 7_500, Faults.Size.BIG, "oil_tank", "h2_storage");
    }

    /** the spec for a block (its registry path), or null = it needs no mains of its own */
    public static Spec of(String path) { return path == null ? null : T.get(path); }

    /** /irextras ctl selftest: the overload maths and the table stay sane */
    public static java.util.List<String> selfTest() {
        java.util.List<String> out = new java.util.ArrayList<>();
        double desk = Supply.amps(250, Elec.Level.AC120), weld = Supply.amps(75_000, Elec.Level.AC480);
        out.add((desk > 2 && desk < 3 ? "PASS" : "FAIL") + String.format(java.util.Locale.ROOT, " 250 W desk at 120 V draws %.1f A", desk));
        out.add((weld > 90 && weld < 110 ? "PASS" : "FAIL") + String.format(java.util.Locale.ROOT, " 75 kW welder at 480 V 3-phase draws %.0f A per line", weld));
        double legacy = Elec.Spec.LEGACY.ampacity(), thin = new Elec.Spec(Elec.Material.COPPER, 1, Elec.Cores.THREE_N_PE, Elec.Insulation.LV).ampacity();
        boolean fits = true, levels = true;
        for (Map.Entry<String, Spec> e : T.entrySet()) {
            Spec sp = e.getValue();
            for (Elec.Level l : sp.levels) fits &= Supply.amps(sp.watts, l) < legacy;
            levels &= sp.size == Faults.Size.SMALL || sp.levels[0].volts >= 400;
        }
        out.add((fits ? "PASS" : "FAIL") + " every listed gear runs on the standard 95 mm2 feeder without tripping");
        out.add((levels ? "PASS" : "FAIL") + " heavy / big gear is built for 480 V");
        out.add((Supply.amps(45_000, Elec.Level.AC480) > thin ? "PASS" : "FAIL") + " a 45 kW tamper on 1 mm2 cable overloads it (trips)");
        return out;
    }
}
