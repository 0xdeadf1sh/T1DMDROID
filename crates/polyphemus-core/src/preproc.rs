//! fp64 pre/post-processing, INFERENCE.md §§6-8; graph cut at head_raw (B,P,6,7) risk space.

use std::collections::BTreeMap;

use serde::Deserialize;

use crate::curve::EVENT_CHANNELS;
// clinical kovatchev_f/_inv not imported: (b)↔(c) crossings use descriptor's KovatchevParams.
use crate::CoreError;

/// 6 × 5 min steps = 30 min.
const PATCH_SIZE: usize = 6;
/// Feat 0, and the only risk-space channel.
const BG_CHANNEL: &str = "bg_absolute";
/// The curves layout's dose feats, and the whole layout of a descriptor with no `inputs` block.
const CURVES_CHANNELS: [&str; 2] = ["carb_intake", "insulin_combined"];
/// `ln(x / ref)` floors `x` here, as polyphemus-ai's `log_ratio` does.
const LOG_RATIO_FLOOR: f64 = 1e-6;
/// Per side of the median.
const N_SPREADS: usize = 3;
/// The only architecture this build decodes.
const ARCH_VERSION: &str = "risk-v7";
/// SPEC/inference.md §8.1's spread growth profile.
const SPREAD_GROWTH: &str = "sqrt-origin-distance";
/// The only `head.decoder` this build implements — the learned map of INFERENCE.md §8.2.
pub(crate) const HEAD_DECODER: &str = "learned-step-weights";
const N_QUANTILES: usize = 1 + 2 * N_SPREADS;
/// z-score denominator (INFERENCE.md §6).
const STD_FLOOR: f64 = 1e-8;
/// PyTorch `F.softplus`: `x > 20 ⇒ softplus(x) == x`.
const SOFTPLUS_THRESHOLD: f64 = 20.0;

/// scipy.savgol_coeffs(7,2,pos=6,use='dot') rationals /42, oldest→newest; order is load-bearing.
const SAVGOL_TAPS: [f64; 7] = [5.0, -3.0, -6.0, -4.0, 3.0, 15.0, 32.0];
const SAVGOL_DENOM: f64 = 42.0;
/// The goldens and the fp16-agreement probe are pinned to this window.
const SAVGOL_WINDOW: usize = 7;
/// Past the widest offered detent (25), small enough that a hostile value allocates nothing huge.
const SAVGOL_WINDOW_MAX: i32 = 99;

const RAIL_EPS_MGDL: f64 = 1e-3;
/// The 1e-3 risk spread floor alone yields ≳0.06 mg/dL, so a healthy fan clears this hugely.
const COLLAPSE_EPS_MGDL: f64 = 1e-4;
/// Quantile fan ascent, risk space.
const MONOTONE_TOL: f64 = 1e-9;

/// bg_absolute in Kovatchev risk space (f(bg)); carb/insulin in log1p space, INFERENCE.md §6.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record, Deserialize)]
pub struct ChannelStat {
    pub mean: f64,
    pub std: f64,
}

/// Trained risk params from descriptor (INFERENCE.md §5); never decode with free kovatchev_f/_inv.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record, Deserialize)]
pub struct KovatchevParams {
    #[serde(rename = "SCALE")]
    pub scale: f64,
    #[serde(rename = "POWER")]
    pub power: f64,
    #[serde(rename = "OFFSET")]
    pub offset: f64,
    /// mg/dL.
    #[serde(rename = "BG_CLAMP_MIN")]
    pub bg_clamp_min: f64,
    /// mg/dL.
    #[serde(rename = "BG_CLAMP_MAX")]
    pub bg_clamp_max: f64,
}

impl KovatchevParams {
    /// f(g)=scale·(ln(g)^power−offset), mg/dL→risk; clamps first so ln base>0, NaN→low bound.
    pub(crate) fn f(&self, mgdl: f64) -> f64 {
        let g = if mgdl.is_nan() {
            self.bg_clamp_min
        } else {
            mgdl.clamp(self.bg_clamp_min, self.bg_clamp_max)
        };
        self.scale * (g.ln().powf(self.power) - self.offset)
    }

    /// f_inv(r)=exp((r/scale+offset)^(1/power)); NaN/−inf→low rail, +inf→high.
    pub(crate) fn f_inv(&self, risk: f64) -> f64 {
        let r_lo = self.f(self.bg_clamp_min);
        let r_hi = self.f(self.bg_clamp_max);
        let r = if risk.is_nan() || risk == f64::NEG_INFINITY {
            r_lo
        } else if risk == f64::INFINITY {
            r_hi
        } else {
            risk
        };
        let r = r.clamp(r_lo, r_hi);
        let base = r / self.scale + self.offset; // ≥ 0 by the clamp above
        let mgdl = base.powf(1.0 / self.power).exp();
        mgdl.clamp(self.bg_clamp_min, self.bg_clamp_max)
    }

    /// `d f_inv / d risk`, mg/dL per risk unit; zero wherever a clamp binds.
    pub(crate) fn f_inv_grad(&self, risk: f64) -> f64 {
        if !(risk > self.f(self.bg_clamp_min) && risk < self.f(self.bg_clamp_max)) {
            return 0.0;
        }
        let base = risk / self.scale + self.offset;
        let e = 1.0 / self.power;
        base.powf(e).exp() * e * base.powf(e - 1.0) / self.scale
    }
}

/// Co-trained hour-of-day probe; absent when cut at head_raw (fail-open, no hour surfaced).
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct TimeHead {
    pub output_index: i32,
    pub n_bins: i32,
    pub bin_hours: f64,
}

/// Named and shaped in FILE order.
#[derive(Debug, Clone, PartialEq, uniffi::Record, Deserialize)]
pub struct HeadTensorSpec {
    pub name: String,
    pub shape: Vec<i32>,
}

/// The export's BG head; digest checked on load, so a mismatched pair can't decode silently.
#[derive(Debug, Clone, PartialEq, uniffi::Record, Deserialize)]
pub struct HeadSpec {
    pub file: String,
    pub dtype: String,
    pub byte_order: String,
    pub activation: String,
    pub sha256: String,
    pub d_model: i32,
    pub hidden: i32,
    pub out_dim: i32,
    /// Hidden→per-step-input rule (INFERENCE.md §8.2); rejected, not assumed, when unimplemented.
    pub decoder: String,
    pub tensors: Vec<HeadTensorSpec>,
}

/// How a dose feat reaches z (INFERENCE.md §6).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum DoseTransform {
    /// `ln(1 + max(x, 0))`.
    Log1p,
    /// `ln(x / reference)` where `x > 0`, else 0: a dose descriptor beside its dose.
    LogRatio,
}

/// One dose feat: `z = (transform(x) − mean) / (std + 1e-8)`.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct DoseChannel {
    pub name: String,
    pub stat: ChannelStat,
    pub transform: DoseTransform,
    /// Read by `LogRatio` only.
    pub reference: f64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum InputLayout {
    /// Carb appearance and insulin action curves, g/step and U/step.
    Curves,
    /// Each dose at its onset step with its descriptors, [`EVENT_CHANNELS`].
    Events,
}

/// The pre/post contract parsed from `descriptor.json` (INFERENCE.md §3.1, SPEC §2.4).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ModelDescriptor {
    pub bg: ChannelStat,
    /// Feats `1..=doses.len()`, in this order; the mask bit follows them.
    pub doses: Vec<DoseChannel>,
    pub input_layout: InputLayout,
    /// Every masked patch carries the no-dose fill: the model never reads a future dose.
    pub blind: bool,
    pub rope_base: i32,
    /// Additive floor on each softplus spread.
    pub quantile_spread_min: f64,
    /// β of the horizon-tied spreads, SPEC/inference.md §8.1; required.
    pub spread_tie_beta: f64,
    /// Blocked-position fill, fp16-safe.
    pub neg_fill: f64,
    pub prediction_horizon_hours: i32,
    pub max_context_patches: i32,
    pub min_context_patches: i32,
    pub patch_size: i32,
    pub n_input_features: i32,
    /// T: window left-padded into it so future patches sit at the right edge, matching RoPE.
    pub seq_len: i32,
    pub d_model: i32,
    /// The architecture the checkpoint was trained under; only `risk-v7` decodes through here.
    pub arch_version: String,
    /// INFERENCE.md §5.
    pub kovatchev: KovatchevParams,
    /// Default false in real-CGM deployment: a simulator-fit delta must never narrow the bands.
    pub conformal_enabled: bool,
    pub time: Option<TimeHead>,
    /// `None` costs no forecast, but a model without a head takes no adapter.
    pub head: Option<HeadSpec>,
}

impl ModelDescriptor {
    /// bg, the dose feats, the mask bit.
    pub(crate) fn n_feat(&self) -> usize {
        self.doses.len() + 2
    }

    /// Masked-announcement bit; unset lets a masked patch read as an observation, undetected.
    fn bg_masked_feat(&self) -> usize {
        self.doses.len() + 1
    }

    /// P = PREDICTION_PATCHES = horizon_hours · (60 / (patch_size · 5)).
    pub(crate) fn prediction_patches(&self) -> Result<usize, CoreError> {
        let step_min = self.patch_size as i64 * 5;
        if step_min <= 0 || 60 % step_min != 0 {
            return Err(CoreError::Internal {
                reason: format!("patch_size {} does not tile the hour", self.patch_size),
            });
        }
        let per_hour = 60 / step_min;
        Ok((self.prediction_horizon_hours as i64 * per_hour) as usize)
    }
}

/// Feat order and transforms; absent, the descriptor predates it and is curves / announced.
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct InputsDto {
    layout: String,
    masked_channel_policy: String,
    channels: Vec<ChannelSpecDto>,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct ChannelSpecDto {
    name: String,
    transform: String,
    #[serde(rename = "ref", default)]
    reference: Option<f64>,
}

impl InputsDto {
    fn curves_announced() -> Self {
        let spec = |name: &str, transform: &str| ChannelSpecDto {
            name: name.into(),
            transform: transform.into(),
            reference: None,
        };
        InputsDto {
            layout: "curves".into(),
            masked_channel_policy: "announced".into(),
            channels: vec![
                spec(BG_CHANNEL, "kovatchev"),
                spec(CURVES_CHANNELS[0], "log1p"),
                spec(CURVES_CHANNELS[1], "log1p"),
            ],
        }
    }
}

struct Inputs {
    bg: ChannelStat,
    doses: Vec<DoseChannel>,
    layout: InputLayout,
    blind: bool,
}

/// The stats must key exactly the channels: an extra one is a feat this build never lays.
fn parse_inputs(
    inputs: Option<InputsDto>,
    stats: &BTreeMap<String, ChannelStat>,
) -> Result<Inputs, CoreError> {
    fn refuse<T>(reason: String) -> Result<T, CoreError> {
        Err(CoreError::Decode { reason })
    }
    let inputs = inputs.unwrap_or_else(InputsDto::curves_announced);
    let (layout, want): (InputLayout, &[&str]) = match inputs.layout.as_str() {
        "curves" => (InputLayout::Curves, &CURVES_CHANNELS),
        "events" => (InputLayout::Events, &EVENT_CHANNELS),
        other => return refuse(format!("input layout {other:?} is neither curves nor events")),
    };
    let blind = match inputs.masked_channel_policy.as_str() {
        "announced" => false,
        "blind" => true,
        other => return refuse(format!("masked_channel_policy {other:?} is neither announced nor blind")),
    };
    let names: Vec<&str> = inputs.channels.iter().map(|c| c.name.as_str()).collect();
    if names.first() != Some(&BG_CHANNEL) || names[1..] != *want {
        return refuse(format!(
            "inputs.channels {names:?} is not the {} layout, {BG_CHANNEL} then {want:?}",
            inputs.layout
        ));
    }
    if inputs.channels[0].transform != "kovatchev" {
        return refuse(format!("{BG_CHANNEL} transform {:?} is not kovatchev", inputs.channels[0].transform));
    }
    let mut keys: Vec<&str> = stats.keys().map(String::as_str).collect();
    let mut sorted = names.clone();
    keys.sort_unstable();
    sorted.sort_unstable();
    if keys != sorted {
        return refuse(format!("normalization_stats keys {keys:?} are not inputs.channels {names:?}"));
    }
    let stat_of = |name: &str| -> Result<ChannelStat, CoreError> {
        let s = stats[name];
        if !(s.mean.is_finite() && s.std.is_finite() && s.std > 0.0) {
            return refuse(format!("normalization_stats {name} {s:?} needs a finite mean and std > 0"));
        }
        Ok(s)
    };
    let mut doses = Vec::with_capacity(want.len());
    for c in &inputs.channels[1..] {
        let (transform, reference) = match (c.transform.as_str(), c.reference) {
            ("log1p", _) => (DoseTransform::Log1p, 0.0),
            ("log_ratio", Some(r)) if r.is_finite() && r > 0.0 => (DoseTransform::LogRatio, r),
            (t, r) => return refuse(format!("{} transform {t:?} with ref {r:?} is not supported", c.name)),
        };
        doses.push(DoseChannel { name: c.name.clone(), stat: stat_of(&c.name)?, transform, reference });
    }
    Ok(Inputs { bg: stat_of(BG_CHANNEL)?, doses, layout, blind })
}

#[derive(Deserialize)]
struct TimeDto {
    output_index: i32,
    n_bins: i32,
    bin_hours: f64,
}

#[derive(Deserialize)]
struct ConformalDto {
    #[serde(default)]
    enabled: bool,
}

/// Geometry block verbatim, names kept; a projected schema risks silently dropping a constant.
#[derive(Deserialize)]
struct GeometryDto {
    #[serde(rename = "T")]
    t: i32,
    #[serde(rename = "PATCH_SIZE")]
    patch_size: i32,
    #[serde(rename = "N_INPUT_FEATURES")]
    n_input_features: i32,
    /// Absent costs nothing — the flatten runs off the two above; present, it must agree.
    #[serde(rename = "PATCH_DIM", default)]
    patch_dim: Option<i32>,
    #[serde(rename = "MIN_CONTEXT_PATCHES")]
    min_context_patches: i32,
    #[serde(rename = "MAX_CONTEXT_PATCHES")]
    max_context_patches: i32,
    #[serde(rename = "D_MODEL")]
    d_model: i32,
}

#[derive(Deserialize)]
struct ConstantsDto {
    #[serde(rename = "ROPE_BASE")]
    rope_base: i32,
    #[serde(rename = "BG_QUANTILE_SPREAD_MIN")]
    quantile_spread_min: f64,
    #[serde(rename = "SPREAD_TIE_BETA")]
    spread_tie_beta: f64,
    #[serde(rename = "SPREAD_GROWTH")]
    spread_growth: String,
    neg_fill: f64,
    #[serde(rename = "PREDICTION_HORIZON_HOURS")]
    prediction_horizon_hours: i32,
}

/// Only the patch tensor is read here; every other entry is the runtime's business.
#[derive(Deserialize)]
struct IoDto {
    #[serde(default)]
    input_patches: Option<IoTensorDto>,
}

#[derive(Deserialize)]
struct IoTensorDto {
    #[serde(default)]
    shape: Vec<i32>,
}

#[derive(Deserialize)]
struct DescriptorDto {
    arch_version: String,
    normalization_stats: BTreeMap<String, ChannelStat>,
    #[serde(default)]
    inputs: Option<InputsDto>,
    geometry: GeometryDto,
    constants: ConstantsDto,
    #[serde(default)]
    io: Option<IoDto>,
    /// No safe default: absent ⇒ rejected, never decoded against a guessed scale.
    kovatchev: KovatchevParams,
    #[serde(default)]
    conformal: Option<ConformalDto>,
    #[serde(default)]
    time: Option<TimeDto>,
    #[serde(default)]
    head: Option<HeadSpec>,
}

/// SPEC §2.4. Never panics: malformed JSON or a missing field returns `Err(CoreError::Decode)`.
#[uniffi::export]
pub fn parse_descriptor(json: String) -> Result<ModelDescriptor, CoreError> {
    let d: DescriptorDto = serde_json::from_str(&json).map_err(|e| CoreError::Decode {
        reason: format!("descriptor parse: {e}"),
    })?;
    let inputs = parse_inputs(d.inputs, &d.normalization_stats)?;
    let n_feat = inputs.doses.len() + 2;
    if d.geometry.n_input_features as usize != n_feat {
        return Err(CoreError::Decode {
            reason: format!(
                "n_input_features {} != {n_feat}; inputs.channels names {} normalized channels \
                 plus the mask bit",
                d.geometry.n_input_features,
                n_feat - 1
            ),
        });
    }
    // risk-v5 would decode finite and wrong: its masked set and step states were per span.
    if d.arch_version != ARCH_VERSION {
        return Err(CoreError::Decode {
            reason: format!(
                "arch_version {:?} is not {ARCH_VERSION}; this build decodes the trailing-horizon \
                 head and cannot run another architecture",
                d.arch_version
            ),
        });
    }
    if let Some(h) = &d.head {
        if h.decoder != HEAD_DECODER {
            return Err(CoreError::Decode {
                reason: format!(
                    "head decoder {:?} is not {HEAD_DECODER}",
                    h.decoder
                ),
            });
        }
    }
    let time = match d.time {
        None => None,
        Some(t) => {
            if t.n_bins <= 0 {
                return Err(CoreError::Decode {
                    reason: format!("time.n_bins {} must be > 0", t.n_bins),
                });
            }
            if !(t.bin_hours.is_finite() && t.bin_hours > 0.0) {
                return Err(CoreError::Decode {
                    reason: format!("time.bin_hours {} must be finite and > 0", t.bin_hours),
                });
            }
            Some(TimeHead {
                output_index: t.output_index,
                n_bins: t.n_bins,
                bin_hours: t.bin_hours,
            })
        }
    };
    let declared_patch_dim = d.geometry.patch_dim;
    let declared_patch_width = d
        .io
        .as_ref()
        .and_then(|io| io.input_patches.as_ref())
        .and_then(|p| p.shape.last().copied());
    let g = d.geometry;
    let c = d.constants;
    if c.spread_growth != SPREAD_GROWTH {
        return Err(CoreError::Decode {
            reason: format!(
                "SPREAD_GROWTH {:?} is not {SPREAD_GROWTH:?}, the only fan this build decodes",
                c.spread_growth
            ),
        });
    }
    let desc = ModelDescriptor {
        bg: inputs.bg,
        doses: inputs.doses,
        input_layout: inputs.layout,
        blind: inputs.blind,
        rope_base: c.rope_base,
        quantile_spread_min: c.quantile_spread_min,
        spread_tie_beta: c.spread_tie_beta,
        neg_fill: c.neg_fill,
        prediction_horizon_hours: c.prediction_horizon_hours,
        max_context_patches: g.max_context_patches,
        min_context_patches: g.min_context_patches,
        patch_size: g.patch_size,
        n_input_features: g.n_input_features,
        seq_len: g.t,
        d_model: g.d_model,
        arch_version: d.arch_version,
        kovatchev: d.kovatchev,
        conformal_enabled: d.conformal.map(|x| x.enabled).unwrap_or(false),
        time,
        head: d.head,
    };

    // Decode-critical drift is refused, not trusted.
    for (name, v) in [("seq_len", desc.seq_len), ("d_model", desc.d_model)] {
        // A negative dimension casts to a colossal usize and the allocation aborts the process.
        if v < 1 {
            return Err(CoreError::Decode {
                reason: format!("geometry {name} = {v} must be >= 1"),
            });
        }
    }
    if desc.seq_len < desc.max_context_patches {
        return Err(CoreError::Decode {
            reason: format!(
                "seq_len {} cannot hold max_context_patches {}",
                desc.seq_len, desc.max_context_patches
            ),
        });
    }
    if desc.patch_size != PATCH_SIZE as i32 {
        return Err(CoreError::Decode {
            reason: format!("patch_size {} != fixed architecture {PATCH_SIZE}", desc.patch_size),
        });
    }
    // The flatten width the graph was built at; a disagreement mis-lays every step of every patch.
    let patch_dim = desc.patch_size * desc.n_input_features;
    for (name, declared) in [
        ("geometry PATCH_DIM", declared_patch_dim),
        ("io.input_patches patch width", declared_patch_width),
    ] {
        match declared {
            Some(v) if v != patch_dim => {
                return Err(CoreError::Decode {
                    reason: format!("{name} {v} != PATCH_SIZE*N_INPUT_FEATURES {patch_dim}"),
                })
            }
            _ => {}
        }
    }
    if !(desc.neg_fill.is_finite() && desc.neg_fill < 0.0) {
        return Err(CoreError::Decode {
            reason: format!("neg_fill {} must be finite and < 0", desc.neg_fill),
        });
    }
    if !(desc.quantile_spread_min.is_finite() && desc.quantile_spread_min >= 0.0) {
        return Err(CoreError::Decode {
            reason: format!(
                "quantile_spread_min {} must be finite and >= 0",
                desc.quantile_spread_min
            ),
        });
    }
    if !(desc.spread_tie_beta.is_finite() && desc.spread_tie_beta >= 0.0) {
        return Err(CoreError::Decode {
            reason: format!("spread_tie_beta {} must be finite and >= 0", desc.spread_tie_beta),
        });
    }
    if !(desc.min_context_patches > 0 && desc.min_context_patches <= desc.max_context_patches) {
        return Err(CoreError::Decode {
            reason: format!(
                "context patch bounds invalid: require 0 < min_context_patches ({}) <= max_context_patches ({})",
                desc.min_context_patches, desc.max_context_patches
            ),
        });
    }
    if desc.prediction_horizon_hours <= 0 {
        return Err(CoreError::Decode {
            reason: format!(
                "prediction_horizon_hours {} must be > 0",
                desc.prediction_horizon_hours
            ),
        });
    }
    if desc.rope_base <= 0 {
        return Err(CoreError::Decode {
            reason: format!("rope_base {} must be > 0", desc.rope_base),
        });
    }
    // bg_clamp_min>=1 keeps ln>=0; scale>0 keeps f increasing; power>0 keeps 1/power finite.
    let k = desc.kovatchev;
    if ![k.scale, k.power, k.offset, k.bg_clamp_min, k.bg_clamp_max]
        .iter()
        .all(|v| v.is_finite())
    {
        return Err(CoreError::Decode {
            reason: format!("kovatchev block has a non-finite constant: {k:?}"),
        });
    }
    if k.scale <= 0.0 || k.power <= 0.0 {
        return Err(CoreError::Decode {
            reason: format!("kovatchev scale {} and power {} must be > 0", k.scale, k.power),
        });
    }
    if !(k.bg_clamp_min >= 1.0 && k.bg_clamp_min < k.bg_clamp_max) {
        return Err(CoreError::Decode {
            reason: format!(
                "kovatchev bounds invalid: require 1 <= bg_clamp_min ({}) < bg_clamp_max ({})",
                k.bg_clamp_min, k.bg_clamp_max
            ),
        });
    }
    // Prove the round trip is total at both rails before any forecast rides it.
    let (r_lo, r_hi) = (k.f(k.bg_clamp_min), k.f(k.bg_clamp_max));
    if !(r_lo.is_finite() && r_hi.is_finite() && r_lo < r_hi)
        || !k.f_inv(r_lo).is_finite()
        || !k.f_inv(r_hi).is_finite()
    {
        return Err(CoreError::Decode {
            reason: format!("kovatchev transform is not total on [{}, {}]", k.bg_clamp_min, k.bg_clamp_max),
        });
    }
    if desc.prediction_patches().is_err() {
        return Err(CoreError::Decode {
            reason: format!(
                "patch_size {} / prediction_horizon_hours {} does not tile the prediction hour",
                desc.patch_size, desc.prediction_horizon_hours
            ),
        });
    }

    Ok(desc)
}

/// Odd, in [1, SAVGOL_WINDOW_MAX]; fails closed since an even window has no centred abscissa.
fn validate_window(window: i32) -> Result<usize, CoreError> {
    if window < 1 || window > SAVGOL_WINDOW_MAX || window % 2 == 0 {
        return Err(CoreError::Internal {
            reason: format!(
                "savgol window {window} must be odd and in [1, {SAVGOL_WINDOW_MAX}]"
            ),
        });
    }
    Ok(window as usize)
}

/// Endpoint taps (window, polyorder=2) as (taps, denom); caller divides ONCE, w=7 exact over 42.
fn savgol_endpoint_taps(window: usize) -> (Vec<f64>, f64) {
    match window {
        1 => (vec![1.0], 1.0),
        SAVGOL_WINDOW => (SAVGOL_TAPS.to_vec(), SAVGOL_DENOM),
        w => (savgol_endpoint_taps_general(w), 1.0),
    }
}

/// Normalized (sums to 1). `window < 3` is singular: the `S2` division at `m = 0`.
fn savgol_endpoint_taps_general(window: usize) -> Vec<f64> {
    let m = ((window - 1) / 2) as f64;
    let s0 = window as f64;
    let s2 = m * (m + 1.0) * (2.0 * m + 1.0) / 3.0;
    let s4 = m * (m + 1.0) * (2.0 * m + 1.0) * (3.0 * m * m + 3.0 * m - 1.0) / 15.0;
    let det = s0 * s4 - s2 * s2;
    (0..window)
        .map(|i| {
            let u = i as f64 - m;
            (s4 - s2 * u * u) / det + m * (u / s2) + m * m * (s0 * u * u - s2) / det
        })
        .collect()
}

/// Causal Savitzky-Golay (INFERENCE.md §7.1): out[t] is degree-2 fit over x[t-(window-1)..=t].
#[uniffi::export]
pub fn causal_smooth(
    series: Vec<f64>,
    clamp_min: Option<f64>,
    clamp_max: Option<f64>,
    window: i32,
) -> Vec<f64> {
    let w = validate_window(window).unwrap_or(SAVGOL_WINDOW);
    causal_smooth_w(&series, clamp_min, clamp_max, w)
}

fn causal_smooth_w(
    series: &[f64],
    clamp_min: Option<f64>,
    clamp_max: Option<f64>,
    window: usize,
) -> Vec<f64> {
    let n = series.len();
    let mut out = vec![0.0f64; n];
    if n == 0 {
        return out;
    }
    let (taps, denom) = savgol_endpoint_taps(window);
    for t in 0..n {
        let mut acc = 0.0f64;
        for (j, &tap) in taps.iter().enumerate() {
            let idx = t as isize - (window as isize - 1) + j as isize;
            let xv = if idx < 0 { series[0] } else { series[idx as usize] };
            acc += tap * xv;
        }
        let mut v = acc / denom;
        if let Some(lo) = clamp_min {
            if v < lo {
                v = lo;
            }
        }
        if let Some(hi) = clamp_max {
            if v > hi {
                v = hi;
            }
        }
        out[t] = v;
    }
    out
}

/// feat 0 is bg risk-z; feat `1 + i` is `doses[i]`'s transform, then z (INFERENCE.md §6).
fn normalize_feat(d: &ModelDescriptor, feat: usize, x: f64) -> f64 {
    if feat == 0 {
        return (d.kovatchev.f(x) - d.bg.mean) / (d.bg.std + STD_FLOOR);
    }
    let c = &d.doses[feat - 1];
    let pre = match c.transform {
        DoseTransform::Log1p => x.max(0.0).ln_1p(),
        DoseTransform::LogRatio if x > 0.0 => (x.max(LOG_RATIO_FLOOR) / c.reference).ln(),
        DoseTransform::LogRatio => 0.0,
    };
    (pre - c.stat.mean) / (c.stat.std + STD_FLOOR)
}

fn denormalize_bg(d: &ModelDescriptor, z: f64) -> f64 {
    d.kovatchev.f_inv(z * (d.bg.std + STD_FLOOR) + d.bg.mean)
}

fn check_sample_len(desc: &ModelDescriptor, len: usize) -> Result<(), CoreError> {
    if len == desc.doses.len() + 1 {
        return Ok(());
    }
    Err(CoreError::Internal {
        reason: format!("a sample is bg plus {} dose channels, got {len} values", desc.doses.len()),
    })
}

/// Raw `[bg_mgdl, doses…]`, in feat order → z.
#[uniffi::export]
pub fn normalize_sample(desc: &ModelDescriptor, raw: Vec<f64>) -> Result<Vec<f64>, CoreError> {
    check_sample_len(desc, raw.len())?;
    Ok(raw.iter().enumerate().map(|(f, x)| normalize_feat(desc, f, *x)).collect())
}

/// z `[bg, doses…]` → raw units; a `LogRatio` feat maps no dose and a dose at `ref` both to 0.
#[uniffi::export]
pub fn denormalize_sample(desc: &ModelDescriptor, z: Vec<f64>) -> Result<Vec<f64>, CoreError> {
    check_sample_len(desc, z.len())?;
    let mut out = vec![denormalize_bg(desc, z[0])];
    for (c, v) in desc.doses.iter().zip(&z[1..]) {
        if c.transform == DoseTransform::LogRatio {
            return Err(CoreError::Internal {
                reason: format!("{} has no inverse", c.name),
            });
        }
        out.push((v * (c.stat.std + STD_FLOOR) + c.stat.mean).exp_m1().max(0.0));
    }
    Ok(out)
}

/// patches step-major: (patch·PATCH_SIZE+step)·n_feat+feat; attn_mask T·T, 0=attend/neg_fill=block.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct GraphInput {
    pub n_ctx: i32,
    pub t: i32,
    pub patch_dim: i32,
    /// P: the horizon is always the window's last `n_horizon` patches.
    pub n_horizon: i32,
    pub patches: Vec<f32>,
    pub attn_mask: Vec<f32>,
    /// mg/dL, the last context step (§7.4).
    pub anchor: f64,
    /// Absolute patch index of the first horizon patch.
    pub first_forecast_patch: i32,
}

/// Ascending, unique, context-relative; the last context patch carries the anchor, so never a gap.
fn resolve_gaps(gaps: &[i32], n_ctx: usize) -> Result<Vec<usize>, CoreError> {
    let mut out: Vec<usize> = Vec::with_capacity(gaps.len());
    for &g in gaps {
        if g < 0 || g as usize + 1 >= n_ctx {
            return Err(CoreError::Internal {
                reason: format!("gap patch {g} is not a context patch left of the anchor patch"),
            });
        }
        out.push(g as usize);
    }
    out.sort_unstable();
    out.dedup();
    Ok(out)
}

/// INFERENCE.md §§7.2-7.4: smoothing is BG-only; `doses`/`announced` follow `desc.doses` order.
#[uniffi::export]
pub fn build_graph_input(
    desc: &ModelDescriptor,
    bg: Vec<f64>,
    doses: Vec<Vec<f64>>,
    announced: Option<Vec<Vec<f64>>>,
    gap_patches: Vec<i32>,
    smoothing_window: i32,
) -> Result<GraphInput, CoreError> {
    let bg_window = validate_window(smoothing_window)?;
    let n = bg.len();
    let n_dose = desc.doses.len();
    if n == 0 || doses.len() != n_dose || doses.iter().any(|d| d.len() != n) {
        let lens: Vec<usize> = doses.iter().map(Vec::len).collect();
        return Err(CoreError::Internal {
            reason: format!(
                "need bg plus {n_dose} dose channels, one length > 0: bg={n} doses={lens:?}"
            ),
        });
    }
    if n % PATCH_SIZE != 0 {
        return Err(CoreError::Internal {
            reason: format!("history length {n} is not a multiple of PATCH_SIZE {PATCH_SIZE}"),
        });
    }
    let n_ctx = n / PATCH_SIZE;
    if n_ctx < desc.min_context_patches as usize || n_ctx > desc.max_context_patches as usize {
        return Err(CoreError::Internal {
            reason: format!(
                "n_ctx {n_ctx} outside [{}, {}]",
                desc.min_context_patches, desc.max_context_patches
            ),
        });
    }
    let t = desc.seq_len as usize;
    let p = desc.prediction_patches()?;
    let n_real = n_ctx + p;
    if n_real > t {
        return Err(CoreError::Internal {
            reason: format!("window of {n_real} patches does not fit the graph's T={t}"),
        });
    }
    let gaps = resolve_gaps(&gap_patches, n_ctx)?;
    let pred_steps = p * PATCH_SIZE;
    if let Some(a) = &announced {
        let refuse = |reason: String| Err(CoreError::Internal { reason });
        if desc.blind {
            return refuse("a blind model reads no announced dose".into());
        }
        if a.len() != n_dose || a.iter().any(|v| v.len() != pred_steps) {
            let lens: Vec<usize> = a.iter().map(Vec::len).collect();
            return refuse(format!(
                "announced doses must be {n_dose} channels of P*S {pred_steps} steps, got {lens:?}"
            ));
        }
    }

    // Filter BG per visible run: a gap's own BG must not leak across it.
    let mut sm_bg = vec![0.0f64; n];
    {
        let mut masked_step = vec![false; n];
        for &q in &gaps {
            for step in 0..PATCH_SIZE {
                masked_step[q * PATCH_SIZE + step] = true;
            }
        }
        let mut i = 0usize;
        while i < n {
            if masked_step[i] {
                sm_bg[i] = bg[i];
                i += 1;
                continue;
            }
            let start = i;
            while i < n && !masked_step[i] {
                i += 1;
            }
            let run = causal_smooth_w(
                &bg[start..i],
                Some(desc.kovatchev.bg_clamp_min),
                Some(desc.kovatchev.bg_clamp_max),
                bg_window,
            );
            sm_bg[start..i].copy_from_slice(&run);
        }
    }

    let pad0 = t - n_real;
    let n_feat = desc.n_feat();
    let bit = desc.bg_masked_feat();
    let mut patches = vec![0.0f32; t * PATCH_SIZE * n_feat];
    let mut ctx_bg_z = vec![0.0f64; n]; // f64 for the anchor read-back
    for gs in 0..n {
        let base = ((pad0 + gs / PATCH_SIZE) * PATCH_SIZE + gs % PATCH_SIZE) * n_feat;
        ctx_bg_z[gs] = normalize_feat(desc, 0, sm_bg[gs]);
        patches[base] = ctx_bg_z[gs] as f32;
        for (k, d) in doses.iter().enumerate() {
            patches[base + 1 + k] = normalize_feat(desc, 1 + k, d[gs]) as f32;
        }
    }

    // No-event baseline is normalize(0); a literal z=0 would fake a phantom dose via log1p.
    let no_dose: Vec<f32> = (0..n_dose).map(|k| normalize_feat(desc, 1 + k, 0.0) as f32).collect();
    for j in 0..pred_steps {
        let patch = pad0 + n_ctx + j / PATCH_SIZE;
        let base = (patch * PATCH_SIZE + j % PATCH_SIZE) * n_feat;
        for k in 0..n_dose {
            patches[base + 1 + k] = match &announced {
                Some(a) => normalize_feat(desc, 1 + k, a[k][j]) as f32,
                None => no_dose[k],
            };
        }
    }

    let mut visible = vec![true; t];
    for v in visible.iter_mut().take(pad0) {
        *v = false; // a pad row is neither visible nor masked
    }
    // A gap keeps its logged doses under either policy; only the horizon's are withheld.
    let withheld = gaps.iter().map(|&q| pad0 + q).chain(pad0 + n_ctx..pad0 + n_real);
    for patch in withheld {
        visible[patch] = false;
        for step in 0..PATCH_SIZE {
            let base = (patch * PATCH_SIZE + step) * n_feat;
            patches[base] = 0.0;
            patches[base + bit] = 1.0;
        }
    }

    // SPEC/inference.md §4.
    let mut attn = vec![desc.neg_fill as f32; t * t];
    for row in 0..t {
        let row_is_pad = row < pad0;
        let row_is_masked = !row_is_pad && !visible[row];
        for col in 0..t {
            let col_is_pad = col < pad0;
            let allow = if row_is_pad || col_is_pad {
                row == col // a pad row reads only itself; no all-blocked row
            } else {
                visible[col] || row_is_masked
            };
            if allow {
                attn[row * t + col] = 0.0;
            }
        }
    }

    // Must be VISIBLE: a gap's feat 0 decodes to a plausible mg/dL.
    let anchor = denormalize_bg(desc, ctx_bg_z[n - 1]);

    Ok(GraphInput {
        n_ctx: n_ctx as i32,
        t: t as i32,
        patch_dim: (PATCH_SIZE * n_feat) as i32,
        n_horizon: p as i32,
        patches,
        attn_mask: attn,
        anchor,
        first_forecast_patch: (pad0 + n_ctx) as i32,
    })
}

/// §8.1: g = √d / mean √d over `n` steps, d = p + 1 the steps from the forecast origin.
pub(crate) fn spread_growth(n: usize) -> Vec<f64> {
    let root: Vec<f64> = (1..=n).map(|d| (d as f64).sqrt()).collect();
    let mean = root.iter().sum::<f64>() / n as f64;
    root.iter().map(|r| r / mean).collect()
}

/// Matches PyTorch `F.softplus` (beta=1, threshold=20).
fn softplus(x: f64) -> f64 {
    if x > SOFTPLUS_THRESHOLD {
        x
    } else {
        x.exp().ln_1p()
    }
}

/// Step-major over the horizon: i = patch·PATCH_SIZE + step.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Forecast {
    pub median_risk: Vec<f64>,
    pub q_tau_risk: Vec<f64>,
    pub median_bg: Vec<f64>,
    pub bands_mgdl: Vec<f64>,
}

/// head_raw is P·PATCH_SIZE·7 risk-space: col0 median delta, 1-3 τ>.5, 4-6 τ<.5, INFERENCE §8.1.
#[uniffi::export]
pub fn assemble_decode(
    desc: &ModelDescriptor,
    head_raw: Vec<f64>,
    anchor: f64,
    carry_spread: Vec<f64>,
) -> Result<Forecast, CoreError> {
    let stride = PATCH_SIZE * N_QUANTILES;
    if head_raw.is_empty() || head_raw.len() % stride != 0 {
        return Err(CoreError::Internal {
            reason: format!(
                "head_raw length {} is not a multiple of PATCH_SIZE*N_QUANTILES {stride}",
                head_raw.len()
            ),
        });
    }
    if !anchor.is_finite() {
        return Err(CoreError::Internal { reason: format!("anchor {anchor} is not finite") });
    }
    let carry: [f64; 2 * N_SPREADS] = match carry_spread.len() {
        0 => [0.0; 2 * N_SPREADS],
        1 => [carry_spread[0]; 2 * N_SPREADS],
        n if n == 2 * N_SPREADS => {
            let mut c = [0.0; 2 * N_SPREADS];
            c.copy_from_slice(&carry_spread);
            c
        }
        n => {
            return Err(CoreError::Internal {
                reason: format!(
                    "carry_spread must hold 0, 1 or {} values (per level), got {n}",
                    2 * N_SPREADS
                ),
            })
        }
    };
    if carry.iter().any(|c| !c.is_finite() || *c < 0.0) {
        return Err(CoreError::Internal {
            reason: "carry_spread must be finite and non-negative on every level".into(),
        });
    }
    let kov = desc.kovatchev;
    let floor = desc.quantile_spread_min;
    let beta = desc.spread_tie_beta;
    let n_steps = head_raw.len() / N_QUANTILES;
    let anchor_risk = kov.f(anchor.clamp(kov.bg_clamp_min, kov.bg_clamp_max));

    let median: Vec<f64> = (0..n_steps).map(|i| anchor_risk + head_raw[i * N_QUANTILES]).collect();

    // SPEC/inference.md §8.1: each level's spread is its horizon mean · g · (1 + β·|delta|).
    let mut mean = [0.0f64; 2 * N_SPREADS];
    for i in 0..n_steps {
        for (k, s) in mean.iter_mut().enumerate() {
            *s += softplus(head_raw[i * N_QUANTILES + 1 + k]) + floor;
        }
    }
    for s in mean.iter_mut() {
        *s /= n_steps as f64;
    }
    let growth = spread_growth(n_steps);

    let mut median_risk = vec![0.0f64; n_steps];
    let mut q_tau_risk = vec![0.0f64; n_steps * N_QUANTILES];
    let mut median_bg = vec![0.0f64; n_steps];
    let mut bands_mgdl = vec![0.0f64; n_steps * N_QUANTILES];
    for i in 0..n_steps {
        let mi = median[i];
        let mut up = [0.0f64; N_SPREADS];
        let mut dn = [0.0f64; N_SPREADS];
        let mut cs_up = 0.0f64;
        let mut cs_dn = 0.0f64;
        let scale = growth[i] * (1.0 + beta * head_raw[i * N_QUANTILES].abs());
        for k in 0..N_SPREADS {
            cs_up += mean[k] * scale;
            cs_dn += mean[N_SPREADS + k] * scale;
            // Independent increments add variances; zero-skip keeps single-window decode exact.
            let (c_up, c_dn) = (carry[k], carry[N_SPREADS + k]);
            up[k] = mi + if c_up == 0.0 { cs_up } else { c_up.hypot(cs_up) };
            dn[k] = mi - if c_dn == 0.0 { cs_dn } else { c_dn.hypot(cs_dn) };
        }
        // Ascending τ: [dn.flip | m | up] = [.05 .1 .25 | .5 | .75 .9 .95].
        let row = i * N_QUANTILES;
        q_tau_risk[row] = dn[2];
        q_tau_risk[row + 1] = dn[1];
        q_tau_risk[row + 2] = dn[0];
        q_tau_risk[row + 3] = mi;
        q_tau_risk[row + 4] = up[0];
        q_tau_risk[row + 5] = up[1];
        q_tau_risk[row + 6] = up[2];
        median_risk[i] = mi;
        median_bg[i] = kov.f_inv(mi);
        for k in 0..N_QUANTILES {
            bands_mgdl[row + k] = kov.f_inv(q_tau_risk[row + k]);
        }
    }

    Ok(Forecast {
        median_risk,
        q_tau_risk,
        median_bg,
        bands_mgdl,
    })
}

/// The fan at arbitrary τ, mg/dL: linear interpolation in RISK space, then f_inv; no category use.
#[uniffi::export]
pub fn band_line(desc: &ModelDescriptor, f: &Forecast, tau: f64) -> Result<Vec<f64>, CoreError> {
    // [`band_line_at`] cannot check this: a whole number of steps can still be the wrong number.
    let n_steps = f.median_risk.len();
    if f.q_tau_risk.len() != n_steps * N_QUANTILES {
        return Err(CoreError::Internal {
            reason: format!(
                "fan of {} values does not match {n_steps} steps x {N_QUANTILES} levels",
                f.q_tau_risk.len()
            ),
        });
    }
    band_line_at(desc, f.q_tau_risk.clone(), tau)
}

/// Same line from a bare fan: n_steps·N_QUANTILES risk values, ascending τ per step.
#[uniffi::export]
pub fn band_line_at(
    desc: &ModelDescriptor,
    q_tau_risk: Vec<f64>,
    tau: f64,
) -> Result<Vec<f64>, CoreError> {
    if !tau.is_finite() {
        return Err(CoreError::Internal {
            reason: format!("tau {tau} must be finite"),
        });
    }
    if q_tau_risk.len() % N_QUANTILES != 0 {
        return Err(CoreError::Internal {
            reason: format!(
                "fan of {} values is not a whole number of {N_QUANTILES}-level steps",
                q_tau_risk.len()
            ),
        });
    }
    let levels = QUANTILE_LEVELS;
    let tau = tau.clamp(levels[0], levels[N_QUANTILES - 1]);
    let n_steps = q_tau_risk.len() / N_QUANTILES;
    let mut hi = 1usize;
    while hi < N_QUANTILES - 1 && levels[hi] < tau {
        hi += 1;
    }
    let lo = hi - 1;
    let span = levels[hi] - levels[lo];
    let w = if span > 0.0 { (tau - levels[lo]) / span } else { 0.0 };
    Ok((0..n_steps)
        .map(|i| {
            let a = q_tau_risk[i * N_QUANTILES + lo];
            let b = q_tau_risk[i * N_QUANTILES + hi];
            desc.kovatchev.f_inv(a + (b - a) * w)
        })
        .collect())
}

/// Ascending — `invariants.md` §6.
pub(crate) const QUANTILE_LEVELS: [f64; N_QUANTILES] = [0.05, 0.10, 0.25, 0.50, 0.75, 0.90, 0.95];

/// f_inv clamps to descriptor range: a runaway model reads as a confident flat rail, not NaN.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ForecastStatus {
    Ok,
    NonFinite,
    RailPinned,
    CollapsedBand,
    MisorderedQuantiles,
}

/// §3.6-B: a failed forecast forces the rails to block; desc must match what it was decoded with.
#[uniffi::export]
pub fn forecast_degeneracy_check(desc: &ModelDescriptor, f: &Forecast) -> ForecastStatus {
    let n = f.median_bg.len();
    if n == 0
        || f.median_risk.len() != n
        || f.median_bg.len() != n
        || f.q_tau_risk.len() != n * N_QUANTILES
        || f.bands_mgdl.len() != n * N_QUANTILES
    {
        return ForecastStatus::NonFinite; // structurally broken ⇒ fail closed
    }

    let finite = f.median_risk.iter().all(|v| v.is_finite())
        && f.median_bg.iter().all(|v| v.is_finite())
        && f.q_tau_risk.iter().all(|v| v.is_finite())
        && f.bands_mgdl.iter().all(|v| v.is_finite());
    if !finite {
        return ForecastStatus::NonFinite;
    }

    if !fan_is_ascending(&f.q_tau_risk, n, N_QUANTILES) {
        return ForecastStatus::MisorderedQuantiles;
    }

    let (lo, hi) = (desc.kovatchev.bg_clamp_min, desc.kovatchev.bg_clamp_max);
    if median_is_rail_pinned(&f.median_bg, lo, hi) {
        return ForecastStatus::RailPinned;
    }

    if fan_is_collapsed(&f.bands_mgdl, n, N_QUANTILES) {
        return ForecastStatus::CollapsedBand;
    }

    ForecastStatus::Ok
}

pub(crate) fn fan_is_ascending(fan: &[f64], n: usize, nq: usize) -> bool {
    for i in 0..n {
        let row = i * nq;
        for k in 1..nq {
            if fan[row + k] < fan[row + k - 1] - MONOTONE_TOL {
                return false;
            }
        }
    }
    true
}

pub(crate) fn median_is_rail_pinned(median_bg: &[f64], lo: f64, hi: f64) -> bool {
    median_bg.iter().all(|&v| v <= lo + RAIL_EPS_MGDL)
        || median_bg.iter().all(|&v| v >= hi - RAIL_EPS_MGDL)
}

pub(crate) fn fan_is_collapsed(bands_mgdl: &[f64], n: usize, nq: usize) -> bool {
    let max_width = (0..n)
        .map(|i| {
            let row = i * nq;
            bands_mgdl[row + nq - 1] - bands_mgdl[row]
        })
        .fold(0.0f64, f64::max);
    max_width < COLLAPSE_EPS_MGDL
}

/// probs is the ORIGIN patch's softmax; predicted_hour/resultant_r are a belief, not a timestamp.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct PredictedTime {
    pub probs: Vec<f64>,
    pub predicted_hour: f64,
    pub resultant_r: f64,
    pub n_bins: i32,
    pub bin_hours: f64,
}

/// A zero or underflowing partition falls back to uniform, so no NaN escapes.
fn softmax(logits: &[f64]) -> Vec<f64> {
    let n = logits.len();
    if n == 0 {
        return Vec::new();
    }
    let max = logits.iter().copied().fold(f64::NEG_INFINITY, f64::max);
    let mut exps: Vec<f64> = logits.iter().map(|&l| (l - max).exp()).collect();
    let sum: f64 = exps.iter().sum();
    if sum > 0.0 && sum.is_finite() {
        for e in &mut exps {
            *e /= sum;
        }
    } else {
        let u = 1.0 / n as f64;
        for e in &mut exps {
            *e = u;
        }
    }
    exps
}

/// Port of utils.time_of_day_resultant; bin k centers bin_hours·(k+0.5); R→0 makes hour undefined.
fn time_of_day_resultant(probs: &[f64], bin_hours: f64) -> (f64, f64) {
    let mut c = 0.0f64;
    let mut s = 0.0f64;
    for (k, &p) in probs.iter().enumerate() {
        let center = bin_hours * (k as f64 + 0.5);
        let theta = std::f64::consts::TAU * center / 24.0;
        c += p * theta.cos();
        s += p * theta.sin();
    }
    let r = c.hypot(s);
    let mut ang = s.atan2(c); // (-π, π]
    if ang < 0.0 {
        ang += std::f64::consts::TAU;
    }
    let hour = ang * 24.0 / std::f64::consts::TAU;
    (hour, r)
}

/// time_logits (P,n_bins) row-major, row per horizon patch; reads row 0, the origin.
#[uniffi::export]
pub fn decode_time(time_logits: Vec<f64>, n_bins: i32, bin_hours: f64) -> Result<PredictedTime, CoreError> {
    if n_bins <= 0 {
        return Err(CoreError::Decode {
            reason: format!("n_bins {n_bins} must be > 0"),
        });
    }
    let nb = n_bins as usize;
    if time_logits.is_empty() || time_logits.len() % nb != 0 {
        return Err(CoreError::Decode {
            reason: format!(
                "time_logits length {} is not a positive multiple of n_bins {nb}",
                time_logits.len()
            ),
        });
    }
    if !(bin_hours.is_finite() && bin_hours > 0.0) {
        return Err(CoreError::Decode {
            reason: format!("bin_hours {bin_hours} must be finite and > 0"),
        });
    }
    let patch0 = &time_logits[0..nb];
    if patch0.iter().any(|v| !v.is_finite()) {
        return Err(CoreError::Decode {
            reason: "time_logits[origin_patch] contains a non-finite value".to_string(),
        });
    }
    let probs = softmax(patch0);
    let (hour, r) = time_of_day_resultant(&probs, bin_hours);
    Ok(PredictedTime {
        probs,
        predicted_hour: hour,
        resultant_r: r,
        n_bins,
        bin_hours,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::Value;

    /// The curves reference descriptor's feat count and mask bit.
    const N_FEAT: usize = 4;
    const BG_MASKED_FEAT: usize = 3;

    /// polyphemus-ai's reference for these inputs, from `polyphemus-ai/exporters/rust_golden.py`.
    const PIPELINE: &str = include_str!("testdata/pipeline_golden.json");
    /// Events, blind risk-v5 export, keys hand-moved to v7; read: gap-free forecast's input only.
    const PIPELINE_EVENTS: &str = include_str!("testdata/pipeline_golden_events.json");
    const REFERENCE_DESCRIPTOR_EVENTS: &str = include_str!("testdata/reference_descriptor_events.json");

    fn pipeline() -> Value {
        serde_json::from_str(PIPELINE).unwrap()
    }

    fn pipeline_events() -> Value {
        serde_json::from_str(PIPELINE_EVENTS).unwrap()
    }

    fn events_descriptor() -> ModelDescriptor {
        parse_descriptor(REFERENCE_DESCRIPTOR_EVENTS.to_string()).expect("events descriptor")
    }

    /// A case added to the generator and not named here fails the count check below.
    const CASES: [&str; 4] =
        ["forecast", "forecast_gap", "forecast_full_context", "forecast_synthetic_head"];

    #[test]
    fn every_golden_case_is_exercised() {
        let n = pipeline()["cases"].as_array().unwrap().len();
        assert_eq!(n, CASES.len(), "the fixture carries {n} cases and the tests read {}", CASES.len());
    }

    fn case(name: &str) -> Value {
        case_in(&pipeline(), name)
    }

    fn case_in(g: &Value, name: &str) -> Value {
        g["cases"]
            .as_array()
            .unwrap()
            .iter()
            .find(|c| c["name"] == name)
            .unwrap_or_else(|| panic!("golden case {name} is missing"))
            .clone()
    }

    /// Curves goldens predate `raw_doses` and carry the two curves by name.
    fn raw_doses(c: &Value) -> Vec<Vec<f64>> {
        match c.get("raw_doses") {
            Some(v) => v.as_array().unwrap().iter().map(f64s).collect(),
            None => vec![f64s(&c["raw_carb"]), f64s(&c["raw_insulin"])],
        }
    }

    /// At the reference's own unfiltered window: polyphemus-ai applies no smoother.
    fn built(c: &Value, d: &ModelDescriptor) -> GraphInput {
        let gaps: Vec<i32> = c
            .get("gap_patches")
            .and_then(Value::as_array)
            .map(|a| a.iter().map(|v| v.as_i64().unwrap() as i32).collect())
            .unwrap_or_default();
        build_graph_input(d, f64s(&c["raw_bg"]), raw_doses(c), None, gaps, 1)
            .expect("golden case must build")
    }

    /// The reference's own head output and anchor; feeding ours would let two errors cancel.
    fn decoded(c: &Value, d: &ModelDescriptor) -> Forecast {
        assemble_decode(d, f64s(&c["head_raw"]), c["anchor"].as_f64().unwrap(), vec![])
            .expect("golden decode")
    }

    fn f64s(v: &Value) -> Vec<f64> {
        v.as_array().unwrap().iter().map(|x| x.as_f64().unwrap()).collect()
    }

    /// A second parameterization proves the pipeline follows the descriptor, not a baked constant.
    const OTHER_KOVATCHEV: KovatchevParams = KovatchevParams {
        scale: 1.509,
        power: 1.084,
        offset: 5.381,
        bg_clamp_min: 20.0,
        bg_clamp_max: 500.0,
    };

    const SHIPPED_KOVATCHEV: KovatchevParams = KovatchevParams {
        scale: 2.2211457449985317,
        power: 1.084,
        offset: 5.540076976170212,
        bg_clamp_min: 1.0,
        bg_clamp_max: 400.0,
    };

    const REFERENCE_DESCRIPTOR: &str = include_str!("testdata/reference_descriptor.json");

    /// A real exported descriptor; tests clone it with `..`, not invent an impossible geometry.
    fn test_descriptor() -> ModelDescriptor {
        parse_descriptor(REFERENCE_DESCRIPTOR.to_string()).expect("reference descriptor")
    }

    /// The reference export at an 8 h horizon; T grows by the extra horizon patches.
    fn descriptor_8h() -> ModelDescriptor {
        let base = test_descriptor();
        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        let extra = (8 - base.prediction_horizon_hours) * 60 / (base.patch_size * 5);
        v["constants"]["PREDICTION_HORIZON_HOURS"] = serde_json::json!(8);
        v["geometry"]["T"] = serde_json::json!(base.seq_len + extra);
        parse_descriptor(v.to_string()).expect("8 h descriptor")
    }

    /// Every horizon a descriptor-driven test runs at.
    fn horizons() -> [ModelDescriptor; 2] {
        [test_descriptor(), descriptor_8h()]
    }

    fn pred_steps(d: &ModelDescriptor) -> usize {
        d.prediction_patches().unwrap() * PATCH_SIZE
    }

    fn assert_close(got: &[f64], want: &[f64], tol: f64, what: &str) {
        assert_eq!(got.len(), want.len(), "{what}: length mismatch");
        for (i, (g, w)) in got.iter().zip(want).enumerate() {
            assert!(
                (g - w).abs() <= tol,
                "{what}[{i}]: got {g}, want {w} (|d|={:.3e} > {tol:.1e})",
                (g - w).abs()
            );
        }
    }

    #[test]
    fn parse_descriptor_reference() {
        let d = test_descriptor();
        assert_eq!(d.rope_base, 1000);
        assert_eq!(d.arch_version, ARCH_VERSION);
        assert_eq!(d.quantile_spread_min, 1e-3);
        assert_eq!(d.neg_fill, -30000.0);
        assert_eq!(d.prediction_horizon_hours, 2);
        assert_eq!(d.prediction_patches().unwrap(), 4);
        assert!(!d.conformal_enabled);
        assert_eq!(d.n_input_features, N_FEAT as i32);
        assert_eq!(d.seq_len, d.max_context_patches + d.prediction_patches().unwrap() as i32);
        assert!(d.max_context_patches >= d.min_context_patches);
        assert!(d.d_model > 0);
        assert!(d.doses.iter().all(|c| c.stat.std > 0.0));
        let head = d.head.as_ref().expect("the reference export ships a head file");
        assert_eq!(head.out_dim, N_QUANTILES as i32, "the head emits one row per step");
        assert_eq!(head.decoder, HEAD_DECODER);
        assert_eq!(head.sha256.len(), 64);
        assert_eq!(d.input_layout, InputLayout::Curves);
        assert!(!d.blind);
        let names: Vec<&str> = d.doses.iter().map(|c| c.name.as_str()).collect();
        assert_eq!(names, CURVES_CHANNELS);
        assert!(d.doses.iter().all(|c| c.transform == DoseTransform::Log1p));
    }

    #[test]
    fn parse_descriptor_reads_the_events_layout_and_the_blind_policy() {
        let d = events_descriptor();
        assert_eq!(d.input_layout, InputLayout::Events);
        assert!(d.blind);
        assert_eq!(d.n_input_features, 10);
        let names: Vec<&str> = d.doses.iter().map(|c| c.name.as_str()).collect();
        assert_eq!(names, EVENT_CHANNELS);
        for c in &d.doses {
            let ratio = c.name.ends_with("_gi") || c.name.ends_with("_min") || c.name.ends_with("_h");
            let want = if ratio { DoseTransform::LogRatio } else { DoseTransform::Log1p };
            assert_eq!(c.transform, want, "{}", c.name);
            assert!(!ratio || c.reference > 0.0, "{} ref", c.name);
        }
    }

    #[test]
    fn parse_descriptor_refuses_an_unknown_or_reordered_input_block() {
        let refused = |edit: &dyn Fn(&mut Value)| {
            let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR_EVENTS).unwrap();
            edit(&mut v);
            matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. }))
        };
        assert!(refused(&|v| v["inputs"]["layout"] = serde_json::json!("spikes")));
        assert!(refused(&|v| v["inputs"]["masked_channel_policy"] = serde_json::json!("peek")));
        assert!(refused(&|v| v["inputs"]["channels"].as_array_mut().unwrap().swap(1, 3)));
        assert!(refused(&|v| v["inputs"]["channels"][2]["ref"] = serde_json::json!(0.0)));
        assert!(refused(&|v| v["inputs"]["channels"][1]["transform"] = serde_json::json!("sqrt")));
        assert!(refused(&|v| v["geometry"]["N_INPUT_FEATURES"] = serde_json::json!(4)));
        assert!(refused(&|v| {
            v["normalization_stats"].as_object_mut().unwrap().remove("basal_dur_h");
        }));
        assert!(refused(&|v| v["normalization_stats"]["carb_g"]["std"] = serde_json::json!(0.0)));
        assert!(!refused(&|_| {}));
    }

    /// The fill a blind model trained on, never an announced plan.
    #[test]
    fn a_blind_model_refuses_announced_doses() {
        let d = events_descriptor();
        let n = d.min_context_patches as usize * PATCH_SIZE;
        let pred_steps = d.prediction_patches().unwrap() * PATCH_SIZE;
        let doses = vec![vec![0.0; n]; d.doses.len()];
        let announced = vec![vec![0.0; pred_steps]; d.doses.len()];
        let call = |a: Option<Vec<Vec<f64>>>| {
            build_graph_input(&d, vec![120.0; n], doses.clone(), a, vec![], 1)
        };
        assert!(call(Some(announced)).is_err());
        assert!(call(None).is_ok());
    }

    /// Blind withholds the horizon's doses only; a gap keeps what the patient logged.
    #[test]
    fn a_blind_model_keeps_a_gaps_logged_doses() {
        let d = events_descriptor();
        let n = d.min_context_patches as usize * PATCH_SIZE;
        let mut doses = vec![vec![0.0; n]; d.doses.len()];
        let step = 10 * PATCH_SIZE + 3;
        doses[0][step] = 40.0;
        doses[1][step] = 70.0;
        let gi = build_graph_input(&d, vec![120.0; n], doses, None, vec![10, 11], 1).unwrap();
        let pad0 = gi.t as usize - gi.n_ctx as usize - d.prediction_patches().unwrap();
        let base = (pad0 * PATCH_SIZE + step) * d.n_feat();
        for (k, x) in [(0, 40.0), (1, 70.0)] {
            let logged = normalize_feat(&d, 1 + k, x) as f32;
            assert_eq!(gi.patches[base + 1 + k], logged, "feat {}", 1 + k);
        }
        assert_eq!(gi.patches[base], 0.0);
        assert_eq!(gi.patches[base + d.n_feat() - 1], 1.0);
    }

    #[test]
    fn parse_descriptor_refuses_the_retired_exercise_channel_input() {
        for n in [3, 5] {
            let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
            v["geometry"]["N_INPUT_FEATURES"] = serde_json::json!(n);
            assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));
        }

        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v["normalization_stats"]
            .as_object_mut()
            .unwrap()
            .remove("insulin_combined");
        assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));
    }

    /// A four-feature geometry plus a fourth stat is a checkpoint normalized on a channel we drop.
    #[test]
    fn parse_descriptor_refuses_a_fourth_normalization_channel() {
        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v["normalization_stats"]["exercise_equiv"] =
            serde_json::json!({"mean": 0.0, "std": 1.0});
        assert_eq!(v["geometry"]["N_INPUT_FEATURES"], serde_json::json!(4));
        assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));
    }

    /// A stale PATCH_DIM lays every step of every patch at the wrong offset, all shapes agreeing.
    #[test]
    fn parse_descriptor_cross_checks_the_patch_width() {
        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v["geometry"]["PATCH_DIM"] = serde_json::json!(30);
        assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));

        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v["io"]["input_patches"]["shape"] = serde_json::json!([1, 340, 30]);
        assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));

        // Neither is required: absent, the flatten runs off PATCH_SIZE and N_INPUT_FEATURES.
        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v["geometry"].as_object_mut().unwrap().remove("PATCH_DIM");
        v.as_object_mut().unwrap().remove("io");
        let d = parse_descriptor(v.to_string()).expect("a descriptor without either still decodes");
        assert_eq!(d.patch_size * d.n_input_features, 24);
    }

    /// Pinned numerically: a stale descriptor with a newer .pte decodes plausible, wrong mg/dL.
    #[test]
    fn reference_descriptor_is_anchored_on_the_trained_range() {
        let k = test_descriptor().kovatchev;
        assert_eq!(k, SHIPPED_KOVATCHEV, "reference descriptor must carry the shipped constants");
        // The clamp is the physical range; the anchors the constants were solved for sit inside it.
        assert_eq!(k.bg_clamp_min, 1.0);
        assert_eq!(k.bg_clamp_max, 400.0);
        let root_ten = 10.0f64.sqrt();
        assert!((k.f(40.0) + root_ten).abs() < 1e-12, "f(40) = -sqrt(10), got {}", k.f(40.0));
        assert!((k.f(400.0) - root_ten).abs() < 1e-12, "f(400) = +sqrt(10), got {}", k.f(400.0));
    }

    #[test]
    fn parse_descriptor_rejects_garbage() {
        assert!(matches!(parse_descriptor("{".into()), Err(CoreError::Decode { .. })));
        assert!(matches!(parse_descriptor("{}".into()), Err(CoreError::Decode { .. })));
    }

    #[test]
    fn parse_descriptor_rejects_decode_critical_drift() {
        assert!(
            parse_descriptor(REFERENCE_DESCRIPTOR.to_string()).is_ok(),
            "reference descriptor must still parse"
        );

        let bad = |block: &str, key: &str, val: Value| -> Result<ModelDescriptor, CoreError> {
            let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
            v[block][key] = val;
            parse_descriptor(v.to_string())
        };
        let is_decode =
            |r: Result<ModelDescriptor, CoreError>| matches!(r, Err(CoreError::Decode { .. }));

        assert!(is_decode(bad("geometry", "PATCH_SIZE", serde_json::json!(4))));
        assert!(is_decode(bad("constants", "neg_fill", serde_json::json!(0.0))));
        assert!(is_decode(bad("constants", "neg_fill", serde_json::json!(30000.0))));
        assert!(is_decode(bad("constants", "BG_QUANTILE_SPREAD_MIN", serde_json::json!(-1e-3))));
        // NaN is not representable in JSON: it serializes to null.
        assert!(is_decode(bad("constants", "BG_QUANTILE_SPREAD_MIN", serde_json::json!(f64::NAN))));
        assert!(is_decode(bad("geometry", "MIN_CONTEXT_PATCHES", serde_json::json!(0))));
        assert!(is_decode(bad("geometry", "MAX_CONTEXT_PATCHES", serde_json::json!(8))));
        assert!(is_decode(bad("constants", "PREDICTION_HORIZON_HOURS", serde_json::json!(0))));
        assert!(is_decode(bad("constants", "ROPE_BASE", serde_json::json!(0))));
        assert!(is_decode(bad("constants", "SPREAD_TIE_BETA", serde_json::json!(-0.5))));
    }

    /// An untied model's fan would decode finite and wrong here, so a descriptor without β is out.
    #[test]
    fn parse_descriptor_refuses_an_untied_model() {
        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v["constants"].as_object_mut().unwrap().remove("SPREAD_TIE_BETA");
        assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));

        // Tied but grown otherwise, or not at all: a different fan, refused rather than misread.
        for growth in [None, Some("none")] {
            let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
            let c = v["constants"].as_object_mut().unwrap();
            match growth {
                None => {
                    c.remove("SPREAD_GROWTH");
                }
                Some(g) => {
                    c.insert("SPREAD_GROWTH".into(), serde_json::json!(g));
                }
            }
            assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));
        }
    }

    /// §8.1's g: averages 1, grows from the origin, √n wider at the horizon's end.
    #[test]
    fn growth_profile_opens_from_the_origin() {
        for d in horizons() {
            let n = pred_steps(&d);
            let g = spread_growth(n);
            assert!(g.windows(2).all(|w| w[1] > w[0]));
            assert!((g.iter().sum::<f64>() / n as f64 - 1.0).abs() < 1e-12);
            assert!((g[n - 1] / g[0] - (n as f64).sqrt()).abs() < 1e-12);
        }
    }

    /// The horizon is read off the descriptor: 8 h is sixteen patches, all of them forecast.
    #[test]
    fn an_8h_descriptor_forecasts_its_own_horizon() {
        let d = descriptor_8h();
        assert_eq!(d.prediction_patches().unwrap(), 16);
        assert_eq!(d.seq_len, d.max_context_patches + 16);
        let n = d.min_context_patches as usize * PATCH_SIZE;
        let gi = build_graph_input(&d, vec![120.0; n], vec![vec![0.0; n]; 2], None, vec![], 1)
            .unwrap();
        assert_eq!(gi.first_forecast_patch as usize, gi.t as usize - 16);
        let f = assemble_decode(&d, vec![0.0; pred_steps(&d) * N_QUANTILES], 120.0, vec![])
            .unwrap();
        assert_eq!(f.median_bg.len(), 96);
    }

    /// §8.1: every edge offset is the horizon-mean spread cumsum times g · (1 + β·|delta|).
    #[test]
    fn spreads_are_horizon_means_scaled_by_the_median_excursion() {
        for base in horizons() {
            spreads_at(ModelDescriptor { spread_tie_beta: 0.7, ..base });
        }
    }

    fn spreads_at(d: ModelDescriptor) {
        let n = pred_steps(&d);
        let mut head = vec![0.0f64; n * N_QUANTILES];
        for (i, h) in head.iter_mut().enumerate() {
            *h = ((i * 37 % 23) as f64 - 11.0) / 7.0;
        }
        let f = assemble_decode(&d, head.clone(), 120.0, vec![]).unwrap();
        let grow = spread_growth(n);
        let mut mean = [0.0f64; 2 * N_SPREADS];
        for i in 0..n {
            for (k, m) in mean.iter_mut().enumerate() {
                *m += (softplus(head[i * N_QUANTILES + 1 + k]) + d.quantile_spread_min) / n as f64;
            }
        }
        for i in 0..n {
            let scale = grow[i] * (1.0 + 0.7 * head[i * N_QUANTILES].abs());
            let row = i * N_QUANTILES;
            let m = f.q_tau_risk[row + 3];
            let (mut up, mut dn) = (0.0, 0.0);
            for k in 0..N_SPREADS {
                up += mean[k] * scale;
                dn += mean[N_SPREADS + k] * scale;
                let (got_up, got_dn) = (f.q_tau_risk[row + 4 + k] - m, m - f.q_tau_risk[row + 2 - k]);
                assert!((got_up - up).abs() < 1e-12, "step {i} up {k}");
                assert!((got_dn - dn).abs() < 1e-12, "step {i} dn {k}");
            }
        }
    }

    /// risk-v5 decodes finite/plausible/wrong here: its step states were a per-span spline.
    #[test]
    fn parse_descriptor_refuses_an_earlier_architecture() {
        for old in ["risk-v4", "risk-v5"] {
            let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
            v["arch_version"] = serde_json::json!(old);
            assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));
        }

        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v.as_object_mut().unwrap().remove("arch_version");
        assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));

        // A decoder this build does not implement is refused, never assumed to be this one.
        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v["head"]["decoder"] = serde_json::json!("bspline-centre-nodes");
        assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));

        // A sidecar synced without the head block decodes `head_raw` alone and needs no name.
        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v.as_object_mut().unwrap().remove("head");
        let d = parse_descriptor(v.to_string()).expect("a head-less sidecar still forecasts");
        assert!(d.head.is_none());
    }

    #[test]
    fn parse_descriptor_requires_the_kovatchev_block() {
        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v.as_object_mut().unwrap().remove("kovatchev");
        assert!(matches!(parse_descriptor(v.to_string()), Err(CoreError::Decode { .. })));
    }

    #[test]
    fn parse_descriptor_rejects_a_malformed_kovatchev_block() {
        let bad = |k: &str, val: Value| {
            let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
            v["kovatchev"][k] = val;
            parse_descriptor(v.to_string())
        };
        let is_decode = |r: Result<ModelDescriptor, CoreError>| {
            matches!(r, Err(CoreError::Decode { .. }))
        };

        assert!(is_decode(bad("SCALE", serde_json::json!(0.0))), "scale 0 => f_inv divides by 0");
        assert!(is_decode(bad("SCALE", serde_json::json!(-1.509))), "negative scale inverts f");
        assert!(is_decode(bad("POWER", serde_json::json!(0.0))));
        assert!(is_decode(bad("SCALE", serde_json::json!(f64::NAN))), "NaN -> JSON null");
        // ln(g) < 0 makes ln(g)^power NaN for a fractional power; ln(1) = 0 is total.
        assert!(bad("BG_CLAMP_MIN", serde_json::json!(1.0)).is_ok(), "1.0 is the rail, not below it");
        assert!(is_decode(bad("BG_CLAMP_MIN", serde_json::json!(0.99))));
        assert!(is_decode(bad("BG_CLAMP_MIN", serde_json::json!(0.0))));
        assert!(is_decode(bad("BG_CLAMP_MAX", serde_json::json!(1.0))), "max must exceed min");
    }

    #[test]
    fn decode_follows_the_descriptor_not_a_baked_constant() {
        // Wrong constants decode plausible-WRONG mg/dL: true 120 reads ~102, true 300 ~394.
        for mgdl in [55.0, 70.0, 120.0, 180.0, 300.0] {
            let r_v3 = SHIPPED_KOVATCHEV.f(mgdl);
            let own = SHIPPED_KOVATCHEV.f_inv(r_v3);
            let wrong = OTHER_KOVATCHEV.f_inv(r_v3);
            assert!((own - mgdl).abs() < 1e-9, "f_inv(f({mgdl})) = {own} under its own params");
            assert!(
                (wrong - mgdl).abs() > 5.0,
                "decoding {mgdl} mg/dL under the wrong scale gave {wrong} - if this ever \
                 stops differing, the two parameterizations have been unified by accident"
            );
        }

        // A flat head_raw anchors the median, recovered through each descriptor's own f/f_inv.
        let flat = vec![0.0f64; pred_steps(&test_descriptor()) * N_QUANTILES];
        for kov in [OTHER_KOVATCHEV, SHIPPED_KOVATCHEV] {
            let d = ModelDescriptor { kovatchev: kov, ..test_descriptor() };
            let f = assemble_decode(&d, flat.clone(), 120.0, vec![]).unwrap();
            for v in &f.median_bg {
                assert!((v - 120.0).abs() < 1e-6, "anchor round trip under {kov:?} gave {v}");
            }
            for v in &f.bands_mgdl {
                assert!(
                    *v >= kov.bg_clamp_min - 1e-9 && *v <= kov.bg_clamp_max + 1e-9,
                    "band {v} escaped [{}, {}]",
                    kov.bg_clamp_min,
                    kov.bg_clamp_max
                );
            }
        }
    }

    #[test]
    fn rail_pinned_is_detected_at_the_descriptors_own_rails() {
        // Meaningless without the descriptor: 40 mg/dL is a rail under one param, not another.
        let n = pred_steps(&test_descriptor());
        let pinned = |bg: f64| Forecast {
            median_risk: vec![0.0; n],
            q_tau_risk: (0..n * N_QUANTILES).map(|k| (k % N_QUANTILES) as f64).collect(),
            median_bg: vec![bg; n],
            bands_mgdl: (0..n * N_QUANTILES).map(|k| bg + (k % N_QUANTILES) as f64).collect(),
        };
        let shipped = ModelDescriptor { kovatchev: SHIPPED_KOVATCHEV, ..test_descriptor() };
        let other = ModelDescriptor { kovatchev: OTHER_KOVATCHEV, ..test_descriptor() };

        assert_eq!(forecast_degeneracy_check(&shipped, &pinned(1.0)), ForecastStatus::RailPinned);
        assert_eq!(forecast_degeneracy_check(&shipped, &pinned(400.0)), ForecastStatus::RailPinned);
        assert_eq!(forecast_degeneracy_check(&shipped, &pinned(20.0)), ForecastStatus::Ok);
        assert_eq!(forecast_degeneracy_check(&other, &pinned(20.0)), ForecastStatus::RailPinned);
        assert_eq!(forecast_degeneracy_check(&other, &pinned(500.0)), ForecastStatus::RailPinned);
        assert_eq!(forecast_degeneracy_check(&other, &pinned(40.0)), ForecastStatus::Ok);
    }

    #[test]
    fn descriptor_kovatchev_guards_are_total() {
        // The same totality the clinical pair guarantees (INFERENCE.md §5).
        for kov in [OTHER_KOVATCHEV, SHIPPED_KOVATCHEV] {
            for r in [f64::NAN, f64::INFINITY, f64::NEG_INFINITY, -1e9, 1e9] {
                let g = kov.f_inv(r);
                assert!(
                    g.is_finite() && (kov.bg_clamp_min..=kov.bg_clamp_max).contains(&g),
                    "f_inv({r}) = {g} under {kov:?}"
                );
            }
            for g in [f64::NAN, f64::INFINITY, f64::NEG_INFINITY, -50.0, 1e9] {
                assert!(kov.f(g).is_finite(), "f({g}) not finite under {kov:?}");
            }
        }
    }


    /// The five detents the app offers: Off / Standard / Moderate / Strong / Heavy.
    const STOPS: [i32; 5] = [1, 7, 13, 19, 25];

    #[test]
    fn savgol_solver_reproduces_reference_taps() {
        let want: Vec<f64> = SAVGOL_TAPS.iter().map(|t| t / SAVGOL_DENOM).collect();
        assert_close(&savgol_endpoint_taps_general(7), &want, 1e-15, "solver taps w=7");
        let (taps, denom) = savgol_endpoint_taps(7);
        assert_eq!(taps, SAVGOL_TAPS.to_vec());
        assert_eq!(denom, SAVGOL_DENOM);
    }

    #[test]
    fn savgol_taps_preserve_dc_at_every_stop() {
        for w in STOPS {
            let (taps, denom) = savgol_endpoint_taps(w as usize);
            assert_eq!(taps.len(), w as usize, "w={w}: tap count");
            let sum: f64 = taps.iter().sum::<f64>() / denom;
            assert!((sum - 1.0).abs() < 1e-12, "w={w}: taps sum to {sum}, not 1");
            let newest = taps[w as usize - 1] / denom;
            assert!(
                taps.iter().all(|t| t / denom <= newest + 1e-12),
                "w={w}: newest tap {newest} is not the largest"
            );
        }
    }

    #[test]
    fn savgol_window_one_is_the_identity() {
        let x = vec![120.0, 4.0, 900.0, -30.0, 77.5];
        assert_eq!(causal_smooth(x.clone(), None, None, 1), x);
        assert_eq!(
            causal_smooth(x, Some(OTHER_KOVATCHEV.bg_clamp_min), Some(OTHER_KOVATCHEV.bg_clamp_max), 1),
            vec![120.0, 20.0, 500.0, 20.0, 77.5]
        );
    }

    #[test]
    fn causal_smooth_never_leaks_the_future() {
        let base: Vec<f64> = (0..64).map(|i| 100.0 + (i as f64 * 0.7).sin() * 30.0).collect();
        for w in STOPS {
            let a = causal_smooth(base.clone(), None, None, w);
            let mut perturbed = base.clone();
            perturbed[40] += 250.0;
            let b = causal_smooth(perturbed, None, None, w);
            for t in 0..40 {
                assert!((a[t] - b[t]).abs() < 1e-12, "w={w}: sample 40 leaked backwards into t={t}");
            }
        }
    }

    #[test]
    fn causal_smooth_falls_back_on_an_out_of_contract_window() {
        // Must never panic: the crate is `panic = "abort"`.
        let x: Vec<f64> = (0..32).map(|i| 90.0 + i as f64).collect();
        let want = causal_smooth(x.clone(), None, None, SAVGOL_WINDOW as i32);
        for bad in [0, -7, 8, SAVGOL_WINDOW_MAX + 2, i32::MIN] {
            assert_eq!(causal_smooth(x.clone(), None, None, bad), want, "window {bad}");
        }
    }



    #[test]
    fn normalize_denormalize_round_trip() {
        let d = test_descriptor();
        for (bg, carb, ins) in [(75.0, 0.0, 0.02), (180.0, 8.0, 0.5), (40.0, 3.0, 0.1)] {
            let z = normalize_sample(&d, vec![bg, carb, ins]).unwrap();
            let back = denormalize_sample(&d, z).unwrap();
            assert!((back[0] - bg).abs() < 1e-6, "bg round-trip {bg} -> {}", back[0]);
            assert!((back[1] - carb).abs() < 1e-6, "carb round-trip");
            assert!((back[2] - ins).abs() < 1e-6, "insulin round-trip");
        }
    }










    /// Each edge is hypot(its carry, its native offset); the median never moves (§8.1, §9).
    #[test]
    fn carry_spread_is_per_level() {
        for d in horizons() {
            carry_spread_at(d);
        }
    }

    fn carry_spread_at(d: ModelDescriptor) {
        let mut head = vec![0.0f64; pred_steps(&d) * N_QUANTILES];
        for (i, h) in head.iter_mut().enumerate() {
            *h = ((i % 5) as f64 - 2.0) * 0.3; // asymmetric on both sides
        }
        let dec = |carry: Vec<f64>| assemble_decode(&d, head.clone(), 120.0, carry);
        let bare = dec(vec![]).unwrap();
        // [up .75 .9 .95 | dn .25 .1 .05]
        let carry = vec![0.10, 0.20, 0.30, 0.40, 0.50, 0.60];
        let per = dec(carry.clone()).unwrap();

        for i in 0..bare.median_risk.len() {
            let row = i * N_QUANTILES;
            let med = bare.q_tau_risk[row + N_SPREADS];
            assert!((per.q_tau_risk[row + N_SPREADS] - med).abs() < 1e-12,
                "the carry moved the median");
            for k in 0..N_SPREADS {
                let (up_i, dn_i) = (row + N_SPREADS + 1 + k, row + N_SPREADS - 1 - k);
                let (nat_up, nat_dn) = (bare.q_tau_risk[up_i] - med, med - bare.q_tau_risk[dn_i]);
                let (got_up, got_dn) = (per.q_tau_risk[up_i] - med, med - per.q_tau_risk[dn_i]);
                assert!((got_up - carry[k].hypot(nat_up)).abs() < 1e-12,
                    "up level {k} offset {got_up}, want hypot({}, {nat_up})", carry[k]);
                assert!((got_dn - carry[N_SPREADS + k].hypot(nat_dn)).abs() < 1e-12,
                    "dn level {k} offset {got_dn}, want hypot({}, {nat_dn})", carry[N_SPREADS + k]);
                assert!(got_up < carry[k] + nat_up && got_dn < carry[N_SPREADS + k] + nat_dn,
                    "quadrature must sit inside the perfectly-correlated additive bound");
            }
        }

        let one = dec(vec![0.37]).unwrap();
        let six = dec(vec![0.37; 6]).unwrap();
        assert_eq!(one.q_tau_risk, six.q_tau_risk);
        assert_eq!(bare.q_tau_risk, dec(vec![0.0]).unwrap().q_tau_risk);

        for bad in [vec![0.1, 0.2], vec![0.0; 7], vec![-0.1; 6], vec![f64::NAN; 6]] {
            assert!(dec(bad.clone()).is_err(), "carry {bad:?} must be refused");
        }
    }

    #[test]
    fn degeneracy_non_finite() {
        let d = test_descriptor();
        let c = case("forecast");
        let mut f = decoded(&c, &d);
        f.median_bg[3] = f64::NAN;
        assert_eq!(forecast_degeneracy_check(&test_descriptor(), &f), ForecastStatus::NonFinite);
        let mut f2 = decoded(&c, &d);
        f2.q_tau_risk[0] = f64::INFINITY;
        assert_eq!(forecast_degeneracy_check(&test_descriptor(), &f2), ForecastStatus::NonFinite);
    }

    #[test]
    fn degeneracy_rail_pinned() {
        for d in horizons() {
            let n = pred_steps(&d);
            let mut head = vec![0.0f64; n * N_QUANTILES];
            for i in 0..n {
                head[i * N_QUANTILES] = 100.0;
            }
            let f = assemble_decode(&d, head, 120.0, vec![]).unwrap();
            let hi = d.kovatchev.bg_clamp_max;
            assert!(f.median_bg.iter().all(|&v| (v - hi).abs() < 1e-6));
            assert_eq!(forecast_degeneracy_check(&d, &f), ForecastStatus::RailPinned);
        }
    }

    #[test]
    fn degeneracy_collapsed_band() {
        let n = pred_steps(&test_descriptor());
        let median_risk = vec![-0.2; n];
        let median_bg = vec![100.0; n];
        let mut q = vec![0.0; n * 7];
        let mut b = vec![0.0; n * 7];
        for i in 0..n {
            for k in 0..7 {
                q[i * 7 + k] = -0.2;
                b[i * 7 + k] = 100.0;
            }
        }
        let f = Forecast {
            median_risk,
            q_tau_risk: q,
            median_bg,
            bands_mgdl: b,
        };
        assert_eq!(forecast_degeneracy_check(&test_descriptor(), &f), ForecastStatus::CollapsedBand);
    }

    #[test]
    fn degeneracy_misordered() {
        let d = test_descriptor();
        let mut f = decoded(&case("forecast"), &d);
        f.q_tau_risk.swap(0, 6);
        assert_eq!(forecast_degeneracy_check(&test_descriptor(), &f), ForecastStatus::MisorderedQuantiles);
    }

    #[test]
    fn degeneracy_ok_on_healthy_fan() {
        let d = test_descriptor();
        let f = decoded(&case("forecast"), &d);
        assert_eq!(forecast_degeneracy_check(&test_descriptor(), &f), ForecastStatus::Ok);
    }

    const TIME_GOLDEN: &str = include_str!("testdata/time_head_golden.json");

    fn time_golden() -> Value {
        serde_json::from_str(TIME_GOLDEN).unwrap()
    }

    fn circ_dhour(a: f64, b: f64) -> f64 {
        let mut d = (a - b).rem_euclid(24.0);
        if d > 12.0 {
            d = 24.0 - d;
        }
        d.abs()
    }

    #[test]
    fn time_head_golden_rows() {
        let g = time_golden();
        let bin_hours = g["bin_hours"].as_f64().unwrap();
        let n_bins = g["n_bins"].as_i64().unwrap() as usize;
        let hour_tol = g["hour_tol"].as_f64().unwrap();
        let r_tol = g["R_tol"].as_f64().unwrap();
        let r_deg = g["R_degenerate_eps"].as_f64().unwrap();

        for row in g["rows"].as_array().unwrap() {
            let name = row["name"].as_str().unwrap();
            let logits = f64s(&row["logits"]);
            assert_eq!(logits.len(), n_bins, "{name}: logit count");
            let want_probs = f64s(&row["probs"]);
            let want_hour = row["hour"].as_f64().unwrap();
            let want_r = row["R"].as_f64().unwrap();
            let hour_defined = row["hour_defined"].as_bool().unwrap();

            let probs = softmax(&logits);
            assert_close(&probs, &want_probs, 1e-4, &format!("{name} probs"));

            let (hour, r) = time_of_day_resultant(&probs, bin_hours);
            assert!(
                (r - want_r).abs() <= r_tol,
                "{name}: R got {r}, want {want_r} (|d|={:.3e} > {r_tol:.1e})",
                (r - want_r).abs()
            );
            assert_eq!(r >= r_deg, hour_defined, "{name}: hour_defined vs R>=eps");
            if hour_defined {
                let dh = circ_dhour(hour, want_hour);
                assert!(dh <= hour_tol, "{name}: hour got {hour}, want {want_hour} (circd={dh:.3e} > {hour_tol:.1e})");
            }
        }
    }

    #[test]
    fn decode_time_origin_patch_reduction() {
        let g = time_golden();
        let bin_hours = g["bin_hours"].as_f64().unwrap();
        let n_bins = g["n_bins"].as_i64().unwrap() as i32;
        let rows = g["rows"].as_array().unwrap();
        let patch_rows: Vec<&Value> = rows
            .iter()
            .filter(|r| r["name"].as_str().unwrap().starts_with("model_slot"))
            .collect();
        let p = test_descriptor().prediction_patches().unwrap();
        assert_eq!(patch_rows.len(), p, "expected one row per horizon patch");

        let mut flat: Vec<f64> = Vec::new();
        for r in &patch_rows {
            flat.extend(f64s(&r["logits"]));
        }
        let pt = decode_time(flat, n_bins, bin_hours).expect("decode_time must succeed");

        let want = &patch_rows[0];
        assert_eq!(pt.n_bins, n_bins);
        assert_eq!(pt.bin_hours, bin_hours);
        assert_close(&pt.probs, &f64s(&want["probs"]), 1e-4, "decode_time probs");
        let dh = circ_dhour(pt.predicted_hour, want["hour"].as_f64().unwrap());
        assert!(dh <= g["hour_tol"].as_f64().unwrap(), "decode_time hour circd={dh:.3e}");
        assert!((pt.resultant_r - want["R"].as_f64().unwrap()).abs() <= g["R_tol"].as_f64().unwrap());
    }

    #[test]
    fn decode_time_rejects_bad_input() {
        assert!(decode_time(vec![], 12, 2.0).is_err());
        assert!(decode_time(vec![0.0; 5], 12, 2.0).is_err());
        assert!(decode_time(vec![0.0; 12], 0, 2.0).is_err());
        assert!(decode_time(vec![0.0; 12], 12, 0.0).is_err());
        let mut nan = vec![0.0; 12];
        nan[3] = f64::NAN;
        assert!(decode_time(nan, 12, 2.0).is_err());
    }

    #[test]
    fn parse_descriptor_time_section() {
        let t = test_descriptor().time.expect("time section must parse");
        assert_eq!(t.n_bins, 12);
        assert_eq!(t.bin_hours, 2.0);

        let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
        v.as_object_mut().unwrap().remove("time");
        assert!(parse_descriptor(v.to_string()).unwrap().time.is_none());

        v["time"] = serde_json::json!({ "output_index": 1, "n_bins": 0, "bin_hours": 2.0 });
        assert!(parse_descriptor(v.to_string()).is_err());
    }

    #[test]
    fn graph_input_matches_the_reference_pipeline() {
        check_graph_input(&pipeline(), &test_descriptor(), &CASES);
    }

    /// Ten feats, log-ratio descriptors, and the no-dose fill across the horizon.
    #[test]
    fn events_blind_graph_input_matches_the_reference_pipeline() {
        let g = pipeline_events();
        let d = events_descriptor();
        assert_eq!(g["input_layout"], "events");
        assert_eq!(g["masked_channel_policy"], "blind");
        assert_eq!(g["n_input_features"].as_i64().unwrap() as usize, d.n_feat());
        check_graph_input(&g, &d, &["forecast"]);
    }

    fn check_graph_input(g: &Value, d: &ModelDescriptor, names: &[&str]) {
        use sha2::{Digest, Sha256};
        let tol = g["tolerances"]["patches"].as_f64().unwrap();
        let anchor_tol = g["tolerances"]["anchor"].as_f64().unwrap_or(1e-3);
        for &name in names {
            let c = case_in(g, name);
            let gi = built(&c, d);
            assert_eq!(gi.t, c["t"].as_i64().unwrap() as i32, "{name}: T");

            let want = f64s(&c["patches_f32"]);
            let got: Vec<f64> = gi.patches.iter().map(|v| *v as f64).collect();
            assert_close(&got, &want, tol, &format!("{name}: patches"));

            // A digest catches a rule wrong everywhere as readily as one wrong cell.
            let bytes: Vec<u8> = gi.attn_mask.iter().map(|v| u8::from(*v == 0.0)).collect();
            assert_eq!(
                format!("{:x}", Sha256::digest(&bytes)),
                c["attn_sha256"].as_str().unwrap(),
                "{name}: attention pattern"
            );
            if let Some(a) = c["anchor"].as_f64() {
                assert_close(&[gi.anchor], &[a], anchor_tol, &format!("{name}: anchor"));
            }
        }
    }

    #[test]
    fn decode_matches_the_reference_pipeline() {
        let d = test_descriptor();
        for name in CASES {
            let c = case(name);
            let f = decoded(&c, &d);
            assert_close(
                &f.median_risk,
                &f64s(&c["median_risk"]),
                1e-8,
                &format!("{name}: median_risk"),
            );
            assert_close(
                &f.q_tau_risk,
                &f64s(&c["q_tau_risk"]),
                1e-8,
                &format!("{name}: q_tau_risk"),
            );
        }
    }

    #[test]
    fn the_median_is_the_anchor_plus_the_heads_own_delta() {
        let d = test_descriptor();
        for name in CASES {
            let c = case(name);
            let f = decoded(&c, &d);
            let head = f64s(&c["head_raw"]);
            let anchor = d.kovatchev.f(c["anchor"].as_f64().unwrap());
            for i in 0..f.median_risk.len() {
                let want = anchor + head[i * N_QUANTILES];
                assert!(
                    (f.median_risk[i] - want).abs() < 1e-12,
                    "{name}[{i}]: median {} is not anchor + delta {want}",
                    f.median_risk[i]
                );
            }
        }
    }

    /// One assert covers the whole consumer path: must rebuild the graph's own head_raw exactly.
    #[test]
    fn the_head_file_rebuilds_head_raw_from_hidden() {
        use sha2::{Digest, Sha256};

        let d = test_descriptor();
        let g = pipeline();
        let tol = g["tolerances"]["head_raw_from_hidden"].as_f64().unwrap();

        let mut bytes: Vec<u8> = Vec::new();
        let mut tensors: Vec<HeadTensorSpec> = Vec::new();
        for t in g["head"].as_array().unwrap() {
            for v in t["values"].as_array().unwrap() {
                bytes.extend_from_slice(&(v.as_f64().unwrap() as f32).to_le_bytes());
            }
            tensors.push(HeadTensorSpec {
                name: t["name"].as_str().unwrap().to_string(),
                shape: t["shape"].as_array().unwrap().iter().map(|s| s.as_i64().unwrap() as i32).collect(),
            });
        }
        // l0.weight (hidden, d_model): a trunk-width mismatch is pinned wrong and never loads.
        let l0 = &tensors.iter().find(|t| t.name == "l0.weight").expect("golden ships l0.weight").shape;
        let spec = HeadSpec {
            file: "golden.head.bin".into(),
            dtype: "fp32".into(),
            byte_order: "little".into(),
            activation: "silu".into(),
            sha256: format!("{:x}", Sha256::digest(&bytes)),
            d_model: l0[1],
            hidden: l0[0],
            out_dim: N_QUANTILES as i32,
            decoder: HEAD_DECODER.into(),
            tensors,
        };
        let head = crate::head::HeadModel::parse(bytes, spec).expect("golden head parses");

        let mut ran = 0;
        for name in CASES {
            let c = case(name);
            if c["hidden_f32"].is_null() {
                continue; // a synthetic head never ran the trunk
            }
            let gi = built(&c, &d);
            let hidden: Vec<f32> =
                c["hidden_f32"].as_array().unwrap().iter().map(|v| v.as_f64().unwrap() as f32).collect();
            let states = head.step_states(hidden).expect("step states");
            let got = head.forward(states, gi.n_horizon).expect("head re-run");
            assert_close(&got, &f64s(&c["head_raw"]), tol, &format!("{name}: head_raw"));
            ran += 1;
        }
        assert!(ran >= 2, "only {ran} cases carried a hidden state to rebuild from");
    }

    /// The horizon and every gap are masked; nothing else is.
    fn masked_patches(c: &Value) -> std::collections::HashSet<i32> {
        let (t, pad0) = (c["t"].as_i64().unwrap() as i32, c["pad0"].as_i64().unwrap() as i32);
        let n_ctx = c["n_ctx"].as_i64().unwrap() as i32;
        let gaps = c["gap_patches"].as_array().unwrap().iter().map(|g| pad0 + g.as_i64().unwrap() as i32);
        gaps.chain(pad0 + n_ctx..t).collect()
    }

    #[test]
    fn masked_patches_withhold_bg_and_announce_themselves() {
        let d = test_descriptor();
        let c = case("forecast_gap");
        let gi = built(&c, &d);
        let stride = PATCH_SIZE * N_FEAT;
        let masked = masked_patches(&c);
        assert!(masked.len() > d.prediction_patches().unwrap(), "the case carries no gap");
        for patch in 0..gi.t {
            let bit = gi.patches[patch as usize * stride + BG_MASKED_FEAT];
            if masked.contains(&patch) {
                assert_eq!(bit, 1.0, "masked patch {patch} does not announce itself");
                for step in 0..PATCH_SIZE {
                    let base = (patch as usize * PATCH_SIZE + step) * N_FEAT;
                    assert_eq!(gi.patches[base], 0.0, "masked patch {patch} still carries BG");
                    assert_eq!(gi.patches[base + BG_MASKED_FEAT], 1.0);
                }
            } else {
                assert_eq!(bit, 0.0, "visible patch {patch} claims to be masked");
            }
        }
    }

    #[test]
    fn attention_never_lets_evidence_read_a_prediction() {
        let d = test_descriptor();
        let c = case("forecast_gap");
        let gi = built(&c, &d);
        let t = gi.t as usize;
        let masked = masked_patches(&c);
        let pad0 = t - gi.n_ctx as usize - gi.n_horizon as usize;
        let mut checked = 0;
        for row in pad0..t {
            if masked.contains(&(row as i32)) {
                continue; // a prediction may read everything real
            }
            for col in pad0..t {
                if masked.contains(&(col as i32)) {
                    assert_eq!(
                        gi.attn_mask[row * t + col], d.neg_fill as f32,
                        "visible row {row} can read masked column {col}"
                    );
                    checked += 1;
                }
            }
            for col in 0..pad0 {
                assert_eq!(gi.attn_mask[row * t + col], d.neg_fill as f32);
            }
        }
        assert!(checked > 0, "the case has no visible->masked pair to check");
        // No row may be entirely blocked, or its softmax is NaN.
        for row in 0..t {
            assert!(
                (0..t).any(|col| gi.attn_mask[row * t + col] == 0.0),
                "row {row} attends to nothing"
            );
        }
    }

    #[test]
    fn parse_descriptor_rejects_a_geometry_that_would_abort_the_process() {
        let bad = |block: &str, key: &str, val: Value| {
            let mut v: Value = serde_json::from_str(REFERENCE_DESCRIPTOR).unwrap();
            v[block][key] = val;
            parse_descriptor(v.to_string())
        };
        for key in ["T", "D_MODEL"] {
            assert!(bad("geometry", key, serde_json::json!(-1)).is_err(), "{key} = -1");
            assert!(bad("geometry", key, serde_json::json!(0)).is_err(), "{key} = 0");
        }
        assert!(bad("geometry", "T", serde_json::json!(4)).is_err());
    }

    /// Over the whole series, the filter would leak a gap's glucose into the next patch.
    #[test]
    fn withheld_bg_never_reaches_a_visible_patch_through_the_filter() {
        let d = test_descriptor();
        let n_ctx = d.min_context_patches as usize;
        let n = n_ctx * PATCH_SIZE;
        let gaps = [30i32, 31];
        let masked_from = gaps[0] as usize * PATCH_SIZE;
        let masked_to = (gaps[1] as usize + 1) * PATCH_SIZE;
        let pad0 = d.seq_len as usize - n_ctx - d.prediction_patches().unwrap();

        let build = |bg: Vec<f64>| {
            build_graph_input(&d, bg, vec![vec![0.0; n]; 2], None, gaps.to_vec(), 7)
                .expect("window builds")
        };
        let base: Vec<f64> = (0..n).map(|i| 120.0 + (i % 17) as f64).collect();
        let mut perturbed = base.clone();
        for v in perturbed[masked_from..masked_to].iter_mut() {
            *v = 300.0;
        }
        let a = build(base);
        let b = build(perturbed);

        assert_eq!(a.anchor, b.anchor, "the anchor moved with the BG that was withheld");
        for i in 0..a.patches.len() {
            let patch = i / (PATCH_SIZE * N_FEAT);
            let is_masked = gaps.iter().any(|g| pad0 + *g as usize == patch);
            if !is_masked {
                assert_eq!(
                    a.patches[i], b.patches[i],
                    "visible cell {i} moved with the BG that was withheld",
                );
            }
        }
    }

    #[test]
    fn build_graph_input_rejects_an_impossible_gap() {
        let d = test_descriptor();
        let n_ctx = d.min_context_patches;
        let n = n_ctx as usize * PATCH_SIZE;
        let call = |gaps: Vec<i32>| {
            build_graph_input(&d, vec![120.0; n], vec![vec![0.0; n]; 2], None, gaps, 1)
        };
        // the anchor patch, off either end
        assert!(call(vec![n_ctx - 1]).is_err());
        assert!(call(vec![n_ctx]).is_err());
        assert!(call(vec![-1]).is_err());
        assert!(call(vec![]).is_ok());
        assert!(call(vec![0, 20, 21, n_ctx - 2]).is_ok());
        // Order and repeats do not matter.
        assert_eq!(call(vec![21, 20, 20]).unwrap(), call(vec![20, 21]).unwrap());
    }

    #[test]
    fn build_graph_input_rejects_a_context_outside_the_descriptors_bounds() {
        let d = test_descriptor();
        let short = (d.min_context_patches as usize - 1) * PATCH_SIZE;
        let bg = vec![120.0; short];
        let z = vec![vec![0.0; short]; 2];
        assert!(build_graph_input(&d, bg, z, None, vec![], 1).is_err());
        // ragged channels; a missing channel; a history that does not tile the patch
        let n = d.min_context_patches as usize * PATCH_SIZE;
        let call = |bg_n: usize, doses: Vec<Vec<f64>>| {
            build_graph_input(&d, vec![120.0; bg_n], doses, None, vec![], 1)
        };
        assert!(call(n, vec![vec![0.0; n - 1], vec![0.0; n]]).is_err());
        assert!(call(n, vec![vec![0.0; n]]).is_err());
        assert!(call(n + 1, vec![vec![0.0; n + 1]; 2]).is_err());
        assert!(call(n, vec![vec![0.0; n]; 2]).is_ok());
    }

    /// An unannounced dose takes the `normalize(0)` baseline, not a literal `z = 0`.
    #[test]
    fn announced_doses_reach_the_future_zone() {
        for d in horizons() {
            announced_doses_at(d);
        }
    }

    fn announced_doses_at(d: ModelDescriptor) {
        let n = d.min_context_patches as usize * PATCH_SIZE;
        let pred_steps = pred_steps(&d);
        let carb: Vec<f64> = (0..pred_steps).map(|i| i as f64 * 0.5).collect();
        let announced = vec![carb.clone(), vec![0.0; pred_steps]];
        let ctx = vec![vec![0.0; n]; 2];
        let gi = build_graph_input(&d, vec![120.0; n], ctx.clone(), Some(announced), vec![], 1)
            .unwrap();
        let t = gi.t as usize;
        let first = gi.first_forecast_patch as usize;
        assert_eq!(first, t - d.prediction_patches().unwrap());
        let zbase = normalize_sample(&d, vec![0.0, 0.0, 0.0]).unwrap();
        for j in 0..pred_steps {
            let base = ((first + j / PATCH_SIZE) * PATCH_SIZE + j % PATCH_SIZE) * N_FEAT;
            let want_carb = normalize_sample(&d, vec![0.0, carb[j], 0.0]).unwrap()[1];
            assert!((gi.patches[base + 1] as f64 - want_carb).abs() < 1e-6, "carb step {j}");
            assert!((gi.patches[base + 2] as f64 - zbase[2]).abs() < 1e-6, "insulin step {j}");
            assert_eq!(gi.patches[base + BG_MASKED_FEAT], 1.0, "masked bit step {j}");
            assert_eq!(gi.patches[base], 0.0, "future BG must stay withheld");
        }
        // A caller error, not a silently ignored argument.
        assert!(build_graph_input(&d, vec![120.0; n], ctx, Some(vec![carb]), vec![], 1).is_err());
    }

    #[test]
    fn band_line_at_the_median_is_the_median() {
        let d = test_descriptor();
        let f = decoded(&case("forecast"), &d);
        let line = band_line(&d, &f, 0.5).unwrap();
        assert_close(&line, &f.median_bg, 1e-12, "band_line(0.5)");
        for (k, tau) in QUANTILE_LEVELS.iter().enumerate() {
            let line = band_line(&d, &f, *tau).unwrap();
            let want: Vec<f64> = (0..f.median_bg.len())
                .map(|i| f.bands_mgdl[i * N_QUANTILES + k])
                .collect();
            assert_close(&line, &want, 1e-12, &format!("band_line({tau})"));
        }
    }

    #[test]
    fn band_line_is_monotone_in_tau_and_clamped_to_the_fan() {
        let d = test_descriptor();
        let f = decoded(&case("forecast"), &d);
        let mut prev = band_line(&d, &f, 0.05).unwrap();
        for tau in [0.07, 0.2, 0.4, 0.5, 0.6, 0.8, 0.93, 0.95] {
            let line = band_line(&d, &f, tau).unwrap();
            for (i, (a, b)) in prev.iter().zip(&line).enumerate() {
                assert!(*a <= *b + 1e-9, "tau {tau} step {i}: {a} > {b}");
            }
            prev = line;
        }
        // Clamped to the outermost edge, not extrapolated.
        let lo = band_line(&d, &f, 0.0).unwrap();
        let hi = band_line(&d, &f, 1.0).unwrap();
        assert_close(&lo, &band_line(&d, &f, 0.05).unwrap(), 1e-12, "tau below the fan");
        assert_close(&hi, &band_line(&d, &f, 0.95).unwrap(), 1e-12, "tau above the fan");
        assert!(band_line(&d, &f, f64::NAN).is_err());
    }

    #[test]
    fn band_line_at_reads_a_bare_fan_the_same_way() {
        let d = test_descriptor();
        let f = decoded(&case("forecast"), &d);
        for tau in [0.05, 0.13, 0.5, 0.5001, 0.77, 0.95] {
            let inside = band_line(&d, &f, tau).unwrap();
            let bare = band_line_at(&d, f.q_tau_risk.clone(), tau).unwrap();
            assert_close(&bare, &inside, 1e-12, &format!("band_line_at({tau})"));
        }
        assert!(band_line_at(&d, f.q_tau_risk.clone(), f64::NAN).is_err());
    }

    #[test]
    fn band_line_at_refuses_a_ragged_fan() {
        let d = test_descriptor();
        assert!(band_line_at(&d, vec![0.1; N_QUANTILES * 3 + 1], 0.5).is_err());
        assert!(band_line_at(&d, vec![0.1; N_QUANTILES - 1], 0.5).is_err());
        // Empty is a whole number of steps — zero of them.
        assert_eq!(band_line_at(&d, vec![], 0.5).unwrap().len(), 0);
    }
}
