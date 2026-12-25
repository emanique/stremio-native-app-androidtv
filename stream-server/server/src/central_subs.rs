//! Central Subtitle: Portuguese subtitles made on this server.
//!
//! When a film is in the cache, the server can make its Portuguese subtitles from the
//! audio (whisper.cpp, then a local translator, see ~/central-subs/central_subs.py).
//! They are kept in .metadata/subtitles/<hash>/central/ and offered, with the subtitles
//! sent for the film (uploaded/), by the "Central Subtitle" add-on to every account:
//! in the player they show as the language "Central Subtitle".
//! They are made when someone asks for them, for one film or episode, one at a time and
//! at low priority. With centralSubsAuto on (it is off by default), every film that
//! finishes downloading gets its subtitles; otherwise they are made on request.

use crate::cache_admin::Episodes;
use crate::state::AppState;
use axum::{
    Json, Router,
    extract::{Path, Query, State},
    http::StatusCode,
    response::{IntoResponse, Response},
    routing::get,
};
use serde_json::{Value, json};
use std::collections::{HashSet, VecDeque};
use std::path::{Path as FsPath, PathBuf};
use std::sync::{Mutex, OnceLock};

pub const LANG: &str = "Central Subtitle";

/// One film or episode: torrent and file index.
type Job = (String, usize);

struct Queue {
    waiting: VecDeque<Job>,
    running: Option<Job>,
    failed: HashSet<Job>,
}

static QUEUE: OnceLock<Mutex<Queue>> = OnceLock::new();

fn queue() -> &'static Mutex<Queue> {
    QUEUE.get_or_init(|| Mutex::new(Queue { waiting: VecDeque::new(), running: None, failed: HashSet::new() }))
}

fn home() -> PathBuf {
    std::env::var_os("HOME").map(PathBuf::from).unwrap_or_else(|| PathBuf::from("."))
}

fn tool_dir() -> PathBuf {
    std::env::var_os("CENTRAL_SUBS_DIR").map(PathBuf::from).unwrap_or_else(|| home().join("central-subs"))
}

/// Whisper and the translator are installed on this server.
pub fn available() -> bool {
    let t = tool_dir();
    t.join("central_subs.py").exists() && t.join("venv").join("bin").join("python").exists()
}

fn valid_hash(h: &str) -> bool {
    h.len() == 40 && h.chars().all(|c| c.is_ascii_hexdigit())
}

async fn cache_root(state: &AppState) -> PathBuf {
    PathBuf::from(state.settings.read().await.cache_root.clone())
}

fn subs_dir(root: &FsPath, hash: &str) -> PathBuf {
    root.join("torrent-cache").join(".metadata").join("subtitles").join(hash)
}

fn read_status(root: &FsPath, hash: &str, target: &Target) -> Value {
    std::fs::read_to_string(target.status_path(root, hash))
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or(Value::Null)
}

/// State of one video for the apps: none | queued | running | done | failed (+ progress).
fn target_status(root: &FsPath, hash: &str, target: &Target) -> Value {
    let st = read_status(root, hash, target);
    let is_this = |job: &Job| job.0 == hash && job.1 == target.idx;
    let q = queue().lock().unwrap_or_else(|e| e.into_inner());
    let state = if q.running.as_ref().is_some_and(is_this) {
        "running"
    } else if q.waiting.iter().any(is_this) {
        "queued"
    } else if target.has_pt {
        "done"
    } else if st["stage"] == "failed" {
        "failed"
    } else {
        "none"
    };
    let stage = match (&target.episode, st["stage"].as_str()) {
        (Some(episode), Some(stage)) if state == "running" => {
            let what = match stage {
                "audio" => "extracting the audio",
                "transcribe" => "transcribing the audio",
                "translate" => "translating to Portuguese",
                other => other,
            };
            json!(format!("{episode}, {what}"))
        }
        _ => st["stage"].clone(),
    };
    json!({
        "state": state,
        "stage": stage,
        "progress": st["progress"],
        "language": st["language"],
        "error": st["error"],
        "complete": target.is_complete(),
    })
}

/// State of each video of a torrent, by file index. Empty when this server can not make subtitles.
pub fn video_states(root: &FsPath, hash: &str) -> std::collections::HashMap<usize, Value> {
    if !available() {
        return Default::default();
    }
    targets(root, hash).iter().map(|t| (t.idx, target_status(root, hash, t))).collect()
}

/// State of a torrent: the video being worked on, or what is still missing.
pub fn film_status(root: &FsPath, hash: &str, pack: Option<&Episodes>) -> Value {
    let targets = targets_of(root, hash, pack);
    let states: Vec<Value> = targets.iter().map(|t| target_status(root, hash, t)).collect();
    let mut status = overall(&states).cloned().unwrap_or_else(|| json!({ "state": "none" }));
    status["available"] = json!(available());
    status["complete"] = json!(targets.iter().any(Target::is_complete));
    status
}

/// The state that speaks for all: at work, waiting, still to make, then made.
fn overall(states: &[Value]) -> Option<&Value> {
    let find = |state: &str, complete: bool| states.iter().find(|s| s["state"] == state && (!complete || s["complete"] == true));
    find("running", false)
        .or_else(|| find("queued", false))
        .or_else(|| find("failed", true))
        .or_else(|| find("none", true))
        .or_else(|| find("done", false))
}

/// Video that subtitles are made from: the film, or one episode of a pack.
#[derive(Clone, Debug, PartialEq)]
struct Target {
    idx: usize,
    path: PathBuf,
    /// Where its subtitles are kept, relative to the subtitles of the torrent.
    dir: String,
    /// "S07E04" for an episode of a pack.
    episode: Option<String>,
    has_pt: bool,
    /// Part of it that is in the cache, 0 to 1.
    kept: f64,
}

impl Target {
    fn is_complete(&self) -> bool {
        self.kept >= 0.995
    }

    fn status_path(&self, root: &FsPath, hash: &str) -> PathBuf {
        subs_dir(root, hash).join(&self.dir).join("status.json")
    }
}

/// Folder of the generated subtitles: each episode of a pack has its own.
fn generated_dir(is_pack: bool, idx: usize) -> String {
    if is_pack { format!("central/ep{idx}") } else { "central".to_string() }
}

/// The film (its largest video), or every episode of a pack, in order.
fn targets(root: &FsPath, hash: &str) -> Vec<Target> {
    targets_of(root, hash, crate::cache_admin::pack_episodes(root, hash).as_ref())
}

fn targets_of(root: &FsPath, hash: &str, pack: Option<&Episodes>) -> Vec<Target> {
    let mut found: Vec<((i32, i32), u64, Target)> = crate::cache_admin::torrent_files(root, hash)
        .into_iter()
        .filter(|(_, name, _, _)| is_video(name))
        .filter_map(|(idx, _, size, path)| {
            let number = match pack {
                Some(episodes) => Some(*episodes.get(&idx)?),
                None => None,
            };
            let dir = generated_dir(pack.is_some(), idx);
            let on_disk = if path.exists() { crate::cache_admin::disk_usage(std::slice::from_ref(&path)).0 } else { 0 };
            let has_pt = subs_dir(root, hash).join(&dir).join("whisper-pt.srt").exists();
            let episode = number.map(|(s, e)| format!("S{s:02}E{e:02}"));
            let kept = on_disk as f64 / size.max(1) as f64;
            Some((number.unwrap_or_default(), size, Target { idx, path, dir, episode, has_pt, kept }))
        })
        .collect();
    if pack.is_some() {
        found.sort_by_key(|(number, ..)| *number);
    } else {
        found.sort_by_key(|(_, size, _)| std::cmp::Reverse(*size));
        found.truncate(1);
    }
    found.into_iter().map(|(.., target)| target).collect()
}

/// What a request makes: the complete ones still without subtitles or, when all have them,
/// all the complete ones again.
fn to_make(targets: &[Target]) -> Vec<Target> {
    let complete: Vec<Target> = targets.iter().filter(|t| t.is_complete()).cloned().collect();
    let missing: Vec<Target> = complete.iter().filter(|t| !t.has_pt).cloned().collect();
    if missing.is_empty() { complete } else { missing }
}

fn enqueue(root: &FsPath, hash: &str, target: &Target) {
    let job = (hash.to_string(), target.idx);
    let mut q = queue().lock().unwrap_or_else(|e| e.into_inner());
    if q.running.as_ref() == Some(&job) || q.waiting.contains(&job) {
        return;
    }
    q.failed.remove(&job);
    let _ = std::fs::remove_file(target.status_path(root, hash));
    q.waiting.push_back(job);
}

async fn run_job(root: &FsPath, (hash, idx): &Job) -> bool {
    match targets(root, hash).into_iter().find(|t| t.idx == *idx && t.is_complete()) {
        Some(target) => make_subtitles(root, hash, &target).await,
        None => {
            tracing::warn!(hash, idx, "central subtitles: the video is not complete in the cache");
            false
        }
    }
}

async fn make_subtitles(root: &FsPath, hash: &str, job: &Target) -> bool {
    let out = subs_dir(root, hash).join(&job.dir);
    let _ = tokio::fs::create_dir_all(&out).await;
    let tools = tool_dir();
    tracing::info!(hash, video = %job.path.display(), "central subtitles: making Portuguese subtitles");
    let status = tokio::process::Command::new("nice")
        .arg("-n")
        .arg("15")
        .arg(tools.join("venv").join("bin").join("python"))
        .arg(tools.join("central_subs.py"))
        .arg(&job.path)
        .arg(&out)
        .arg(job.status_path(root, hash))
        .kill_on_drop(true)
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .status()
        .await;
    let ok = matches!(status, Ok(s) if s.success());
    tracing::info!(hash, ok, "central subtitles: job finished");
    ok
}

/// Worker: one job at a time; with centralSubsAuto, queues every complete film without them.
pub fn start_worker(state: AppState) {
    tokio::spawn(async move {
        let mut last_scan = std::time::Instant::now() - std::time::Duration::from_secs(3600);
        loop {
            let root = cache_root(&state).await;
            if available() && state.settings.read().await.central_subs_auto && last_scan.elapsed().as_secs() >= 60 {
                last_scan = std::time::Instant::now();
                let list = crate::cache_admin::list_value(&state).await;
                for it in list["items"].as_array().cloned().unwrap_or_default() {
                    let hash = it["infoHash"].as_str().unwrap_or("").to_lowercase();
                    if it["state"] != "complete" || !valid_hash(&hash) {
                        continue;
                    }
                    for target in targets(&root, &hash).iter().filter(|t| t.is_complete() && !t.has_pt) {
                        let tried = read_status(&root, &hash, target)["stage"] == "failed"
                            || queue().lock().map(|q| q.failed.contains(&(hash.clone(), target.idx))).unwrap_or(false);
                        if !tried {
                            enqueue(&root, &hash, target);
                        }
                    }
                }
            }
            let next = {
                let mut q = queue().lock().unwrap_or_else(|e| e.into_inner());
                if q.running.is_none() {
                    let n = q.waiting.pop_front();
                    q.running = n.clone();
                    n
                } else {
                    None
                }
            };
            match next {
                Some(job) if available() => {
                    let ok = run_job(&root, &job).await;
                    let mut q = queue().lock().unwrap_or_else(|e| e.into_inner());
                    q.running = None;
                    if !ok {
                        q.failed.insert(job);
                    }
                }
                Some(_) => {
                    queue().lock().unwrap_or_else(|e| e.into_inner()).running = None;
                }
                None => tokio::time::sleep(std::time::Duration::from_secs(5)).await,
            }
        }
    });
}

/// Subtitles offered for a film or episode: the ones made here and the ones sent for it.
pub fn film_subtitles(root: &FsPath, hash: &str, idx: usize) -> Vec<(String, String)> {
    let mut out = Vec::new();
    let dir = generated_dir(crate::cache_admin::pack_episodes(root, hash).is_some(), idx);
    let c = subs_dir(root, hash).join(&dir);
    // Portuguese first: it is the one the person wants.
    for (file, label) in [("whisper-pt.srt", "Português (gerada)".to_string())] {
        if c.join(file).exists() {
            out.push((format!("{dir}/{file}"), label));
        }
    }
    if let Ok(entries) = std::fs::read_dir(&c) {
        let mut others: Vec<(String, String)> = entries
            .flatten()
            .filter_map(|e| {
                let n = e.file_name().to_string_lossy().to_string();
                let lang = n.strip_prefix("whisper-")?.strip_suffix(".srt")?.to_string();
                (lang != "pt").then(|| (format!("{dir}/{n}"), format!("Original {} (gerada)", lang.to_uppercase())))
            })
            .collect();
        others.sort();
        out.extend(others);
    }
    for (rel, name) in crate::cache_admin::uploaded_subtitles(root, hash, idx) {
        out.push((rel, format!("{name} (enviada)")));
    }
    out
}

// ---------------------------------------------------------------------------
// Add-on and routes
// ---------------------------------------------------------------------------

pub fn addon_router() -> Router<AppState> {
    Router::new()
        .route("/manifest.json", get(manifest))
        .route("/subtitles/{type}/{id}", get(handle_subtitles))
        .route("/subtitles/{type}/{id}/{extra}", get(handle_subtitles_extra))
}

pub fn cache_routes() -> Router<AppState> {
    Router::new()
        .route("/{hash}/central", get(handle_film_status))
        .route("/{hash}/central/generate", get(handle_generate))
        .route("/{hash}/central/delete", get(handle_delete))
}

async fn manifest() -> Response {
    (
        [(axum::http::header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")],
        Json(json!({
            "id": "org.stremionativo.centralsubtitle",
            "version": "1.0.0",
            "name": "Central Subtitle",
            "description": "Legendas em português feitas no servidor central a partir do áudio do filme (Whisper), e as legendas enviadas para cada filme. Só para os filmes que estão na cache do servidor.",
            "resources": ["subtitles"],
            "types": ["movie", "series"],
            "idPrefixes": ["tt"],
            "catalogs": [],
            "behaviorHints": { "configurable": false }
        })),
    )
        .into_response()
}

async fn handle_subtitles_extra(
    state: State<AppState>,
    Path((type_, id, _extra)): Path<(String, String, String)>,
    headers: axum::http::HeaderMap,
    uri: axum::http::Uri,
) -> Response {
    subtitles(state, type_, id, headers, uri).await
}

async fn handle_subtitles(
    state: State<AppState>,
    Path((type_, id)): Path<(String, String)>,
    headers: axum::http::HeaderMap,
    uri: axum::http::Uri,
) -> Response {
    subtitles(state, type_, id, headers, uri).await
}

async fn subtitles(State(state): State<AppState>, type_: String, id: String, headers: axum::http::HeaderMap, uri: axum::http::Uri) -> Response {
    let id = id.strip_suffix(".json").unwrap_or(&id).to_string();
    let base = crate::myplaylist::request_base(&headers, &uri);
    let root = cache_root(&state).await;
    let mut subs = Vec::new();
    let opened = crate::myplaylist::OpenedVideo::from_uri(&uri);
    for (hash, file_idx, is_playing) in crate::myplaylist::files_playing(&state, &type_, &id, &opened).await {
        // A series can have a whole season in one torrent: the subtitles are of the episode asked for.
        let idx = if is_playing || type_ == "series" { Some(file_idx) } else { film_index(&root, &hash) };
        let Some(idx) = idx else { continue };
        if live_available() {
            subs.push(json!({
                "id": format!("central-live-{hash}-{idx}"),
                "url": format!("{base}/central-live/{hash}/pt-{idx}.vtt"),
                "lang": LANG,
                "label": "Português (ao vivo)",
            }));
        }
        for (rel, label) in film_subtitles(&root, &hash, idx) {
            subs.push(json!({
                "id": format!("central-{hash}-{rel}"),
                "url": format!("{base}/cache/{hash}/subtitle?inline=1&path={}", urlencoding::encode(&rel)),
                "lang": LANG,
                "label": label,
            }));
        }
    }
    (
        [(axum::http::header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")],
        Json(json!({ "subtitles": subs, "cacheMaxAge": 60 })),
    )
        .into_response()
}

fn status_now(root: &FsPath, hash: &str) -> Response {
    Json(film_status(root, hash, crate::cache_admin::pack_episodes(root, hash).as_ref())).into_response()
}

/// The file index in "?idx=3". Without it, a request is for the whole torrent.
#[derive(serde::Deserialize)]
struct FileQuery {
    idx: Option<usize>,
}

async fn handle_film_status(State(state): State<AppState>, Path(hash): Path<String>) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    status_now(&cache_root(&state).await, &hash)
}

async fn handle_generate(State(state): State<AppState>, Path(hash): Path<String>, Query(query): Query<FileQuery>) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    if !available() {
        return (StatusCode::SERVICE_UNAVAILABLE, "Whisper is not installed on this server").into_response();
    }
    let root = cache_root(&state).await;
    let mut targets = targets(&root, &hash);
    targets.retain(|t| query.idx.is_none_or(|idx| t.idx == idx));
    let Some(target) = targets.iter().max_by(|a, b| a.kept.total_cmp(&b.kept)) else {
        return (StatusCode::NOT_FOUND, "film not in the cache").into_response();
    };
    if !target.is_complete() {
        let name = target.path.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default();
        let message = format!(
            "Still downloading ({:.0}%): {name}. Try again when it is complete, or choose \"Português (ao vivo)\" in the player.",
            (target.kept * 100.0).floor()
        );
        return (StatusCode::CONFLICT, message).into_response();
    }
    for target in to_make(&targets) {
        enqueue(&root, &hash, &target);
    }
    status_now(&root, &hash)
}

/// Takes what is waiting out of the queue; when nothing is, deletes the subtitles made here.
async fn handle_delete(State(state): State<AppState>, Path(hash): Path<String>, Query(query): Query<FileQuery>) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    let asked = |job: &Job| job.0 == hash && query.idx.is_none_or(|idx| job.1 == idx);
    let (cancelled, running) = {
        let mut q = queue().lock().unwrap_or_else(|e| e.into_inner());
        let before = q.waiting.len();
        q.waiting.retain(|job| !asked(job));
        (q.waiting.len() != before, q.running.as_ref().is_some_and(asked))
    };
    let root = cache_root(&state).await;
    if !cancelled {
        if running {
            return (StatusCode::CONFLICT, "subtitles are being made now").into_response();
        }
        let dir = match query.idx {
            Some(idx) => generated_dir(crate::cache_admin::pack_episodes(&root, &hash).is_some(), idx),
            None => "central".to_string(),
        };
        let _ = tokio::fs::remove_dir_all(subs_dir(&root, &hash).join(dir)).await;
    }
    status_now(&root, &hash)
}

// ---------------------------------------------------------------------------
// "Ao vivo": subtitles made while the film is watched
// ---------------------------------------------------------------------------
//
// The add-on offers, for every film of the cache (even while it downloads), the variant
// "Português (ao vivo)". The player asks for /central-live/<hash>/pt.vtt?t=<seconds>
// every few seconds while it is selected; central_live.py makes 30 s blocks ahead of
// that position. Nothing is kept: a session ends 5 min after the last request (a pause must not end it) and its
// folder (in the temp dir) is deleted.

struct LiveSession {
    dir: PathBuf,
    child: Option<tokio::process::Child>,
    last: std::time::Instant,
    viewers: Vec<Viewer>,
}

/// Somebody watching the film of a session: the last place asked for, and when.
struct Viewer {
    t: f64,
    at: std::time::Instant,
}

/// Players do not say who they are. A request that follows on from the place of a viewer (playing,
/// paused or a little faster) is that viewer; any other is somebody else, or a jump in the film,
/// and the place that was left is forgotten when nobody asks for it.
fn note_viewer(viewers: &mut Vec<Viewer>, t: f64, now: std::time::Instant) {
    viewers.retain(|v| now.duration_since(v.at).as_secs() <= LIVE_LEFT_SECS);
    let gap = |v: &Viewer| (v.t + now.duration_since(v.at).as_secs_f64() - t).abs();
    let same = viewers
        .iter_mut()
        .filter(|v| t >= v.t - 5.0 && t <= v.t + 2.0 * now.duration_since(v.at).as_secs_f64() + 5.0)
        .min_by(|a, b| gap(a).total_cmp(&gap(b)));
    match same {
        Some(v) => *v = Viewer { t, at: now },
        None => viewers.push(Viewer { t, at: now }),
    }
}

static LIVE: OnceLock<tokio::sync::Mutex<std::collections::HashMap<String, LiveSession>>> = OnceLock::new();

fn live() -> &'static tokio::sync::Mutex<std::collections::HashMap<String, LiveSession>> {
    LIVE.get_or_init(|| tokio::sync::Mutex::new(std::collections::HashMap::new()))
}

const LIVE_IDLE_SECS: u64 = 300;
/// Players ask every 4 or 5 s: after this long, nobody is showing these subtitles.
const LIVE_LEFT_SECS: u64 = 15;
/// Films with live subtitles at once: each takes about 0.5 GB on the 7 GB server.
const LIVE_MAX_SESSIONS: usize = 4;

pub fn live_available() -> bool {
    available() && tool_dir().join("central_live.py").exists()
}

fn is_video(path: &str) -> bool {
    let ext = path.rsplit('.').next().unwrap_or("").to_lowercase();
    ["mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "wmv", "mpg", "mpeg"].contains(&ext.as_str())
}

/// Index of the film in the torrent (largest video file), for the server's own stream URL.
fn film_index(root: &FsPath, hash: &str) -> Option<usize> {
    crate::cache_admin::torrent_files(root, hash)
        .into_iter()
        .filter(|(_, path, _, _)| is_video(path))
        .max_by_key(|(_, _, len, _)| *len)
        .map(|(idx, _, _, _)| idx)
}

/// File asked for in "pt-<index>.vtt"; "pt.vtt" is the film.
fn live_file_index(file: &str) -> Option<usize> {
    file.strip_prefix("pt-")?.strip_suffix(".vtt")?.parse().ok()
}

fn end_session(sessions: &mut std::collections::HashMap<String, LiveSession>, key: &str) {
    if let Some(mut s) = sessions.remove(key) {
        if let Some(c) = s.child.as_mut() {
            let _ = c.start_kill();
        }
        let _ = std::fs::remove_dir_all(&s.dir);
        tracing::info!(session = key, "central subtitles: live session ended");
    }
}

/// Ends the live sessions of a torrent. Returns whether there were any.
pub(crate) async fn end_live(hash: &str) -> bool {
    let mut sessions = live().lock().await;
    let keys: Vec<String> = sessions.keys().filter(|k| k.starts_with(hash)).cloned().collect();
    for key in &keys {
        end_session(&mut sessions, key);
    }
    !keys.is_empty()
}

pub fn live_router() -> Router<AppState> {
    Router::new().route("/{hash}/{file}", get(handle_live))
}

fn vtt_time(s: f64) -> String {
    let ms = (s.max(0.0) * 1000.0).round() as u64;
    format!("{:02}:{:02}:{:02}.{:03}", ms / 3_600_000, (ms / 60_000) % 60, (ms / 1000) % 60, ms % 1000)
}

fn live_vtt(dir: &FsPath, t: f64) -> String {
    let cues: Vec<(f64, f64, String)> = std::fs::read_to_string(dir.join("cues.json"))
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default();
    let st: Value = std::fs::read_to_string(dir.join("status.json"))
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or(Value::Null);
    let length = st["block"].as_f64().filter(|b| *b > 0.0).unwrap_or(30.0);
    let block = (t / length).floor() * length;
    let ready = st["done"].as_array().map(|d| d.iter().any(|v| v.as_f64() == Some(block))).unwrap_or(false);
    let mut out = String::from("WEBVTT\n\n");
    let mut n = 0;
    for (a, b, text) in cues.iter() {
        n += 1;
        out.push_str(&format!("{n}\n{} --> {}\n{}\n\n", vtt_time(*a), vtt_time(*b), text.replace("-->", "->")));
    }
    if !ready {
        let msg = if st["stage"] == "failed" {
            format!("Legenda ao vivo falhou: {}", st["error"].as_str().unwrap_or(""))
        } else if st["stage"] == "waiting" {
            "A esperar pelo download para gerar a legenda…".to_string()
        } else {
            "A gerar legenda ao vivo…".to_string()
        };
        n += 1;
        out.push_str(&format!("{n}\n{} --> {}\n{}\n\n", vtt_time(t), vtt_time(t + 4.5), msg));
    }
    if n == 0 {
        // Nobody has spoken yet. Players take a subtitle without any line as an error and give up.
        out.push_str("1\n99:00:00.000 --> 99:00:01.000\n…\n\n");
    }
    out
}

#[derive(serde::Deserialize)]
struct LiveQuery {
    t: Option<f64>,
}

async fn handle_live(
    State(state): State<AppState>,
    Path((hash, file)): Path<(String, String)>,
    axum::extract::Query(q): axum::extract::Query<LiveQuery>,
) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    if !live_available() {
        return (StatusCode::SERVICE_UNAVAILABLE, "Whisper is not installed on this server").into_response();
    }
    let root = cache_root(&state).await;
    let is_video_index = |idx: &usize| {
        crate::cache_admin::torrent_files(&root, &hash).iter().any(|(i, path, _, _)| i == idx && is_video(path))
    };
    let idx = match live_file_index(&file) {
        Some(idx) => Some(idx).filter(is_video_index),
        None => film_index(&root, &hash),
    };
    let Some(idx) = idx else {
        return (StatusCode::NOT_FOUND, "film not in the cache").into_response();
    };
    let key = format!("{hash}-{idx}");
    let mut sessions = live().lock().await;
    if q.t.is_none() && !sessions.contains_key(&key) {
        // Players that load every track up front (mpv) ask without a position: nothing is
        // made until the track is chosen and asked for with ?t=.
        return (
            [
                (axum::http::header::CONTENT_TYPE, "text/vtt; charset=utf-8"),
                (axum::http::header::ACCESS_CONTROL_ALLOW_ORIGIN, "*"),
                (axum::http::header::CACHE_CONTROL, "no-store"),
            ],
            "WEBVTT\n\n1\n00:00:00.000 --> 99:00:00.000\nLegenda ao vivo: só na app Stremio Nativo e no web player do servidor.\nNas outras apps escolha \"Português (gerada)\".\n\n",
        )
            .into_response();
    }
    let mut t = q.t.unwrap_or(-1.0);
    if let Some(s) = sessions.get_mut(&key) {
        let running = s.child.as_mut().map(|c| matches!(c.try_wait(), Ok(None))).unwrap_or(false);
        if !running {
            s.child = None;
        }
    }
    if !sessions.contains_key(&key) {
        // Another episode of the same torrent that nobody asks for any more: reading it would
        // take the download away from the one being watched now.
        let left: Vec<String> = sessions
            .iter()
            .filter(|(k, s)| k.starts_with(&hash) && s.last.elapsed().as_secs() > LIVE_LEFT_SECS)
            .map(|(k, _)| k.clone())
            .collect();
        for k in left {
            end_session(&mut sessions, &k);
        }
        // A session nobody watches any more gives way to the film being watched now. One that is
        // still being watched does not: the two would go on taking the place of each other.
        if sessions.len() >= LIVE_MAX_SESSIONS {
            let old = sessions
                .iter()
                .filter(|(_, s)| s.last.elapsed().as_secs() > LIVE_LEFT_SECS)
                .min_by_key(|(_, s)| s.last)
                .map(|(k, _)| k.clone());
            match old {
                Some(old) => end_session(&mut sessions, &old),
                None => return vtt_response(live_full(t.max(0.0))),
            }
        }
    }
    let dir = std::env::temp_dir().join("central-live").join(&key);
    let session = sessions.entry(key.clone()).or_insert_with(|| LiveSession {
        dir: dir.clone(),
        child: None,
        last: std::time::Instant::now(),
        viewers: Vec::new(),
    });
    let _ = std::fs::create_dir_all(&session.dir);
    if t < 0.0 {
        t = std::fs::read_to_string(session.dir.join("control.json"))
            .ok()
            .and_then(|s| serde_json::from_str::<Value>(&s).ok())
            .and_then(|v| v["t"].as_f64())
            .unwrap_or(0.0);
    } else {
        note_viewer(&mut session.viewers, t, std::time::Instant::now());
    }
    session.last = std::time::Instant::now();
    let places: Vec<f64> = session.viewers.iter().map(|v| v.t).collect();
    let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0);
    let control = json!({ "t": t, "viewers": places, "touched": now }).to_string();
    let _ = std::fs::write(session.dir.join("control.json"), control);
    if session.child.is_none() {
        let tools = tool_dir();
        let url = format!("http://127.0.0.1:{}/{hash}/{idx}", state.http_addr.port());
        let _ = std::fs::remove_file(session.dir.join("status.json"));
        tracing::info!(hash, url, "central subtitles: live session started");
        session.child = tokio::process::Command::new("nice")
            .arg("-n")
            .arg("5")
            .arg(tools.join("venv").join("bin").join("python"))
            .arg(tools.join("central_live.py"))
            .arg(&url)
            .arg(&session.dir)
            .kill_on_drop(true)
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null())
            .spawn()
            .ok();
    }
    vtt_response(live_vtt(&session.dir, t))
}

fn live_full(t: f64) -> String {
    format!(
        "WEBVTT\n\n1\n{} --> {}\nO servidor já está a fazer legendas ao vivo para {LIVE_MAX_SESSIONS} vídeos. Começa assim que um deles terminar.\n\n",
        vtt_time(t),
        vtt_time(t + 4.5)
    )
}

fn vtt_response(body: String) -> Response {
    (
        [
            (axum::http::header::CONTENT_TYPE, "text/vtt; charset=utf-8"),
            (axum::http::header::ACCESS_CONTROL_ALLOW_ORIGIN, "*"),
            (axum::http::header::CACHE_CONTROL, "no-store"),
        ],
        body,
    )
        .into_response()
}

/// Ends live sessions nobody asked for in the last minute, and deletes what they made.
pub fn start_live_reaper() {
    let _ = std::fs::remove_dir_all(std::env::temp_dir().join("central-live"));
    tokio::spawn(async move {
        loop {
            tokio::time::sleep(std::time::Duration::from_secs(15)).await;
            let mut sessions = live().lock().await;
            let idle: Vec<String> = sessions
                .iter()
                .filter(|(_, s)| s.last.elapsed().as_secs() > LIVE_IDLE_SECS)
                .map(|(h, _)| h.clone())
                .collect();
            for h in idle {
                end_session(&mut sessions, &h);
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn live_url_names_the_episode() {
        assert_eq!(live_file_index("pt-3.vtt"), Some(3));
        assert_eq!(live_file_index("pt.vtt"), None);
        assert_eq!(live_file_index("pt-x.vtt"), None);
    }

    #[test]
    fn everybody_watching_the_same_film_keeps_their_place() {
        let start = std::time::Instant::now();
        let at = |s: u64| start + std::time::Duration::from_secs(s);
        let mut v = Vec::new();
        let places = |v: &Vec<Viewer>| v.iter().map(|x| x.t).collect::<Vec<_>>();
        note_viewer(&mut v, 100.0, at(0));
        note_viewer(&mut v, 2000.0, at(1));
        note_viewer(&mut v, 105.0, at(5));
        note_viewer(&mut v, 2005.0, at(6));
        assert_eq!(places(&v), [105.0, 2005.0]);
        // The first pauses, the second jumps: the place left behind is forgotten.
        note_viewer(&mut v, 105.0, at(12));
        note_viewer(&mut v, 3000.0, at(12));
        assert_eq!(places(&v), [105.0, 2005.0, 3000.0]);
        note_viewer(&mut v, 105.0, at(22));
        note_viewer(&mut v, 3010.0, at(22));
        assert_eq!(places(&v), [105.0, 3010.0]);
    }

    #[test]
    fn live_subtitles_always_have_a_line() {
        let dir = std::env::temp_dir().join(format!("central-live-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let state = |v: Value| std::fs::write(dir.join("status.json"), v.to_string()).unwrap();
        assert!(live_vtt(&dir, 12.0).contains("A gerar legenda ao vivo"));
        state(json!({ "stage": "waiting", "block": 10, "done": [0] }));
        assert!(live_vtt(&dir, 12.0).contains("A esperar pelo download"));
        state(json!({ "stage": "running", "block": 10, "done": [0, 10] }));
        let quiet = live_vtt(&dir, 12.0);
        assert!(quiet.contains("-->") && !quiet.contains("legenda"));
        // Sessions of the previous version: blocks of 30 s.
        state(json!({ "stage": "running", "done": [0] }));
        assert!(!live_vtt(&dir, 12.0).contains("legenda"));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    fn episode(name: &str, kept: f64, has_pt: bool) -> Target {
        Target { idx: 0, path: name.into(), dir: String::new(), episode: Some(name.into()), has_pt, kept }
    }

    fn made(targets: &[Target]) -> Vec<String> {
        to_make(targets).into_iter().filter_map(|t| t.episode).collect()
    }

    #[test]
    fn a_pack_makes_every_complete_episode_still_without_subtitles() {
        let pack = [episode("e1", 0.0, false), episode("e2", 1.0, true), episode("e3", 1.0, false), episode("e4", 0.8, false), episode("e5", 1.0, false)];
        assert_eq!(made(&pack), ["e3", "e5"]);
    }

    #[test]
    fn a_pack_with_everything_made_can_be_made_again() {
        let pack = [episode("e1", 1.0, true), episode("e2", 0.3, false)];
        assert_eq!(made(&pack), ["e1"]);
    }

    #[test]
    fn the_state_of_a_pack_is_the_one_that_matters_now() {
        let state = |state: &str, complete: bool| json!({ "state": state, "complete": complete });
        let shown = |states: &[Value]| overall(states).map(|s| s["state"].as_str().unwrap().to_string());
        assert_eq!(shown(&[state("done", true), state("running", true)]).as_deref(), Some("running"));
        assert_eq!(shown(&[state("done", true), state("none", true)]).as_deref(), Some("none"));
        assert_eq!(shown(&[state("done", true), state("none", false)]).as_deref(), Some("done"));
        assert_eq!(shown(&[state("none", false)]), None);
    }

    #[test]
    fn nothing_is_made_before_the_download_ends() {
        let pack = [episode("e1", 0.0, false), episode("e4", 0.8, false)];
        assert!(made(&pack).is_empty());
    }
}
