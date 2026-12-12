//! Curve/PK engine (SPEC/invariants.md §5); carbs are Ra rate, insulin is PK action, not IOB.

use crate::CoreError;

/// Minutes per curve step. `SPEC/invariants.md` §1's grid; the one copy in this crate.
pub const DT_MINUTES: f64 = 5.0;
/// Milliseconds per curve/grid step. `values[]` are amount-per-this-step.
pub const STEP_MS: i64 = 300_000;

/// ~2.85y of steps; bounds [`bucketize`]'s allocation so a hostile size returns `Err`, not abort.
const MAX_GRID_STEPS: i32 = 300_000;

// SPEC/invariants.md §5; values are `polyphemus-sim/simulator.py`'s, pinned by curve_golden.json.

/// Hours of DIA per unit of `sqrt(dose) - sqrt(5)`.
pub const BOLUS_DIA_DOSE_SCALE: f64 = 0.6;
/// Hours.
pub const BOLUS_DIA_MIN_HOURS: f64 = 2.0;
pub const BOLUS_DIA_MAX_HOURS: f64 = 7.5;
/// θ multiplier per unit of `sqrt(dose) - sqrt(5)`.
pub const BOLUS_THETA_DOSE_SLOPE: f64 = 0.06;
/// Share of a gamma or Bateman window, at its end, tapered to zero.
pub const CURVE_TAIL_CLIP_FRACTION: f64 = 1.0 / 6.0;
/// Hours at the start of a Bateman window eased in from zero.
pub const BASAL_ONSET_RAMP_HOURS: f64 = 3.0;
/// Density samples per gamma step.
const GAMMA_CURVE_SUBSTEPS: usize = 16;

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum CurveKind {
    Carb,
    Insulin,
    /// Carbohydrate-equivalent glucose disposal, g/step, positive. `SPEC/invariants.md` §5.
    Exercise,
}

/// `values` sum to `total`: Ra grams for carbs, PK action-units for insulin.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct CurveEvent {
    /// Epoch ms of `values[0]`.
    pub start_ms: i64,
    /// Always [`STEP_MS`].
    pub step_ms: i64,
    pub kind: CurveKind,
    pub total: f64,
    /// Amount-per-step, oldest→newest.
    pub values: Vec<f64>,
}

/// One injection of a daily-repeating schedule.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct BasalDoseSpec {
    /// Minutes from local midnight.
    pub time_of_day_min: i32,
    pub dose_u: f64,
    pub duration_min: f64,
    pub ka_per_hour: f64,
    pub ke_per_hour: f64,
}

/// SPEC/invariants.md §2, §5; `tz_offset_min` sets the local midnight `time_of_day_min` is from.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct BasalSchedule {
    pub tz_offset_min: i32,
    pub doses: Vec<BasalDoseSpec>,
}

fn smootherstep(s: f64) -> f64 {
    s * s * s * (s * (s * 6.0 - 15.0) + 10.0)
}

/// Last [`CURVE_TAIL_CLIP_FRACTION`] multiplied by a smootherstep over `linspace(1, 0)`; ends at exactly 0.
fn taper_tail(curve: &mut [f64]) {
    let n = curve.len();
    let ts = (n as f64 * CURVE_TAIL_CLIP_FRACTION) as usize;
    if ts == 0 || ts >= n {
        return;
    }
    let start = n - ts;
    for j in 0..ts {
        let s = if ts == 1 {
            1.0
        } else if j == ts - 1 {
            0.0
        } else {
            1.0 - j as f64 / (ts as f64 - 1.0)
        };
        curve[start + j] *= smootherstep(s);
    }
}

/// Sum == total_amount; `simulator.gamma_curve`: each step averages 16 midpoints from t=0, tail tapered.
#[uniffi::export]
pub fn gamma(total_amount: f64, k: f64, theta: f64, duration_min: f64) -> Vec<f64> {
    let n_steps = (duration_min / DT_MINUTES) as i64;
    if n_steps <= 0 {
        return vec![0.0];
    }
    let n = n_steps as usize;
    let sub = GAMMA_CURVE_SUBSTEPS;
    let h = DT_MINUTES / sub as f64;
    let mut values = vec![0.0f64; n];
    for (i, v) in values.iter_mut().enumerate() {
        let mut acc = 0.0f64;
        for j in 0..sub {
            let t = ((i * sub + j) as f64 + 0.5) * h;
            acc += t.powf(k - 1.0) * (-t / theta).exp();
        }
        *v = acc / sub as f64;
    }
    taper_tail(&mut values);
    let area: f64 = values.iter().sum();
    if area > 0.0 {
        let scale = total_amount / area;
        for v in values.iter_mut() {
            *v *= scale;
        }
    }
    values
}

/// Sum == total_amount; `simulator.basal_curve`. `ka` floored at `ke + 1e-3`.
#[uniffi::export]
pub fn bateman(total_amount: f64, duration_min: f64, ka_per_hour: f64, ke_per_hour: f64) -> Vec<f64> {
    let n_steps = (duration_min / DT_MINUTES) as i64;
    if n_steps <= 0 {
        return vec![0.0];
    }
    let n = n_steps as usize;
    let ka = ka_per_hour.max(ke_per_hour + 1e-3);
    let ke = ke_per_hour;

    let mut curve = vec![0.0f64; n];
    for (i, c) in curve.iter_mut().enumerate() {
        let t_h = i as f64 * (DT_MINUTES / 60.0);
        let v = (-ke * t_h).exp() - (-ka * t_h).exp();
        *c = v.max(0.0);
    }

    taper_tail(&mut curve);

    let onset = (BASAL_ONSET_RAMP_HOURS * 60.0 / DT_MINUTES) as usize;
    if onset > 0 && onset < n {
        for (i, c) in curve[..onset].iter_mut().enumerate() {
            *c *= smootherstep(i as f64 / onset as f64);
        }
    }

    let area: f64 = curve.iter().sum();
    if area > 0.0 {
        let scale = total_amount / area;
        for c in curve.iter_mut() {
            *c *= scale;
        }
    }
    curve
}

/// A rapid bolus's gamma for `dose_u`; `simulator.bolus_pk_for_dose`.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct BolusPk {
    pub k: f64,
    /// Minutes.
    pub theta: f64,
    /// Minutes.
    pub duration_min: f64,
}

/// `theta` minutes and `dia_base_hours` at the 5 U reference dose.
#[uniffi::export]
pub fn bolus_pk_for_dose(dose_u: f64, k: f64, theta: f64, dia_base_hours: f64) -> BolusPk {
    let sqrt_excess = dose_u.max(0.5).sqrt() - 5.0f64.sqrt();
    let duration_h = (dia_base_hours + BOLUS_DIA_DOSE_SCALE * sqrt_excess)
        .clamp(BOLUS_DIA_MIN_HOURS, BOLUS_DIA_MAX_HOURS);
    BolusPk {
        k,
        theta: theta * (1.0 + BOLUS_THETA_DOSE_SLOPE * sqrt_excess),
        duration_min: duration_h * 60.0,
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum InsulinPreset {
    AspartNovorapid,
    FiaspFasterAspart,
    LisproHumalog,
    LisproLyumjev,
    GlargineU100Lantus,
    GlargineU300Toujeo,
    DegludecTresiba,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum InsulinFamily {
    /// → [`bolus_pk_for_dose`], then [`gamma`].
    RapidGamma,
    /// → [`bateman`].
    BasalBateman,
}

/// SPEC/invariants.md §5. Rapid fields are zero on a basal, basal fields zero on a rapid.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct InsulinPresetSpec {
    pub preset: InsulinPreset,
    pub family: InsulinFamily,
    pub label: String,
    pub gamma_k: f64,
    /// Minutes, at 5 U.
    pub gamma_theta: f64,
    /// Hours, at 5 U.
    pub dia_base_hours: f64,
    /// 1/h.
    pub ka_per_hour: f64,
    pub ke_per_hour: f64,
    /// Minutes; the Bateman window.
    pub action_min: f64,
    /// Rendered verbatim beneath the selected chip. Keep it public-safe.
    pub citation: String,
}

/// (k, θ minutes, DIA hours at 5 U); aspart, the default rapid.
const RAPID: (f64, f64, f64) = (3.0, 30.0, 4.0);
/// (ka, ke) per hour; glargine U100, the default basal.
const GLARGINE_U100: (f64, f64) = (0.477, 0.0499);
const ULTRA_RAPID: (f64, f64, f64) = (2.55, 35.0, 3.4);
const RAPID_CITE: &str = "Simulator shape";
const ULTRA_RAPID_CITE: &str = "Simulator shape";
const BASAL_CITE: &str = "Label half-life";

#[uniffi::export]
pub fn insulin_preset_catalog() -> Vec<InsulinPresetSpec> {
    fn rapid(preset: InsulinPreset, label: &str, (k, theta, dia): (f64, f64, f64), cite: &str) -> InsulinPresetSpec {
        InsulinPresetSpec {
            preset,
            family: InsulinFamily::RapidGamma,
            label: label.to_string(),
            gamma_k: k,
            gamma_theta: theta,
            dia_base_hours: dia,
            ka_per_hour: 0.0,
            ke_per_hour: 0.0,
            action_min: 0.0,
            citation: cite.to_string(),
        }
    }
    fn basal(preset: InsulinPreset, label: &str, ka: f64, ke: f64, action_h: f64) -> InsulinPresetSpec {
        InsulinPresetSpec {
            preset,
            family: InsulinFamily::BasalBateman,
            label: label.to_string(),
            gamma_k: 0.0,
            gamma_theta: 0.0,
            dia_base_hours: 0.0,
            ka_per_hour: ka,
            ke_per_hour: ke,
            action_min: action_h * 60.0,
            citation: BASAL_CITE.to_string(),
        }
    }
    vec![
        rapid(InsulinPreset::AspartNovorapid, "Aspart - NovoRapid/Novolog", RAPID, RAPID_CITE),
        rapid(InsulinPreset::FiaspFasterAspart, "Faster aspart - Fiasp", ULTRA_RAPID, ULTRA_RAPID_CITE),
        rapid(InsulinPreset::LisproHumalog, "Lispro - Humalog", RAPID, RAPID_CITE),
        rapid(InsulinPreset::LisproLyumjev, "Ultra-rapid lispro - Lyumjev", ULTRA_RAPID, ULTRA_RAPID_CITE),
        basal(InsulinPreset::GlargineU100Lantus, "Glargine U100 - Lantus", GLARGINE_U100.0, GLARGINE_U100.1, 73.0),
        basal(InsulinPreset::GlargineU300Toujeo, "Glargine U300 - Toujeo", 0.156, 0.0377, 101.0),
        basal(InsulinPreset::DegludecTresiba, "Degludec - Tresiba", 0.187, 0.0277, 133.0),
    ]
}

/// PK of `units` of `spec`: a rapid's dose-scaled gamma or a basal's Bateman.
#[uniffi::export]
pub fn preset_curve(units: f64, spec: InsulinPresetSpec) -> Vec<f64> {
    match spec.family {
        InsulinFamily::RapidGamma => {
            let pk = bolus_pk_for_dose(units, spec.gamma_k, spec.gamma_theta, spec.dia_base_hours);
            gamma(units, pk.k, pk.theta, pk.duration_min)
        }
        InsulinFamily::BasalBateman => bateman(units, spec.action_min, spec.ka_per_hour, spec.ke_per_hour),
    }
}

/// Sums matching events onto `[grid_start_ms, +n_steps·STEP_MS)`, aligned by rounded offset.
#[uniffi::export]
pub fn bucketize(
    events: Vec<CurveEvent>,
    grid_start_ms: i64,
    n_steps: i32,
    kind: CurveKind,
) -> Result<Vec<f64>, CoreError> {
    if n_steps < 0 {
        return Err(CoreError::Internal {
            reason: format!("bucketize n_steps must be >= 0, got {n_steps}"),
        });
    }
    if n_steps > MAX_GRID_STEPS {
        return Err(CoreError::Internal {
            reason: format!("bucketize n_steps {n_steps} exceeds cap {MAX_GRID_STEPS}"),
        });
    }
    let n = n_steps as usize;
    let mut grid = vec![0.0f64; n];
    bucketize_into(&events, grid_start_ms, kind, &mut grid);
    Ok(grid)
}

/// [`bucketize`] into a caller-owned slice. `out` is ADDED to, not cleared.
pub(crate) fn bucketize_into(
    events: &[CurveEvent],
    grid_start_ms: i64,
    kind: CurveKind,
    out: &mut [f64],
) {
    let n = out.len();
    for ev in events {
        if ev.kind != kind {
            continue;
        }
        let offset = (((ev.start_ms - grid_start_ms) as f64) / STEP_MS as f64).round() as i64;
        for (j, &val) in ev.values.iter().enumerate() {
            let idx = offset + j as i64;
            if idx >= 0 && (idx as usize) < n {
                out[idx as usize] += val;
            }
        }
    }
}

/// Tail area at `at_ms`: `total` before onset, 0 after DIA; in-progress step counts as delivered.
#[uniffi::export]
pub fn on_board(events: Vec<CurveEvent>, at_ms: i64, kind: CurveKind) -> f64 {
    let mut acc = 0.0f64;
    for ev in &events {
        if ev.kind != kind {
            continue;
        }
        for (j, &val) in ev.values.iter().enumerate() {
            let step_start = ev.start_ms + j as i64 * ev.step_ms;
            if step_start >= at_ms {
                acc += val;
            }
        }
    }
    acc
}

/// The events layout's dose feats, in feat order: g, GI, U, min, h, U, min, h.
pub const EVENT_CHANNELS: [&str; 8] = [
    "carb_g",
    "carb_gi",
    "bolus_u",
    "bolus_peak_min",
    "bolus_dur_h",
    "basal_u",
    "basal_peak_min",
    "basal_dur_h",
];
/// GI of a meal that stores none, every food-builder meal among them.
pub const CARB_GI_DEFAULT: f64 = 50.0;

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum PointKind {
    Carb,
    Bolus,
    Basal,
}

/// A logged row as stored; `None` where the row stores nothing.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct DoseRecord {
    pub start_ms: i64,
    pub kind: PointKind,
    /// Grams for a carb, units for insulin.
    pub amount: f64,
    pub gi: Option<f64>,
    pub k: Option<f64>,
    /// Minutes.
    pub theta: Option<f64>,
    pub ka_per_hour: Option<f64>,
    pub ke_per_hour: Option<f64>,
    pub duration_min: f64,
    /// Absolute amount per step.
    pub custom_curve: Option<Vec<f64>>,
}

/// One dose at its onset: a carb's GI, or an insulin's peak minutes and duration hours; rest 0.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct PointDose {
    pub start_ms: i64,
    pub kind: PointKind,
    pub amount: f64,
    pub gi: f64,
    pub peak_min: f64,
    pub dur_h: f64,
}

/// `simulator.gamma_peak_min`.
fn gamma_peak_min(k: f64, theta: f64) -> f64 {
    (k - 1.0).max(0.0) * theta
}

/// `simulator.bateman_peak_min`: minutes to the peak of `exp(-ke t) − exp(-ka t)`.
fn bateman_peak_min(ka_per_hour: f64, ke_per_hour: f64) -> f64 {
    60.0 * (ka_per_hour / ke_per_hour).ln() / (ka_per_hour - ke_per_hour)
}

/// The training rule, `polyphemus_converter.dose_peak_dur` / `meal_gi`: a stored curve wins.
#[uniffi::export]
pub fn point_dose(record: DoseRecord) -> PointDose {
    let mut p = PointDose {
        start_ms: record.start_ms,
        kind: record.kind,
        amount: record.amount,
        gi: 0.0,
        peak_min: 0.0,
        dur_h: 0.0,
    };
    if record.kind == PointKind::Carb {
        p.gi = record.gi.unwrap_or(CARB_GI_DEFAULT);
        return p;
    }
    let stored_h = record.duration_min / 60.0;
    (p.peak_min, p.dur_h) = match (&record.custom_curve, record.kind, record.k, record.theta) {
        (Some(cc), ..) => {
            // np.argmax: the first of equal maxima.
            let first_max = (0..cc.len()).fold(0, |best, i| if cc[i] > cc[best] { i } else { best });
            (first_max as f64 * DT_MINUTES, cc.len() as f64 * DT_MINUTES / 60.0)
        }
        (None, PointKind::Basal, ..) => {
            let ka = record.ka_per_hour.unwrap_or(GLARGINE_U100.0);
            let ke = record.ke_per_hour.unwrap_or(GLARGINE_U100.1);
            (bateman_peak_min(ka, ke), stored_h)
        }
        (None, _, Some(k), Some(theta)) => (gamma_peak_min(k, theta), stored_h),
        _ => {
            let pk = bolus_pk_for_dose(record.amount, RAPID.0, RAPID.1, RAPID.2);
            (gamma_peak_min(pk.k, pk.theta), pk.duration_min / 60.0)
        }
    };
    p
}

/// [`EVENT_CHANNELS`] over `[grid_start_ms, +n_steps·STEP_MS)`, each dose at its rounded onset.
#[uniffi::export]
pub fn event_channels(
    doses: Vec<PointDose>,
    grid_start_ms: i64,
    n_steps: i32,
) -> Result<Vec<Vec<f64>>, CoreError> {
    if !(0..=MAX_GRID_STEPS).contains(&n_steps) {
        return Err(CoreError::Internal {
            reason: format!("event_channels n_steps {n_steps} outside [0, {MAX_GRID_STEPS}]"),
        });
    }
    let n = n_steps as usize;
    let mut out = vec![vec![0.0f64; n]; EVENT_CHANNELS.len()];
    // (dose feat, descriptor count): each dose's descriptors follow it.
    let feat_of = |kind: PointKind| match kind {
        PointKind::Carb => (0, 1),
        PointKind::Bolus => (2, 2),
        PointKind::Basal => (5, 2),
    };
    for d in &doses {
        if !(d.amount > 0.0) {
            continue;
        }
        let i = (((d.start_ms - grid_start_ms) as f64) / STEP_MS as f64).round() as i64;
        if i < 0 || i as usize >= n {
            continue;
        }
        let i = i as usize;
        let (f, _) = feat_of(d.kind);
        let descriptors: &[f64] = match d.kind {
            PointKind::Carb => &[d.gi],
            _ => &[d.peak_min, d.dur_h],
        };
        out[f][i] += d.amount;
        for (j, v) in descriptors.iter().enumerate() {
            out[f + 1 + j][i] += d.amount * v;
        }
    }
    // Same-step doses: summed, descriptors dose-weighted (`simulator.EventLog`).
    for kind in [PointKind::Carb, PointKind::Bolus, PointKind::Basal] {
        let (f, n_desc) = feat_of(kind);
        for i in 0..n {
            let dose = out[f][i];
            for j in 0..n_desc {
                out[f + 1 + j][i] = if dose > 0.0 { out[f + 1 + j][i] / dose } else { 0.0 };
            }
        }
    }
    Ok(out)
}

const DAY_MS: i64 = 86_400_000;
const MIN_MS: i64 = 60_000;

/// Bateman events whose `[start, start+DIA)` intersects `[from_ms, to_ms)`; sorted by `start_ms`.
#[uniffi::export]
pub fn extend_basal(
    schedule: BasalSchedule,
    from_ms: i64,
    to_ms: i64,
) -> Result<Vec<CurveEvent>, CoreError> {
    if to_ms < from_ms {
        return Err(CoreError::Internal {
            reason: format!("extend_basal window inverted: from {from_ms} > to {to_ms}"),
        });
    }
    let tz_ms = schedule.tz_offset_min as i64 * MIN_MS;
    let mut out: Vec<CurveEvent> = Vec::new();

    for dose in &schedule.doses {
        if dose.duration_min <= 0.0 || dose.dose_u == 0.0 {
            continue;
        }
        let dia_ms = (dose.duration_min * MIN_MS as f64) as i64;
        let tod_ms = dose.time_of_day_min as i64 * MIN_MS;
        // Bracket the local-day indices that can produce an overlapping start, then filter.
        let first_day = (from_ms - dia_ms + tz_ms).div_euclid(DAY_MS);
        let last_day = (to_ms + tz_ms).div_euclid(DAY_MS);
        let values = bateman(dose.dose_u, dose.duration_min, dose.ka_per_hour, dose.ke_per_hour);
        let mut day = first_day;
        while day <= last_day {
            let start_local = day * DAY_MS + tod_ms;
            let start_abs = start_local - tz_ms;
            let end_abs = start_abs + dia_ms;
            if end_abs > from_ms && start_abs < to_ms {
                out.push(CurveEvent {
                    start_ms: start_abs,
                    step_ms: STEP_MS,
                    kind: CurveKind::Insulin,
                    total: dose.dose_u,
                    values: values.clone(),
                });
            }
            day += 1;
        }
    }
    out.sort_by_key(|e| e.start_ms);
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::Value;

    const GOLDEN: &str = include_str!("testdata/curve_golden.json");
    /// `dose_events`: app-shaped rows through `polyphemus_converter`, the events training data.
    const PIPELINE_EVENTS: &str = include_str!("testdata/pipeline_golden_events.json");

    fn golden() -> Value {
        serde_json::from_str(GOLDEN).unwrap()
    }

    fn dose_events() -> Value {
        let v: Value = serde_json::from_str(PIPELINE_EVENTS).unwrap();
        v["dose_events"].clone()
    }

    fn record(r: &Value) -> DoseRecord {
        let opt = |k: &str| r.get(k).and_then(Value::as_f64);
        DoseRecord {
            start_ms: r["start_ms"].as_i64().unwrap(),
            kind: match r["kind"].as_str().unwrap() {
                "meal" => PointKind::Carb,
                "bolus" => PointKind::Bolus,
                _ => PointKind::Basal,
            },
            amount: r["amount"].as_f64().unwrap(),
            gi: opt("gi"),
            k: opt("k"),
            theta: opt("theta"),
            ka_per_hour: opt("ka_per_hour"),
            ke_per_hour: opt("ke_per_hour"),
            duration_min: r["duration_min"].as_f64().unwrap(),
            custom_curve: r.get("custom_curve").map(f64s),
        }
    }

    #[test]
    fn point_dose_follows_the_converter() {
        for r in dose_events()["records"].as_array().unwrap() {
            let p = point_dose(record(r));
            let want = &r["want"];
            for (name, got) in [("gi", p.gi), ("peak_min", p.peak_min), ("dur_h", p.dur_h)] {
                if let Some(w) = want.get(name).and_then(Value::as_f64) {
                    assert!((got - w).abs() <= 1e-9 * w.abs().max(1.0), "{name}: {got} vs {w} in {r}");
                }
            }
        }
    }

    /// Onset rounding, window edges and a same-step collision, against the training data.
    #[test]
    fn event_channels_follow_the_converter() {
        let g = dose_events();
        let doses: Vec<PointDose> =
            g["records"].as_array().unwrap().iter().map(|r| point_dose(record(r))).collect();
        let n = g["n_steps"].as_i64().unwrap() as i32;
        let got = event_channels(doses, g["grid_start_ms"].as_i64().unwrap(), n).unwrap();
        let names: Vec<&str> =
            g["channel_names"].as_array().unwrap().iter().map(|v| v.as_str().unwrap()).collect();
        assert_eq!(names, EVENT_CHANNELS);
        let tol = g["rel_tolerance"].as_f64().unwrap();
        for (k, want) in g["channels"].as_array().unwrap().iter().enumerate() {
            let want = f64s(want);
            assert_eq!(got[k].len(), want.len());
            for (i, (a, b)) in got[k].iter().zip(&want).enumerate() {
                assert!((a - b).abs() <= tol * b.abs().max(1.0), "{}[{i}]: {a} vs {b}", names[k]);
            }
        }
    }

    #[test]
    fn event_channels_refuse_a_hostile_size() {
        assert!(event_channels(vec![], 0, -1).is_err());
        assert!(event_channels(vec![], 0, MAX_GRID_STEPS + 1).is_err());
        assert_eq!(event_channels(vec![], 0, 0).unwrap().len(), EVENT_CHANNELS.len());
    }

    fn f64s(v: &Value) -> Vec<f64> {
        v.as_array().unwrap().iter().map(|x| x.as_f64().unwrap()).collect()
    }

    fn assert_close(got: &[f64], want: &[f64], tol: f64, what: &str) {
        assert_eq!(got.len(), want.len(), "{what}: length mismatch {} vs {}", got.len(), want.len());
        for (i, (g, w)) in got.iter().zip(want).enumerate() {
            assert!(
                (g - w).abs() <= tol,
                "{what}[{i}]: got {g}, want {w} (|d|={:.3e} > {tol:.1e})",
                (g - w).abs()
            );
        }
    }

    #[test]
    fn gamma_matches_simulator() {
        for c in golden()["gamma"].as_array().unwrap() {
            let got = gamma(
                c["total"].as_f64().unwrap(),
                c["k"].as_f64().unwrap(),
                c["theta"].as_f64().unwrap(),
                c["dur"].as_f64().unwrap(),
            );
            assert_close(&got, &f64s(&c["values"]), 1e-12, "gamma");
        }
    }

    #[test]
    fn gamma_sum_equals_total_and_zero_dur_is_single_step() {
        let v = gamma(60.0, 3.0, 20.0, 180.0);
        assert!((v.iter().sum::<f64>() - 60.0).abs() < 1e-9);
        assert_eq!(gamma(10.0, 3.0, 20.0, 0.0), vec![0.0]);
        assert_eq!(gamma(10.0, 3.0, 20.0, 3.0), vec![0.0]); // int(3/5)=0 ⇒ [0.0]
    }

    #[test]
    fn bateman_matches_simulator() {
        for c in golden()["bateman"].as_array().unwrap() {
            let got = bateman(
                c["total"].as_f64().unwrap(),
                c["dur"].as_f64().unwrap(),
                c["ka"].as_f64().unwrap(),
                c["ke"].as_f64().unwrap(),
            );
            assert_close(&got, &f64s(&c["values"]), 1e-12, "bateman");
        }
    }

    fn preset(p: InsulinPreset) -> InsulinPresetSpec {
        insulin_preset_catalog().into_iter().find(|s| s.preset == p).unwrap()
    }

    #[test]
    fn bateman_starts_at_zero_and_sums_to_total() {
        let lantus = preset(InsulinPreset::GlargineU100Lantus);
        let v = bateman(24.0, lantus.action_min, lantus.ka_per_hour, lantus.ke_per_hour);
        assert_eq!(v[0], 0.0);
        assert!((v.iter().sum::<f64>() - 24.0).abs() < 1e-9);
        assert_eq!(*v.last().unwrap(), 0.0); // tail-clipped to zero
    }

    #[test]
    fn bolus_pk_matches_simulator() {
        for c in golden()["bolus_pk"].as_array().unwrap() {
            let f = |key: &str| c[key].as_f64().unwrap();
            let got = bolus_pk_for_dose(f("dose"), f("base_k"), f("base_theta"), f("base_dia_h"));
            assert_close(&[got.k, got.theta, got.duration_min], &[f("k"), f("theta"), f("dur")], 1e-12, "bolus_pk");
        }
    }

    #[test]
    fn catalog_is_the_spec_table() {
        let aspart = preset(InsulinPreset::AspartNovorapid);
        assert_eq!((aspart.gamma_k, aspart.gamma_theta, aspart.dia_base_hours), (3.0, 30.0, 4.0));
        assert_eq!(preset(InsulinPreset::LisproHumalog).gamma_theta, 30.0);
        let fiasp = preset(InsulinPreset::FiaspFasterAspart);
        assert_eq!((fiasp.gamma_k, fiasp.gamma_theta, fiasp.dia_base_hours), (2.55, 35.0, 3.4));
        assert_eq!(preset(InsulinPreset::LisproLyumjev).gamma_k, 2.55);
        let deg = preset(InsulinPreset::DegludecTresiba);
        assert_eq!((deg.ka_per_hour, deg.ke_per_hour, deg.action_min), (0.187, 0.0277, 133.0 * 60.0));
    }

    #[test]
    fn preset_curve_sums_to_units_and_scales_with_dose() {
        let aspart = preset(InsulinPreset::AspartNovorapid);
        let small = preset_curve(2.0, aspart.clone());
        let big = preset_curve(20.0, aspart);
        assert!((small.iter().sum::<f64>() - 2.0).abs() < 1e-9);
        assert!((big.iter().sum::<f64>() - 20.0).abs() < 1e-9);
        assert!(big.len() > small.len(), "a larger dose must act longer");
        let deg = preset(InsulinPreset::DegludecTresiba);
        assert_eq!(preset_curve(18.0, deg.clone()).len(), (deg.action_min / DT_MINUTES) as usize);
    }

    #[test]
    fn bucketize_places_and_sums() {
        let g0 = 1_000_000_000_000i64;
        let a = CurveEvent {
            start_ms: g0 + 2 * STEP_MS,
            step_ms: STEP_MS,
            kind: CurveKind::Carb,
            total: 3.0,
            values: vec![1.0, 2.0],
        };
        let b = CurveEvent {
            start_ms: g0 + 2 * STEP_MS,
            step_ms: STEP_MS,
            kind: CurveKind::Carb,
            total: 10.0,
            values: vec![10.0],
        };
        let ins = CurveEvent {
            start_ms: g0,
            step_ms: STEP_MS,
            kind: CurveKind::Insulin,
            total: 5.0,
            values: vec![5.0],
        };
        let out = bucketize(vec![a, b, ins], g0, 6, CurveKind::Carb).unwrap();
        assert_eq!(out, vec![0.0, 0.0, 11.0, 2.0, 0.0, 0.0]);
    }

    #[test]
    fn bucketize_carries_pre_grid_tail() {
        let g0 = 0i64;
        // Starts one step before the grid; only values[1..] land in-window.
        let ev = CurveEvent {
            start_ms: -STEP_MS,
            step_ms: STEP_MS,
            kind: CurveKind::Insulin,
            total: 6.0,
            values: vec![1.0, 2.0, 3.0],
        };
        let out = bucketize(vec![ev], g0, 4, CurveKind::Insulin).unwrap();
        assert_eq!(out, vec![2.0, 3.0, 0.0, 0.0]);
    }

    #[test]
    fn bucketize_rejects_negative_n() {
        assert!(bucketize(vec![], 0, -1, CurveKind::Carb).is_err());
    }

    #[test]
    fn bucketize_rejects_oversized_n() {
        assert!(bucketize(vec![], 0, i32::MAX, CurveKind::Carb).is_err());
        assert!(bucketize(vec![], 0, MAX_GRID_STEPS + 1, CurveKind::Carb).is_err());
        assert!(bucketize(vec![], 0, MAX_GRID_STEPS, CurveKind::Carb).is_ok());
    }

    #[test]
    fn on_board_is_remaining_area() {
        let ev = CurveEvent {
            start_ms: 0,
            step_ms: STEP_MS,
            kind: CurveKind::Insulin,
            total: 6.0,
            values: vec![1.0, 2.0, 3.0], // steps start at 0, 5, 10 min
        };
        assert!((on_board(vec![ev.clone()], -1, CurveKind::Insulin) - 6.0).abs() < 1e-12);
        assert!((on_board(vec![ev.clone()], 0, CurveKind::Insulin) - 6.0).abs() < 1e-12);
        assert!((on_board(vec![ev.clone()], 1, CurveKind::Insulin) - 5.0).abs() < 1e-12);
        assert!((on_board(vec![ev.clone()], 2 * STEP_MS, CurveKind::Insulin) - 3.0).abs() < 1e-12);
        assert_eq!(on_board(vec![ev.clone()], 100 * STEP_MS, CurveKind::Insulin), 0.0);
        assert_eq!(on_board(vec![ev], 0, CurveKind::Carb), 0.0);
    }

    #[test]
    fn extend_basal_tiles_daily() {
        let lantus = preset(InsulinPreset::GlargineU100Lantus);
        let sched = BasalSchedule {
            tz_offset_min: 0,
            doses: vec![BasalDoseSpec {
                time_of_day_min: 8 * 60,
                dose_u: 24.0,
                duration_min: lantus.action_min,
                ka_per_hour: lantus.ka_per_hour,
                ke_per_hour: lantus.ke_per_hour,
            }],
        };
        let from = 0i64;
        let to = (2 * 24 + 12) * 3600 * 1000i64; // 2.5 days
        let evs = extend_basal(sched, from, to).unwrap();
        // 73 h tails from days -3, -2, -1 plus days 0, 1, 2.
        assert_eq!(evs.len(), 6);
        assert!(evs.windows(2).all(|w| w[0].start_ms <= w[1].start_ms));
        for e in &evs {
            assert_eq!(e.kind, CurveKind::Insulin);
            assert!((e.values.iter().sum::<f64>() - 24.0).abs() < 1e-9);
        }
    }

    #[test]
    fn extend_basal_background_is_near_flat() {
        let deg = preset(InsulinPreset::DegludecTresiba);
        let sched = BasalSchedule {
            tz_offset_min: 0,
            doses: vec![BasalDoseSpec {
                time_of_day_min: 8 * 60,
                dose_u: 24.0,
                duration_min: deg.action_min,
                ka_per_hour: deg.ka_per_hour,
                ke_per_hour: deg.ke_per_hour,
            }],
        };
        let day = 24 * 3600 * 1000i64;
        // 8-day window so the middle day is fully covered by overlapping 133 h tails.
        let evs = extend_basal(sched, 0, 8 * day).unwrap();
        let g0 = 4 * day;
        let n = (day / STEP_MS) as i32;
        let bg = bucketize(evs, g0, n, CurveKind::Insulin).unwrap();
        let daily: f64 = bg.iter().sum();
        let mean = daily / bg.len() as f64;
        let (mn, mx) = bg.iter().fold((f64::MAX, f64::MIN), |(a, b), &v| (a.min(v), b.max(v)));
        assert!(mn > 0.0, "degludec background should never trough to zero: min {mn}");
        assert!(mx < 1.5 * mn, "degludec steady state implausibly peaky: min {mn} max {mx} mean {mean}");
        assert!((daily - 24.0).abs() < 1e-6, "mid-window daily basal integral {daily} != dose");
    }

    #[test]
    fn counterfactual_more_carbs_larger_channel() {
        let g0 = 0i64;
        let small = bolus_gamma_carb(30.0);
        let big = bolus_gamma_carb(60.0);
        let cs = bucketize(vec![small], g0, 48, CurveKind::Carb).unwrap();
        let cb = bucketize(vec![big], g0, 48, CurveKind::Carb).unwrap();
        assert!(cs.iter().zip(&cb).all(|(a, b)| b >= a));
        assert!(cb.iter().sum::<f64>() > cs.iter().sum::<f64>());
    }

    fn bolus_gamma_carb(grams: f64) -> CurveEvent {
        CurveEvent {
            start_ms: 0,
            step_ms: STEP_MS,
            kind: CurveKind::Carb,
            total: grams,
            values: gamma(grams, 3.0, 20.0, 240.0),
        }
    }
}
