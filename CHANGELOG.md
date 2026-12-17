# Changelog

## 0.8.0-beta - 2026-12-16

**Immersive Railroading Extras 0.8.0-beta (PREVIEW)** — the biggest update since 0.7.0-beta: 100+ new machines, a node-graph Logic Controller and Touch Screens, a rebuilt cable system, an in-game Engineer's Handbook, a much deeper signalling and power system, timetabled driverless trains, and support for Traincraft and Create trains. Back up your world first. Everything below was play-tested in single player unless it is listed under "Not yet verified in game".

### Machines redesign & power
- Every full-size machine (88 multiblocks, plus the former industry dioramas, now real machine lines) got a Minecraft-style rebuild: plain textures, a dedicated **Power Inlet** and **12 V Control Port**, part breakdowns (burnt winding, PCB, contactor, bearing, belt, heater) with multimeter diagnosis and hand repair (screwdriver / Signal Wrench plus the matching part), and breakdown, assembly and running effects.
- Machines now run on mains alone with their own screens and buttons; the 12 V port is optional and adds external screens, remote control, redstone and the control bus (config `bigNeeds12V` restores the old "needs 12 V" rule).
- New factory content, checked with in-game self-tests: ~90 machines in batches 7 to 10 (control-room and signalling test gear, process control, steel / glass / cement / paper / plastics plants, battery, wafer and textile lines, rolling-stock works, a furniture factory). 39 of these expand to full-size multiblocks with real casing, ports and a floor operator station (sneak + empty hand on the controller, or `/irextras big expand`).
- Every single-block device with a 12 V terminal also takes real mains and faults when over-supplied; screens report NO SUPPLY / WRONG VOLTAGE / TRIPPED.
- 60 power-grid models, the substation and the microgrid controller re-textured to match the big machines; single-block grid machines (intake, transformer, breaker, motor, ...) rebuilt as simple one-block models with a status lamp.
- Cabinet doors: part swaps and burnt-out rebuilds need the door open.

### Engineer's Handbook
- Craftable in-game guide book (key G, or G while looking at an IR Extras block): 226 entries in 8 chapters, search, bookmarks, back / forward, recipe grids, and a **3D layer viewer** plus a **hologram projector** that guides you through building a multiblock layer by layer. A Jaw Crusher was built from the book alone and commissioned.

### Control overhaul (Logic Controller, Touch Screens, panels)
- **Logic Controller**: a PLC cabinet programmed with a drag-and-connect node editor (37 node types: channels, variables, machine telemetry, track, trains, signals, points, gates, compare, math, latch, counter, timers, script, event inputs; outputs drive any signal aspect, points, machine controls, routes, alarms, announcements, redstone). Live values, glowing wires, undo, copy / paste, code view, program files, fit-to-view, and "pick in world".
- **Touch Screens** up to 4x3 blocks with your own text, value, dial, lamp, button and toggle widgets.
- Six new panel parts (lever, selector, key switch, E-stop, knob, readout) with a settings screen binding each to a channel, variable or expression.
- Ten more American signal aspects. Running vibration is configurable (`bigRunningVibration`).

### Cables
- Cables are now real 3D models: jacketed power cable by voltage and size, twin 12 V flex, 16-colour looms with clamps, glands, and a single universal port plate drawn only where a cable lands. Cables run into the device and never into its front panel.
- **Trunk Cable** (12 V pair, three-phase mains and all 16 colours in one run) and **Trunk Breakout Box**; two-layer looms; mains and 12 V can be pulled through Wire Chase walls.
- `/irextras grid audit` lists cable ends that go nowhere. Fire and repair when small gear gets too much voltage.

### Factory systems
- Plant SCADA Hub (overview, alarms, historian, faceplates, mimic tiles), Factory Digital Twin Wall (live 3D relief, click a machine for its faceplate), Condition Monitoring with auto-lube and work orders, Production Cell Controller, Optical Sorter (hoppers, belts, belt tunnels), Sprinkler Heads and Fire Doors with fire-and-gas shutdown of full-size machines. A fire was run end to end: sprinklers, door, cell E-stop, SCADA alarms.
- Belt Tunnel, plus nicer pipes, gate valve and belts.

### Signs & devices
- Five American sign posts with about 80 MUTCD / GCOR faces (crossing, operating limits, speed and slow orders, lineside, station), a hand-thrown derail, a signal-call radio, a talking hot-box and dragging-equipment detector. Train protection obeys speed boards and red flags and stops short of an active derail.

### Electrification & power system
- Signalling: overlap locking, flank and opposing-route protection, ARS (automatic route setting by headcode), a CTC desk, and US pulse-code cab signals (180 / 120 / 75 / 0) with ATC overspeed penalty.
- Electrification: pantograph that visibly rises and lowers, no traction under a dead or neutral section, Traction Substation Kit, regenerative power shown on the Energy Meter, SCADA Traction page (feeder breakers, isolators, MW and regen trends).
- Power system: island frequency with governors, gas / hydro / coal power stations, HVDC links, 21 distance and 87L line differential protection, arc-flash calculation with arc-rated PPE, SCADA pages for frequency, generation, protection and black start (a full black start was run).

### Operations (timetables, ATO, crews)
- Timetabled driverless trains: booked departures with early holds, lateness feeding boards and regulation, chained runs, `/irextras tt`. Planner now routes across curves and long or unloaded pieces. Automatic work orders from faults and predictive wear, with visible maintenance crews. Real lightning with surge arresters; 81O over-frequency trips; saved protection log.

### Compatibility (Traincraft / Create trains)
- Traincraft and Create contraption trains are seen by IR Extras signals, crossings, track circuits, the station log and incidents (Traincraft wrecks raise an incident and a crew). Create **Motor-Generator** (stress units to 480 V and back) and Display Link support for every wired machine.

### Fixes
- Signals were read facing the wrong way; signal distance and false SPAD at a stand; driverless trains had no seats (nobody boarded); passenger changers looped; interlocking read switch pieces wrongly; derail catches cars by their head end; a server crash from a slab without NBT on a hot strip mill; Wire tile load crash; grid nets list crash; many z-fighting and lighting fixes on 510 models.

### Not yet verified in game
- Platform screen doors with foreign trains; coal power station as a generator; flame-failure and breakdown trips; arrivals-board delay text; clock ARS hold; cabinet-door part-swap path; Traincraft locomotive driving; bridge signals with no 12 V.

**Requirements:** Minecraft 1.12.2, Forge 14.23.5.2860+ or Cleanroom, Immersive Railroading and UniversalModCore (built against an Immersive Railroading 1.11.0-based fork; a few features switch themselves off on stock IR). Optional: Land of Signals, Dynmap, OpenComputers, Project Red, Traincraft, Create.

PREVIEW — expect bugs, please report them in Issues (attach `logs/latest.log`).

**Credits:** Immersive Railroading and UniversalModCore belong to their authors. Made with AI (Claude Opus 5.5), directed by Josie.

### Screenshots
![handbook voltage ladder](https://raw.githubusercontent.com/crunkazcanbe/immersive-railroading-extras/main/docs/images/handbook_voltage_ladder.png)
![logic controller editor](https://raw.githubusercontent.com/crunkazcanbe/immersive-railroading-extras/main/docs/images/logic_controller_editor.png)
![scada black start page](https://raw.githubusercontent.com/crunkazcanbe/immersive-railroading-extras/main/docs/images/scada_black_start_page.png)
![touch screen layout editor](https://raw.githubusercontent.com/crunkazcanbe/immersive-railroading-extras/main/docs/images/touch_screen_layout_editor.png)

## 0.7.0-beta - 2026-10-12

**Beta / development version.** A very big update: everything since 0.6.0-beta. Most of the new machines were tested with in-game self-tests and on test rigs, but not yet in long survival play, and some models and textures are still being polished. **Back up your world first.** Bug reports, crash logs and screenshots are very welcome.

Pride Industry is now part of IR Extras (its factory machines are in the new *IR Extras: Factory* creative tab; old `prideindustry:*` blocks and items are remapped automatically, so existing worlds keep their machines). The full list of features is in [docs/FEATURES.md](https://github.com/crunkazcanbe/immersive-railroading-extras/blob/main/docs/FEATURES.md).

### Added - control center and signalling
- **Control Center Console**: a 3x2 dispatcher desk with a big live map screen and working buttons (select / hold / go / horn / send home, E-STOP ALL, page selector, zoom, CBTC key, ACK, lamp test, cancel routes). Replaces the Dispatcher Board. Needs mains (120/240 V AC) plus 12 V instrument power. The full Control Center now has 30 tabs.
- **Moving-block signalling (CBTC)**: trains on a CBTC line run on a live limit of movement authority from the train ahead, with a braking curve; rear-end protection for player-driven trains; a driver cab display with target speed and distance to go.
- Signal box with a real interlocked 12-lever frame you pull by hand; every lever, gauge and button drawn on a model now works.
- Unified alarm manager, Alarm Annunciator and an Event Recorder with replay.
- 50 more signalling and operations features: turntables and traversers, movable bridges, banking engines, loco changeover, automatic coupling and turnback, diamonds and single-line sections, buffer stops, retarders, trip cocks, balises, cab acknowledge, signal batteries, a route conflict visualizer, signal sighting checker, radio repeaters, signal isolation, route macros, a safety supervisor, driver competency, fault diagnosis and a panel builder.

### Added - power and wiring
- **12 V control power** for (almost) every machine: Instrument Wire from a 12 V battery charger / UPS to each machine's modelled terminal box. Big machines also need real mains from the grid. No power = dark screens and dead buttons.
- Instrument wiring: Gauge Panel, 16-colour Instrument Wire, Bundled Cable, Grid Tap, Radio TX/RX, Wire Chase Wall (hidden wiring in walls), wired control terminals and Control Button instrument.
- Traction load flow with regenerative braking; neutral sections, load sharing, wayside energy storage, OHLE fault locator and recording.
- Tower wind turbines (stackable sections, nacelle yaws into a drifting wind); sun-tracking solar array.
- Burn-outs: converters fed over their rating fry, transformers melt down after repeated overheat trips, motors burn on a second overload.
- OpenComputers SCADA: grid control on the Data Link, a dashboard disk and an Auto Controller block. A public Panel API so other mods can carry real control panels.
- 26 industrial parts and parts-based recipes for every power machine, instrument and tool.

### Added - stations, freight and the world
- Freight contracts and the Freight Office (working drawers, filing cabinet, cupboard and a display shelf that shows its items).
- Walking passengers, night lighting, a working loco cab desk, a realistic sound pack and station voice announcements, railway career quest events.
- Station shops and a daily newspaper, fire / ambulance / police services, a live web train map, and a model railway table.
- Walk-in train interiors (seats, cafe, sleeper, toilet, racks), machine cabinet doors that open onto working internals.
- Inspection drones with a dock; snowplough, sandite and de-icer trains with a weather depot.
- Economy, companies, research, insurance, a regulator and much more (asset lifecycle, digital-twin simulation, yard planner, intermodal port, microgrids, production planner, and others).
- **Pride OS desk computers**: notepad, calculator, paint, games (snake, minesweeper, 2048, solitaire), railway status, terminal, music, settings with PIN.
- **Real CCTV**: live camera feeds (with automatic fallback to snapshots when live video fails), 9 camera types, monitors that merge into video walls, NVR recording and playback, a CCTV control desk.
- Batch 5: yard gantry crane; mail trains, sorting office and travelling post office; steam servicing depot; battery and hydrogen traction; road traffic with traffic signals and trams; ropeways and funiculars; cinematic camera and director desk; crew NPCs and ticket inspectors.
- Batch 6 (30 features): track laying machine, tunnel boring machine, ballast tamper, locomotive works, hi-rail truck; Pride Card, phone app, left-luggage lockers, baggage, park and ride; bus station, taxis, hotel, pub with kitchen, boarding lift and gap filler; rack railway, train ferry, motorail, garden railway, avalanche galleries; RCO beltpack, 250 t breakdown crane, flange lubricators, master clock, driver training simulator; grain elevator, oil tank farm, warehouse with forklifts, parcel lockers, holiday trains.
- Detailed Blockbench models for all the railway gear (sources in `blockbench/`).
- Test commands: `/irextras track`, `stock`, `drive`, `fill`; most systems have a `selftest`.

### Fixed
- A bare `%` in a digital display format no longer crashes the game.
- Gantry crane anti-sway now settles under load.
- Autopilot direction and train protection on long track pieces.
- Pride OS desktop icon columns no longer overlap; desk controls no longer swallow sneak-clicks.
- Train map contrast and glow; model lettering (missing Z, J, Q, / and % glyphs).
- Burnt cables and failed breakers are removed after the grid solve, not during it (server crash).
- A network that ran out of energy comes back when its sources refill.

## 0.6.0-beta - 2026-10-07

**Beta / development version.** The big new systems were tested in game on test rigs but not yet in long survival play, and **textures and models are not final** (they're still being reviewed by hand). Back up your world first. Bug reports are very welcome.

### Added - real electricity (Pride Rail power grid)
- Voltage levels from 12 V DC to 69 kV plus 600 / 750 / 1500 / 3000 V DC and 25 kV traction; each network solved every second for P, Q, S, power factor, current, I²R losses, voltage drop, efficiency and conductor temperature. Losses are real energy.
- Power cables you choose: copper / aluminium (1-300 mm²) or superconductor, single / 2-core DC / 3φ+N+PE / motor cable / busbar, LV / MV / HV insulation; undersized cables overheat and burn out, under-insulated ones flash over. Each kind looks different.
- Inverter (DC→AC) and DC-DC converter; converters have real primary (back) and secondary sides, kVA ratings, wrong-input faults and 150 % overload trips.
- Generators run up to speed with live frequency, synchroscope and sync-check relay, AUTO synchronising, and under-frequency / overload / reverse-power trips that can cascade into blackouts.
- Electric Motor with direct-on-line, star-delta, soft-starter or VFD starting (inrush, voltage dip, stall and thermal overload), HAND / OFF / AUTO, driving any mod's Forge Energy machine from its shaft.
- Prospective short-circuit current per network, breaker breaking capacity (10-63 kA), selective tripping; a breaker that can't break the fault fails violently.
- Real control panels on every grid machine (only the controls the real equipment has), control-room instruments (volt / amp / watt / var / PF / Hz / temperature meters, screen, lamp), Multimeter / clamp meter, smart energy meter.
- Lockout padlock + danger tag, electrician's screwdriver (settings, off-circuit taps, zap when live), Unit Substation Kit.

### Added - railway
- Pride Rail: 40 trains (monorails, maglevs, subways, high-speed) with Real / Pride / Trans liveries, walk-through interiors, automatic doors, platform screen doors, whole-train items and `/irextras consist`.
- Monorail beams, maglev guideways and third rail as live power rails; redesigned overhead line.
- Orders and profit, Railway Control Center, maintenance and wear, 4 station styles, industries with supply chains, signal-box programming, NX route-setting desk, Settings Console on every block.

### Fixed
- Client disconnect with long train names; seat z-fighting; car gaps; flat lighting for moved lineside pieces; many model UV issues.
- A network that ran out of energy now comes back when its sources refill.
- Burnt-out cables / failed breakers no longer crash the server mid-solve.
- Cables never connect into a machine's control panel (old builds keep working).

All notable changes to Immersive Railroading Extras. This project is in **alpha**; versions
before 1.0 may change behaviour between releases.

Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [0.5.2] - 2026-09-21

### Added
- **Timetable planning layer.** A scheduler that plans services on paper before a train
  moves, so conflicts are found up front instead of on the rails.
  - `Timetable` — named services on a line, each with a first departure, a repeat headway
    and a list of calls (arrive/depart offsets from departure). Saved to NBT with the world.
  - `TimeSpaceMap` — reserves each piece of track for a time window and reports clashes,
    with a headway pad so two trains are never planned nose-to-tail.
  - `Scheduler` — plans a run, and when it clashes pushes the departure later and retries
    (up to 20 minutes, 24 attempts) rather than giving up. Also plans **meets**: where two
    opposing services share a stretch of single track, it picks a passing place, preferring
    the middle of the shared run.
  - `Recurrence` — the repeat maths on its own, with no Minecraft imports, so it can be
    reasoned about and tested directly.
  - Ships with 23 self-check assertions covering the scheduling invariants.
- **Gantry tower parts.** Build a signal gantry tower by hand, any shape you like:
  - **Gantry Tower Leg** — steel lattice, climbable like a ladder.
  - **Gantry Walkway** — grating you can actually stand on.
  - **Gantry Handrail** — uses a 1.5-block collision box, the same trick vanilla fences use,
    so Minecraft's Auto-Jump cannot hop over it and drop you off the deck.
- **Gantry Radio Mast** — a slim lineside mast with cross elements and a dish. Rotates to
  four facings, stacks for a taller mast, and is decoration only: it changes no signalling.

### Fixed
- The mod reported version `0.5.0` in the mod list while the jar was named `0.5.1`. The
  `@Mod` annotation and `mod_version` are now kept in step.

## [0.5.1] - 2026-09-15

### Changed
- First round of in-game testing. Signals, grade crossings, track circuits and the defect
  detector react to trains. The Dispatcher Board and Rail Map open and scan. Driverless
  trains stop at stations.

### Added
- `/irextras status` command.

## [0.5.0] - 2026-09-14

### Added
- First alpha release: driverless trains (line / shuttle / on-call / send), the ticket
  machine and tickets that call trains, CTC entrance–exit routes with interlocking, train
  protection, settable speed signs, the arrivals board, the talking defect detector, an
  OpenComputers `component.railroad` API, and Blockbench models throughout.
