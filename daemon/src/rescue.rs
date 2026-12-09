//! Bootloop rescue (sovereignd v0.9.0, systemless track).
//!
//! Runs at post-fs-data, BEFORE any module code, on every boot:
//!
//!   1. `degraded` flag present        -> skip modules (sticky until cleared)
//!   2. `skip_modules` flag file       -> enter rescue, consume the file
//!   3. volume-down held               -> enter rescue
//!   4. boot counter >= 3 or unreadable -> enter rescue
//!   5. otherwise: counter + 1 (fsync'd), then run modules
//!
//! Entering rescue: write rescue.json (reason, time, suspect module,
//! the list of modules rescue turned off), write `degraded`, write a
//! `disable` file into every enabled module, then reset the counter,
//! drop the breadcrumb and consume flag files. The order is crash-safe:
//! a crash part-way leaves the trigger in place, so the next boot
//! repeats the same rescue.
//!
//! Boot OK (`sovereignd --boot-ok`, 60 s after sys.boot_completed with
//! the same system_server pid): counter -> 0, breadcrumb dropped.
//!
//! Breadcrumb: before each module step a one-line note
//! (`step <stage> <id>`) is written and fsync'd; after a whole phase,
//! `done <phase>`. A boot that never reaches boot-ok leaves its last
//! note behind, and the next rescue records it as the suspect.
//!
//! post-fs-data script time limits: 10 s per script, then SIGTERM to
//! the script's whole process group, 2 s grace, then SIGKILL to the
//! group. The stage as a whole gets 30 s; once it is spent, remaining
//! scripts are skipped. init waits forever on our post-fs-data exec,
//! so this budget is the only thing between a hung script and a
//! frozen boot. A module whose post-fs-data.sh times out on 2 boots in
//! a row is disabled.
//!
//! State lives in /metadata/sovereign (mounted early, survives /data
//! trouble); <state-dir>/rescue (/data/adb/sovereign/rescue by
//! default) is the fallback when the primary is not writable. `degraded` and `skip_modules` are honored
//! in EITHER directory. The Pixel 7 has no /cache partition.
//!
//! Modules themselves stay under the engine root
//! (/data/adb/sovereign/modules); this file only ever flips their
//! `disable` flags through modules.rs.

use crate::json::Json;
use crate::modules;
use std::fs::{self, File, OpenOptions};
use std::io::{self, Read, Write};
use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
use std::os::unix::io::AsRawFd;
use std::os::unix::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

pub const PRIMARY_DIR: &str = "/metadata/sovereign";

pub const COUNTER_FILE: &str = "boot_count";
pub const DEGRADED_FILE: &str = "degraded";
/// Stage 2 of the tiered bootloop guard: root OFF (rescue-only). Set when
/// the phone keeps failing to boot even with modules disabled (Stage 1 =
/// `degraded`). Sticky until the user re-enables root (`rescue-clear`).
pub const HARD_DEGRADED_FILE: &str = "hard_degraded";
pub const FLAG_FILE: &str = "skip_modules";
pub const BREADCRUMB_FILE: &str = "breadcrumb";
pub const RECORD_FILE: &str = "rescue.json";
pub const RECORD_PREV_FILE: &str = "rescue-last.json";
pub const STREAK_FILE: &str = "pfd_timeouts";
pub const TIMEOUT_DISABLED_FILE: &str = "timeout_disabled";
pub const KMSG_FILE: &str = "last_kmsg.txt";
pub const PSTORE_CONSOLE: &str = "/sys/fs/pstore/console-ramoops-0";
pub const INPUT_DIR: &str = "/dev/input";
pub const PROC_DIR: &str = "/proc";

/// Failed boots (boots that ran modules and never reached boot-ok)
/// before the next boot enters rescue.
pub const TRIP_THRESHOLD: u32 = 3;
pub const STABILITY_WINDOW: Duration = Duration::from_secs(60);
pub const VOLKEY_WINDOW: Duration = Duration::from_millis(1500);
pub const VOLKEY_POLL: Duration = Duration::from_millis(100);
pub const PFD_SCRIPT_LIMIT: Duration = Duration::from_secs(10);
pub const PFD_KILL_GRACE: Duration = Duration::from_secs(2);
pub const PFD_STAGE_BUDGET: Duration = Duration::from_secs(30);
/// Consecutive boots a module's post-fs-data.sh may time out before
/// the module is disabled.
pub const TIMEOUT_STREAK_DISABLE: u32 = 2;
pub const KMSG_CAP: usize = 1024 * 1024;

// ---------------------------------------------------------------------------
// Durable small-file writes: tmp + fsync + rename + fsync(dir). A
// crash leaves either the old file or the new one, never a torn one.
// ---------------------------------------------------------------------------

fn sync_dir(dir: &Path) {
    if let Ok(d) = File::open(dir) {
        let _ = d.sync_all();
    }
}

fn write_durable(dir: &Path, name: &str, bytes: &[u8]) -> io::Result<()> {
    fs::create_dir_all(dir)?;
    let tmp = dir.join(format!("{}.tmp", name));
    {
        let mut f = File::create(&tmp)?;
        f.write_all(bytes)?;
        let _ = fs::set_permissions(&tmp, fs::Permissions::from_mode(0o600));
        f.sync_all()?;
    }
    fs::rename(&tmp, dir.join(name))?;
    sync_dir(dir);
    Ok(())
}

fn remove_durable(dir: &Path, name: &str) -> io::Result<()> {
    match fs::remove_file(dir.join(name)) {
        Ok(()) => {
            sync_dir(dir);
            Ok(())
        }
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(()),
        Err(e) => Err(e),
    }
}

// ---------------------------------------------------------------------------
// Where rescue state lives
// ---------------------------------------------------------------------------

#[derive(Debug, Clone)]
pub struct RescueDirs {
    pub primary: PathBuf,
    pub fallback: PathBuf,
}

impl RescueDirs {
    pub fn both(&self) -> [&Path; 2] {
        [self.primary.as_path(), self.fallback.as_path()]
    }

    /// The directory this boot keeps its counter, breadcrumb and
    /// record in: the primary when a write probe succeeds there,
    /// otherwise the fallback.
    pub fn select(&self, log: &dyn Fn(&str)) -> PathBuf {
        if probe_writable(&self.primary) {
            return self.primary.clone();
        }
        log(&format!(
            "rescue: {} not writable; using fallback {}",
            self.primary.display(),
            self.fallback.display()
        ));
        let _ = fs::create_dir_all(&self.fallback);
        let _ = fs::set_permissions(&self.fallback, fs::Permissions::from_mode(0o700));
        self.fallback.clone()
    }
}

fn probe_writable(dir: &Path) -> bool {
    if fs::create_dir_all(dir).is_err() {
        return false;
    }
    let _ = fs::set_permissions(dir, fs::Permissions::from_mode(0o700));
    write_durable(dir, ".probe", b"").is_ok() && fs::remove_file(dir.join(".probe")).is_ok()
}

pub fn is_degraded(dirs: &RescueDirs) -> bool {
    dirs.both().iter().any(|d| d.join(DEGRADED_FILE).exists())
}

/// Stage 2 latch: the phone kept failing to boot even with modules off, so
/// root was turned off entirely. Sticky until `rescue-clear`.
pub fn is_hard_degraded(dirs: &RescueDirs) -> bool {
    dirs.both().iter().any(|d| d.join(HARD_DEGRADED_FILE).exists())
}

pub fn flag_present(dirs: &RescueDirs) -> bool {
    dirs.both().iter().any(|d| d.join(FLAG_FILE).exists())
}

/// The app's "next boot safe" switch (and the adb route during a
/// slow loop): write the skip_modules flag file.
pub fn arm_skip_next_boot(dir: &Path) -> io::Result<()> {
    write_durable(dir, FLAG_FILE, b"1\n")
}

// ---------------------------------------------------------------------------
// Boot counter
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum CounterRead {
    Missing,
    Value(u32),
    Corrupt,
}

pub fn read_counter(dir: &Path) -> CounterRead {
    match fs::read_to_string(dir.join(COUNTER_FILE)) {
        Ok(text) => match text.trim().parse::<u32>() {
            Ok(n) => CounterRead::Value(n),
            Err(_) => CounterRead::Corrupt,
        },
        Err(e) if e.kind() == io::ErrorKind::NotFound => CounterRead::Missing,
        Err(_) => CounterRead::Corrupt,
    }
}

pub fn write_counter(dir: &Path, n: u32) -> io::Result<()> {
    write_durable(dir, COUNTER_FILE, format!("{}\n", n).as_bytes())
}

// ---------------------------------------------------------------------------
// The decision — pure, so every ordering is unit-tested.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Trigger {
    FlagFile,
    VolumeDown,
    Counter(u32),
    CounterUnreadable,
}

impl Trigger {
    pub fn reason(&self) -> &'static str {
        match self {
            Trigger::FlagFile => "flag-file",
            Trigger::VolumeDown => "volume-down",
            Trigger::Counter(_) => "boot-counter",
            Trigger::CounterUnreadable => "counter-unreadable",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Inputs {
    /// Stage 2 latch: root off (rescue-only). Checked first.
    pub hard_degraded: bool,
    /// Stage 1 latch: modules off, root kept.
    pub degraded: bool,
    pub flag_file: bool,
    pub volume_down: bool,
    pub counter: CounterRead,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Decision {
    /// Stage 0 (healthy): run modules; this boot is attempt `next_count`.
    RunModules { next_count: u32 },
    /// Stage 1 (modules off, root kept): skip modules, but keep counting
    /// so a run of failures with modules already off can escalate.
    StayDegraded { next_count: u32 },
    /// Stage 0 -> Stage 1: too many failed boots; disable modules, keep root.
    EnterRescue(Trigger),
    /// Stage 1 -> Stage 2: still failing with modules off; turn root OFF.
    EscalateHard(Trigger),
    /// Stage 2 (root off): rescue-only; nothing to run, stay latched.
    StayHardDegraded,
}

pub fn decide(i: &Inputs) -> Decision {
    // Stage 2 wins: root is already off, sticky until re-enabled.
    if i.hard_degraded {
        return Decision::StayHardDegraded;
    }
    // Stage 1: modules already off, root kept. Keep counting failed boots;
    // if they keep failing even with modules off, the fault is not a module,
    // so escalate to Stage 2 (root off).
    if i.degraded {
        return match i.counter {
            CounterRead::Corrupt => Decision::EscalateHard(Trigger::CounterUnreadable),
            CounterRead::Value(n) if n >= TRIP_THRESHOLD => {
                Decision::EscalateHard(Trigger::Counter(n))
            }
            CounterRead::Value(n) => Decision::StayDegraded { next_count: n + 1 },
            CounterRead::Missing => Decision::StayDegraded { next_count: 1 },
        };
    }
    // Stage 0: healthy. An explicit flag/gesture or too many failed boots
    // drops to Stage 1 (modules off, root kept).
    if i.flag_file {
        return Decision::EnterRescue(Trigger::FlagFile);
    }
    if i.volume_down {
        return Decision::EnterRescue(Trigger::VolumeDown);
    }
    match i.counter {
        CounterRead::Corrupt => Decision::EnterRescue(Trigger::CounterUnreadable),
        CounterRead::Value(n) if n >= TRIP_THRESHOLD => Decision::EnterRescue(Trigger::Counter(n)),
        CounterRead::Value(n) => Decision::RunModules { next_count: n + 1 },
        CounterRead::Missing => Decision::RunModules { next_count: 1 },
    }
}

// ---------------------------------------------------------------------------
// Breadcrumb
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Stage {
    Props,
    Mounts,
    PostFsData,
    ServiceStart,
}

impl Stage {
    pub fn as_str(self) -> &'static str {
        match self {
            Stage::Props => "props",
            Stage::Mounts => "mounts",
            Stage::PostFsData => "post-fs-data",
            Stage::ServiceStart => "service-start",
        }
    }

    pub fn parse(s: &str) -> Option<Stage> {
        match s {
            "props" => Some(Stage::Props),
            "mounts" => Some(Stage::Mounts),
            "post-fs-data" => Some(Stage::PostFsData),
            "service-start" => Some(Stage::ServiceStart),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Phase {
    PostFsData,
    Service,
}

impl Phase {
    pub fn as_str(self) -> &'static str {
        match self {
            Phase::PostFsData => "post-fs-data",
            Phase::Service => "service",
        }
    }

    pub fn parse(s: &str) -> Option<Phase> {
        match s {
            "post-fs-data" => Some(Phase::PostFsData),
            "service" => Some(Phase::Service),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub enum Breadcrumb {
    Step { id: String, stage: Stage },
    PhaseDone(Phase),
}

pub fn mark_step(dir: &Path, id: &str, stage: Stage) -> io::Result<()> {
    write_durable(
        dir,
        BREADCRUMB_FILE,
        format!("step {} {}\n", stage.as_str(), id).as_bytes(),
    )
}

pub fn mark_phase_done(dir: &Path, phase: Phase) -> io::Result<()> {
    write_durable(dir, BREADCRUMB_FILE, format!("done {}\n", phase.as_str()).as_bytes())
}

pub fn parse_breadcrumb(text: &str) -> Option<Breadcrumb> {
    let parts: Vec<&str> = text.split_whitespace().collect();
    match parts.as_slice() {
        ["step", stage, id] if modules::valid_module_id(id) => Some(Breadcrumb::Step {
            id: id.to_string(),
            stage: Stage::parse(stage)?,
        }),
        ["done", phase] => Some(Breadcrumb::PhaseDone(Phase::parse(phase)?)),
        _ => None,
    }
}

pub fn read_breadcrumb(dir: &Path) -> Option<Breadcrumb> {
    parse_breadcrumb(&fs::read_to_string(dir.join(BREADCRUMB_FILE)).ok()?)
}

// ---------------------------------------------------------------------------
// The rescue record (rescue.json)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq)]
pub struct RescueRecord {
    pub reason: String,
    pub at: i64,
    /// Boots that ran modules and never reached boot-ok.
    pub failed_boots: u32,
    /// The step the last failed boot had started and not finished.
    pub suspect: Option<(String, Stage)>,
    /// Set instead of a suspect when the last failed boot finished a
    /// whole phase: every module ran, the failure came later.
    pub completed_phase: Option<Phase>,
    /// Modules rescue turned off (the user's own disables excluded).
    pub auto_disabled: Vec<String>,
    pub kmsg_saved: bool,
}

fn opt_str(v: Option<&str>) -> Json {
    match v {
        Some(s) => Json::Str(s.to_string()),
        None => Json::Null,
    }
}

pub fn record_to_json(r: &RescueRecord) -> Json {
    Json::Object(vec![
        ("version".to_string(), Json::Int(1)),
        ("reason".to_string(), Json::Str(r.reason.clone())),
        ("at".to_string(), Json::Int(r.at)),
        ("failed_boots".to_string(), Json::Int(r.failed_boots as i64)),
        (
            "suspect_id".to_string(),
            opt_str(r.suspect.as_ref().map(|(id, _)| id.as_str())),
        ),
        (
            "suspect_stage".to_string(),
            opt_str(r.suspect.as_ref().map(|(_, st)| st.as_str())),
        ),
        (
            "completed_phase".to_string(),
            opt_str(r.completed_phase.map(|p| p.as_str())),
        ),
        (
            "auto_disabled".to_string(),
            Json::Array(r.auto_disabled.iter().map(|s| Json::Str(s.clone())).collect()),
        ),
        ("kmsg_saved".to_string(), Json::Bool(r.kmsg_saved)),
    ])
}

pub fn record_from_json(text: &str) -> Option<RescueRecord> {
    let root = Json::parse(text).ok()?;
    if root.get("version").and_then(Json::as_int) != Some(1) {
        return None;
    }
    let s = |k: &str| root.get(k).and_then(Json::as_str).map(|v| v.to_string());
    let suspect_stage = s("suspect_stage").as_deref().and_then(Stage::parse);
    let suspect = match (s("suspect_id"), suspect_stage) {
        (Some(id), Some(stage)) if modules::valid_module_id(&id) => Some((id, stage)),
        _ => None,
    };
    let completed_phase = s("completed_phase").as_deref().and_then(Phase::parse);
    let auto_disabled: Vec<String> = root
        .get("auto_disabled")
        .and_then(Json::as_array)
        .map(|a| {
            a.iter()
                .filter_map(|j| j.as_str())
                .filter(|id| modules::valid_module_id(id))
                .map(|id| id.to_string())
                .collect()
        })
        .unwrap_or_default();
    let failed = root.get("failed_boots").and_then(Json::as_int).unwrap_or(0);
    Some(RescueRecord {
        reason: s("reason").unwrap_or_default(),
        at: root.get("at").and_then(Json::as_int).unwrap_or(0),
        failed_boots: if failed < 0 { 0 } else { failed.min(u32::MAX as i64) as u32 },
        suspect,
        completed_phase,
        auto_disabled,
        kmsg_saved: root.get("kmsg_saved").and_then(Json::as_bool).unwrap_or(false),
    })
}

/// The current rescue record, from whichever rescue dir holds one.
pub fn read_record(dirs: &RescueDirs) -> Option<(PathBuf, RescueRecord)> {
    for d in dirs.both() {
        if let Ok(text) = fs::read_to_string(d.join(RECORD_FILE)) {
            if let Some(r) = record_from_json(&text) {
                return Some((d.to_path_buf(), r));
            }
        }
    }
    None
}

/// Keep the END of the previous boot's kernel console — the crash is
/// at the bottom.
pub fn copy_tail(src: &Path, dir: &Path, name: &str, cap: usize) -> io::Result<()> {
    let mut data = Vec::new();
    File::open(src)?.take((cap as u64) * 8).read_to_end(&mut data)?;
    let start = data.len().saturating_sub(cap);
    write_durable(dir, name, &data[start..])
}

// ---------------------------------------------------------------------------
// post-fs-data entry point
// ---------------------------------------------------------------------------

pub struct Ctx<'a> {
    pub dirs: &'a RescueDirs,
    /// The selected state dir for this boot (RescueDirs::select).
    pub dir: &'a Path,
    /// The Module Engine root (modules live in <engine_root>/modules).
    pub engine_root: &'a Path,
    /// pstore console of the previous boot; None skips the copy.
    pub pstore: Option<&'a Path>,
    pub log: &'a dyn Fn(&str),
}

#[derive(Debug, Clone, PartialEq)]
pub struct PreModules {
    pub run_modules: bool,
    pub entered: Option<RescueRecord>,
}

pub fn enter_rescue(
    ctx: &Ctx,
    trigger: Trigger,
    failed_boots: u32,
    prev: Option<Breadcrumb>,
    now: i64,
) -> RescueRecord {
    let log = ctx.log;
    let enabled: Vec<String> = modules::installed_ids(ctx.engine_root)
        .into_iter()
        .filter(|id| {
            modules::read_module_state(ctx.engine_root, id)
                .map(|s| s.enabled)
                .unwrap_or(false)
        })
        .collect();
    let kmsg_saved = match ctx.pstore {
        Some(p) if p.exists() => copy_tail(p, ctx.dir, KMSG_FILE, KMSG_CAP).is_ok(),
        _ => false,
    };
    let (suspect, completed_phase) = match prev {
        Some(Breadcrumb::Step { id, stage }) => (Some((id, stage)), None),
        Some(Breadcrumb::PhaseDone(p)) => (None, Some(p)),
        None => (None, None),
    };
    let record = RescueRecord {
        reason: trigger.reason().to_string(),
        at: now,
        failed_boots,
        suspect,
        completed_phase,
        auto_disabled: enabled.clone(),
        kmsg_saved,
    };

    // 1. The record first, so the list of modules rescue is about to
    //    turn off is on disk before any of them is touched.
    let record_text = record_to_json(&record).to_compact_string();
    if let Err(e) = write_durable(ctx.dir, RECORD_FILE, record_text.as_bytes()) {
        log(&format!("rescue: writing {} failed: {}", RECORD_FILE, e));
    }
    // 2. The sticky flag; try the other dir if the selected one fails.
    let flag_text = format!("{}\n", record.reason);
    let mut flagged = write_durable(ctx.dir, DEGRADED_FILE, flag_text.as_bytes()).is_ok();
    if !flagged {
        for d in ctx.dirs.both() {
            if d != ctx.dir && write_durable(d, DEGRADED_FILE, flag_text.as_bytes()).is_ok() {
                flagged = true;
                break;
            }
        }
    }
    if !flagged {
        log("rescue: could not write the degraded flag anywhere; modules are still being disabled");
    }
    // 3. Disable every enabled module. These flags live with the
    //    modules on /data, so they hold even if both flag writes failed.
    for id in &enabled {
        if let Err(e) = modules::set_enabled(ctx.engine_root, id, false) {
            log(&format!("rescue: disabling {} failed: {}", id, e));
        }
    }
    // 4. Only now clear the trigger inputs.
    if let Err(e) = write_counter(ctx.dir, 0) {
        log(&format!("rescue: counter reset failed: {}", e));
    }
    let _ = remove_durable(ctx.dir, BREADCRUMB_FILE);
    for d in ctx.dirs.both() {
        let _ = remove_durable(d, FLAG_FILE);
    }
    log(&format!(
        "rescue: ENTERED ({}); failed_boots={} suspect={} disabled=[{}]",
        record.reason,
        failed_boots,
        match (&record.suspect, record.completed_phase) {
            (Some((id, st)), _) => format!("{} at {}", id, st.as_str()),
            (None, Some(p)) => format!("none (all modules finished {})", p.as_str()),
            (None, None) => "none".to_string(),
        },
        record.auto_disabled.join(",")
    ));
    record
}

/// Stage 1 -> Stage 2: the phone kept failing even with modules off, so the
/// fault is not a module. Turn root off (write the `hard_degraded` latch) and
/// reset the counter. Modules were already disabled when Stage 1 was entered,
/// so there is nothing more to turn off here. Sticky until `rescue-clear`.
pub fn enter_hard_rescue(ctx: &Ctx, trigger: Trigger, failed_boots: u32, now: i64) {
    let log = ctx.log;
    let flag_text = format!("{} failed_boots={} at={}\n", trigger.reason(), failed_boots, now);
    let mut flagged = write_durable(ctx.dir, HARD_DEGRADED_FILE, flag_text.as_bytes()).is_ok();
    if !flagged {
        for d in ctx.dirs.both() {
            if d != ctx.dir && write_durable(d, HARD_DEGRADED_FILE, flag_text.as_bytes()).is_ok() {
                flagged = true;
                break;
            }
        }
    }
    if !flagged {
        log("rescue: could not write the hard_degraded flag anywhere; root stays on this boot");
    }
    if let Err(e) = write_counter(ctx.dir, 0) {
        log(&format!("rescue: counter reset failed: {}", e));
    }
    log(&format!(
        "rescue: ESCALATED to Stage 2 (root OFF); still failing with modules off ({}); failed_boots={}",
        trigger.reason(),
        failed_boots
    ));
}

/// The whole post-fs-data rescue step. `volume_down` comes from
/// volume_down_held() on the device and is injected so tests are
/// hermetic.
pub fn pre_modules(ctx: &Ctx, volume_down: bool, now: i64) -> PreModules {
    let log = ctx.log;
    let inputs = Inputs {
        hard_degraded: is_hard_degraded(ctx.dirs),
        degraded: is_degraded(ctx.dirs),
        flag_file: flag_present(ctx.dirs),
        volume_down,
        counter: read_counter(ctx.dir),
    };
    match decide(&inputs) {
        Decision::StayHardDegraded => {
            // Stage 2: root is off; modules stay off too. Nothing to run.
            for d in ctx.dirs.both() {
                let _ = remove_durable(d, FLAG_FILE);
            }
            log("rescue: hard_degraded (Stage 2); root off, modules skipped until root is re-enabled");
            PreModules {
                run_modules: false,
                entered: None,
            }
        }
        Decision::EscalateHard(trigger) => {
            let failed = match inputs.counter {
                CounterRead::Value(n) => n,
                _ => 0,
            };
            enter_hard_rescue(ctx, trigger, failed, now);
            PreModules {
                run_modules: false,
                entered: None,
            }
        }
        Decision::StayDegraded { next_count } => {
            // Stage 1: modules off, root kept. Keep counting so a run of
            // failures with modules already off escalates to Stage 2.
            for d in ctx.dirs.both() {
                let _ = remove_durable(d, FLAG_FILE);
            }
            if let Err(e) = write_counter(ctx.dir, next_count) {
                // A counter that cannot be saved cannot escalate: fail toward
                // stability by turning root off now.
                log(&format!("rescue: degraded counter write failed ({}); escalating to Stage 2", e));
                enter_hard_rescue(ctx, Trigger::CounterUnreadable, 0, now);
                return PreModules {
                    run_modules: false,
                    entered: None,
                };
            }
            log(&format!(
                "rescue: degraded (Stage 1); modules off, root kept; boot attempt {}",
                next_count
            ));
            PreModules {
                run_modules: false,
                entered: None,
            }
        }
        Decision::EnterRescue(trigger) => {
            let failed = match inputs.counter {
                CounterRead::Value(n) => n,
                _ => 0,
            };
            let prev = read_breadcrumb(ctx.dir);
            let rec = enter_rescue(ctx, trigger, failed, prev, now);
            PreModules {
                run_modules: false,
                entered: Some(rec),
            }
        }
        Decision::RunModules { next_count } => {
            if let Err(e) = write_counter(ctx.dir, next_count) {
                // A counter that cannot be saved cannot protect this
                // boot: fail toward stability.
                log(&format!("rescue: counter write failed ({}); entering rescue", e));
                let prev = read_breadcrumb(ctx.dir);
                let rec = enter_rescue(ctx, Trigger::CounterUnreadable, 0, prev, now);
                return PreModules {
                    run_modules: false,
                    entered: Some(rec),
                };
            }
            // The previous breadcrumb only matters when entering
            // rescue; start this boot's trail clean.
            let _ = remove_durable(ctx.dir, BREADCRUMB_FILE);
            log(&format!("rescue: boot attempt {} — running modules", next_count));
            PreModules {
                run_modules: true,
                entered: None,
            }
        }
    }
}

// ---------------------------------------------------------------------------
// The two boot steps, shared by `sovereignd --post-fs-data` (systemless:
// init runs it) and the daemon's own startup when no post-fs-data hook
// ran this boot (vendor-seat hosting).
// ---------------------------------------------------------------------------

pub const PFD_MARKER_FILE: &str = "pfd_boot_id";
pub const BOOT_ID_PATH: &str = "/proc/sys/kernel/random/boot_id";

fn read_boot_id(boot_id_path: &Path) -> Option<String> {
    let id = fs::read_to_string(boot_id_path).ok()?.trim().to_string();
    if id.is_empty() {
        None
    } else {
        Some(id)
    }
}

/// Record that the post-fs-data step ran during THIS boot (the
/// kernel's boot_id changes on every boot).
pub fn mark_pfd_ran(dir: &Path, boot_id_path: &Path) -> io::Result<()> {
    let id = read_boot_id(boot_id_path)
        .ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "boot_id unreadable"))?;
    write_durable(dir, PFD_MARKER_FILE, format!("{}\n", id).as_bytes())
}

pub fn pfd_ran_this_boot(dirs: &RescueDirs, boot_id_path: &Path) -> bool {
    let id = match read_boot_id(boot_id_path) {
        Some(i) => i,
        None => return false,
    };
    dirs.both().iter().any(|d| {
        fs::read_to_string(d.join(PFD_MARKER_FILE))
            .map(|t| t.trim() == id)
            .unwrap_or(false)
    })
}

/// Step 1a: mark this boot, then the rescue decision. Fast (the
/// volume-key window is the longest part, and the caller samples it).
pub fn begin_post_fs_data(ctx: &Ctx, volume_down: bool, now: i64, boot_id_path: &Path) -> PreModules {
    if let Err(e) = mark_pfd_ran(ctx.dir, boot_id_path) {
        (ctx.log)(&format!("rescue: could not mark the post-fs-data step: {}", e));
    }
    pre_modules(ctx, volume_down, now)
}

/// Step 1b: module phase 1 with breadcrumbs and the stage budget,
/// then the timeout streaks and the phase-done note.
pub fn run_post_fs_data_modules(
    ctx: &Ctx,
    ledger: &mut modules::Ledger,
    run_modules: bool,
    now: i64,
    exec: &dyn modules::BootExec,
    budget: StageBudget,
    clock: &dyn Fn() -> Instant,
) -> modules::BootReport {
    let step = |id: &str, stage: Stage| {
        if let Err(e) = mark_step(ctx.dir, id, stage) {
            (ctx.log)(&format!("rescue: breadcrumb write failed: {}", e));
        }
    };
    let limit = || budget.next_limit(clock());
    let hooks = modules::BootHooks {
        step: &step,
        script_limit: &limit,
    };
    let report = modules::run_post_fs_data(ctx.engine_root, !run_modules, ledger, ctx.log, exec, &hooks);
    if run_modules {
        record_pfd_outcomes(ctx.dir, ctx.engine_root, &report.pfd_outcomes, now, ctx.log);
        if let Err(e) = mark_phase_done(ctx.dir, Phase::PostFsData) {
            (ctx.log)(&format!("rescue: breadcrumb write failed: {}", e));
        }
    }
    report
}

/// Step 2: module phase 2 (service.sh) with breadcrumbs.
pub fn service_step(ctx: &Ctx, degraded: bool, exec: &dyn modules::BootExec) -> modules::BootReport {
    let step = |id: &str, stage: Stage| {
        if let Err(e) = mark_step(ctx.dir, id, stage) {
            (ctx.log)(&format!("rescue: breadcrumb write failed: {}", e));
        }
    };
    let no_limit = || -> Option<Duration> { None };
    let hooks = modules::BootHooks {
        step: &step,
        script_limit: &no_limit,
    };
    let report = modules::run_service(ctx.engine_root, degraded, ctx.log, exec, &hooks);
    if !degraded {
        if let Err(e) = mark_phase_done(ctx.dir, Phase::Service) {
            (ctx.log)(&format!("rescue: breadcrumb write failed: {}", e));
        }
    }
    report
}

/// Modules disabled by the two-timeouts rule, oldest first.
pub fn timeout_disabled(dir: &Path) -> Vec<String> {
    fs::read_to_string(dir.join(TIMEOUT_DISABLED_FILE))
        .unwrap_or_default()
        .lines()
        .filter_map(|l| l.split_whitespace().next())
        .filter(|id| modules::valid_module_id(id))
        .map(|id| id.to_string())
        .collect()
}

/// The rescue-status verb's body.
pub fn status_json(dirs: &RescueDirs, dir: &Path) -> Json {
    let count = match read_counter(dir) {
        CounterRead::Value(n) => Json::Int(n as i64),
        CounterRead::Missing => Json::Int(0),
        CounterRead::Corrupt => Json::Null,
    };
    let record = match read_record(dirs) {
        Some((_, r)) => record_to_json(&r),
        None => Json::Null,
    };
    Json::Object(vec![
        ("degraded".to_string(), Json::Bool(is_degraded(dirs))),
        ("boot_count".to_string(), count),
        ("skip_next_boot".to_string(), Json::Bool(flag_present(dirs))),
        ("state_dir".to_string(), Json::Str(dir.display().to_string())),
        ("record".to_string(), record),
        (
            "timeout_disabled".to_string(),
            Json::Array(timeout_disabled(dir).into_iter().map(Json::Str).collect()),
        ),
    ])
}

// ---------------------------------------------------------------------------
// Boot OK (60 s after sys.boot_completed)
// ---------------------------------------------------------------------------

/// The boot counts as good when boot completed is still set after the
/// stability window AND system_server is the same process it was at
/// the start of the window (a crash restarts it with a new pid).
///
/// When the pid cannot be read at EITHER sample (an SELinux denial on
/// system_server's /proc entry, say), the check falls back to boot
/// completed alone: a denial must not turn every fourth boot into a
/// false rescue. Readable once but not the other time counts as a
/// restart.
pub fn stable(before_pid: Option<u32>, after_pid: Option<u32>, completed_after: bool) -> bool {
    if !completed_after {
        return false;
    }
    match (before_pid, after_pid) {
        (None, None) => true,
        (b, a) => b.is_some() && b == a,
    }
}

/// Everything the boot-OK watcher reads, injectable for tests.
pub struct BootWatch<'a> {
    /// sys.boot_completed == 1? None when it cannot be read at all.
    pub completed: &'a dyn Fn() -> Option<bool>,
    pub system_server: &'a dyn Fn() -> Option<u32>,
    pub sleep: &'a dyn Fn(Duration),
    pub poll: Duration,
    pub window: Duration,
    /// Give up waiting for boot completed after this long; the
    /// counter is then left as is (a boot that never completes is a
    /// failed boot).
    pub max_wait: Duration,
}

pub const BOOT_WAIT_POLL: Duration = Duration::from_secs(2);
pub const BOOT_WAIT_MAX: Duration = Duration::from_secs(15 * 60);

/// Wait for sys.boot_completed, then the stability window, then
/// reset the counter if the boot held. Returns whether it reset.
pub fn watch_boot_ok(dir: &Path, w: &BootWatch, log: &dyn Fn(&str)) -> bool {
    let mut waited = Duration::ZERO;
    let mut unreadable_logged = false;
    loop {
        match (w.completed)() {
            Some(true) => break,
            Some(false) => {}
            None => {
                if !unreadable_logged {
                    log("rescue: sys.boot_completed unreadable (getprop failed); still waiting");
                    unreadable_logged = true;
                }
            }
        }
        if waited >= w.max_wait {
            log("rescue: boot never confirmed completed; counter NOT reset");
            return false;
        }
        (w.sleep)(w.poll);
        waited += w.poll;
    }
    let before = (w.system_server)();
    (w.sleep)(w.window);
    let after = (w.system_server)();
    if before.is_none() && after.is_none() {
        log("rescue: system_server pid unreadable; stability judged on boot_completed alone");
    }
    let ok = stable(before, after, (w.completed)() == Some(true));
    boot_ok(dir, ok, log)
}

pub fn boot_ok(dir: &Path, is_stable: bool, log: &dyn Fn(&str)) -> bool {
    if !is_stable {
        log("rescue: boot did not stay up through the stability window; counter kept");
        return false;
    }
    if let Err(e) = write_counter(dir, 0) {
        log(&format!("rescue: boot-ok counter reset failed: {}", e));
        return false;
    }
    let _ = remove_durable(dir, BREADCRUMB_FILE);
    log("rescue: boot OK; counter reset");
    true
}

/// The pid whose cmdline's first argument is exactly `name`.
pub fn find_pid_by_cmdline(proc_root: &Path, name: &str) -> Option<u32> {
    let rd = fs::read_dir(proc_root).ok()?;
    for e in rd.flatten() {
        let pid = match e.file_name().to_str().and_then(|s| s.parse::<u32>().ok()) {
            Some(p) => p,
            None => continue,
        };
        if let Ok(cmd) = fs::read(e.path().join("cmdline")) {
            let first = cmd.split(|b| *b == 0).next().unwrap_or(&[]);
            if first == name.as_bytes() {
                return Some(pid);
            }
        }
    }
    None
}

// ---------------------------------------------------------------------------
// Clearing rescue (daemon verb rescue-clear)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum ReEnable {
    None,
    All,
    AllExceptSuspect,
}

/// Re-enable the chosen modules rescue turned off, archive the record,
/// remove `degraded` everywhere, reset the counter. Modules the user
/// had disabled themselves were never in auto_disabled, so they stay
/// off. Returns the ids re-enabled.
pub fn clear_rescue(ctx: &Ctx, mode: ReEnable) -> Result<Vec<String>, String> {
    let log = ctx.log;
    let mut reenabled = Vec::new();
    let record = read_record(ctx.dirs);
    if let Some((_, r)) = &record {
        let suspect_id = r.suspect.as_ref().map(|(id, _)| id.as_str());
        for id in &r.auto_disabled {
            let skip = match mode {
                ReEnable::None => true,
                ReEnable::All => false,
                ReEnable::AllExceptSuspect => Some(id.as_str()) == suspect_id,
            };
            if skip {
                continue;
            }
            match modules::set_enabled(ctx.engine_root, id, true) {
                Ok(()) => reenabled.push(id.clone()),
                // Removed since rescue: nothing to turn back on.
                Err(e) => log(&format!("rescue-clear: {} not re-enabled: {}", id, e)),
            }
        }
    }
    for d in ctx.dirs.both() {
        if d.join(RECORD_FILE).exists() {
            let _ = fs::rename(d.join(RECORD_FILE), d.join(RECORD_PREV_FILE));
            sync_dir(d);
        }
    }
    for d in ctx.dirs.both() {
        remove_durable(d, DEGRADED_FILE)
            .map_err(|e| format!("could not remove degraded flag in {}: {}", d.display(), e))?;
        // Stage 2 latch too: re-enabling root clears both stages.
        remove_durable(d, HARD_DEGRADED_FILE)
            .map_err(|e| format!("could not remove hard_degraded flag in {}: {}", d.display(), e))?;
    }
    write_counter(ctx.dir, 0).map_err(|e| format!("counter reset: {}", e))?;
    let _ = remove_durable(ctx.dir, BREADCRUMB_FILE);
    log(&format!(
        "rescue: cleared; re-enabled [{}]",
        reenabled.join(",")
    ));
    Ok(reenabled)
}

// ---------------------------------------------------------------------------
// Volume-down detection (EVIOCGKEY on every /dev/input/event*)
// ---------------------------------------------------------------------------

pub const KEY_VOLUMEDOWN: u16 = 114;
const KEY_MAX: usize = 0x2ff;
const KEY_BITMAP_LEN: usize = KEY_MAX / 8 + 1;

/// _IOC(_IOC_READ, 'E', 0x18, len)
pub fn eviocgkey(len: usize) -> u64 {
    (2u64 << 30) | ((len as u64) << 16) | ((b'E' as u64) << 8) | 0x18
}

pub fn key_bit_set(bitmap: &[u8], code: u16) -> bool {
    let i = code as usize / 8;
    i < bitmap.len() && bitmap[i] & (1u8 << (code % 8)) != 0
}

fn open_input_devices(dir: &Path) -> Vec<File> {
    let mut out = Vec::new();
    if let Ok(rd) = fs::read_dir(dir) {
        for e in rd.flatten() {
            let is_event = e
                .file_name()
                .to_str()
                .map(|n| n.starts_with("event"))
                .unwrap_or(false);
            if !is_event {
                continue;
            }
            if let Ok(f) = OpenOptions::new()
                .read(true)
                .custom_flags(libc::O_NONBLOCK)
                .open(e.path())
            {
                out.push(f);
            }
        }
    }
    out
}

fn any_device_holds(devs: &[File], code: u16) -> bool {
    for f in devs {
        let mut bm = [0u8; KEY_BITMAP_LEN];
        let rc = unsafe { libc::ioctl(f.as_raw_fd(), eviocgkey(KEY_BITMAP_LEN) as _, bm.as_mut_ptr()) };
        if rc >= 0 && key_bit_set(&bm, code) {
            return true;
        }
    }
    false
}

/// True when volume-down reads as held on two consecutive samples
/// within `window`. Returns as soon as that is seen.
pub fn volume_down_held(input_dir: &Path, window: Duration, poll: Duration) -> bool {
    let devs = open_input_devices(input_dir);
    if devs.is_empty() {
        return false;
    }
    let start = Instant::now();
    let mut streak = 0u32;
    loop {
        if any_device_holds(&devs, KEY_VOLUMEDOWN) {
            streak += 1;
            if streak >= 2 {
                return true;
            }
        } else {
            streak = 0;
        }
        if start.elapsed() >= window {
            return false;
        }
        std::thread::sleep(poll);
    }
}

// ---------------------------------------------------------------------------
// Script time limits
// ---------------------------------------------------------------------------

/// The post-fs-data stage budget. Each script's limit is the smaller
/// of the per-script limit and what is left of the stage, minus the
/// kill grace — so even a script that has to be killed ends inside
/// the budget. None: the budget is spent, skip the script.
#[derive(Debug, Clone, Copy)]
pub struct StageBudget {
    start: Instant,
    budget: Duration,
    per_script: Duration,
    grace: Duration,
}

impl StageBudget {
    pub fn new(start: Instant, budget: Duration, per_script: Duration, grace: Duration) -> Self {
        StageBudget {
            start,
            budget,
            per_script,
            grace,
        }
    }

    pub fn post_fs_data(start: Instant) -> Self {
        Self::new(start, PFD_STAGE_BUDGET, PFD_SCRIPT_LIMIT, PFD_KILL_GRACE)
    }

    pub fn next_limit(&self, now: Instant) -> Option<Duration> {
        let used = now.saturating_duration_since(self.start);
        let left = self.budget.checked_sub(used)?;
        let usable = left.checked_sub(self.grace)?;
        if usable.is_zero() {
            return None;
        }
        Some(usable.min(self.per_script))
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct BoundedRun {
    pub timed_out: bool,
    pub exit_code: Option<i32>,
    pub elapsed: Duration,
}

/// Run `shell script` in its own process group with stdout/stderr
/// appended to `out` (a file, not a pipe, so a lingering grandchild
/// can never wedge us on a read). Past `limit`: SIGTERM to the group,
/// wait `grace`, SIGKILL to the group, reap. The leader is not reaped
/// until after the SIGKILL, so its pid — the group id — cannot be
/// reused by an unrelated process in between.
pub fn run_bounded(
    shell: &Path,
    script: &Path,
    module_dir: &Path,
    out: &Path,
    limit: Duration,
    grace: Duration,
) -> io::Result<BoundedRun> {
    let logf = OpenOptions::new().create(true).append(true).open(out)?;
    let errf = logf.try_clone()?;
    let start = Instant::now();
    let mut child = Command::new(shell)
        .arg(script)
        .env("MODDIR", module_dir)
        .env("SOVEREIGN_MODULE_ENGINE", "1")
        .stdin(Stdio::null())
        .stdout(Stdio::from(logf))
        .stderr(Stdio::from(errf))
        .process_group(0)
        .spawn()?;
    let pgid = child.id() as libc::pid_t;
    loop {
        if let Some(status) = child.try_wait()? {
            return Ok(BoundedRun {
                timed_out: false,
                exit_code: status.code(),
                elapsed: start.elapsed(),
            });
        }
        if start.elapsed() >= limit {
            break;
        }
        std::thread::sleep(Duration::from_millis(20));
    }
    unsafe {
        libc::killpg(pgid, libc::SIGTERM);
    }
    std::thread::sleep(grace);
    unsafe {
        libc::killpg(pgid, libc::SIGKILL);
    }
    let _ = child.wait()?;
    Ok(BoundedRun {
        timed_out: true,
        exit_code: None,
        elapsed: start.elapsed(),
    })
}

// ---------------------------------------------------------------------------
// Timeout streaks: 2 consecutive post-fs-data timeouts -> disable.
// ---------------------------------------------------------------------------

pub fn read_streaks(dir: &Path) -> Vec<(String, u32)> {
    let text = fs::read_to_string(dir.join(STREAK_FILE)).unwrap_or_default();
    text.lines()
        .filter_map(|l| {
            let mut it = l.split_whitespace();
            let id = it.next()?;
            let n = it.next()?.parse::<u32>().ok()?;
            if modules::valid_module_id(id) {
                Some((id.to_string(), n))
            } else {
                None
            }
        })
        .collect()
}

/// Fold this boot's post-fs-data outcomes (module id, timed out?)
/// into the streaks. Modules not in `outcomes` (skipped this boot)
/// keep their streak. Returns the ids disabled now.
pub fn record_pfd_outcomes(
    dir: &Path,
    engine_root: &Path,
    outcomes: &[(String, bool)],
    now: i64,
    log: &dyn Fn(&str),
) -> Vec<String> {
    let mut streaks = read_streaks(dir);
    let mut disabled = Vec::new();
    for (id, timed_out) in outcomes {
        let prev = streaks
            .iter()
            .find(|(s, _)| s == id)
            .map(|(_, n)| *n)
            .unwrap_or(0);
        streaks.retain(|(s, _)| s != id);
        if !*timed_out {
            continue;
        }
        let n = prev + 1;
        if n < TIMEOUT_STREAK_DISABLE {
            streaks.push((id.clone(), n));
            continue;
        }
        match modules::set_enabled(engine_root, id, false) {
            Ok(()) => {
                log(&format!(
                    "rescue: {} disabled — post-fs-data.sh timed out on {} boots in a row",
                    id, n
                ));
                if let Ok(mut f) = OpenOptions::new()
                    .create(true)
                    .append(true)
                    .open(dir.join(TIMEOUT_DISABLED_FILE))
                {
                    let _ = f.write_all(format!("{} {}\n", id, now).as_bytes());
                    let _ = f.sync_all();
                }
                disabled.push(id.clone());
            }
            Err(e) => {
                log(&format!("rescue: disabling {} after timeouts failed: {}", id, e));
                streaks.push((id.clone(), n));
            }
        }
    }
    let text: String = streaks.iter().map(|(id, n)| format!("{} {}\n", id, n)).collect();
    if let Err(e) = write_durable(dir, STREAK_FILE, text.as_bytes()) {
        log(&format!("rescue: saving timeout streaks failed: {}", e));
    }
    disabled
}

// ---------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::RefCell;
    use std::sync::atomic::{AtomicU32, Ordering as AtomicOrdering};

    static COUNTER: AtomicU32 = AtomicU32::new(0);

    fn temp_dir(tag: &str) -> PathBuf {
        let n = COUNTER.fetch_add(1, AtomicOrdering::SeqCst);
        let dir = std::env::temp_dir().join(format!(
            "sovereignd-rescue-test-{}-{}-{}",
            std::process::id(),
            tag,
            n
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    struct Fixture {
        base: PathBuf,
        dirs: RescueDirs,
        engine: PathBuf,
    }

    impl Fixture {
        fn new(tag: &str) -> Self {
            let base = temp_dir(tag);
            let dirs = RescueDirs {
                primary: base.join("metadata/sovereign"),
                fallback: base.join("data/adb/sovereign/rescue"),
            };
            fs::create_dir_all(&dirs.primary).unwrap();
            fs::create_dir_all(&dirs.fallback).unwrap();
            let engine = base.join("engine");
            Fixture { base, dirs, engine }
        }

        fn add_module(&self, id: &str, enabled: bool) {
            let d = self.engine.join(modules::MODULES_DIR).join(id);
            fs::create_dir_all(&d).unwrap();
            fs::write(
                d.join("module.prop"),
                format!("id={}\nname={}\nversion=1\nversionCode=1\n", id, id),
            )
            .unwrap();
            if !enabled {
                fs::write(d.join("disable"), b"").unwrap();
            }
        }

        fn enabled(&self, id: &str) -> bool {
            modules::read_module_state(&self.engine, id).unwrap().enabled
        }

        fn ctx<'a>(&'a self, log: &'a dyn Fn(&str)) -> Ctx<'a> {
            Ctx {
                dirs: &self.dirs,
                dir: &self.dirs.primary,
                engine_root: &self.engine,
                pstore: None,
                log,
            }
        }
    }

    impl Drop for Fixture {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.base);
        }
    }

    fn inputs(degraded: bool, flag: bool, vol: bool, counter: CounterRead) -> Inputs {
        Inputs {
            hard_degraded: false,
            degraded,
            flag_file: flag,
            volume_down: vol,
            counter,
        }
    }

    #[test]
    fn decide_order() {
        use CounterRead::*;
        // Stage 1 (degraded) with an unreadable counter escalates to Stage 2
        // (a counter we cannot trust means we cannot keep tracking, so fail
        // toward the safest state). Flag/volume are Stage-0-only triggers.
        assert_eq!(
            decide(&inputs(true, true, true, Corrupt)),
            Decision::EscalateHard(Trigger::CounterUnreadable)
        );
        // Flag file before volume key before counter.
        assert_eq!(
            decide(&inputs(false, true, true, Value(9))),
            Decision::EnterRescue(Trigger::FlagFile)
        );
        assert_eq!(
            decide(&inputs(false, false, true, Value(9))),
            Decision::EnterRescue(Trigger::VolumeDown)
        );
        assert_eq!(
            decide(&inputs(false, false, false, Corrupt)),
            Decision::EnterRescue(Trigger::CounterUnreadable)
        );
        assert_eq!(
            decide(&inputs(false, false, false, Value(3))),
            Decision::EnterRescue(Trigger::Counter(3))
        );
        assert_eq!(
            decide(&inputs(false, false, false, Value(2))),
            Decision::RunModules { next_count: 3 }
        );
        assert_eq!(
            decide(&inputs(false, false, false, Missing)),
            Decision::RunModules { next_count: 1 }
        );
    }

    #[test]
    fn decide_tiered_stages() {
        use CounterRead::*;
        let hard = |c| Inputs {
            hard_degraded: true,
            degraded: true,
            flag_file: false,
            volume_down: false,
            counter: c,
        };
        // Stage 2 wins over everything: root stays off, sticky.
        assert_eq!(decide(&hard(Missing)), Decision::StayHardDegraded);
        assert_eq!(decide(&hard(Value(9))), Decision::StayHardDegraded);

        // Stage 1 (modules off, root kept) keeps counting; below the
        // threshold it stays degraded and advances the count.
        assert_eq!(
            decide(&inputs(true, false, false, Missing)),
            Decision::StayDegraded { next_count: 1 }
        );
        assert_eq!(
            decide(&inputs(true, false, false, Value(2))),
            Decision::StayDegraded { next_count: 3 }
        );
        // Still failing with modules off at the threshold -> the fault is not
        // a module, so escalate to Stage 2 (root off).
        assert_eq!(
            decide(&inputs(true, false, false, Value(3))),
            Decision::EscalateHard(Trigger::Counter(3))
        );
        // A Stage-0 trip only disables modules (Stage 1), never jumps to root-off.
        assert_eq!(
            decide(&inputs(false, false, false, Value(3))),
            Decision::EnterRescue(Trigger::Counter(3))
        );
    }

    #[test]
    fn counter_read_variants() {
        let fx = Fixture::new("counter");
        let d = &fx.dirs.primary;
        assert_eq!(read_counter(d), CounterRead::Missing);
        write_counter(d, 2).unwrap();
        assert_eq!(read_counter(d), CounterRead::Value(2));
        fs::write(d.join(COUNTER_FILE), " 7 \n").unwrap();
        assert_eq!(read_counter(d), CounterRead::Value(7));
        fs::write(d.join(COUNTER_FILE), "").unwrap();
        assert_eq!(read_counter(d), CounterRead::Corrupt);
        fs::write(d.join(COUNTER_FILE), "-1").unwrap();
        assert_eq!(read_counter(d), CounterRead::Corrupt);
    }

    #[test]
    fn select_falls_back_when_primary_unwritable() {
        let fx = Fixture::new("select");
        assert_eq!(fx.dirs.select(&|_| {}), fx.dirs.primary);
        // A file where a parent directory should be: create_dir_all fails.
        let blocker = fx.base.join("blocker");
        fs::write(&blocker, b"x").unwrap();
        let dirs = RescueDirs {
            primary: blocker.join("sovereign"),
            fallback: fx.dirs.fallback.clone(),
        };
        assert_eq!(dirs.select(&|_| {}), fx.dirs.fallback);
    }

    #[test]
    fn three_failed_boots_trip_rescue_and_it_sticks() {
        let fx = Fixture::new("trip");
        fx.add_module("aaa", true);
        fx.add_module("bbb", false); // the user's own disable
        fx.add_module("ccc", true);
        let logs: RefCell<Vec<String>> = RefCell::new(Vec::new());
        let log = |m: &str| logs.borrow_mut().push(m.to_string());
        let ctx = fx.ctx(&log);
        let d = &fx.dirs.primary;

        // Boots 1-3 run modules and never reach boot-ok.
        assert!(pre_modules(&ctx, false, 1).run_modules);
        mark_step(d, "aaa", Stage::PostFsData).unwrap();
        assert!(pre_modules(&ctx, false, 2).run_modules);
        mark_step(d, "ccc", Stage::PostFsData).unwrap();
        assert!(pre_modules(&ctx, false, 3).run_modules);
        assert_eq!(read_counter(d), CounterRead::Value(3));
        mark_step(d, "ccc", Stage::Mounts).unwrap();

        // Boot 4: rescue.
        let r = pre_modules(&ctx, false, 4);
        assert!(!r.run_modules);
        let rec = r.entered.unwrap();
        assert_eq!(rec.reason, "boot-counter");
        assert_eq!(rec.failed_boots, 3);
        assert_eq!(rec.suspect, Some(("ccc".to_string(), Stage::Mounts)));
        assert_eq!(rec.completed_phase, None);
        assert_eq!(rec.auto_disabled, vec!["aaa".to_string(), "ccc".to_string()]);
        assert!(!fx.enabled("aaa") && !fx.enabled("bbb") && !fx.enabled("ccc"));
        assert!(is_degraded(&fx.dirs));
        assert_eq!(read_counter(d), CounterRead::Value(0));
        assert_eq!(read_breadcrumb(d), None);
        assert_eq!(read_record(&fx.dirs).unwrap().1, rec);

        // Boot 5: sticky — skipped, record untouched.
        let r5 = pre_modules(&ctx, false, 5);
        assert!(!r5.run_modules);
        assert_eq!(r5.entered, None);
        assert_eq!(read_record(&fx.dirs).unwrap().1, rec);
    }

    #[test]
    fn stage1_keeps_failing_escalates_to_stage2_root_off() {
        // From a clean Stage 0, trip into Stage 1 (modules off, root kept),
        // then keep failing with modules off -> escalate to Stage 2 (root off).
        let fx = Fixture::new("escalate");
        fx.add_module("aaa", true);
        let log = |_: &str| {};
        let ctx = fx.ctx(&log);
        let d = &fx.dirs.primary;

        // Stage 0: three failed boots then the trip to Stage 1.
        assert!(pre_modules(&ctx, false, 1).run_modules);
        assert!(pre_modules(&ctx, false, 2).run_modules);
        assert!(pre_modules(&ctx, false, 3).run_modules);
        assert!(pre_modules(&ctx, false, 4).entered.is_some()); // -> Stage 1
        assert!(is_degraded(&fx.dirs));
        assert!(!is_hard_degraded(&fx.dirs));
        assert_eq!(read_counter(d), CounterRead::Value(0));

        // Stage 1: modules stay off (never run), counter climbs with each
        // still-failing boot. Not yet escalated.
        for expect in [1u32, 2, 3] {
            let r = pre_modules(&ctx, false, 10);
            assert!(!r.run_modules, "modules must stay off in Stage 1");
            assert!(!is_hard_degraded(&fx.dirs));
            assert_eq!(read_counter(d), CounterRead::Value(expect));
        }

        // The next boot sees count>=3 while degraded -> Stage 2 (root off).
        let r = pre_modules(&ctx, false, 20);
        assert!(!r.run_modules);
        assert!(is_hard_degraded(&fx.dirs), "should have escalated to Stage 2");
        // Counter reset on escalation; Stage 2 is now sticky.
        assert_eq!(read_counter(d), CounterRead::Value(0));
        assert!(matches!(
            decide(&Inputs {
                hard_degraded: true,
                degraded: true,
                flag_file: false,
                volume_down: false,
                counter: read_counter(d),
            }),
            Decision::StayHardDegraded
        ));
    }

    #[test]
    fn boot_ok_resets_only_when_stable() {
        let fx = Fixture::new("bootok");
        let log = |_: &str| {};
        let ctx = fx.ctx(&log);
        let d = &fx.dirs.primary;
        assert!(pre_modules(&ctx, false, 1).run_modules);
        assert!(pre_modules(&ctx, false, 2).run_modules);
        mark_step(d, "x", Stage::PostFsData).unwrap();
        assert!(!boot_ok(d, false, &log));
        assert_eq!(read_counter(d), CounterRead::Value(2));
        assert!(boot_ok(d, true, &log));
        assert_eq!(read_counter(d), CounterRead::Value(0));
        assert_eq!(read_breadcrumb(d), None);

        assert!(stable(Some(10), Some(10), true));
        assert!(!stable(Some(10), Some(11), true)); // system_server restarted
        assert!(!stable(Some(10), Some(10), false));
        // pid unreadable both times: boot_completed alone decides.
        assert!(stable(None, None, true));
        assert!(!stable(None, None, false));
        // readable once only: treated as a restart.
        assert!(!stable(Some(10), None, true));
        assert!(!stable(None, Some(10), true));
    }

    #[test]
    fn watch_boot_ok_waits_then_checks_stability() {
        let fx = Fixture::new("watch");
        let d = &fx.dirs.primary;
        let log = |_: &str| {};
        let slept = RefCell::new(Duration::ZERO);
        let sleep = |t: Duration| *slept.borrow_mut() += t;
        // Completes after 3 polls; system_server steady.
        let polls = RefCell::new(0u32);
        let completed = || {
            let mut p = polls.borrow_mut();
            *p += 1;
            Some(*p > 3)
        };
        let ss = || Some(1234u32);
        let w = BootWatch {
            completed: &completed,
            system_server: &ss,
            sleep: &sleep,
            poll: Duration::from_secs(2),
            window: STABILITY_WINDOW,
            max_wait: BOOT_WAIT_MAX,
        };
        write_counter(d, 2).unwrap();
        assert!(watch_boot_ok(d, &w, &log));
        assert_eq!(read_counter(d), CounterRead::Value(0));
        assert_eq!(*slept.borrow(), Duration::from_secs(6) + STABILITY_WINDOW);

        // system_server restarts inside the window: no reset.
        write_counter(d, 2).unwrap();
        let pids = RefCell::new(vec![99u32, 1234]);
        let ss2 = || pids.borrow_mut().pop();
        let done = || Some(true);
        let w2 = BootWatch {
            completed: &done,
            system_server: &ss2,
            ..w
        };
        assert!(!watch_boot_ok(d, &w2, &log));
        assert_eq!(read_counter(d), CounterRead::Value(2));

        // Never completes (or getprop never works): gives up, no reset.
        let never = || None;
        let w3 = BootWatch {
            completed: &never,
            system_server: &ss,
            max_wait: Duration::from_secs(10),
            ..w
        };
        assert!(!watch_boot_ok(d, &w3, &log));
        assert_eq!(read_counter(d), CounterRead::Value(2));
    }

    #[test]
    fn pfd_marker_is_per_boot() {
        let fx = Fixture::new("marker");
        let boot_id = fx.base.join("boot_id");
        assert!(!pfd_ran_this_boot(&fx.dirs, &boot_id)); // unreadable
        fs::write(&boot_id, "aaaa-1111\n").unwrap();
        assert!(!pfd_ran_this_boot(&fx.dirs, &boot_id));
        mark_pfd_ran(&fx.dirs.fallback, &boot_id).unwrap();
        assert!(pfd_ran_this_boot(&fx.dirs, &boot_id));
        fs::write(&boot_id, "bbbb-2222\n").unwrap(); // next boot
        assert!(!pfd_ran_this_boot(&fx.dirs, &boot_id));
    }

    /// A BootExec whose post-fs-data.sh "hangs" for chosen modules.
    struct HangExec {
        hang: Vec<&'static str>,
        detached: RefCell<Vec<String>>,
    }

    impl modules::BootExec for HangExec {
        fn mount_bind(&self, _s: &Path, _d: &str) -> io::Result<()> {
            Ok(())
        }
        fn set_prop(&self, _k: &str, _v: &str) -> io::Result<()> {
            Ok(())
        }
        fn run_script(&self, _s: &Path, md: &Path, _l: Duration) -> io::Result<modules::ScriptRun> {
            let name = md.file_name().unwrap().to_string_lossy().to_string();
            Ok(modules::ScriptRun {
                timed_out: self.hang.contains(&name.as_str()),
                exit_code: Some(0),
            })
        }
        fn run_script_detached(&self, _s: &Path, md: &Path) -> io::Result<()> {
            self.detached
                .borrow_mut()
                .push(md.file_name().unwrap().to_string_lossy().to_string());
            Ok(())
        }
    }

    #[test]
    fn full_boot_steps_with_a_hanging_module() {
        let fx = Fixture::new("steps");
        fx.add_module("good", true);
        fx.add_module("slow", true);
        for id in ["good", "slow"] {
            let d = fx.engine.join(modules::MODULES_DIR).join(id);
            fs::write(d.join("post-fs-data.sh"), "true").unwrap();
            fs::write(d.join("service.sh"), "true").unwrap();
        }
        let boot_id = fx.base.join("boot_id");
        let exec = HangExec {
            hang: vec!["slow"],
            detached: RefCell::new(Vec::new()),
        };
        let log = |_: &str| {};
        let ctx = fx.ctx(&log);
        let d = &fx.dirs.primary;

        for boot in 1..=2i64 {
            fs::write(&boot_id, format!("boot-{}\n", boot)).unwrap();
            let pre = begin_post_fs_data(&ctx, false, boot, &boot_id);
            assert!(pre.run_modules);
            assert!(pfd_ran_this_boot(&fx.dirs, &boot_id));
            let mut ledger = modules::Ledger::default();
            let r = run_post_fs_data_modules(
                &ctx,
                &mut ledger,
                pre.run_modules,
                boot,
                &exec,
                StageBudget::post_fs_data(Instant::now()),
                &Instant::now,
            );
            assert_eq!(r.scripts_timed_out, 1);
            assert_eq!(read_breadcrumb(d), Some(Breadcrumb::PhaseDone(Phase::PostFsData)));
            service_step(&ctx, false, &exec);
            assert_eq!(read_breadcrumb(d), Some(Breadcrumb::PhaseDone(Phase::Service)));
            assert!(boot_ok(d, true, &log));
        }
        // Two boots in a row with a timeout: slow is off, good stays on.
        assert!(!fx.enabled("slow"));
        assert!(fx.enabled("good"));
        assert_eq!(timeout_disabled(d), vec!["slow".to_string()]);
        // Boot 3: slow's service.sh no longer starts.
        exec.detached.borrow_mut().clear();
        service_step(&ctx, false, &exec);
        assert_eq!(*exec.detached.borrow(), vec!["good".to_string()]);
    }

    #[test]
    fn status_json_reports_state() {
        let fx = Fixture::new("status");
        fx.add_module("aaa", true);
        let log = |_: &str| {};
        let ctx = fx.ctx(&log);
        let s = status_json(&fx.dirs, &fx.dirs.primary).to_compact_string();
        assert!(s.contains("\"degraded\":false"), "{}", s);
        assert!(s.contains("\"record\":null"), "{}", s);
        arm_skip_next_boot(&fx.dirs.primary).unwrap();
        assert!(status_json(&fx.dirs, &fx.dirs.primary)
            .to_compact_string()
            .contains("\"skip_next_boot\":true"));
        pre_modules(&ctx, false, 7).entered.unwrap();
        let s = status_json(&fx.dirs, &fx.dirs.primary).to_compact_string();
        assert!(s.contains("\"degraded\":true"), "{}", s);
        assert!(s.contains("\"reason\":\"flag-file\""), "{}", s);
        assert!(s.contains("\"auto_disabled\":[\"aaa\"]"), "{}", s);
    }

    #[test]
    fn flag_file_in_fallback_triggers_and_is_consumed() {
        let fx = Fixture::new("flag");
        fx.add_module("aaa", true);
        let log = |_: &str| {};
        let ctx = fx.ctx(&log);
        arm_skip_next_boot(&fx.dirs.fallback).unwrap();
        let r = pre_modules(&ctx, false, 1);
        assert!(!r.run_modules);
        assert_eq!(r.entered.unwrap().reason, "flag-file");
        assert!(!flag_present(&fx.dirs));
        assert!(!fx.enabled("aaa"));
    }

    #[test]
    fn volume_down_and_corrupt_counter_trigger() {
        let fx = Fixture::new("vol");
        let log = |_: &str| {};
        let ctx = fx.ctx(&log);
        let r = pre_modules(&ctx, true, 1);
        assert_eq!(r.entered.unwrap().reason, "volume-down");

        let fx2 = Fixture::new("corrupt");
        let ctx2 = fx2.ctx(&log);
        fs::write(fx2.dirs.primary.join(COUNTER_FILE), "garbage").unwrap();
        let r2 = pre_modules(&ctx2, false, 1);
        assert_eq!(r2.entered.unwrap().reason, "counter-unreadable");
    }

    #[test]
    fn phase_done_breadcrumb_means_no_single_suspect() {
        let fx = Fixture::new("phase");
        let log = |_: &str| {};
        let ctx = fx.ctx(&log);
        let d = &fx.dirs.primary;
        write_counter(d, 3).unwrap();
        mark_phase_done(d, Phase::PostFsData).unwrap();
        let rec = pre_modules(&ctx, false, 1).entered.unwrap();
        assert_eq!(rec.suspect, None);
        assert_eq!(rec.completed_phase, Some(Phase::PostFsData));
    }

    #[test]
    fn breadcrumb_parsing() {
        assert_eq!(
            parse_breadcrumb("step mounts demo.mod\n"),
            Some(Breadcrumb::Step {
                id: "demo.mod".to_string(),
                stage: Stage::Mounts
            })
        );
        assert_eq!(
            parse_breadcrumb("done service"),
            Some(Breadcrumb::PhaseDone(Phase::Service))
        );
        assert_eq!(parse_breadcrumb("step mounts ../evil"), None);
        assert_eq!(parse_breadcrumb("step bogus id"), None);
        assert_eq!(parse_breadcrumb(""), None);
    }

    #[test]
    fn clear_all_except_suspect() {
        let fx = Fixture::new("clear");
        fx.add_module("aaa", true);
        fx.add_module("bbb", false);
        fx.add_module("ccc", true);
        let log = |_: &str| {};
        let ctx = fx.ctx(&log);
        let d = &fx.dirs.primary;
        write_counter(d, 3).unwrap();
        mark_step(d, "ccc", Stage::PostFsData).unwrap();
        pre_modules(&ctx, false, 1).entered.unwrap();

        let re = clear_rescue(&ctx, ReEnable::AllExceptSuspect).unwrap();
        assert_eq!(re, vec!["aaa".to_string()]);
        assert!(fx.enabled("aaa"));
        assert!(!fx.enabled("bbb")); // user's own disable is never undone
        assert!(!fx.enabled("ccc")); // the suspect stays off
        assert!(!is_degraded(&fx.dirs));
        assert!(read_record(&fx.dirs).is_none());
        assert!(d.join(RECORD_PREV_FILE).exists());
        // Next boot runs modules again.
        assert!(pre_modules(&ctx, false, 2).run_modules);
    }

    #[test]
    fn clear_none_and_all() {
        let fx = Fixture::new("clear2");
        fx.add_module("aaa", true);
        fx.add_module("ccc", true);
        let log = |_: &str| {};
        let ctx = fx.ctx(&log);
        pre_modules(&ctx, true, 1).entered.unwrap();
        assert_eq!(clear_rescue(&ctx, ReEnable::None).unwrap(), Vec::<String>::new());
        assert!(!fx.enabled("aaa") && !fx.enabled("ccc"));

        pre_modules(&ctx, true, 2).entered.unwrap();
        // Second rescue: nothing was enabled, so nothing to restore.
        assert_eq!(clear_rescue(&ctx, ReEnable::All).unwrap(), Vec::<String>::new());

        let fx2 = Fixture::new("clear3");
        fx2.add_module("aaa", true);
        let ctx2 = fx2.ctx(&log);
        pre_modules(&ctx2, true, 1).entered.unwrap();
        assert_eq!(clear_rescue(&ctx2, ReEnable::All).unwrap(), vec!["aaa".to_string()]);
        assert!(fx2.enabled("aaa"));
    }

    #[test]
    fn record_json_roundtrip() {
        let rec = RescueRecord {
            reason: "boot-counter".to_string(),
            at: 1_765_000_000,
            failed_boots: 3,
            suspect: Some(("demo.mod".to_string(), Stage::ServiceStart)),
            completed_phase: None,
            auto_disabled: vec!["a".to_string(), "demo.mod".to_string()],
            kmsg_saved: true,
        };
        let text = record_to_json(&rec).to_compact_string();
        assert_eq!(record_from_json(&text), Some(rec));
        assert_eq!(record_from_json("{\"version\":2}"), None);
        assert_eq!(record_from_json("not json"), None);
    }

    #[test]
    fn kmsg_tail_is_saved() {
        let fx = Fixture::new("kmsg");
        let src = fx.base.join("console-ramoops-0");
        fs::write(&src, b"0123456789").unwrap();
        copy_tail(&src, &fx.dirs.primary, KMSG_FILE, 4).unwrap();
        assert_eq!(fs::read(fx.dirs.primary.join(KMSG_FILE)).unwrap(), b"6789");

        fx.add_module("aaa", true);
        let log = |_: &str| {};
        let ctx = Ctx {
            pstore: Some(src.as_path()),
            ..fx.ctx(&log)
        };
        assert!(pre_modules(&ctx, true, 1).entered.unwrap().kmsg_saved);
    }

    #[test]
    fn timeout_streaks_disable_after_two_in_a_row() {
        let fx = Fixture::new("streak");
        fx.add_module("slow", true);
        fx.add_module("flaky", true);
        let log = |_: &str| {};
        let d = &fx.dirs.primary;
        let o = |id: &str, t: bool| (id.to_string(), t);

        assert!(record_pfd_outcomes(d, &fx.engine, &[o("slow", true), o("flaky", true)], 1, &log).is_empty());
        // flaky recovers, slow times out again.
        let dis = record_pfd_outcomes(d, &fx.engine, &[o("slow", true), o("flaky", false)], 2, &log);
        assert_eq!(dis, vec!["slow".to_string()]);
        assert!(!fx.enabled("slow"));
        assert!(fx.enabled("flaky"));
        // flaky's streak restarted: one more timeout is not enough.
        assert!(record_pfd_outcomes(d, &fx.engine, &[o("flaky", true)], 3, &log).is_empty());
        assert!(fx.enabled("flaky"));
        // A boot where flaky was skipped keeps its streak.
        assert!(record_pfd_outcomes(d, &fx.engine, &[], 4, &log).is_empty());
        assert_eq!(read_streaks(d), vec![("flaky".to_string(), 1)]);
        assert!(fs::read_to_string(d.join(TIMEOUT_DISABLED_FILE)).unwrap().starts_with("slow 2"));
    }

    #[test]
    fn stage_budget_limits() {
        let t0 = Instant::now();
        let b = StageBudget::new(t0, Duration::from_secs(30), Duration::from_secs(10), Duration::from_secs(2));
        assert_eq!(b.next_limit(t0), Some(Duration::from_secs(10)));
        assert_eq!(b.next_limit(t0 + Duration::from_secs(25)), Some(Duration::from_secs(3)));
        assert_eq!(b.next_limit(t0 + Duration::from_secs(28)), None);
        assert_eq!(b.next_limit(t0 + Duration::from_secs(40)), None);
    }

    #[test]
    fn key_bits_and_ioctl_number() {
        assert_eq!(eviocgkey(96), 0x8060_4518);
        assert_eq!(KEY_BITMAP_LEN, 96);
        let mut bm = [0u8; KEY_BITMAP_LEN];
        assert!(!key_bit_set(&bm, KEY_VOLUMEDOWN));
        bm[14] = 1 << 2; // 114 = 14 * 8 + 2
        assert!(key_bit_set(&bm, KEY_VOLUMEDOWN));
        assert!(!key_bit_set(&bm, 115));
        assert!(!key_bit_set(&bm[..4], KEY_VOLUMEDOWN));
    }

    #[test]
    fn volume_down_without_devices_is_false() {
        let fx = Fixture::new("noinput");
        assert!(!volume_down_held(&fx.base.join("input"), Duration::from_millis(50), Duration::from_millis(10)));
    }

    #[test]
    fn find_pid_by_cmdline_matches_first_arg_exactly() {
        let fx = Fixture::new("proc");
        let p = fx.base.join("proc");
        let procs: [(&str, &[u8]); 3] = [
            ("12", b"zygote64\0"),
            ("345", b"system_server\0"),
            ("9", b"system_server_x\0"),
        ];
        for (pid, cmd) in procs {
            fs::create_dir_all(p.join(pid)).unwrap();
            fs::write(p.join(pid).join("cmdline"), cmd).unwrap();
        }
        fs::create_dir_all(p.join("self")).unwrap();
        assert_eq!(find_pid_by_cmdline(&p, "system_server"), Some(345));
        assert_eq!(find_pid_by_cmdline(&p, "surfaceflinger"), None);
    }

    fn proc_gone_or_zombie(pid: &str) -> bool {
        match fs::read_to_string(format!("/proc/{}/stat", pid)) {
            Err(_) => true,
            Ok(s) => s.rsplit(')').next().map(|r| r.trim_start().starts_with('Z')).unwrap_or(false),
        }
    }

    #[test]
    fn run_bounded_exit_code_and_output() {
        let fx = Fixture::new("bounded");
        let script = fx.base.join("ok.sh");
        fs::write(&script, "echo hi\necho err 1>&2\nexit 3\n").unwrap();
        let out = fx.base.join("out.log");
        let r = run_bounded(Path::new("/bin/sh"), &script, &fx.base, &out, Duration::from_secs(5), Duration::from_millis(100)).unwrap();
        assert!(!r.timed_out);
        assert_eq!(r.exit_code, Some(3));
        let text = fs::read_to_string(&out).unwrap();
        assert!(text.contains("hi") && text.contains("err"));
    }

    #[test]
    fn run_bounded_kills_the_whole_group() {
        let fx = Fixture::new("bounded-kill");
        let script = fx.base.join("hang.sh");
        let pidfile = fx.base.join("bg.pid");
        fs::write(
            &script,
            format!("trap '' TERM\nsleep 30 &\necho $! > {}\nsleep 30\n", pidfile.display()),
        )
        .unwrap();
        let out = fx.base.join("out.log");
        let r = run_bounded(Path::new("/bin/sh"), &script, &fx.base, &out, Duration::from_millis(300), Duration::from_millis(200)).unwrap();
        assert!(r.timed_out);
        assert!(r.elapsed < Duration::from_secs(5));
        let bg = fs::read_to_string(&pidfile).unwrap().trim().to_string();
        let mut gone = false;
        for _ in 0..50 {
            if proc_gone_or_zombie(&bg) {
                gone = true;
                break;
            }
            std::thread::sleep(Duration::from_millis(20));
        }
        assert!(gone, "background child {} survived the group kill", bg);
    }
}
