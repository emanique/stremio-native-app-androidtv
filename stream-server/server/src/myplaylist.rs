//! MyPlaylist: an add-on built from what this server already has in its torrent cache.
//!
//! The list is the same for every account and profile that connects to this server.
//! Items are identified with Cinemeta (by the torrent's file name) so clients show the
//! normal title and poster, and the stream points at the cached torrent file.

use crate::local_addon::parser::parse_filename;
use crate::local_addon::torrent::parse_torrent;
use crate::state::AppState;
use axum::{
    Json, Router,
    extract::{Path, State},
    routing::get,
};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::path::{Path as FsPath, PathBuf};

const CINEMETA: &str = "https://v3-cinemeta.strem.io";
const IDS_FILE: &str = "myplaylist-ids.json";

/// A player asks for the subtitles as it opens the film: before this server has its files.
const OPENING_WAIT: std::time::Duration = std::time::Duration::from_secs(20);

/// One writer at a time for IDS_FILE.
static IDS_LOCK: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());

pub fn get_router() -> Router<AppState> {
    Router::new()
        .route("/manifest.json", get(handle_manifest))
        .route("/catalog/{type}/{id}", get(handle_catalog))
        .route("/catalog/{type}/{id}/{extra}", get(handle_catalog_extra))
        .route("/stream/{type}/{id}", get(handle_stream))
        .route("/subtitles/{type}/{id}", get(handle_subtitles))
        .route("/subtitles/{type}/{id}/{extra}", get(handle_subtitles_extra))
        .route("/subfile/{hash}/{key}/{file}", get(handle_subfile))
}

pub fn manifest() -> Value {
    json!({
        "id": "org.stremio.myplaylist",
        "version": "1.2.0",
        "name": "MyPlaylist",
        "description": "Filmes e séries que já estão na cache deste servidor.",
        "resources": [
            "catalog",
            { "name": "stream", "types": ["movie", "series"], "idPrefixes": ["tt"] }
        ],
        "types": ["movie", "series"],
        "catalogs": [
            { "type": "movie", "id": "myplaylist", "name": "MyPlaylist" },
            { "type": "series", "id": "myplaylist", "name": "MyPlaylist" }
        ],
        "idPrefixes": ["tt"],
        "behaviorHints": { "configurable": false }
    })
}

async fn handle_manifest() -> Json<Value> {
    Json(manifest())
}

/// One playable file found in the cache.
#[derive(Clone, Debug)]
struct CachedFile {
    info_hash: String,
    file_idx: usize,
    file_name: String,
    type_: String,
    name: String,
    year: Option<i32>,
    season: Option<i32>,
    episode: Option<i32>,
}

/// What Cinemeta matched for a (type, name, year) lookup; saved so we ask only once.
#[derive(Clone, Debug, Default, Serialize, Deserialize)]
struct Match {
    id: Option<String>,
    name: Option<String>,
    poster: Option<String>,
}

async fn cache_root(state: &AppState) -> PathBuf {
    PathBuf::from(state.settings.read().await.cache_root.clone())
}

fn scan_cache(root: &FsPath) -> Vec<CachedFile> {
    let meta_dir = root.join("torrent-cache").join(".metadata");
    let Ok(entries) = std::fs::read_dir(&meta_dir) else {
        return Vec::new();
    };
    let mut files = Vec::new();
    for entry in entries.flatten() {
        let path = entry.path();
        if path.extension().and_then(|e| e.to_str()) != Some("torrent") {
            continue;
        }
        let Ok(bytes) = std::fs::read(&path) else { continue };
        let Ok(torrent) = parse_torrent(&bytes) else { continue };
        for (idx, file) in torrent.files.iter().enumerate() {
            let Some(meta) = parse_filename(FsPath::new(&file.path)) else { continue };
            let Some(name) = meta.name.clone() else { continue };
            files.push(CachedFile {
                info_hash: torrent.info_hash.to_lowercase(),
                file_idx: idx,
                file_name: file.path.clone(),
                type_: meta.type_.clone(),
                name,
                year: meta.year,
                season: meta.season,
                episode: meta.episode.as_ref().and_then(|e| e.first().copied()),
            });
        }
    }
    files
}

/// Season and episode of each file of the cache that has them: info hash, then file index.
pub(crate) fn episodes(root: &FsPath) -> HashMap<String, std::collections::BTreeMap<usize, (i32, i32)>> {
    let mut out: HashMap<String, std::collections::BTreeMap<usize, (i32, i32)>> = HashMap::new();
    for f in scan_cache(root) {
        if let (Some(season), Some(episode)) = (f.season, f.episode) {
            out.entry(f.info_hash).or_default().insert(f.file_idx, (season, episode));
        }
    }
    out
}

fn lookup_key(f: &CachedFile) -> String {
    format!(
        "{}|{}|{}",
        f.type_,
        f.name.to_lowercase(),
        f.year.map(|y| y.to_string()).unwrap_or_default()
    )
}

fn load_ids(config_dir: &FsPath) -> HashMap<String, Match> {
    std::fs::read(config_dir.join(IDS_FILE))
        .ok()
        .and_then(|b| serde_json::from_slice(&b).ok())
        .unwrap_or_default()
}

fn save_ids(config_dir: &FsPath, ids: &HashMap<String, Match>) {
    if let Ok(bytes) = serde_json::to_vec_pretty(ids) {
        let _ = std::fs::write(config_dir.join(IDS_FILE), bytes);
    }
}

async fn cinemeta_search(f: &CachedFile) -> Match {
    let url = format!(
        "{CINEMETA}/catalog/{}/top/search={}.json",
        f.type_,
        urlencoding::encode(&f.name)
    );
    let Ok(resp) = reqwest::get(&url).await else {
        return Match::default();
    };
    let Ok(body) = resp.json::<Value>().await else {
        return Match::default();
    };
    let metas = body["metas"].as_array().cloned().unwrap_or_default();
    best_match(&metas, &f.type_, f.year).map(match_of).unwrap_or_default()
}

fn match_of(meta: &Value) -> Match {
    Match {
        id: meta["id"].as_str().map(str::to_string),
        name: meta["name"].as_str().map(str::to_string),
        poster: meta["poster"].as_str().map(str::to_string),
    }
}

/// The result of the search with the year of the file. A film of another year is another film
/// ("Uma Pitada de Açúcar 2026" is not "A Pinch of Luck" of 2022); a series may say the year of
/// the season instead.
fn best_match<'a>(metas: &'a [Value], type_: &str, year: Option<i32>) -> Option<&'a Value> {
    let year_of = |m: &Value| {
        m["releaseInfo"]
            .as_str()
            .and_then(|r| r.get(..4))
            .and_then(|y| y.parse::<i32>().ok())
    };
    let Some(year) = year else { return metas.first() };
    let near = |distance: i32| metas.iter().find(|m| year_of(m).is_some_and(|y| (y - year).abs() == distance));
    near(0).or_else(|| if type_ == "movie" { near(1) } else { metas.first() })
}

/// What a player says about the video it opened, in the last part of a subtitles request:
/// "filename=...&videoSize=....json".
#[derive(Debug, Default, PartialEq)]
pub(crate) struct OpenedVideo {
    file_name: Option<String>,
    size: Option<u64>,
}

impl OpenedVideo {
    pub(crate) fn from_uri(uri: &axum::http::Uri) -> Self {
        let last = uri.path().rsplit('/').next().unwrap_or_default();
        let mut opened = Self::default();
        for pair in last.strip_suffix(".json").unwrap_or(last).split('&') {
            let Some((name, value)) = pair.split_once('=') else { continue };
            let Ok(value) = urlencoding::decode(value) else { continue };
            match name {
                "filename" if !value.is_empty() => opened.file_name = Some(value.into_owned()),
                "videoSize" => opened.size = value.parse().ok(),
                _ => {}
            }
        }
        opened
    }

    fn is_file(&self, path: &str, length: u64) -> bool {
        // Some add-ons give the name with its folder, or with spaces and accents changed.
        let plain = |name: &str| -> String {
            let name = name.rsplit(['/', '\\']).next().unwrap_or_default();
            name.chars().filter(|c| c.is_alphanumeric()).flat_map(char::to_lowercase).collect()
        };
        let by_name = self.file_name.as_deref().map(plain).is_some_and(|name| name.len() > 3 && name == plain(path));
        by_name || (length > 50_000_000 && self.size == Some(length))
    }
}

/// The files of the cache that are the video a player opened: torrent and index of the file in it.
fn opened_in_cache(root: &FsPath, opened: &OpenedVideo) -> Vec<(String, usize)> {
    let Ok(entries) = std::fs::read_dir(root.join("torrent-cache").join(".metadata")) else {
        return Vec::new();
    };
    entries
        .flatten()
        .map(|entry| entry.path())
        .filter(|path| path.extension().is_some_and(|e| e == "torrent"))
        .filter_map(|path| parse_torrent(&std::fs::read(path).ok()?).ok())
        .filter_map(|torrent| {
            let idx = torrent.files.iter().position(|f| opened.is_file(&f.path, f._length))?;
            Some((torrent.info_hash.to_lowercase(), idx))
        })
        .collect()
}

/// The player knows which film it opened: better than the search by the name of the file.
async fn learn_id(state: &AppState, type_: &str, imdb: &str, (hash, idx): &(String, usize)) {
    let root = cache_root(state).await;
    let files = tokio::task::spawn_blocking(move || scan_cache(&root)).await.unwrap_or_default();
    let Some(file) = files.into_iter().find(|f| f.info_hash == *hash && f.file_idx == *idx && f.type_ == type_) else {
        return;
    };
    let key = lookup_key(&file);
    if load_ids(&state.config_dir).get(&key).is_some_and(|m| m.id.as_deref() == Some(imdb)) {
        return;
    }
    let url = format!("{CINEMETA}/meta/{type_}/{imdb}.json");
    let meta = match reqwest::get(&url).await {
        Ok(resp) => resp.json::<Value>().await.unwrap_or_default(),
        Err(_) => Value::Null,
    };
    let known = match_of(&meta["meta"]);
    let found = Match { id: Some(imdb.to_string()), name: known.name.or(Some(file.name)), poster: known.poster };
    tracing::info!(file = %file.file_name, id = imdb, name = ?found.name, "myplaylist: film identified by the player");
    let _guard = IDS_LOCK.lock().await;
    let mut ids = load_ids(&state.config_dir);
    ids.insert(key, found);
    save_ids(&state.config_dir, &ids);
}

/// Files of the cache for the subtitles of this title: the one the player [opened], or else those
/// known by their names. Waits for the file, because the player asks while the film is opening.
/// The last value says that it is the file being played.
pub(crate) async fn files_playing(state: &AppState, type_: &str, id: &str, opened: &OpenedVideo) -> Vec<(String, usize, bool)> {
    let deadline = tokio::time::Instant::now() + OPENING_WAIT;
    let knows_file = *opened != OpenedVideo::default();
    let root = cache_root(state).await;
    loop {
        if knows_file {
            let (root, opened) = (root.clone(), OpenedVideo { file_name: opened.file_name.clone(), size: opened.size });
            let files = tokio::task::spawn_blocking(move || opened_in_cache(&root, &opened)).await.unwrap_or_default();
            if let Some(first) = files.first() {
                learn_id(state, type_, id.split(':').next().unwrap_or_default(), first).await;
                return files.into_iter().map(|(hash, idx)| (hash, idx, true)).collect();
            }
        }
        let is_late = tokio::time::Instant::now() >= deadline;
        if !knows_file || is_late {
            let files = files_for(state, type_, id).await;
            if !files.is_empty() || is_late {
                return files.into_iter().map(|(hash, idx)| (hash, idx, false)).collect();
            }
        }
        tokio::time::sleep(std::time::Duration::from_secs(1)).await;
    }
}

/// Scan the cache and attach a Cinemeta match to every file, looking up only new names.
/// Cinemeta title and poster of each torrent in the cache, by info hash.
pub async fn titles(state: &AppState) -> std::collections::HashMap<String, (Option<String>, Option<String>)> {
    let mut out = std::collections::HashMap::new();
    for (file, m) in identified(state).await {
        out.entry(file.info_hash.to_lowercase()).or_insert((m.name.clone(), m.poster.clone()));
    }
    out
}

async fn identified(state: &AppState) -> Vec<(CachedFile, Match)> {
    let root = cache_root(state).await;
    let files = tokio::task::spawn_blocking(move || scan_cache(&root))
        .await
        .unwrap_or_default();
    let mut ids = load_ids(&state.config_dir);
    let mut searched = HashMap::new();
    for f in &files {
        let key = lookup_key(f);
        if !ids.contains_key(&key) && !searched.contains_key(&key) {
            let m = cinemeta_search(f).await;
            // Remember misses too, but only when Cinemeta actually answered with nothing.
            searched.insert(key, m);
        }
    }
    if !searched.is_empty() {
        let _guard = IDS_LOCK.lock().await;
        // What a player said meanwhile is better than the search.
        ids = load_ids(&state.config_dir);
        for (key, m) in searched {
            ids.entry(key).or_insert(m);
        }
        save_ids(&state.config_dir, &ids);
    }
    files
        .into_iter()
        .filter_map(|f| {
            let m = ids.get(&lookup_key(&f)).cloned()?;
            m.id.as_ref()?;
            Some((f, m))
        })
        .collect()
}

async fn handle_catalog(
    State(state): State<AppState>,
    Path((type_, _id)): Path<(String, String)>,
) -> Json<Value> {
    catalog(&state, &type_).await
}

async fn handle_catalog_extra(
    State(state): State<AppState>,
    Path((type_, _id, _extra)): Path<(String, String, String)>,
) -> Json<Value> {
    catalog(&state, &type_).await
}

async fn catalog(state: &AppState, type_: &str) -> Json<Value> {
    let mut seen = std::collections::HashSet::new();
    let metas: Vec<Value> = identified(state)
        .await
        .into_iter()
        .filter(|(f, _)| f.type_ == type_)
        .filter_map(|(f, m)| {
            let id = m.id?;
            seen.insert(id.clone()).then(|| {
                json!({
                    "id": id,
                    "type": type_,
                    "name": m.name.unwrap_or(f.name),
                    "poster": m.poster,
                })
            })
        })
        .collect();
    Json(json!({ "metas": metas }))
}

/// Files of the cache that hold this title (Cinemeta id, with season:episode for series):
/// torrent and index of the file in it.
pub(crate) async fn files_for(state: &AppState, type_: &str, id: &str) -> Vec<(String, usize)> {
    let mut parts = id.split(':');
    let imdb = parts.next().unwrap_or_default().to_string();
    let season = parts.next().and_then(|s| s.parse::<i32>().ok());
    let episode = parts.next().and_then(|s| s.parse::<i32>().ok());
    let mut out: Vec<(String, usize)> = identified(state)
        .await
        .into_iter()
        .filter(|(f, m)| {
            f.type_ == type_
                && m.id.as_deref() == Some(imdb.as_str())
                && (type_ != "series" || (f.season == season && f.episode == episode))
        })
        .map(|(f, _)| (f.info_hash.to_lowercase(), f.file_idx))
        .collect();
    // One file for each torrent. A film may come with other videos (samples, extras).
    out.dedup_by(|next, kept| next.0 == kept.0);
    out
}

async fn handle_stream(
    State(state): State<AppState>,
    Path((type_, id_ext)): Path<(String, String)>,
) -> Json<Value> {
    let id = id_ext.strip_suffix(".json").unwrap_or(&id_ext);
    let mut parts = id.split(':');
    let imdb = parts.next().unwrap_or_default().to_string();
    let season = parts.next().and_then(|s| s.parse::<i32>().ok());
    let episode = parts.next().and_then(|s| s.parse::<i32>().ok());
    let streams: Vec<Value> = identified(&state)
        .await
        .into_iter()
        .filter(|(f, m)| {
            f.type_ == type_
                && m.id.as_deref() == Some(imdb.as_str())
                && (type_ != "series" || (f.season == season && f.episode == episode))
        })
        .map(|(f, _)| {
            json!({
                "name": "MyPlaylist",
                "title": format!("Em cache neste servidor\n{}", f.file_name),
                "infoHash": f.info_hash,
                "fileIdx": f.file_idx,
                "behaviorHints": { "bingeGroup": format!("myplaylist-{}", f.info_hash) }
            })
        })
        .collect();
    Json(json!({ "streams": streams }))
}


// ---------------------------------------------------------------------------
// Shared subtitles: subtitles for a cached film are fetched once
// (OpenSubtitles v3 add-on), kept on this server next to the film's .torrent and
// offered to every account and profile. They are removed when the film leaves.
// ---------------------------------------------------------------------------

const OPENSUBTITLES: &str = "https://opensubtitles-v3.strem.io";
const MAX_SUBTITLES: usize = 40;

fn subtitles_root(root: &FsPath) -> PathBuf {
    root.join("torrent-cache").join(".metadata").join("subtitles")
}

fn safe_name(s: &str) -> String {
    s.chars().map(|c| if c.is_ascii_alphanumeric() || c == '-' || c == '_' || c == '.' { c } else { '_' }).collect()
}

pub(crate) fn request_base(headers: &axum::http::HeaderMap, uri: &axum::http::Uri) -> String {
    // HTTP/2 (used over TLS) sends the host as :authority, which axum keeps in the URI.
    let host = headers
        .get(axum::http::header::HOST)
        .and_then(|h| h.to_str().ok())
        .or_else(|| uri.authority().map(|a| a.as_str()))
        .unwrap_or("127.0.0.1:11470")
        .to_string();
    let https = host.ends_with(":12470") || host.contains(".stremio.rocks");
    format!("{}://{}", if https { "https" } else { "http" }, host)
}

/// Remove subtitle folders whose film (.torrent) is no longer in the cache.
fn prune_subtitles(root: &FsPath, hashes: &std::collections::HashSet<String>) {
    let Ok(entries) = std::fs::read_dir(subtitles_root(root)) else { return };
    for e in entries.flatten() {
        let name = e.file_name().to_string_lossy().to_lowercase();
        if !hashes.contains(&name) {
            let _ = std::fs::remove_dir_all(e.path());
        }
    }
}

async fn handle_subtitles(
    State(state): State<AppState>,
    headers: axum::http::HeaderMap,
    uri: axum::http::Uri,
    Path((type_, id_ext)): Path<(String, String)>,
) -> Json<Value> {
    subtitles(&state, &headers, &uri, &type_, &id_ext).await
}

async fn handle_subtitles_extra(
    State(state): State<AppState>,
    headers: axum::http::HeaderMap,
    uri: axum::http::Uri,
    Path((type_, id, _extra)): Path<(String, String, String)>,
) -> Json<Value> {
    subtitles(&state, &headers, &uri, &type_, &id).await
}

async fn subtitles(state: &AppState, headers: &axum::http::HeaderMap, uri: &axum::http::Uri, type_: &str, id_ext: &str) -> Json<Value> {
    let id = id_ext.strip_suffix(".json").unwrap_or(id_ext).to_string();
    let mut parts = id.split(':');
    let imdb = parts.next().unwrap_or_default().to_string();
    let season = parts.next().and_then(|s| s.parse::<i32>().ok());
    let episode = parts.next().and_then(|s| s.parse::<i32>().ok());
    let all = identified(state).await;
    let root = cache_root(state).await;
    let hashes: std::collections::HashSet<String> = all.iter().map(|(f, _)| f.info_hash.clone()).collect();
    {
        let root = root.clone();
        let hashes = hashes.clone();
        let _ = tokio::task::spawn_blocking(move || prune_subtitles(&root, &hashes)).await;
    }
    let Some((file, _)) = all.into_iter().find(|(f, m)| {
        f.type_ == type_
            && m.id.as_deref() == Some(imdb.as_str())
            && (type_ != "series" || (f.season == season && f.episode == episode))
    }) else {
        return Json(json!({ "subtitles": [] }));
    };
    let key = safe_name(&id);
    let dir = subtitles_root(&root).join(&file.info_hash).join(&key);
    let index_path = dir.join("index.json");
    let index: Vec<Value> = match tokio::fs::read(&index_path).await.ok().and_then(|b| serde_json::from_slice(&b).ok()) {
        Some(v) => v,
        None => {
            let v = fetch_subtitles(type_, &id, &dir).await;
            if !v.is_empty() {
                let _ = tokio::fs::write(&index_path, serde_json::to_vec_pretty(&v).unwrap_or_default()).await;
            }
            v
        }
    };
    let base = request_base(headers, uri);
    let subs: Vec<Value> = index
        .iter()
        .filter_map(|e| {
            let f = e["file"].as_str()?;
            Some(json!({
                "id": format!("myplaylist-{}", e["id"].as_str().unwrap_or(f)),
                "lang": e["lang"],
                "url": format!("{base}/myplaylist/subfile/{}/{}/{}", file.info_hash, key, f),
            }))
        })
        .collect();
    Json(json!({ "subtitles": subs }))
}

/// Download the subtitles listed by OpenSubtitles v3 into `dir` and return the saved index.
async fn fetch_subtitles(type_: &str, id: &str, dir: &FsPath) -> Vec<Value> {
    let url = format!("{OPENSUBTITLES}/subtitles/{type_}/{}.json", urlencoding::encode(id));
    let Ok(resp) = reqwest::get(&url).await else { return Vec::new() };
    let Ok(body) = resp.json::<Value>().await else { return Vec::new() };
    let list = body["subtitles"].as_array().cloned().unwrap_or_default();
    if list.is_empty() || tokio::fs::create_dir_all(dir).await.is_err() {
        return Vec::new();
    }
    let mut index = Vec::new();
    for (n, sub) in list.iter().take(MAX_SUBTITLES).enumerate() {
        let Some(src) = sub["url"].as_str() else { continue };
        let Ok(r) = reqwest::get(src).await else { continue };
        if !r.status().is_success() {
            continue;
        }
        let Ok(bytes) = r.bytes().await else { continue };
        if bytes.is_empty() {
            continue;
        }
        let lang = sub["lang"].as_str().unwrap_or("und").to_string();
        let file = format!("{n:02}-{}.srt", safe_name(&lang));
        if tokio::fs::write(dir.join(&file), &bytes).await.is_ok() {
            index.push(json!({ "id": sub["id"].as_str().map(str::to_string).unwrap_or_else(|| n.to_string()), "lang": lang, "file": file }));
        }
    }
    tracing::info!(id, count = index.len(), "MyPlaylist subtitles cached on the server");
    index
}

async fn handle_subfile(
    State(state): State<AppState>,
    Path((hash, key, file)): Path<(String, String, String)>,
) -> axum::response::Response {
    use axum::response::IntoResponse;
    if [&hash, &key, &file].iter().any(|p| p.contains('/') || p.contains("..") || p.contains('\\')) {
        return (axum::http::StatusCode::BAD_REQUEST, "bad path").into_response();
    }
    let root = cache_root(&state).await;
    match tokio::fs::read(subtitles_root(&root).join(&hash).join(&key).join(&file)).await {
        Ok(bytes) => (
            [
                (axum::http::header::CONTENT_TYPE, "application/x-subrip; charset=utf-8"),
                (axum::http::header::ACCESS_CONTROL_ALLOW_ORIGIN, "*"),
            ],
            bytes,
        )
            .into_response(),
        Err(_) => (axum::http::StatusCode::NOT_FOUND, "not found").into_response(),
    }
}


// ---------------------------------------------------------------------------
// Shared copies of the subtitles chosen in any subtitle add-on. Players fetch
// add-on subtitles through this server (/subtitles.vtt|srt?from=URL); the first
// fetch keeps a copy next to the film being played, and every later request for
// the same URL, from any account or profile, is answered from that copy. The
// copies go away with the film (prune_subtitles).
// ---------------------------------------------------------------------------

fn subtitle_url_key(url: &str) -> String {
    use sha2::Digest;
    let digest = sha2::Sha256::digest(url.as_bytes());
    hex::encode(&digest[..12])
}

/// File of this torrent being watched now.
async fn playing_file(state: &AppState, hash: &str) -> Option<usize> {
    let snapshot = state.engine.stream_activity_snapshot().await;
    if let Some(file) = snapshot.active_file.filter(|f| f.info_hash.eq_ignore_ascii_case(hash)) {
        return Some(file.file_idx);
    }
    let mut files = snapshot.active_file_streams.iter().filter(|f| f.count > 0 && f.info_hash.eq_ignore_ascii_case(hash)).map(|f| f.file_idx);
    files.next().filter(|_| files.next().is_none())
}

/// Text of the subtitle at `from`, kept on the server with the film being played.
pub async fn shared_subtitle(state: &AppState, from: &str, hash_hint: Option<&str>) -> Option<String> {
    if !(from.starts_with("http://") || from.starts_with("https://")) {
        return None;
    }
    // Live subtitles change every few seconds and are not kept.
    if from.contains("/central-live/") {
        let client = reqwest::Client::builder().timeout(std::time::Duration::from_secs(30)).build().ok()?;
        let resp = client.get(from).send().await.ok()?;
        return if resp.status().is_success() { resp.text().await.ok() } else { None };
    }
    let root = cache_root(state).await;
    let films = {
        let root = root.clone();
        tokio::task::spawn_blocking(move || scan_cache(&root)).await.unwrap_or_default()
    };
    let hashes: std::collections::HashSet<String> = films.iter().map(|f| f.info_hash.clone()).collect();
    {
        let (root, hashes) = (root.clone(), hashes.clone());
        let _ = tokio::task::spawn_blocking(move || prune_subtitles(&root, &hashes)).await;
    }
    let sroot = subtitles_root(&root);
    let key = subtitle_url_key(from);
    let name = format!("{key}.sub");
    if let Ok(entries) = std::fs::read_dir(&sroot) {
        for e in entries.flatten() {
            let selected = e.path().join("selected");
            let episodes = std::fs::read_dir(&selected).into_iter().flatten().flatten().map(|e| e.path()).filter(|p| p.is_dir());
            for dir in std::iter::once(selected.clone()).chain(episodes) {
                if let Ok(text) = tokio::fs::read_to_string(dir.join(&name)).await {
                    return Some(text);
                }
            }
        }
    }
    let client = reqwest::Client::builder().timeout(std::time::Duration::from_secs(60)).build().ok()?;
    let resp = client.get(from).send().await.ok()?;
    if !resp.status().is_success() {
        return None;
    }
    let text = resp.text().await.ok()?;
    // Do not keep notices ("translation in progress", errors): a real subtitle has many cues.
    if text.len() > 8_000_000 || (text.matches("-->").count() + text.matches("\nDialogue:").count()) < 10 {
        return Some(text);
    }
    // The film this subtitle belongs to: the hint, or the one film being streamed now.
    let film = match hash_hint.filter(|h| h.len() == 40) {
        Some(h) => films.iter().find(|f| f.info_hash.eq_ignore_ascii_case(h)).map(|f| f.info_hash.clone()),
        None => {
            let snapshot = state.engine.stream_activity_snapshot().await;
            let mut active: Vec<String> = snapshot.active_streams.iter().filter(|(_, n)| **n > 0).map(|(h, _)| h.to_lowercase()).collect();
            active.sort();
            active.dedup();
            if active.len() == 1 {
                films.iter().find(|f| f.info_hash.eq_ignore_ascii_case(&active[0])).map(|f| f.info_hash.clone())
            } else {
                None
            }
        }
    };
    if let Some(hash) = film {
        let mut dir = sroot.join(&hash).join("selected");
        // In a pack it belongs to the episode being watched.
        if crate::cache_admin::pack_episodes(&root, &hash).is_some()
            && let Some(idx) = playing_file(state, &hash).await
        {
            dir.push(format!("ep{idx}"));
        }
        if tokio::fs::create_dir_all(&dir).await.is_ok() {
            let _ = tokio::fs::write(dir.join(&name), &text).await;
            let _ = tokio::fs::write(dir.join(format!("{key}.url")), from).await;
            tracing::info!(hash, from, "subtitle kept on the server with the film");
        }
    }
    Some(text)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn opened(path: &str) -> OpenedVideo {
        OpenedVideo::from_uri(&path.parse().unwrap())
    }

    #[test]
    fn a_film_of_another_year_is_not_the_film() {
        let metas = [json!({ "id": "tt1", "releaseInfo": "2022" }), json!({ "id": "tt2", "releaseInfo": "2025" })];
        let id = |type_: &str, year| best_match(&metas, type_, year).map(|m| m["id"].as_str().unwrap().to_string());
        assert_eq!(id("movie", Some(2028)), None);
        assert_eq!(id("movie", Some(2026)).as_deref(), Some("tt2"));
        assert_eq!(id("movie", Some(2022)).as_deref(), Some("tt1"));
        assert_eq!(id("movie", None).as_deref(), Some("tt1"));
        assert_eq!(id("series", Some(2028)).as_deref(), Some("tt1"));
    }

    #[test]
    fn the_file_a_player_opened() {
        let film = "Uma Pitada de Açúcar 2026 DUAL 5.1/Uma Pitada de Açúcar 2026 DUAL 5.1.mkv";
        let by_name = opened("/subtitles/movie/tt9/filename=Uma%20Pitada%20de%20A%C3%A7%C3%BAcar%202026%20DUAL%205.1.mkv&videoSize=7.json");
        assert_eq!(by_name.file_name.as_deref(), Some("Uma Pitada de Açúcar 2026 DUAL 5.1.mkv"));
        assert!(by_name.is_file(film, 2_139_832_430));
        assert!(!by_name.is_file("Uma Pitada de Sorte 2022.mkv", 2_139_832_430));
        assert!(opened("/subtitles/movie/tt9/videoSize=2139832430.json").is_file(film, 2_139_832_430));
        assert!(!opened("/subtitles/movie/tt9/videoSize=47.json").is_file("LEIA.url", 47));
        assert_eq!(opened("/subtitles/movie/tt9.json"), OpenedVideo::default());
    }
}
