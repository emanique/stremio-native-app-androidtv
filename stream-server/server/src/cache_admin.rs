//! Server Config for the apps: a dashboard summary and the management of the
//! torrents kept in the cache (list, pin so the cleaner never removes them,
//! stop/resume the download, delete).

use crate::local_addon::torrent::parse_torrent;
use crate::state::AppState;
use axum::{
    Json, Router,
    extract::{Path, Query, State},
    http::StatusCode,
    response::{IntoResponse, Response},
    routing::get,
};
use serde_json::{Value, json};
use std::collections::{HashMap, HashSet};
use enginefs::backend::TorrentHandle;
use std::path::{Path as FsPath, PathBuf};
use std::sync::OnceLock;
use std::time::Instant;

const PINS_FILE: &str = "cache-pins.json";
static STARTED: OnceLock<Instant> = OnceLock::new();

pub fn get_router() -> Router<AppState> {
    STARTED.get_or_init(Instant::now);
    Router::new()
        .route("/list", get(handle_list))
        .route("/{hash}/pin", get(handle_pin))
        .route("/{hash}/stop", get(handle_stop))
        .route("/{hash}/resume", get(handle_resume))
        .route("/{hash}/delete", get(handle_delete))
        .route("/{hash}/files", get(handle_files))
        .route("/{hash}/file/{idx}", get(handle_file_download))
        .route("/{hash}/subtitle", get(handle_subtitle_download))
        .route("/{hash}/subtitle/delete", get(handle_subtitle_delete))
        .route(
            "/{hash}/subtitle/upload",
            axum::routing::post(handle_subtitle_upload).layer(axum::extract::DefaultBodyLimit::max(20 * 1024 * 1024)),
        )
        .route(
            "/upload",
            axum::routing::post(handle_upload).layer(axum::extract::DefaultBodyLimit::disable()),
        )
}

pub fn dashboard_router() -> Router<AppState> {
    Router::new()
        .route("/dashboard.json", get(handle_dashboard))
        .route("/system.json", get(handle_system))
}

fn valid_hash(h: &str) -> bool {
    h.len() == 40 && h.chars().all(|c| c.is_ascii_hexdigit())
}

pub fn load_pins(config_dir: &FsPath) -> HashSet<String> {
    std::fs::read(config_dir.join(PINS_FILE))
        .ok()
        .and_then(|b| serde_json::from_slice::<Vec<String>>(&b).ok())
        .unwrap_or_default()
        .into_iter()
        .map(|h| h.to_lowercase())
        .collect()
}

fn save_pins(config_dir: &FsPath, pins: &HashSet<String>) {
    let mut list: Vec<&String> = pins.iter().collect();
    list.sort();
    if let Ok(bytes) = serde_json::to_vec_pretty(&list) {
        let _ = std::fs::write(config_dir.join(PINS_FILE), bytes);
    }
}

/// One torrent of the cache, read from its .torrent in `.metadata`.
struct CacheEntry {
    hash: String,
    name: String,
    size: u64,
    /// Top-level files or folders of this torrent in the torrent cache.
    paths: Vec<PathBuf>,
}

fn torrent_dir(cache_root: &FsPath) -> PathBuf {
    cache_root.join("torrent-cache")
}

/// Hybrid torrents used to be saved under their v2 hash, so that they could not be deleted.
fn rename_to_hash(path: &FsPath, hash: &str) {
    let hash = hash.to_lowercase();
    let stem = path.file_stem().and_then(|s| s.to_str()).unwrap_or("");
    if valid_hash(stem) && !stem.eq_ignore_ascii_case(&hash) {
        let _ = std::fs::rename(path, path.with_file_name(format!("{hash}.torrent")));
    }
}

fn scan(cache_root: &FsPath) -> Vec<CacheEntry> {
    scan_dir(&torrent_dir(cache_root))
}

fn scan_dir(dir: &FsPath) -> Vec<CacheEntry> {
    let dir = dir.to_path_buf();
    let Ok(entries) = std::fs::read_dir(dir.join(".metadata")) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    for e in entries.flatten() {
        let path = e.path();
        if path.extension().and_then(|x| x.to_str()) != Some("torrent") {
            continue;
        }
        let Ok(bytes) = std::fs::read(&path) else { continue };
        let Ok(t) = parse_torrent(&bytes) else { continue };
        rename_to_hash(&path, &t.info_hash);
        let size: u64 = t.files.iter().map(|f| f._length).sum();
        let mut tops: Vec<PathBuf> = Vec::new();
        if let Some(name) = t._name.as_deref().filter(|n| !n.is_empty()) {
            tops.push(dir.join(name));
        }
        for f in &t.files {
            if let Some(first) = FsPath::new(&f.path).components().next() {
                let p = dir.join(first.as_os_str());
                if !tops.contains(&p) {
                    tops.push(p);
                }
            }
        }
        tops.retain(|p| p.exists() && !p.ends_with(".metadata"));
        let own = enginefs::torrent_root::of(&dir, &t.info_hash);
        if own != dir {
            tops = vec![own];
        }
        let name = t
            ._name
            .clone()
            .or_else(|| t.files.first().map(|f| f.path.clone()))
            .unwrap_or_else(|| t.info_hash.clone());
        out.push(CacheEntry { hash: t.info_hash.to_lowercase(), name, size, paths: tops });
    }
    out
}

/// Space that a sparse file really takes. Torrent files have their full length from the start.
#[cfg(windows)]
fn allocated_size(path: &FsPath) -> Option<u64> {
    use std::os::windows::ffi::OsStrExt;
    use windows::Win32::Storage::FileSystem::GetCompressedFileSizeW;
    let wide: Vec<u16> = path.as_os_str().encode_wide().chain(Some(0)).collect();
    let mut high = 0u32;
    // SAFETY: `wide` ends with a zero and lives through the call, as does `high`.
    let low = unsafe { GetCompressedFileSizeW(windows::core::PCWSTR(wide.as_ptr()), Some(&mut high)) };
    // The low part of a real size can also be u32::MAX, which this takes as a failure.
    (low != u32::MAX).then_some((u64::from(high) << 32) | u64::from(low))
}

/// Bytes on disk and newest modification time under `paths`.
pub(crate) fn disk_usage(paths: &[PathBuf]) -> (u64, Option<std::time::SystemTime>) {
    let mut bytes = 0u64;
    let mut newest = None;
    for p in paths {
        for entry in walkdir::WalkDir::new(p).into_iter().flatten() {
            if entry.file_type().is_file() {
                if let Ok(m) = entry.metadata() {
                    // Allocated blocks, not the sparse length: what really sits on disk.
                    #[cfg(unix)]
                    let used = {
                        use std::os::unix::fs::MetadataExt;
                        (m.blocks() * 512).min(m.len())
                    };
                    #[cfg(windows)]
                    let used = allocated_size(entry.path()).unwrap_or(m.len()).min(m.len());
                    #[cfg(not(any(unix, windows)))]
                    let used = m.len();
                    bytes += used;
                    if let Ok(t) = m.modified() {
                        if newest.is_none_or(|n| t > n) {
                            newest = Some(t);
                        }
                    }
                }
            }
        }
    }
    (bytes, newest)
}

/// Paths of the pinned torrents under a download dir, which the cache cleaner must keep.
pub fn pinned_paths(download_dir: &FsPath, config_dir: &FsPath) -> Vec<PathBuf> {
    let pins = load_pins(config_dir);
    if pins.is_empty() {
        return Vec::new();
    }
    scan_dir(download_dir).into_iter().filter(|e| pins.contains(&e.hash)).flat_map(|e| e.paths).collect()
}

fn count_files(dir: &FsPath) -> usize {
    walkdir::WalkDir::new(dir)
        .into_iter()
        .flatten()
        .filter(|e| e.file_type().is_file() && e.path().extension().and_then(|x| x.to_str()) != Some("json") && e.path().extension().and_then(|x| x.to_str()) != Some("url"))
        .count()
}

/// Torrents with an open stream now, on either engine.
async fn playing_hashes(state: &AppState) -> HashSet<String> {
    let mut out = HashSet::new();
    for engine in [state.engine.clone(), state.download_engine.clone()] {
        let snap = engine.stream_activity_snapshot().await;
        out.extend(snap.active_streams.into_iter().filter(|(_, n)| *n > 0).map(|(h, _)| h.to_lowercase()));
    }
    out
}

async fn cache_root(state: &AppState) -> PathBuf {
    PathBuf::from(state.settings.read().await.cache_root.clone())
}

/// One episode of a series in the cache.
struct Episode {
    season: i32,
    episode: i32,
    path: String,
    size: u64,
    on_disk: u64,
}

/// How a torrent with episodes is listed: what is in the cache, not the whole season.
#[derive(Debug, PartialEq)]
struct SeriesView {
    /// "S07E04", or "S07E01, E04".
    label: String,
    /// Set when the torrent has other episodes too.
    name: Option<String>,
    size: u64,
    on_disk: u64,
    first: (i32, i32),
}

/// Pieces cross from one file to the next, so a neighbour of the episode seen always has a few MB.
const EPISODE_USED: f64 = 0.02;

fn series_view(torrent_name: &str, mut episodes: Vec<Episode>) -> Option<SeriesView> {
    let total = episodes.len();
    let most = episodes.iter().map(|e| e.on_disk).max()?;
    episodes.retain(|e| e.on_disk as f64 >= e.size as f64 * EPISODE_USED || e.on_disk == most);
    if most == 0 {
        episodes.truncate(1);
    }
    episodes.sort_by_key(|e| (e.season, e.episode));
    let first = episodes.first().map(|e| (e.season, e.episode))?;
    let label = if episodes.len() > 4 {
        format!("S{:02}, {} episodes", first.0, episodes.len())
    } else {
        let mut season = None;
        let parts: Vec<String> = episodes
            .iter()
            .map(|e| {
                let part = if season == Some(e.season) {
                    format!("E{:02}", e.episode)
                } else {
                    format!("S{:02}E{:02}", e.season, e.episode)
                };
                season = Some(e.season);
                part
            })
            .collect();
        parts.join(", ")
    };
    let name = (total > 1).then(|| {
        let shown = match episodes.as_slice() {
            [only] => only.path.rsplit(['/', '\\']).next().unwrap_or(&only.path),
            _ => torrent_name,
        };
        format!("{shown} · {} of {total} episodes of the pack", episodes.len())
    });
    Some(SeriesView {
        label,
        name,
        size: episodes.iter().map(|e| e.size).sum(),
        on_disk: episodes.iter().map(|e| e.on_disk).sum(),
        first,
    })
}

fn iso(t: Option<std::time::SystemTime>) -> Value {
    match t {
        Some(t) => json!(chrono::DateTime::<chrono::Utc>::from(t).to_rfc3339()),
        None => Value::Null,
    }
}

async fn local_json(path: &str) -> Value {
    let url = format!("http://127.0.0.1:11470{path}");
    match reqwest::Client::builder().timeout(std::time::Duration::from_secs(5)).build() {
        Ok(c) => match c.get(&url).send().await {
            Ok(r) => r.json::<Value>().await.unwrap_or(Value::Null),
            Err(_) => Value::Null,
        },
        Err(_) => Value::Null,
    }
}

pub(crate) async fn list_value(state: &AppState) -> Value {
    let root = cache_root(state).await;
    let limit = state.settings.read().await.cache_size as u64;
    let pins = load_pins(&state.config_dir);
    let titles = crate::myplaylist::titles(state).await;
    let stats = local_json("/stats.json").await;
    let playing = playing_hashes(state).await;
    let background = state.stream_engine().background_downloads().await;
    let root2 = root.clone();
    let rows = tokio::task::spawn_blocking(move || {
        let episodes = crate::myplaylist::episodes(&root2);
        scan(&root2)
            .into_iter()
            .map(|e| {
                let series = episodes.get(&e.hash).and_then(|numbers| {
                    let list = torrent_files(&root2, &e.hash)
                        .into_iter()
                        .filter_map(|(idx, path, size, place)| {
                            let (season, episode) = *numbers.get(&idx)?;
                            Some(Episode { season, episode, path, size, on_disk: disk_usage(&[place]).0 })
                        })
                        .collect();
                    series_view(&e.name, list)
                });
                let (on_disk, newest) = disk_usage(&e.paths);
                let central = crate::central_subs::film_status(&root2, &e.hash, episodes.get(&e.hash).filter(|p| p.len() > 1));
                let subs = count_files(&root2.join("torrent-cache").join(".metadata").join("subtitles").join(&e.hash));
                (e, on_disk, newest, subs, series, central)
            })
            .collect::<Vec<_>>()
    })
    .await
    .unwrap_or_default();
    let mut used = 0u64;
    let mut pinned_bytes = 0u64;
    let mut items = Vec::new();
    for (e, on_disk, newest, subs, series, central) in rows {
        used += on_disk;
        let pinned = pins.contains(&e.hash);
        if pinned {
            pinned_bytes += on_disk;
        }
        let s = &stats[&e.hash];
        // A torrent the server still knows but nobody is downloading is stopped, and can be resumed.
        let active = s.is_object()
            && (playing.contains(&e.hash) || background.contains(&e.hash) || s["downloadSpeed"].as_f64().unwrap_or(0.0) > 0.0);
        let pack = series.as_ref().filter(|v| v.name.is_some());
        let (size, kept) = pack.map_or((e.size, on_disk), |v| (v.size, v.on_disk));
        let progress = if size > 0 { (kept as f64 / size as f64).min(1.0) } else { 0.0 };
        let finished = progress >= 0.999 || (pack.is_none() && s["isFinished"].as_bool() == Some(true));
        let state_name = if finished { "complete" } else if active { "downloading" } else { "stopped" };
        let (title, poster) = titles.get(&e.hash).cloned().unwrap_or((None, None));
        // Episodes of one series stay together, in order.
        let group = match (&series, &title) {
            (Some(_), Some(title)) => title.clone(),
            _ => e.hash.clone(),
        };
        let number = series.as_ref().map(|v| v.first);
        let name = pack.and_then(|v| v.name.clone()).unwrap_or(e.name);
        let title = match (&series, title) {
            (Some(v), Some(title)) => Some(format!("{title} · {}", v.label)),
            (_, title) => title,
        };
        items.push((group, number, json!({
            "infoHash": e.hash,
            "name": name,
            "title": title,
            "poster": poster,
            "size": size,
            "torrentSize": e.size,
            "onDisk": on_disk,
            "progress": progress,
            "state": state_name,
            "playing": playing.contains(&e.hash),
            "background": background.contains(&e.hash),
            "pinned": pinned,
            "lastActivity": iso(newest),
            "subtitles": subs,
            "central": central,
            "downloadSpeed": s["downloadSpeed"].as_f64().unwrap_or(0.0),
            "peers": s["peers"].as_u64().unwrap_or(0),
        })));
    }
    let activity = |v: &Value| v["lastActivity"].as_str().unwrap_or("").to_string();
    let mut newest: std::collections::HashMap<String, String> = std::collections::HashMap::new();
    for (group, _, item) in &items {
        let at = newest.entry(group.clone()).or_default();
        *at = activity(item).max(at.clone());
    }
    items.sort_by(|(ga, na, a), (gb, nb, b)| {
        newest[gb]
            .cmp(&newest[ga])
            .then_with(|| ga.cmp(gb))
            .then_with(|| na.cmp(nb))
            .then_with(|| activity(b).cmp(&activity(a)))
    });
    let items: Vec<Value> = items.into_iter().map(|(_, _, item)| item).collect();
    json!({ "limit": limit, "used": used, "pinnedBytes": pinned_bytes, "items": items })
}

async fn handle_list(State(state): State<AppState>) -> Json<Value> {
    Json(list_value(&state).await)
}

async fn handle_pin(
    State(state): State<AppState>,
    Path(hash): Path<String>,
    Query(q): Query<HashMap<String, String>>,
) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    let on = q.get("on").map(|v| v != "0" && v != "false").unwrap_or(true);
    let mut pins = load_pins(&state.config_dir);
    if on {
        pins.insert(hash.clone());
    } else {
        pins.remove(&hash);
    }
    save_pins(&state.config_dir, &pins);
    tracing::info!(hash, on, "cache pin changed");
    Json(json!({ "infoHash": hash, "pinned": on })).into_response()
}

async fn handle_stop(State(state): State<AppState>, Path(hash): Path<String>) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    let engine = state.stream_engine();
    if engine.background_downloads().await.contains(&hash)
        && let Some(torrent) = engine.get_engine(&hash).await
        && let Err(error) = torrent.handle.stop_background().await
    {
        tracing::warn!(hash, %error, "background download not stopped");
    }
    engine.remove_engine(&hash).await;
    Json(json!({ "infoHash": hash, "state": "stopped" })).into_response()
}

/// Films and episodes left half way: a file of a pack with only the edge of its neighbour is not.
fn unfinished_files(root: &FsPath, hash: &str) -> Vec<usize> {
    const VIDEO: [&str; 10] = ["mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "wmv", "mpg", "mpeg"];
    let files: Vec<(usize, f64)> = torrent_files(root, hash)
        .into_iter()
        .filter(|(_, path, size, _)| {
            *size > 0 && path.rsplit('.').next().is_some_and(|ext| VIDEO.contains(&ext.to_lowercase().as_str()))
        })
        .map(|(idx, _, size, place)| (idx, disk_usage(&[place]).0 as f64 / size as f64))
        .collect();
    let only = files.len() == 1;
    files
        .into_iter()
        .filter(|(_, kept)| *kept < 0.999 && (only || *kept >= EPISODE_USED))
        .map(|(idx, _)| idx)
        .collect()
}

async fn handle_resume(State(state): State<AppState>, Path(hash): Path<String>) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    let source = enginefs::backend::TorrentSource::Url(format!("magnet:?xt=urn:btih:{hash}"));
    let engine = match state.stream_engine().add_torrent(source, None).await {
        Ok(engine) => engine,
        Err(e) => return (StatusCode::INTERNAL_SERVER_ERROR, e.to_string()).into_response(),
    };
    let root = cache_root(&state).await;
    for idx in unfinished_files(&root, &hash) {
        if let Err(e) = engine.handle.download_in_background(idx).await {
            return (StatusCode::INTERNAL_SERVER_ERROR, e.to_string()).into_response();
        }
    }
    Json(json!({ "infoHash": hash, "state": "downloading" })).into_response()
}

async fn handle_delete(State(state): State<AppState>, Path(hash): Path<String>) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    // The live subtitles read the film too: they end first and do not count as someone watching.
    if crate::central_subs::end_live(&hash).await {
        tokio::time::sleep(std::time::Duration::from_millis(1500)).await;
    }
    if playing_hashes(&state).await.contains(&hash) {
        return (StatusCode::CONFLICT, "this film is being watched now").into_response();
    }
    state.engine.drop_torrent(&hash).await;
    state.download_engine.drop_torrent(&hash).await;
    let root = cache_root(&state).await;
    let Some(entry) = scan(&root).into_iter().find(|e| e.hash == hash) else {
        return (StatusCode::NOT_FOUND, "not in the cache").into_response();
    };
    let meta = torrent_dir(&root).join(".metadata");
    let mut removed = 0usize;
    for p in &entry.paths {
        let r = if p.is_dir() { tokio::fs::remove_dir_all(p).await } else { tokio::fs::remove_file(p).await };
        if r.is_ok() {
            removed += 1;
        }
    }
    let _ = tokio::fs::remove_file(meta.join(format!("{hash}.torrent"))).await;
    let _ = tokio::fs::remove_dir_all(meta.join("subtitles").join(&hash)).await;
    let mut pins = load_pins(&state.config_dir);
    if pins.remove(&hash) {
        save_pins(&state.config_dir, &pins);
    }
    tracing::info!(hash, name = entry.name, removed, "deleted from the cache");
    Json(json!({ "infoHash": hash, "deleted": true })).into_response()
}

/// The domain of the wildcard certificate in use ("*.abc.stremio.rocks" gives "abc.stremio.rocks"),
/// so that an app that found this server by its IP address can use the HTTPS one.
fn https_domain(config_dir: &FsPath) -> Option<String> {
    use base64::Engine;
    let pem = std::fs::read_to_string(config_dir.join("https-cert.pem")).ok()?;
    let body = pem.split("-----BEGIN CERTIFICATE-----").nth(1)?.split("-----END").next()?;
    let text: String = body.split_whitespace().collect();
    wildcard_domain(&base64::engine::general_purpose::STANDARD.decode(text).ok()?)
}

/// In the certificate each name follows a byte with its length.
fn wildcard_domain(der: &[u8]) -> Option<String> {
    (1..der.len().saturating_sub(1)).filter(|at| der[*at..].starts_with(b"*.")).find_map(|at| {
        let name = std::str::from_utf8(der.get(at + 2..at + der[at - 1] as usize)?).ok()?;
        (name.contains('.') && name.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '.'))).then(|| name.to_owned())
    })
}

async fn handle_dashboard(State(state): State<AppState>) -> Json<Value> {
    let (settings, device, memory, network, stats, hls) = tokio::join!(
        local_json("/settings"),
        local_json("/device-info"),
        local_json("/diagnostics/memory"),
        local_json("/network-info"),
        local_json("/stats.json"),
        local_json("/hlsv2/status"),
    );
    let cache = list_value(&state).await;
    let v = &settings["values"];
    let items = cache["items"].as_array().cloned().unwrap_or_default();
    let mut down = 0.0;
    let mut up = 0.0;
    let mut peers = 0u64;
    let mut torrents = Vec::new();
    if let Some(map) = stats.as_object() {
        for (h, s) in map {
            down += s["downloadSpeed"].as_f64().unwrap_or(0.0);
            up += s["uploadSpeed"].as_f64().unwrap_or(0.0);
            peers += s["peers"].as_u64().unwrap_or(0);
            let total: f64 = s["files"].as_array().map(|f| f.iter().map(|x| x["length"].as_f64().unwrap_or(0.0)).sum()).unwrap_or(0.0);
            let done: f64 = s["files"].as_array().map(|f| f.iter().map(|x| x["downloaded"].as_f64().unwrap_or(0.0)).sum()).unwrap_or(0.0);
            let listed = items.iter().find(|i| i["infoHash"].as_str() == Some(h.to_lowercase().as_str()));
            torrents.push(json!({
                "infoHash": h,
                "name": s["name"],
                "title": listed.map(|i| i["title"].clone()).unwrap_or(Value::Null),
                "progress": listed
                    .and_then(|i| i["progress"].as_f64())
                    .unwrap_or(if total > 0.0 { done / total } else { 0.0 }),
                "downloadSpeed": s["downloadSpeed"],
                "peers": s["peers"],
            }));
        }
    }
    let playing: Vec<String> = playing_hashes(&state).await.into_iter().collect();
    let hls_sessions = hls.as_object().map(|m| m.len()).unwrap_or(0);
    let subs_total: u64 = items.iter().map(|i| i["subtitles"].as_u64().unwrap_or(0)).sum();
    Json(json!({
        "server": {
            "version": env!("CARGO_PKG_VERSION"),
            // Both read by the apps when they look for servers on the network.
            "name": sysinfo::System::host_name(),
            "httpsDomain": https_domain(&state.config_dir),
            "uptimeSecs": STARTED.get().map(|s| s.elapsed().as_secs()).unwrap_or(0),
            "baseUrl": settings["baseUrl"],
            "maxConnections": v["btMaxConnections"],
            "proxyStreams": v["proxyStreamsEnabled"],
            "transcodeProfile": v["transcodeProfile"],
            "interfaces": network["availableInterfaces"],
            "rssBytes": memory["process"]["rss_bytes"],
        },
        "cache": {
            "used": cache["used"],
            "limit": cache["limit"],
            "pinnedBytes": cache["pinnedBytes"],
            "count": items.len(),
            "downloading": items.iter().filter(|i| i["state"] == "downloading").count(),
            "pinned": items.iter().filter(|i| i["pinned"] == true).count(),
            "subtitles": subs_total,
        },
        "network": { "downloadSpeed": down, "uploadSpeed": up, "peers": peers },
        "transcoding": {
            "encoders": device["availableHardwareAccelerations"],
            "hlsSessions": hls_sessions,
            "profile": v["transcodeProfile"],
        },
        "torrents": torrents,
        "playing": playing,
    }))
}

// ---------------------------------------------------------------------------
// Files, subtitles and uploads of a cached film (Cache Config), and system
// metrics for the Dashboard charts.
// ---------------------------------------------------------------------------

fn safe_rel(rel: &str) -> Option<PathBuf> {
    let p = PathBuf::from(rel);
    if rel.is_empty() || p.is_absolute() || p.components().any(|c| !matches!(c, std::path::Component::Normal(_))) {
        return None;
    }
    Some(p)
}

fn safe_file_name(name: &str) -> String {
    let base = FsPath::new(name).file_name().and_then(|n| n.to_str()).unwrap_or("file");
    base.chars().map(|c| if c.is_control() || "\\/:*?\"<>|".contains(c) { '_' } else { c }).collect()
}

fn subtitles_dir(root: &FsPath, hash: &str) -> PathBuf {
    torrent_dir(root).join(".metadata").join("subtitles").join(hash)
}

/// Video files of a torrent with their place on disk.
pub(crate) fn torrent_files(root: &FsPath, hash: &str) -> Vec<(usize, String, u64, PathBuf)> {
    let dir = torrent_dir(root);
    let Ok(bytes) = std::fs::read(dir.join(".metadata").join(format!("{hash}.torrent"))) else { return Vec::new() };
    let Ok(t) = parse_torrent(&bytes) else { return Vec::new() };
    let dir = enginefs::torrent_root::of(&dir, hash);
    t.files
        .iter()
        .enumerate()
        .map(|(i, f)| {
            let with_name = t._name.as_deref().map(|n| dir.join(n).join(&f.path));
            let path = match with_name {
                Some(p) if p.exists() => p,
                _ => dir.join(&f.path),
            };
            (i, f.path.clone(), f._length, path)
        })
        .collect()
}

/// Subtitles kept for a film: (relative path, display name, size).
pub fn film_subtitles(root: &FsPath, hash: &str) -> Vec<(String, String, u64)> {
    let base = subtitles_dir(root, hash);
    let pack = pack_episodes(root, hash);
    let only = pack.as_ref().and_then(|p| only_episode(root, hash, p));
    let mut out = Vec::new();
    for e in walkdir::WalkDir::new(&base).into_iter().flatten() {
        if !e.file_type().is_file() {
            continue;
        }
        let ext = e.path().extension().and_then(|x| x.to_str()).unwrap_or("");
        if ext == "url" || ext == "json" {
            continue;
        }
        let Ok(rel) = e.path().strip_prefix(&base) else { continue };
        let rel = rel.to_string_lossy().replace('\\', "/");
        let mut name = e.file_name().to_string_lossy().to_string();
        if ext == "sub" {
            if let Ok(url) = std::fs::read_to_string(e.path().with_extension("url")) {
                let last = url.trim().rsplit('/').next().unwrap_or("").split('?').next().unwrap_or("").to_string();
                let last = urlencoding::decode(&last).map(|s| s.to_string()).unwrap_or(last);
                let host = url.trim().split("://").nth(1).unwrap_or("").split('/').next().unwrap_or("").to_lowercase();
                let source = if host.contains("strem.io") || host.contains("opensubtitles") { "OpenSubtitles".to_string() }
                    else if host.starts_with("subsource") { "SubSource".to_string() }
                    else if host.starts_with("gtsubs") { "GTSubs".to_string() }
                    else { host.split('.').next().unwrap_or("add-on").to_string() };
                name = format!("{source} · {}", if last.is_empty() { name } else { last });
            }
        }
        let number = pack.as_ref().and_then(|p| p.get(&episode_folder(&rel).or(only)?));
        if let Some((season, episode)) = number {
            let generated = e.file_name().to_str().and_then(|n| n.strip_prefix("whisper-")).and_then(|n| n.strip_suffix(".srt"));
            name = match generated {
                Some(lang) => format!("S{season:02}E{episode:02} {}.srt", lang.to_uppercase()),
                None => format!("S{season:02}E{episode:02} · {name}"),
            };
        }
        let size = e.metadata().map(|m| m.len()).unwrap_or(0);
        out.push((number.copied(), rel, name, size));
    }
    out.sort();
    out.into_iter().map(|(_, rel, name, size)| (rel, name, size)).collect()
}

/// Subtitles uploaded for a film, or for the episode `idx` of a pack.
pub fn uploaded_subtitles(root: &FsPath, hash: &str, idx: usize) -> Vec<(String, String)> {
    let pack = pack_episodes(root, hash);
    let base = subtitles_dir(root, hash);
    let mut out = Vec::new();
    for folder in ["uploaded".to_string(), format!("uploaded/ep{idx}")] {
        for e in std::fs::read_dir(base.join(&folder)).into_iter().flatten().flatten() {
            let name = e.file_name().to_string_lossy().to_string();
            let other = pack.as_ref().and_then(|p| named_episode(&name, p)).is_some_and(|i| i != idx);
            if e.path().is_file() && !other {
                out.push((format!("{folder}/{name}"), name));
            }
        }
    }
    out.sort();
    out
}

pub(crate) type Episodes = std::collections::BTreeMap<usize, (i32, i32)>;

/// Episodes of a torrent that has more than one, by file index.
/// Everything kept for one of them goes in a folder "ep<file index>".
pub(crate) fn pack_episodes(root: &FsPath, hash: &str) -> Option<Episodes> {
    crate::myplaylist::episodes(root).remove(hash).filter(|episodes| episodes.len() > 1)
}

/// File index in a path such as "selected/ep3/x.sub".
fn episode_folder(rel: &str) -> Option<usize> {
    rel.split('/').nth(1)?.strip_prefix("ep")?.parse().ok()
}

/// Episode that the name of a subtitle speaks of ("Show.S07E04.pt.srt").
fn named_episode(name: &str, pack: &Episodes) -> Option<usize> {
    let stem = FsPath::new(name).file_stem()?.to_str()?;
    let meta = crate::local_addon::parser::parse_filename(FsPath::new(&format!("{stem}.mkv")))?;
    let episode = *meta.episode?.first()?;
    pack.iter().find(|(_, (s, e))| *e == episode && meta.season.is_none_or(|season| season == *s)).map(|(idx, _)| *idx)
}

/// The episode in the cache, when the pack has only one there.
fn only_episode(root: &FsPath, hash: &str, pack: &Episodes) -> Option<usize> {
    let mut kept = torrent_files(root, hash)
        .into_iter()
        .filter(|(idx, _, size, path)| {
            pack.contains_key(idx) && path.exists() && disk_usage(std::slice::from_ref(path)).0 as f64 >= *size as f64 * EPISODE_USED
        })
        .map(|(idx, ..)| idx);
    kept.next().filter(|_| kept.next().is_none())
}

async fn handle_files(State(state): State<AppState>, Path(hash): Path<String>) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    let root = cache_root(&state).await;
    let h = hash.clone();
    let (files, subs) = tokio::task::spawn_blocking(move || {
        let mut central = crate::central_subs::video_states(&root, &h);
        let files: Vec<Value> = torrent_files(&root, &h)
            .into_iter()
            .map(|(i, p, len, path)| {
                // The length is there from the start; a neighbour of the episode seen has a few MB.
                let present = path.exists() && disk_usage(&[path]).0 as f64 >= len as f64 * EPISODE_USED;
                json!({ "idx": i, "path": p, "size": len, "present": present, "central": central.remove(&i) })
            })
            .collect();
        let subs: Vec<Value> = film_subtitles(&root, &h)
            .into_iter()
            .map(|(rel, name, size)| json!({ "path": rel, "name": name, "size": size }))
            .collect();
        (files, subs)
    })
    .await
    .unwrap_or_default();
    Json(json!({ "infoHash": hash, "files": files, "subtitles": subs })).into_response()
}

async fn send_file(path: PathBuf, name: &str, content_type: &str) -> Response {
    let Ok(file) = tokio::fs::File::open(&path).await else {
        return (StatusCode::NOT_FOUND, "file not on the server").into_response();
    };
    let len = file.metadata().await.map(|m| m.len()).unwrap_or(0);
    let name = safe_file_name(name);
    let ascii: String = name.chars().map(|c| if c.is_ascii() && c != '"' { c } else { '_' }).collect();
    let disposition = format!("attachment; filename=\"{ascii}\"; filename*=UTF-8''{}", urlencoding::encode(&name));
    Response::builder()
        .header(axum::http::header::CONTENT_TYPE, content_type)
        .header(axum::http::header::CONTENT_LENGTH, len)
        .header(axum::http::header::CONTENT_DISPOSITION, disposition)
        .body(axum::body::Body::from_stream(tokio_util::io::ReaderStream::new(file)))
        .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
}

async fn handle_file_download(State(state): State<AppState>, Path((hash, idx)): Path<(String, usize)>) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    let root = cache_root(&state).await;
    match torrent_files(&root, &hash).into_iter().find(|(i, ..)| *i == idx) {
        Some((_, p, _, path)) => send_file(path, &p, "application/octet-stream").await,
        None => (StatusCode::NOT_FOUND, "no such file").into_response(),
    }
}

async fn handle_subtitle_download(
    State(state): State<AppState>,
    Path(hash): Path<String>,
    Query(q): Query<HashMap<String, String>>,
) -> Response {
    let hash = hash.to_lowercase();
    let Some(rel) = q.get("path").and_then(|p| safe_rel(p)) else {
        return (StatusCode::BAD_REQUEST, "bad path").into_response();
    };
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    let root = cache_root(&state).await;
    let path = subtitles_dir(&root, &hash).join(&rel);
    let mut name = rel.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default();
    if name.ends_with(".sub") {
        name = film_subtitles(&root, &hash).into_iter().find(|(r, ..)| FsPath::new(r) == rel).map(|(_, n, _)| n.rsplit(" · ").next().unwrap_or(&n).to_string()).unwrap_or(name);
        if !name.contains('.') {
            name.push_str(".srt");
        }
    }
    let inline = q.get("inline").is_some();
    if inline {
        // Served to players (MyPlaylist stream subtitles).
        return match tokio::fs::read(&path).await {
            Ok(b) => ([(axum::http::header::CONTENT_TYPE, "text/plain; charset=utf-8"), (axum::http::header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")], b).into_response(),
            Err(_) => (StatusCode::NOT_FOUND, "no such subtitle").into_response(),
        };
    }
    send_file(path, &name, "application/octet-stream").await
}

async fn handle_subtitle_delete(
    State(state): State<AppState>,
    Path(hash): Path<String>,
    Query(q): Query<HashMap<String, String>>,
) -> Response {
    let hash = hash.to_lowercase();
    let Some(rel) = q.get("path").and_then(|p| safe_rel(p)) else {
        return (StatusCode::BAD_REQUEST, "bad path").into_response();
    };
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    let root = cache_root(&state).await;
    let path = subtitles_dir(&root, &hash).join(&rel);
    match tokio::fs::remove_file(&path).await {
        Ok(()) => {
            let _ = tokio::fs::remove_file(path.with_extension("url")).await;
            tracing::info!(hash, path = %rel.display(), "subtitle deleted from the cache");
            Json(json!({ "deleted": true })).into_response()
        }
        Err(_) => (StatusCode::NOT_FOUND, "no such subtitle").into_response(),
    }
}

async fn handle_subtitle_upload(
    State(state): State<AppState>,
    Path(hash): Path<String>,
    Query(q): Query<HashMap<String, String>>,
    body: axum::body::Bytes,
) -> Response {
    let hash = hash.to_lowercase();
    if !valid_hash(&hash) {
        return (StatusCode::BAD_REQUEST, "bad hash").into_response();
    }
    let name = safe_file_name(q.get("name").map(String::as_str).unwrap_or("subtitle.srt"));
    let ext = FsPath::new(&name).extension().and_then(|x| x.to_str()).unwrap_or("").to_lowercase();
    if !["srt", "vtt", "ass", "ssa", "sub"].contains(&ext.as_str()) {
        return (StatusCode::BAD_REQUEST, "only .srt, .vtt, .ass, .ssa or .sub").into_response();
    }
    let root = cache_root(&state).await;
    if !torrent_dir(&root).join(".metadata").join(format!("{hash}.torrent")).exists() {
        return (StatusCode::NOT_FOUND, "film not in the cache").into_response();
    }
    let mut dir = subtitles_dir(&root, &hash).join("uploaded");
    if let Some(pack) = pack_episodes(&root, &hash)
        && let Some(idx) = named_episode(&name, &pack).or_else(|| only_episode(&root, &hash, &pack))
    {
        dir.push(format!("ep{idx}"));
    }
    if tokio::fs::create_dir_all(&dir).await.is_err() || tokio::fs::write(dir.join(&name), &body).await.is_err() {
        return (StatusCode::INTERNAL_SERVER_ERROR, "could not save the subtitle").into_response();
    }
    tracing::info!(hash, name, "subtitle uploaded");
    Json(json!({ "saved": name })).into_response()
}

fn bencode_bytes(out: &mut Vec<u8>, b: &[u8]) {
    out.extend_from_slice(format!("{}:", b.len()).as_bytes());
    out.extend_from_slice(b);
}

/// Upload a film: it is stored in the torrent cache with a private .torrent made
/// from it, so it is listed in Cache Config and MyPlaylist like any other film.
async fn handle_upload(
    State(state): State<AppState>,
    Query(q): Query<HashMap<String, String>>,
    headers: axum::http::HeaderMap,
    body: axum::body::Body,
) -> Response {
    use futures_util::StreamExt;
    use sha1::Digest;
    use tokio::io::AsyncWriteExt;
    let name = safe_file_name(q.get("name").map(String::as_str).unwrap_or(""));
    let ext = FsPath::new(&name).extension().and_then(|x| x.to_str()).unwrap_or("").to_lowercase();
    if !["mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "wmv", "mpg", "mpeg"].contains(&ext.as_str()) {
        return (StatusCode::BAD_REQUEST, "only video files (mkv, mp4, avi, mov, webm, ts...)").into_response();
    }
    let Some(total) = headers.get(axum::http::header::CONTENT_LENGTH).and_then(|v| v.to_str().ok()).and_then(|v| v.parse::<u64>().ok()) else {
        return (StatusCode::LENGTH_REQUIRED, "size unknown").into_response();
    };
    let root = cache_root(&state).await;
    let dir = torrent_dir(&root);
    let target = dir.join(&name);
    if target.exists() {
        return (StatusCode::CONFLICT, "a file with this name is already in the cache").into_response();
    }
    let part = dir.join(format!(".upload-{name}.part"));
    let Ok(mut file) = tokio::fs::File::create(&part).await else {
        return (StatusCode::INTERNAL_SERVER_ERROR, "cannot write in the cache").into_response();
    };
    // Piece size: about 2000 pieces, between 256 KiB and 16 MiB.
    let mut piece_len: u64 = 256 * 1024;
    while total / piece_len > 2000 && piece_len < 16 * 1024 * 1024 {
        piece_len *= 2;
    }
    let mut pieces: Vec<u8> = Vec::new();
    let mut hasher = sha1::Sha1::new();
    let mut in_piece: u64 = 0;
    let mut written: u64 = 0;
    let mut stream = body.into_data_stream();
    while let Some(chunk) = stream.next().await {
        let Ok(chunk) = chunk else {
            let _ = tokio::fs::remove_file(&part).await;
            return (StatusCode::BAD_REQUEST, "upload interrupted").into_response();
        };
        if file.write_all(&chunk).await.is_err() {
            let _ = tokio::fs::remove_file(&part).await;
            return (StatusCode::INTERNAL_SERVER_ERROR, "disk full or not writable").into_response();
        }
        let mut data: &[u8] = &chunk;
        while !data.is_empty() {
            let take = ((piece_len - in_piece) as usize).min(data.len());
            hasher.update(&data[..take]);
            in_piece += take as u64;
            data = &data[take..];
            if in_piece == piece_len {
                let h = std::mem::replace(&mut hasher, sha1::Sha1::new()).finalize();
                pieces.extend_from_slice(&h[..]);
                in_piece = 0;
            }
        }
        written += chunk.len() as u64;
    }
    if in_piece > 0 {
        pieces.extend_from_slice(&hasher.finalize()[..]);
    }
    let _ = file.flush().await;
    drop(file);
    if written != total || written == 0 {
        let _ = tokio::fs::remove_file(&part).await;
        return (StatusCode::BAD_REQUEST, "upload incomplete").into_response();
    }
    // info: d6:lengthi..e4:name..12:piece lengthi..e6:pieces..7:privatei1ee
    let mut info = Vec::new();
    info.push(b'd');
    bencode_bytes(&mut info, b"length");
    info.extend_from_slice(format!("i{written}e").as_bytes());
    bencode_bytes(&mut info, b"name");
    bencode_bytes(&mut info, name.as_bytes());
    bencode_bytes(&mut info, b"piece length");
    info.extend_from_slice(format!("i{piece_len}e").as_bytes());
    bencode_bytes(&mut info, b"pieces");
    bencode_bytes(&mut info, &pieces);
    bencode_bytes(&mut info, b"private");
    info.extend_from_slice(b"i1e");
    info.push(b'e');
    let hash = hex::encode(&sha1::Sha1::digest(&info)[..]);
    let mut torrent = Vec::new();
    torrent.push(b'd');
    bencode_bytes(&mut torrent, b"created by");
    bencode_bytes(&mut torrent, b"Stremio Nativo server upload");
    bencode_bytes(&mut torrent, b"info");
    torrent.extend_from_slice(&info);
    torrent.push(b'e');
    let own = dir.join(&hash);
    let target = own.join(&name);
    if target.exists() {
        let _ = tokio::fs::remove_file(&part).await;
        return (StatusCode::CONFLICT, "this film is already in the cache").into_response();
    }
    if tokio::fs::create_dir_all(&own).await.is_err() || tokio::fs::rename(&part, &target).await.is_err() {
        let _ = tokio::fs::remove_file(&part).await;
        return (StatusCode::INTERNAL_SERVER_ERROR, "could not store the film").into_response();
    }
    let meta = dir.join(".metadata");
    let _ = tokio::fs::create_dir_all(&meta).await;
    if tokio::fs::write(meta.join(format!("{hash}.torrent")), &torrent).await.is_err() {
        return (StatusCode::INTERNAL_SERVER_ERROR, "could not save the torrent").into_response();
    }
    tracing::info!(hash, name, size = written, "film uploaded to the cache");
    Json(json!({ "infoHash": hash, "name": name, "size": written })).into_response()
}

struct SysProbe {
    sys: sysinfo::System,
    disks: sysinfo::Disks,
    comps: sysinfo::Components,
    last: Instant,
}

static SYS: OnceLock<std::sync::Mutex<SysProbe>> = OnceLock::new();

fn read_u64(path: &str) -> Option<u64> {
    std::fs::read_to_string(path).ok()?.trim().parse().ok()
}

/// GPU load on Windows, read like the Task Manager does: the busiest engine of the
/// "GPU Engine" performance counters.
#[cfg(windows)]
mod win_gpu {
    use std::collections::HashMap;
    use std::ffi::c_void;
    use std::sync::{Mutex, OnceLock};

    #[repr(C)]
    struct CounterItem {
        name: *const u16,
        status: u32,
        value: f64,
    }

    #[link(name = "pdh")]
    unsafe extern "system" {
        fn PdhOpenQueryW(source: *const u16, user: usize, query: *mut *mut c_void) -> u32;
        fn PdhAddEnglishCounterW(query: *mut c_void, path: *const u16, user: usize, counter: *mut *mut c_void) -> u32;
        fn PdhCollectQueryData(query: *mut c_void) -> u32;
        fn PdhGetFormattedCounterArrayW(counter: *mut c_void, format: u32, size: *mut u32, count: *mut u32, items: *mut CounterItem) -> u32;
    }

    #[repr(C)]
    struct DisplayDevice {
        cb: u32,
        name: [u16; 32],
        description: [u16; 128],
        flags: u32,
        id: [u16; 128],
        key: [u16; 128],
    }

    #[link(name = "user32")]
    unsafe extern "system" {
        fn EnumDisplayDevicesW(device: *const u16, index: u32, out: *mut DisplayDevice, flags: u32) -> i32;
    }

    const PDH_FMT_DOUBLE: u32 = 0x200;
    const PDH_MORE_DATA: u32 = 0x8000_07D2;
    const PRIMARY_DEVICE: u32 = 4;

    struct Query {
        query: *mut c_void,
        counter: *mut c_void,
    }
    // Only used behind the mutex below.
    unsafe impl Send for Query {}

    static QUERY: OnceLock<Option<Mutex<Query>>> = OnceLock::new();
    static NAME: OnceLock<Option<String>> = OnceLock::new();

    fn open() -> Option<Mutex<Query>> {
        let path: Vec<u16> = "\\GPU Engine(*)\\Utilization Percentage\0".encode_utf16().collect();
        let mut q = Query { query: std::ptr::null_mut(), counter: std::ptr::null_mut() };
        // SAFETY: valid out pointers and a zero-terminated path.
        unsafe {
            if PdhOpenQueryW(std::ptr::null(), 0, &mut q.query) != 0
                || PdhAddEnglishCounterW(q.query, path.as_ptr(), 0, &mut q.counter) != 0
            {
                return None;
            }
            // The counter is a rate: it needs a first sample to compare with.
            PdhCollectQueryData(q.query);
        }
        Some(Mutex::new(q))
    }

    /// "pid_1_luid_0x0_0x1_phys_0_eng_0_engtype_3D" without the process: one physical engine.
    pub(super) fn engine_key(instance: &str) -> &str {
        instance.find("luid_").map_or(instance, |i| &instance[i..])
    }

    pub(super) fn load() -> Option<f64> {
        let q = QUERY.get_or_init(open).as_ref()?;
        let q = q.lock().unwrap_or_else(|e| e.into_inner());
        // SAFETY: the buffer is as large as PDH asked for, aligned, and outlives the names in it.
        unsafe {
            if PdhCollectQueryData(q.query) != 0 {
                return None;
            }
            let (mut size, mut count) = (0u32, 0u32);
            if PdhGetFormattedCounterArrayW(q.counter, PDH_FMT_DOUBLE, &mut size, &mut count, std::ptr::null_mut()) != PDH_MORE_DATA {
                return None;
            }
            let mut buf = vec![0u64; (size as usize).div_ceil(8)];
            let items = buf.as_mut_ptr().cast::<CounterItem>();
            if PdhGetFormattedCounterArrayW(q.counter, PDH_FMT_DOUBLE, &mut size, &mut count, items) != 0 {
                return None;
            }
            let mut engines: HashMap<String, f64> = HashMap::new();
            for item in std::slice::from_raw_parts(items, count as usize) {
                // 0 and 1: valid and new data.
                if item.status > 1 || item.name.is_null() || !item.value.is_finite() {
                    continue;
                }
                let len = (0..).take_while(|&i| *item.name.add(i) != 0).count();
                let name = String::from_utf16_lossy(std::slice::from_raw_parts(item.name, len));
                *engines.entry(engine_key(&name).to_string()).or_default() += item.value;
            }
            engines.into_values().reduce(f64::max).map(|v| v.clamp(0.0, 100.0))
        }
    }

    pub(super) fn name() -> Option<String> {
        NAME.get_or_init(|| {
            for index in 0..16 {
                // SAFETY: plain data, for which zero is valid; cb tells the size.
                let mut d: DisplayDevice = unsafe { std::mem::zeroed() };
                d.cb = std::mem::size_of::<DisplayDevice>() as u32;
                if unsafe { EnumDisplayDevicesW(std::ptr::null(), index, &mut d, 0) } == 0 {
                    break;
                }
                if d.flags & PRIMARY_DEVICE != 0 {
                    let end = d.description.iter().position(|c| *c == 0).unwrap_or(d.description.len());
                    return Some(String::from_utf16_lossy(&d.description[..end]).replace("(R)", "").replace("(TM)", ""));
                }
            }
            None
        })
        .clone()
    }

    #[cfg(test)]
    mod tests {
        #[test]
        fn engines_are_joined_across_processes() {
            let a = super::engine_key("pid_2020_luid_0x0_0x10749_phys_0_eng_0_engtype_3D");
            let b = super::engine_key("pid_5416_luid_0x0_0x10749_phys_0_eng_0_engtype_3D");
            assert_eq!(a, b);
            assert_ne!(a, super::engine_key("pid_5416_luid_0x0_0x10749_phys_0_eng_1_engtype_Copy"));
        }

        #[test]
        fn reads_this_machine() {
            println!("{:?} {:?}", super::name(), super::load());
            std::thread::sleep(std::time::Duration::from_secs(1));
            println!("{:?}", super::load());
        }
    }
}

fn gpu_metrics() -> Value {
    #[cfg(windows)]
    {
        let (name, load) = (win_gpu::name(), win_gpu::load());
        if name.is_some() || load.is_some() {
            return json!({ "load": load, "name": name, "kind": "windows" });
        }
    }
    // Intel GPUs (i915): current frequency against the highest normal one.
    for card in ["card0", "card1"] {
        let base = format!("/sys/class/drm/{card}");
        if let (Some(act), Some(max)) = (read_u64(&format!("{base}/gt_act_freq_mhz")), read_u64(&format!("{base}/gt_RP0_freq_mhz")).or_else(|| read_u64(&format!("{base}/gt_max_freq_mhz")))) {
            if max > 0 {
                return json!({ "load": (act as f64 / max as f64 * 100.0).min(100.0), "freqMhz": act, "maxMhz": max, "kind": "intel" });
            }
        }
    }
    Value::Null
}

async fn handle_system(State(state): State<AppState>) -> Json<Value> {
    let root = cache_root(&state).await;
    let v = tokio::task::spawn_blocking(move || {
        let lock = SYS.get_or_init(|| {
            let mut sys = sysinfo::System::new();
            sys.refresh_cpu_usage();
            sys.refresh_memory();
            std::sync::Mutex::new(SysProbe {
                sys,
                disks: sysinfo::Disks::new_with_refreshed_list(),
                comps: sysinfo::Components::new_with_refreshed_list(),
                last: Instant::now(),
            })
        });
        let mut p = match lock.lock() {
            Ok(p) => p,
            Err(e) => e.into_inner(),
        };
        p.sys.refresh_cpu_usage();
        p.sys.refresh_memory();
        p.disks.refresh(false);
        p.comps.refresh(false);
        let secs = p.last.elapsed().as_secs_f64().max(0.5);
        p.last = Instant::now();
        let disk = p
            .disks
            .list()
            .iter()
            .filter(|d| root.starts_with(d.mount_point()))
            .max_by_key(|d| d.mount_point().as_os_str().len())
            .map(|d| {
                let u = d.usage();
                json!({
                    "mount": d.mount_point().to_string_lossy(),
                    "total": d.total_space(),
                    "used": d.total_space().saturating_sub(d.available_space()),
                    "readRate": u.read_bytes as f64 / secs,
                    "writeRate": u.written_bytes as f64 / secs,
                })
            })
            .unwrap_or(Value::Null);
        let temps: Vec<(String, f32)> = p
            .comps
            .list()
            .iter()
            .filter_map(|c| c.temperature().filter(|t| t.is_finite() && *t > 0.0).map(|t| (c.label().to_string(), t)))
            .collect();
        let cpu_temp = temps
            .iter()
            .find(|(l, _)| { let l = l.to_lowercase(); l.contains("package") || l.contains("x86_pkg") || l.contains("tctl") || l.contains("cpu") })
            .or_else(|| temps.iter().max_by(|a, b| a.1.total_cmp(&b.1)))
            .map(|(_, t)| *t);
        json!({
            "cpu": p.sys.global_cpu_usage(),
            "cpuCount": p.sys.cpus().len(),
            "memUsed": p.sys.used_memory(),
            "memTotal": p.sys.total_memory(),
            "gpu": gpu_metrics(),
            "disk": disk,
            "temp": cpu_temp,
            "temps": temps.iter().map(|(l, t)| json!({ "label": l, "temp": t })).collect::<Vec<_>>(),
        })
    })
    .await
    .unwrap_or(Value::Null);
    Json(v)
}

#[cfg(test)]
mod series_tests {
    use super::*;

    #[test]
    fn a_subtitle_belongs_to_the_episode_in_its_name() {
        let pack = Episodes::from([(0, (7, 1)), (3, (7, 4))]);
        assert_eq!(named_episode("Miss.Scarlet.S07E04.WEB.pt.srt", &pack), Some(3));
        assert_eq!(named_episode("Miss.Scarlet.S06E04.srt", &pack), None);
        assert_eq!(named_episode("portuguese.srt", &pack), None);
        assert_eq!(episode_folder("selected/ep3/x.sub"), Some(3));
        assert_eq!(episode_folder("selected/x.sub"), None);
    }

    fn episode(episode: i32, size: u64, on_disk: u64) -> Episode {
        Episode { season: 7, episode, path: format!("Pack/Show.S07E{episode:02}.mkv"), size, on_disk }
    }

    #[test]
    fn a_pack_is_listed_by_the_episode_in_the_cache() {
        let view = series_view("Pack", vec![episode(3, 800, 3), episode(4, 800, 400), episode(5, 800, 0)]).unwrap();
        assert_eq!(
            view,
            SeriesView {
                label: "S07E04".into(),
                name: Some("Show.S07E04.mkv · 1 of 3 episodes of the pack".into()),
                size: 800,
                on_disk: 400,
                first: (7, 4),
            }
        );
    }

    #[test]
    fn a_pack_with_more_episodes_adds_them_up() {
        let view = series_view("Pack", vec![episode(4, 800, 400), episode(1, 700, 700), episode(5, 800, 0)]).unwrap();
        assert_eq!((view.label.as_str(), view.size, view.on_disk), ("S07E01, E04", 1500, 1100));
        assert_eq!(view.name.as_deref(), Some("Pack · 2 of 3 episodes of the pack"));
    }

    #[test]
    fn an_episode_alone_keeps_its_name() {
        let view = series_view("Show.S07E02.mkv", vec![episode(2, 800, 800)]).unwrap();
        assert_eq!((view.label.as_str(), view.name), ("S07E02", None));
    }

    #[test]
    fn a_pack_with_nothing_yet_shows_one_episode() {
        let view = series_view("Pack", vec![episode(1, 800, 0), episode(2, 800, 0)]).unwrap();
        assert_eq!(view.label, "S07E01");
    }
}

#[cfg(test)]
mod network_search_tests {
    #[test]
    fn wildcard_domain_is_read_from_the_certificate() {
        // "0" is the tag of what comes next, not a part of the name.
        let der = b"\x05*.\x01\x0c\x16*.abc123.stremio.rocks0\x82";
        assert_eq!(super::wildcard_domain(der).as_deref(), Some("abc123.stremio.rocks"));
        assert_eq!(super::wildcard_domain(b"no wildcard"), None);
    }
}
