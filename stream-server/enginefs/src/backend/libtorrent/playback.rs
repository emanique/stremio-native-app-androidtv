use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicI32, Ordering};
use std::time::Duration;

use anyhow::{Result, anyhow};
use parking_lot::RwLock as SyncRwLock;
use tokio::sync::{Mutex, OnceCell, RwLock, broadcast, mpsc};
use tokio::time::Instant;
use tokio_util::sync::CancellationToken;

use crate::backend::priorities::{
    MemoryPressure, PlaybackIntent, PlaybackPriorityPolicy, PriorityContext,
};

use super::alerts::LibtorrentAlertHub;
use super::{LibtorrentStorageMode, LibtorrentTorrentHandle};

const IDLE_PAUSE_GRACE: Duration = Duration::from_secs(15);
const HLS_ACTIVITY_TTL: Duration = Duration::from_secs(15);
const FILE_PRIORITY_ACK_TIMEOUT: Duration = Duration::from_secs(2);
const PAUSE_CONFIRM_TIMEOUT: Duration = Duration::from_secs(5);
const PAUSE_QUIET_CONFIRMATION: Duration = Duration::from_millis(500);
const PAUSE_RETRY_DELAY: Duration = Duration::from_secs(5);
const EMERGENCY_REANNOUNCE_DELAY: Duration = Duration::from_secs(2);
const EMERGENCY_REANNOUNCE_COOLDOWN: Duration = Duration::from_secs(60);
const METADATA_TIMEOUT: Duration = Duration::from_secs(30);
const HLS_PRIORITY_STREAM_ID: usize = usize::MAX;
/// A source opened for less than this was only being tried: it does not go on in the background.
const BACKGROUND_MIN_WATCHED: Duration = Duration::from_secs(60);
/// Speed of the background downloads while something else still downloading is being watched:
/// enough to keep their peers.
const BACKGROUND_YIELD_BYTES: i32 = 64 * 1024;
const BACKGROUND_RETRY_DELAY: Duration = Duration::from_secs(60);
const NO_DOWNLOAD_LIMIT: i32 = -1;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LibtorrentNetworkPhase {
    Active,
    PausePending,
    PausedIdle,
    /// Nobody is watching: files left half way go on at the background speed.
    Background,
}

#[derive(Debug, Clone)]
pub struct LibtorrentPlaybackStart {
    pub file_idx: usize,
    pub stream_id: usize,
    pub start_offset: u64,
    pub priority: u8,
    pub intent: PlaybackIntent,
    pub bitrate_bytes_per_sec: Option<u64>,
    pub source: &'static str,
}

pub struct LibtorrentPlaybackPermit {
    pub info_hash: String,
    pub file_idx: usize,
    pub generation: u64,
    stream_id: usize,
    pub cancellation: CancellationToken,
    command_tx: mpsc::UnboundedSender<PlaybackCommand>,
    foreground: bool,
    subordinate: bool,
    released: bool,
}

impl LibtorrentPlaybackPermit {
    pub fn is_cancelled(&self) -> bool {
        self.cancellation.is_cancelled()
    }

    pub(crate) fn is_subordinate(&self) -> bool {
        self.subordinate
    }

    pub(crate) fn replace_priority_window(&self, assignments: Vec<LibtorrentPiecePriority>) {
        if self.released || self.cancellation.is_cancelled() {
            return;
        }
        let _ = self
            .command_tx
            .send(PlaybackCommand::ReplacePriorityWindow {
                info_hash: self.info_hash.clone(),
                file_idx: self.file_idx,
                generation: self.generation,
                stream_id: self.stream_id,
                assignments,
            });
    }
}

impl Drop for LibtorrentPlaybackPermit {
    fn drop(&mut self) {
        if self.released {
            return;
        }
        self.released = true;
        let _ = self.command_tx.send(PlaybackCommand::ReleasePlayback {
            info_hash: self.info_hash.clone(),
            file_idx: self.file_idx,
            generation: self.generation,
            stream_id: self.stream_id,
            foreground: self.foreground,
        });
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct LibtorrentPiecePriority {
    pub(crate) piece: i32,
    pub(crate) priority: i32,
    pub(crate) deadline_ms: Option<i32>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum PiecePriorityChange {
    Apply(LibtorrentPiecePriority),
    Reset(i32),
}

#[derive(Default)]
struct ActivePriorityWindows {
    /// Window of each reader, by file and stream.
    streams: HashMap<(usize, usize), HashMap<i32, LibtorrentPiecePriority>>,
    effective: HashMap<i32, LibtorrentPiecePriority>,
}

impl ActivePriorityWindows {
    fn replace(
        &mut self,
        stream: (usize, usize),
        assignments: Vec<LibtorrentPiecePriority>,
    ) -> Vec<PiecePriorityChange> {
        let replacement = assignments
            .into_iter()
            .filter(|assignment| assignment.piece >= 0)
            .map(|assignment| (assignment.piece, assignment))
            .collect::<HashMap<_, _>>();
        let mut affected = replacement.keys().copied().collect::<HashSet<_>>();
        if let Some(previous) = self.streams.insert(stream, replacement) {
            affected.extend(previous.keys().copied());
        }
        self.reconcile(affected)
    }

    fn release(&mut self, stream: (usize, usize)) -> Vec<PiecePriorityChange> {
        let Some(previous) = self.streams.remove(&stream) else {
            return Vec::new();
        };
        self.reconcile(previous.into_keys().collect())
    }

    fn release_file(&mut self, file_idx: usize) -> Vec<PiecePriorityChange> {
        let mut affected = HashSet::new();
        self.streams.retain(|(file, _), window| {
            if *file == file_idx {
                affected.extend(window.keys().copied());
            }
            *file != file_idx
        });
        self.reconcile(affected)
    }

    /// Every window in force: libtorrent forgets them when the file priorities change.
    fn in_force(&self) -> Vec<PiecePriorityChange> {
        self.effective
            .values()
            .copied()
            .map(PiecePriorityChange::Apply)
            .collect()
    }

    fn clear_tracking(&mut self) {
        self.streams.clear();
        self.effective.clear();
    }

    fn mark_piece_verified(&mut self, piece: i32) {
        for window in self.streams.values_mut() {
            window.remove(&piece);
        }
        self.effective.remove(&piece);
    }

    fn reconcile(&mut self, affected: HashSet<i32>) -> Vec<PiecePriorityChange> {
        let mut changes = Vec::with_capacity(affected.len());
        for piece in affected {
            let next = self.effective_for(piece);
            if self.effective.get(&piece).copied() == next {
                continue;
            }
            match next {
                Some(next) => {
                    self.effective.insert(piece, next);
                    changes.push(PiecePriorityChange::Apply(next));
                }
                None => {
                    self.effective.remove(&piece);
                    changes.push(PiecePriorityChange::Reset(piece));
                }
            }
        }
        changes.sort_unstable_by_key(|change| match change {
            PiecePriorityChange::Apply(assignment) => assignment.piece,
            PiecePriorityChange::Reset(piece) => *piece,
        });
        changes
    }

    fn effective_for(&self, piece: i32) -> Option<LibtorrentPiecePriority> {
        self.streams
            .values()
            .filter_map(|window| window.get(&piece).copied())
            .reduce(|left, right| LibtorrentPiecePriority {
                piece,
                priority: left.priority.max(right.priority),
                deadline_ms: match (left.deadline_ms, right.deadline_ms) {
                    (Some(left), Some(right)) => Some(left.min(right)),
                    (Some(deadline), None) | (None, Some(deadline)) => Some(deadline),
                    (None, None) => None,
                },
            })
    }
}

struct LibtorrentMetadataPermit {
    info_hash: String,
    generation: u64,
    command_tx: mpsc::UnboundedSender<PlaybackCommand>,
}

impl Drop for LibtorrentMetadataPermit {
    fn drop(&mut self) {
        let _ = self.command_tx.send(PlaybackCommand::ReleaseMetadata {
            info_hash: self.info_hash.clone(),
            generation: self.generation,
        });
    }
}

pub(crate) struct TorrentLayout {
    pub(crate) files: Arc<[libtorrent_sys::FileInfo]>,
    pub(crate) piece_length: u64,
    completion: SyncRwLock<Vec<Option<bool>>>,
}

struct TorrentPlaybackEntry {
    operation: Mutex<()>,
    state: Mutex<TorrentPlaybackState>,
    layout: OnceCell<Arc<TorrentLayout>>,
}

impl TorrentPlaybackEntry {
    fn new() -> Self {
        Self {
            operation: Mutex::new(()),
            state: Mutex::new(TorrentPlaybackState::new()),
            layout: OnceCell::new(),
        }
    }
}

/// A file being watched. Several people can watch different files of the same torrent.
struct WatchedFile {
    generation: u64,
    /// Zero when the file is complete.
    priority: i32,
    first_piece: Option<i32>,
    hls_last_activity: Option<Instant>,
    idle_deadline: Option<Instant>,
    since: Instant,
    cancellation: CancellationToken,
}

impl WatchedFile {
    fn hls_is_active(&self, now: Instant) -> bool {
        self.hls_last_activity
            .is_some_and(|last_activity| now.duration_since(last_activity) < HLS_ACTIVITY_TTL)
    }
}

struct TorrentPlaybackState {
    phase: LibtorrentNetworkPhase,
    generation: u64,
    watched: BTreeMap<usize, WatchedFile>,
    /// Readers of each generation; every watched file has its own.
    direct_permits: HashMap<u64, usize>,
    foreground_permits: HashMap<u64, usize>,
    metadata_permits: usize,
    idle_deadline: Option<Instant>,
    acknowledged_priorities: Option<Vec<i32>>,
    metadata_announced: bool,
    last_emergency_reannounce: Option<Instant>,
    priority_windows: ActivePriorityWindows,
    /// Files left half way, still to be completed.
    background: BTreeSet<usize>,
    /// The user asked for this download, so it goes on whatever the background speed says.
    background_asked: bool,
}

impl TorrentPlaybackState {
    fn new() -> Self {
        Self {
            // Every libtorrent add path starts paused and manually managed.
            // Network activation is explicit once metadata or an incomplete
            // playback file actually requires it.
            phase: LibtorrentNetworkPhase::PausedIdle,
            generation: 0,
            watched: BTreeMap::new(),
            direct_permits: HashMap::new(),
            foreground_permits: HashMap::new(),
            metadata_permits: 0,
            idle_deadline: None,
            acknowledged_priorities: None,
            metadata_announced: false,
            last_emergency_reannounce: None,
            priority_windows: ActivePriorityWindows::default(),
            background: BTreeSet::new(),
            background_asked: false,
        }
    }

    /// Keeps the files being left for the background, when incomplete and really watched.
    /// Whether they were completed meanwhile is checked when the background download starts.
    fn remember_unfinished(&mut self, now: Instant) {
        for (file_idx, file) in &self.watched {
            if file.priority > 0 && now.duration_since(file.since) >= BACKGROUND_MIN_WATCHED {
                self.background.insert(*file_idx);
            }
        }
    }

    /// Some of the watched files are still to be downloaded.
    fn is_downloading(&self) -> bool {
        self.watched.values().any(|file| file.priority > 0)
    }

    /// Something still downloading is being watched.
    fn needs_network(&self, now: Instant) -> bool {
        self.phase == LibtorrentNetworkPhase::Active
            && self
                .watched
                .values()
                .any(|file| file.priority > 0 && self.file_is_active(file, now))
    }

    /// A complete file is read from the disk. When the torrent is busy with other files it does
    /// not take part in the download, and leaves it as it is.
    fn reads_only_the_disk(&self, file_idx: usize, complete: bool) -> bool {
        complete
            && !self.watched.contains_key(&file_idx)
            && (self.phase == LibtorrentNetworkPhase::Background
                || (self.phase == LibtorrentNetworkPhase::Active && self.is_downloading()))
    }

    fn is_watched(&self, file_idx: usize, generation: u64) -> bool {
        self.watched
            .get(&file_idx)
            .is_some_and(|file| file.generation == generation)
    }

    fn file_is_active(&self, file: &WatchedFile, now: Instant) -> bool {
        self.direct_permits
            .get(&file.generation)
            .is_some_and(|permits| *permits > 0)
            || file.hls_is_active(now)
    }

    fn file_priorities(&self, file_count: usize) -> Result<Vec<i32>> {
        let mut priorities = vec![0; file_count];
        for (file_idx, file) in &self.watched {
            *priorities
                .get_mut(*file_idx)
                .ok_or_else(|| anyhow!("File index {file_idx} out of range"))? = file.priority;
        }
        Ok(priorities)
    }

    /// First and last piece of the watched files, and the priority their pieces go back to.
    fn baselines(&self, layout: Option<&Arc<TorrentLayout>>) -> Vec<(i32, i32, i32)> {
        let Some(layout) = layout else {
            return Vec::new();
        };
        self.watched
            .iter()
            .filter_map(|(file_idx, watched)| {
                let file = layout.files.get(*file_idx)?;
                Some((file.first_piece, file.last_piece, watched.priority))
            })
            .collect()
    }

    /// Stops the download of a file nobody watches any more, while others go on.
    fn drop_file(&mut self, file_idx: usize, now: Instant) -> Vec<PiecePriorityChange> {
        let Some(file) = self.watched.remove(&file_idx) else {
            return Vec::new();
        };
        if file.priority > 0 {
            if now.duration_since(file.since) >= BACKGROUND_MIN_WATCHED {
                self.background.insert(file_idx);
            }
            file.cancellation.cancel();
        }
        self.priority_windows.release_file(file_idx)
    }

    /// Files left while others of the torrent go on being watched.
    fn files_left(&mut self, now: Instant) -> Vec<usize> {
        let active = self
            .watched
            .iter()
            .filter(|(_, file)| self.file_is_active(file, now))
            .map(|(file_idx, _)| *file_idx)
            .collect::<HashSet<_>>();
        let mut left = Vec::new();
        for (file_idx, file) in &mut self.watched {
            if active.contains(file_idx) {
                file.idle_deadline = None;
            } else if *file.idle_deadline.get_or_insert(now + IDLE_PAUSE_GRACE) <= now {
                left.push(*file_idx);
            }
        }
        left
    }

    fn active_playback_permits(&self) -> usize {
        self.direct_permits.values().sum()
    }

    fn foreground_permits_of(&self, file_idx: usize) -> usize {
        self.watched
            .get(&file_idx)
            .and_then(|file| self.foreground_permits.get(&file.generation))
            .copied()
            .unwrap_or(0)
    }

    fn hls_is_active(&self, now: Instant) -> bool {
        self.watched.values().any(|file| file.hls_is_active(now))
    }

    fn has_activity(&self, now: Instant) -> bool {
        self.active_playback_permits() > 0 || self.metadata_permits > 0 || self.hls_is_active(now)
    }

    fn schedule_idle_if_needed(&mut self, now: Instant) {
        if self.has_activity(now) {
            self.idle_deadline = None;
            return;
        }

        self.idle_deadline = Some(
            self.watched
                .values()
                .filter_map(|file| file.hls_last_activity)
                .max()
                .map(|last| last + HLS_ACTIVITY_TTL)
                .unwrap_or(now + IDLE_PAUSE_GRACE)
                .max(now),
        );
    }

    fn select(
        &mut self,
        file_idx: usize,
        native_priority: i32,
        direct_permit: bool,
        hls_activity: bool,
        network_required: bool,
        foreground: bool,
    ) -> Selection {
        let now = Instant::now();
        let subordinate =
            direct_permit && !foreground && self.foreground_permits_of(file_idx) > 0;
        let mut released = Vec::new();
        let changed = !self.watched.contains_key(&file_idx);
        if changed {
            // Changing episode: the one left gives way at once. What somebody else is watching
            // goes on.
            let left = self
                .watched
                .iter()
                .filter(|(_, file)| !self.file_is_active(file, now))
                .map(|(left, _)| *left)
                .collect::<Vec<_>>();
            for left in left {
                released.extend(self.drop_file(left, now));
            }
            self.generation = self.generation.saturating_add(1);
            self.watched.insert(
                file_idx,
                WatchedFile {
                    generation: self.generation,
                    priority: native_priority,
                    first_piece: None,
                    hls_last_activity: None,
                    idle_deadline: None,
                    since: now,
                    cancellation: CancellationToken::new(),
                },
            );
        }
        let alone = self.watched.len() == 1;
        let file = self
            .watched
            .get_mut(&file_idx)
            .expect("the selected file is watched");
        // Whoever is already reading the file goes on when only its priority changes.
        let activate = changed || file.priority != native_priority;
        file.priority = native_priority;
        file.idle_deadline = None;
        if hls_activity {
            file.hls_last_activity = Some(now);
        }
        let generation = file.generation;
        let cancellation = file.cancellation.clone();

        if direct_permit {
            *self.direct_permits.entry(generation).or_default() += 1;
            if foreground {
                *self.foreground_permits.entry(generation).or_default() += 1;
            }
        }
        // A complete file is a local-only read. Preserve PausedIdle so repeated
        // MPV Range opens do not manufacture a pause/resume lifecycle or wait
        // for an alert libtorrent will not emit for an already-paused torrent.
        if network_required {
            self.phase = LibtorrentNetworkPhase::Active;
        }
        self.idle_deadline = None;

        Selection {
            generation,
            cancellation,
            changed,
            activate,
            alone,
            subordinate,
            released,
        }
    }

    fn begin_pause(&mut self) -> u64 {
        self.generation = self.generation.saturating_add(1);
        for file in std::mem::take(&mut self.watched).into_values() {
            // A complete file goes on being read from the disk.
            if file.priority > 0 {
                file.cancellation.cancel();
            }
        }
        self.priority_windows.clear_tracking();
        self.idle_deadline = None;
        self.phase = LibtorrentNetworkPhase::PausePending;
        self.generation
    }

    fn begin_background(&mut self) -> u64 {
        let generation = self.begin_pause();
        self.phase = LibtorrentNetworkPhase::Background;
        generation
    }

    fn keep_active_for_seeding(&mut self, generation: u64) {
        if self.generation == generation && self.phase == LibtorrentNetworkPhase::PausePending {
            self.phase = LibtorrentNetworkPhase::Active;
        }
    }
}

struct Selection {
    generation: u64,
    cancellation: CancellationToken,
    /// The file was not being watched yet.
    changed: bool,
    /// The file is new or its priority changed.
    activate: bool,
    /// No other file of the torrent is being watched.
    alone: bool,
    subordinate: bool,
    /// Windows of the files left, still to be undone in libtorrent.
    released: Vec<PiecePriorityChange>,
}

#[derive(Debug, Clone, Copy)]
struct PauseStatusSnapshot {
    is_paused: bool,
    num_peers: i32,
    total_downloaded: i64,
    total_uploaded: i64,
    download_rate: i32,
    upload_rate: i32,
}

#[derive(Default)]
struct PauseSilenceTracker {
    stable_since: Option<Instant>,
    total_downloaded: i64,
    total_uploaded: i64,
}

impl PauseSilenceTracker {
    fn observe(&mut self, status: PauseStatusSnapshot, now: Instant) -> bool {
        if !status.is_paused || status.num_peers != 0 {
            self.stable_since = None;
            return false;
        }

        let totals_changed = self.stable_since.is_some()
            && (self.total_downloaded != status.total_downloaded
                || self.total_uploaded != status.total_uploaded);
        if self.stable_since.is_none() || totals_changed {
            self.stable_since = Some(now);
            self.total_downloaded = status.total_downloaded;
            self.total_uploaded = status.total_uploaded;
            return false;
        }

        now.duration_since(self.stable_since.expect("stable timestamp initialized"))
            >= PAUSE_QUIET_CONFIRMATION
    }
}

enum PlaybackCommand {
    ReplacePriorityWindow {
        info_hash: String,
        file_idx: usize,
        generation: u64,
        stream_id: usize,
        assignments: Vec<LibtorrentPiecePriority>,
    },
    ReleasePlayback {
        info_hash: String,
        file_idx: usize,
        generation: u64,
        stream_id: usize,
        foreground: bool,
    },
    ReleaseMetadata {
        info_hash: String,
        generation: u64,
    },
    SeedingEnabled(bool),
    PieceVerified {
        info_hash: String,
        piece: i32,
    },
    PieceInvalidated {
        info_hash: String,
        piece: i32,
    },
}

pub(crate) struct LibtorrentPlaybackCoordinator {
    session: Arc<RwLock<libtorrent_sys::LibtorrentSession>>,
    alerts: Arc<LibtorrentAlertHub>,
    entries: Mutex<HashMap<String, Arc<TorrentPlaybackEntry>>>,
    command_tx: mpsc::UnboundedSender<PlaybackCommand>,
    seeding_enabled: AtomicBool,
    storage_mode: LibtorrentStorageMode,
    config: crate::backend::BackendConfig,
    /// Bytes per second for all the background downloads together; 0 = they stop on leaving.
    background_speed: AtomicI32,
    /// Download limit of each torrent in the background; the others have none.
    download_limits: SyncRwLock<HashMap<String, i32>>,
}

impl LibtorrentPlaybackCoordinator {
    pub(crate) fn new(
        session: Arc<RwLock<libtorrent_sys::LibtorrentSession>>,
        alerts: Arc<LibtorrentAlertHub>,
        storage_mode: LibtorrentStorageMode,
        config: crate::backend::BackendConfig,
    ) -> Arc<Self> {
        let (command_tx, command_rx) = mpsc::unbounded_channel();
        let coordinator = Arc::new(Self {
            session,
            alerts,
            entries: Mutex::new(HashMap::new()),
            command_tx,
            seeding_enabled: AtomicBool::new(true),
            storage_mode,
            background_speed: AtomicI32::new(speed_limit(
                config.speed_profile.bt_download_speed_soft_limit,
            )),
            download_limits: SyncRwLock::new(HashMap::new()),
            config,
        });
        Self::spawn_worker(&coordinator, command_rx);
        coordinator
    }

    fn spawn_worker(
        coordinator: &Arc<Self>,
        mut command_rx: mpsc::UnboundedReceiver<PlaybackCommand>,
    ) {
        let coordinator = Arc::downgrade(coordinator);
        tokio::spawn(async move {
            let mut interval = tokio::time::interval(Duration::from_secs(1));
            loop {
                tokio::select! {
                    _ = interval.tick() => {
                        let Some(coordinator) = coordinator.upgrade() else {
                            return;
                        };
                        coordinator.pause_due_torrents().await;
                        coordinator.share_background_speed().await;
                    }
                    command = command_rx.recv() => {
                        let Some(command) = command else {
                            return;
                        };
                        let Some(coordinator) = coordinator.upgrade() else {
                            return;
                        };
                        coordinator.handle_command(command).await;
                    }
                }
            }
        });
    }

    pub(crate) fn alerts(&self) -> &Arc<LibtorrentAlertHub> {
        &self.alerts
    }

    async fn entry(&self, info_hash: &str) -> Arc<TorrentPlaybackEntry> {
        let info_hash = info_hash.to_lowercase();
        let mut entries = self.entries.lock().await;
        entries
            .entry(info_hash)
            .or_insert_with(|| Arc::new(TorrentPlaybackEntry::new()))
            .clone()
    }

    pub(crate) async fn register_torrent(&self, info_hash: &str) {
        let _ = self.entry(info_hash).await;
    }

    pub(crate) fn observe_piece_verified(&self, info_hash: &str, piece: i32) {
        let _ = self.command_tx.send(PlaybackCommand::PieceVerified {
            info_hash: info_hash.to_lowercase(),
            piece,
        });
    }

    pub(crate) fn observe_piece_invalidated(&self, info_hash: &str, piece: i32) {
        let _ = self.command_tx.send(PlaybackCommand::PieceInvalidated {
            info_hash: info_hash.to_lowercase(),
            piece,
        });
    }

    pub(crate) async fn remove_torrent(&self, info_hash: &str) {
        let info_hash = info_hash.to_lowercase();
        if let Some(entry) = self.entries.lock().await.remove(&info_hash) {
            for file in entry.state.lock().await.watched.values() {
                file.cancellation.cancel();
            }
        }
        self.download_limits.write().remove(&info_hash);
        self.alerts.remove_torrent(&info_hash);
    }

    pub(crate) fn set_background_speed(&self, bytes_per_sec: f64) {
        self.background_speed
            .store(speed_limit(bytes_per_sec), Ordering::Relaxed);
    }

    /// Limit the session monitor must keep on a torrent.
    pub(crate) fn download_limit(&self, info_hash: &str) -> i32 {
        self.download_limits
            .read()
            .get(info_hash)
            .copied()
            .unwrap_or(NO_DOWNLOAD_LIMIT)
    }

    pub(crate) async fn is_in_background(&self, info_hash: &str) -> bool {
        let entry = self.entries.lock().await.get(&info_hash.to_lowercase()).cloned();
        match entry {
            Some(entry) => entry.state.lock().await.phase == LibtorrentNetworkPhase::Background,
            None => false,
        }
    }

    /// Completes a file without anyone watching it, because the user asked for it.
    pub(crate) async fn download_in_background(
        self: &Arc<Self>,
        info_hash: &str,
        file_idx: usize,
    ) -> Result<()> {
        let info_hash = info_hash.to_lowercase();
        self.metadata_layout(&info_hash)
            .await?
            .files
            .get(file_idx)
            .ok_or_else(|| anyhow!("File index {file_idx} out of range"))?;
        let entry = self.entry(&info_hash).await;
        let mut state = entry.state.lock().await;
        state.background.insert(file_idx);
        state.background_asked = true;
        if !state.has_activity(Instant::now()) {
            // The worker starts it on its next turn.
            state.idle_deadline = Some(Instant::now());
        }
        Ok(())
    }

    pub(crate) async fn stop_background(self: &Arc<Self>, info_hash: &str) -> Result<()> {
        let info_hash = info_hash.to_lowercase();
        let entry = self.entry(&info_hash).await;
        let generation = {
            let mut state = entry.state.lock().await;
            state.background.clear();
            state.background_asked = false;
            if state.phase != LibtorrentNetworkPhase::Background {
                return Ok(());
            }
            state.begin_pause()
        };
        self.perform_pause(&info_hash, &entry, generation, true)
            .await
    }

    fn goes_on_in_background(&self, state: &TorrentPlaybackState) -> bool {
        matches!(self.storage_mode, LibtorrentStorageMode::DiskBacked)
            && !state.background.is_empty()
            && (state.background_asked || self.background_speed.load(Ordering::Relaxed) > 0)
    }

    /// Nobody is watching this torrent any more: files left half way go on at the background
    /// speed, and without any the torrent is paused.
    async fn leave_playback(
        self: &Arc<Self>,
        info_hash: &str,
        entry: &Arc<TorrentPlaybackEntry>,
        generation: u64,
        background: bool,
    ) -> Result<()> {
        if !background {
            return self.perform_pause(info_hash, entry, generation, true).await;
        }
        let started = self.start_background(info_hash, entry, generation).await;
        if started.is_err() {
            let mut state = entry.state.lock().await;
            if state.generation == generation {
                state.phase = LibtorrentNetworkPhase::PausedIdle;
                state.idle_deadline = Some(Instant::now() + BACKGROUND_RETRY_DELAY);
            }
        }
        match started {
            Ok(true) => Ok(()),
            Ok(false) => self.perform_pause(info_hash, entry, generation, true).await,
            Err(error) => {
                tracing::warn!(info_hash = %info_hash, generation, %error, "Failed to go on with the download in the background");
                Ok(())
            }
        }
    }

    /// Returns false when every file was completed meanwhile.
    async fn start_background(
        &self,
        info_hash: &str,
        entry: &TorrentPlaybackEntry,
        generation: u64,
    ) -> Result<bool> {
        let _operation = entry.operation.lock().await;
        let layout = entry
            .layout
            .get()
            .ok_or_else(|| anyhow!("Torrent without metadata"))?;
        let Some(files) = self
            .unfinished_background(info_hash, entry, layout, generation)
            .await?
        else {
            return Ok(true);
        };
        if files.is_empty() {
            return Ok(false);
        }
        let mut desired = vec![0; layout.files.len()];
        for file_idx in &files {
            desired[*file_idx] = 1;
        }
        self.download_limits
            .write()
            .insert(info_hash.to_string(), BACKGROUND_YIELD_BYTES);
        {
            let session = self.session.read().await;
            let mut handle = session
                .find_torrent(info_hash)
                .map_err(|error| anyhow!("Torrent not found: {error}"))?;
            handle.clear_piece_deadlines();
            // In order, so what was left can be watched again from where the download is.
            handle.set_sequential_download(true);
            handle.set_download_limit(BACKGROUND_YIELD_BYTES);
        }
        let priorities_changed = {
            let state = entry.state.lock().await;
            state.acknowledged_priorities.as_deref() != Some(desired.as_slice())
        };
        if priorities_changed {
            self.apply_file_priorities(info_hash, &desired).await?;
        }
        let mut state = entry.state.lock().await;
        if state.generation != generation {
            return Ok(true);
        }
        state.acknowledged_priorities = Some(desired);
        let session = self.session.read().await;
        let mut handle = session
            .find_torrent(info_hash)
            .map_err(|error| anyhow!("Torrent not found: {error}"))?;
        if handle.status().is_paused {
            handle.resume();
        }
        tracing::info!(info_hash = %info_hash, generation, ?files, "download goes on in the background");
        Ok(true)
    }

    /// Files still to be completed in the background; None when playback started meanwhile.
    async fn unfinished_background(
        &self,
        info_hash: &str,
        entry: &TorrentPlaybackEntry,
        layout: &TorrentLayout,
        generation: u64,
    ) -> Result<Option<Vec<usize>>> {
        let files = {
            let state = entry.state.lock().await;
            if state.generation != generation {
                return Ok(None);
            }
            state.background.clone()
        };
        let mut unfinished = Vec::new();
        for file_idx in files {
            if self
                .file_is_complete_with_layout(info_hash, layout, file_idx)
                .await?
            {
                entry.state.lock().await.background.remove(&file_idx);
                tracing::info!(info_hash = %info_hash, file_idx, "file left half way is complete");
            } else {
                unfinished.push(file_idx);
            }
        }
        Ok(Some(unfinished))
    }

    /// The background speed is for all of them together, and they give way to what is being
    /// watched and still downloading.
    async fn share_background_speed(&self) {
        let entries = self
            .entries
            .lock()
            .await
            .iter()
            .map(|(hash, entry)| (hash.clone(), entry.clone()))
            .collect::<Vec<_>>();
        let now = Instant::now();
        let mut watching = false;
        let mut background = Vec::new();
        for (info_hash, entry) in entries {
            let state = entry.state.lock().await;
            watching |= state.needs_network(now);
            if state.phase == LibtorrentNetworkPhase::Background {
                background.push(info_hash);
            }
        }
        if background.is_empty() {
            return;
        }
        let limit = background_limit(
            self.background_speed.load(Ordering::Relaxed),
            background.len(),
            watching,
        );
        for info_hash in background {
            if self.download_limit(&info_hash) == limit {
                continue;
            }
            self.download_limits.write().insert(info_hash.clone(), limit);
            let session = self.session.read().await;
            if let Ok(mut handle) = session.find_torrent(&info_hash) {
                handle.set_download_limit(limit);
                tracing::info!(info_hash = %info_hash, limit, watching, "background download speed");
            }
        }
    }

    pub(crate) fn set_seeding_enabled(&self, enabled: bool) {
        self.seeding_enabled.store(enabled, Ordering::Relaxed);
        let _ = self
            .command_tx
            .send(PlaybackCommand::SeedingEnabled(enabled));
    }

    pub(crate) async fn metadata_layout(
        self: &Arc<Self>,
        info_hash: &str,
    ) -> Result<Arc<TorrentLayout>> {
        let info_hash = info_hash.to_lowercase();
        let entry = self.entry(&info_hash).await;
        let layout = entry
            .layout
            .get_or_try_init(|| self.load_metadata_layout(&info_hash))
            .await?;
        Ok(layout.clone())
    }

    async fn load_metadata_layout(self: &Arc<Self>, info_hash: &str) -> Result<Arc<TorrentLayout>> {
        let _permit = self.acquire_metadata(info_hash).await?;
        let mut receiver = self.alerts.subscribe(info_hash);
        let started = Instant::now();
        loop {
            if let Some(layout) = self.query_layout(info_hash).await? {
                tracing::info!(
                    info_hash = %info_hash,
                    elapsed_ms = started.elapsed().as_millis() as u64,
                    file_count = layout.files.len(),
                    file_count_bucket = file_count_bucket(layout.files.len()),
                    torrent_layout = if layout.files.len() > 1 { "multi" } else { "single" },
                    storage_mode = ?self.storage_mode,
                    stage = "metadata_ready",
                    "libtorrent playback startup stage"
                );
                return Ok(layout);
            }

            let remaining = METADATA_TIMEOUT
                .checked_sub(started.elapsed())
                .ok_or_else(|| anyhow!("Timeout waiting for torrent metadata (30s)"))?;
            let received = tokio::time::timeout(remaining, receiver.recv())
                .await
                .map_err(|_| anyhow!("Timeout waiting for torrent metadata (30s)"))?;
            match received {
                Ok(alert)
                    if alert.alert_type == libtorrent_sys::get_metadata_received_alert_type() => {}
                Ok(alert) if alert.alert_type == libtorrent_sys::get_file_error_alert_type() => {
                    return Err(anyhow!("Torrent metadata file error: {}", alert.message));
                }
                Ok(_) | Err(broadcast::error::RecvError::Lagged(_)) => {}
                Err(broadcast::error::RecvError::Closed) => {
                    return Err(anyhow!("Libtorrent alert channel closed"));
                }
            }
        }
    }

    async fn query_layout(&self, info_hash: &str) -> Result<Option<Arc<TorrentLayout>>> {
        let session = self.session.read().await;
        let handle = session
            .find_torrent(info_hash)
            .map_err(|error| anyhow!("Torrent not found: {error}"))?;
        if !handle.status().has_metadata {
            return Ok(None);
        }
        let piece_length = handle.piece_length().max(0) as u64;
        let files = Arc::<[libtorrent_sys::FileInfo]>::from(handle.files());
        let completion = files
            .iter()
            .map(|file| (file.size <= 0 || file.downloaded >= file.size).then_some(true))
            .collect();
        Ok(Some(Arc::new(TorrentLayout {
            files,
            piece_length,
            completion: SyncRwLock::new(completion),
        })))
    }

    async fn acquire_metadata(
        self: &Arc<Self>,
        info_hash: &str,
    ) -> Result<LibtorrentMetadataPermit> {
        let entry = self.entry(info_hash).await;
        let _operation = entry.operation.lock().await;
        let session = self.session.read().await;
        let mut handle = session
            .find_torrent(info_hash)
            .map_err(|error| anyhow!("Torrent not found: {error}"))?;
        let status = handle.status();
        let generation = {
            let mut state = entry.state.lock().await;
            state.metadata_permits = state.metadata_permits.saturating_add(1);
            if !status.has_metadata {
                state.phase = LibtorrentNetworkPhase::Active;
            }
            state.idle_deadline = None;
            state.generation
        };

        let permit = LibtorrentMetadataPermit {
            info_hash: info_hash.to_string(),
            generation,
            command_tx: self.command_tx.clone(),
        };

        if status.has_metadata {
            return Ok(permit);
        }

        let should_announce = {
            let mut state = entry.state.lock().await;
            let should_announce = !state.metadata_announced;
            state.metadata_announced = true;
            should_announce
        };
        if status.is_paused {
            handle.resume();
            tracing::info!(
                info_hash = %info_hash,
                generation,
                stage = "resume_requested",
                reason = "metadata",
                "libtorrent playback startup stage"
            );
        }
        if should_announce {
            handle.force_reannounce_with_flags(true, false);
            handle.force_dht_announce();
        }
        drop(session);
        Ok(permit)
    }

    pub(crate) async fn start_playback(
        self: &Arc<Self>,
        handle: &LibtorrentTorrentHandle,
        start: LibtorrentPlaybackStart,
    ) -> Result<LibtorrentPlaybackPermit> {
        let info_hash = handle.info_hash.to_lowercase();
        let layout = self.metadata_layout(&info_hash).await?;
        layout
            .files
            .get(start.file_idx)
            .ok_or_else(|| anyhow!("File index {} out of range", start.file_idx))?;
        let complete = self
            .file_is_complete_with_layout(&info_hash, &layout, start.file_idx)
            .await?;
        let requested_native_priority = if complete {
            0
        } else if matches!(
            start.intent,
            PlaybackIntent::DownloadFull | PlaybackIntent::DownloadRange
        ) {
            7
        } else {
            1
        };
        let foreground = !matches!(
            start.intent,
            PlaybackIntent::InternalProbe | PlaybackIntent::Background
        );
        let entry = self.entry(&info_hash).await;
        let selection = {
            let mut state = entry.state.lock().await;
            if state.reads_only_the_disk(start.file_idx, complete) {
                return Ok(LibtorrentPlaybackPermit {
                    info_hash: info_hash.clone(),
                    file_idx: start.file_idx,
                    generation: state.generation,
                    stream_id: start.stream_id,
                    cancellation: CancellationToken::new(),
                    command_tx: self.command_tx.clone(),
                    foreground,
                    subordinate: true,
                    released: true,
                });
            }
            let native_priority = match state.watched.get(&start.file_idx) {
                Some(file) if !foreground && state.foreground_permits_of(start.file_idx) > 0 => {
                    file.priority
                }
                _ => requested_native_priority,
            };
            state.select(
                start.file_idx,
                native_priority,
                true,
                false,
                !complete || self.seeding_enabled.load(Ordering::Relaxed),
                foreground,
            )
        };
        let permit = LibtorrentPlaybackPermit {
            info_hash: info_hash.clone(),
            file_idx: start.file_idx,
            generation: selection.generation,
            stream_id: start.stream_id,
            cancellation: selection.cancellation.clone(),
            command_tx: self.command_tx.clone(),
            foreground,
            subordinate: selection.subordinate,
            released: false,
        };

        if let Err(error) = self
            .activate_selection(&info_hash, &entry, &layout, &start, &selection, complete)
            .await
        {
            drop(permit);
            return Err(error);
        }
        Ok(permit)
    }

    pub(crate) async fn refresh_hls(
        self: &Arc<Self>,
        handle: &LibtorrentTorrentHandle,
        file_idx: usize,
        source: &'static str,
    ) -> Result<u64> {
        let info_hash = handle.info_hash.to_lowercase();
        let layout = self.metadata_layout(&info_hash).await?;
        layout
            .files
            .get(file_idx)
            .ok_or_else(|| anyhow!("File index {file_idx} out of range"))?;
        let complete = self
            .file_is_complete_with_layout(&info_hash, &layout, file_idx)
            .await?;
        let native_priority = if complete { 0 } else { 1 };
        let entry = self.entry(&info_hash).await;
        let selection = {
            let mut state = entry.state.lock().await;
            if state.reads_only_the_disk(file_idx, complete) {
                return Ok(state.generation);
            }
            state.select(
                file_idx,
                native_priority,
                false,
                true,
                !complete || self.seeding_enabled.load(Ordering::Relaxed),
                false,
            )
        };
        if !selection.activate {
            tracing::debug!(
                info_hash = %info_hash,
                file_idx,
                generation = selection.generation,
                source,
                "HLS playback activity refreshed without native activation"
            );
            return Ok(selection.generation);
        }

        let start = LibtorrentPlaybackStart {
            file_idx,
            stream_id: HLS_PRIORITY_STREAM_ID,
            start_offset: 0,
            priority: 1,
            intent: PlaybackIntent::HlsInitial,
            bitrate_bytes_per_sec: None,
            source,
        };
        self.activate_selection(&info_hash, &entry, &layout, &start, &selection, complete)
            .await?;
        Ok(selection.generation)
    }

    pub(crate) async fn end_hls(
        self: &Arc<Self>,
        info_hash: &str,
        file_idx: usize,
        reason: &'static str,
    ) -> Result<()> {
        let info_hash = info_hash.to_lowercase();
        let entry = self.entry(&info_hash).await;
        let now = Instant::now();
        let mut state = entry.state.lock().await;
        let Some(file) = state.watched.get_mut(&file_idx) else {
            return Ok(());
        };
        // Somebody else may be watching the same file, and shows it well within this time. The
        // worker then stops the file, or sends it to the background.
        file.hls_last_activity = None;
        file.idle_deadline = Some(now + IDLE_PAUSE_GRACE);
        state.schedule_idle_if_needed(now);
        tracing::info!(
            info_hash = %info_hash,
            file_idx,
            reason,
            "HLS playback ended"
        );
        Ok(())
    }

    pub(crate) async fn is_file_complete(
        self: &Arc<Self>,
        info_hash: &str,
        file_idx: usize,
    ) -> bool {
        let Ok(layout) = self.metadata_layout(info_hash).await else {
            return false;
        };
        if layout.files.get(file_idx).is_none() {
            return false;
        }
        self.file_is_complete_with_layout(info_hash, &layout, file_idx)
            .await
            .unwrap_or(false)
    }

    async fn file_is_complete_with_layout(
        &self,
        info_hash: &str,
        layout: &TorrentLayout,
        file_idx: usize,
    ) -> Result<bool> {
        if let Some(complete) = layout.completion.read().get(file_idx).copied().flatten() {
            return Ok(complete);
        }
        let file = layout
            .files
            .get(file_idx)
            .ok_or_else(|| anyhow!("File index {file_idx} out of range"))?;
        let session = self.session.read().await;
        let handle = session
            .find_torrent(info_hash)
            .map_err(|error| anyhow!("Torrent not found: {error}"))?;
        let presence = handle.piece_presence(file.first_piece, file.last_piece);
        let expected = usize::try_from(file.last_piece - file.first_piece + 1).unwrap_or(0);
        let complete = presence.len() == expected && presence.iter().all(|present| *present != 0);
        if let Some(cached) = layout.completion.write().get_mut(file_idx) {
            *cached = Some(complete);
        }
        Ok(complete)
    }

    async fn activate_selection(
        self: &Arc<Self>,
        info_hash: &str,
        entry: &Arc<TorrentPlaybackEntry>,
        layout: &TorrentLayout,
        start: &LibtorrentPlaybackStart,
        selection: &Selection,
        complete: bool,
    ) -> Result<()> {
        let activation_started = Instant::now();
        let operation = entry.operation.lock().await;
        if !self
            .selection_is_current(entry, start.file_idx, selection.generation)
            .await
        {
            tracing::info!(
                info_hash = %info_hash,
                file_idx = start.file_idx,
                generation = selection.generation,
                stage = "stale_operation_skipped",
                "libtorrent playback startup stage"
            );
            return Err(anyhow!("Playback request was superseded by a newer file"));
        }

        if selection.subordinate {
            tracing::debug!(
                info_hash = %info_hash,
                file_idx = start.file_idx,
                generation = selection.generation,
                intent = ?start.intent,
                "background reader joined active generation without native activation"
            );
            return Ok(());
        }

        if selection.changed {
            self.apply_piece_priority_changes(info_hash, &[], &selection.released)
                .await?;
            let session = self.session.read().await;
            let mut handle = session
                .find_torrent(info_hash)
                .map_err(|error| anyhow!("Torrent not found: {error}"))?;
            if selection.alone {
                handle.clear_piece_deadlines();
            }
            if self.download_limits.write().remove(info_hash).is_some() {
                handle.set_download_limit(NO_DOWNLOAD_LIMIT);
            }
        }

        let desired = entry
            .state
            .lock()
            .await
            .file_priorities(layout.files.len())?;
        let local_fast_path = complete && !self.seeding_enabled.load(Ordering::Relaxed) && {
            let state = entry.state.lock().await;
            state.phase == LibtorrentNetworkPhase::PausedIdle
                && state.acknowledged_priorities.as_deref() == Some(desired.as_slice())
        };
        if local_fast_path {
            tracing::debug!(
                info_hash = %info_hash,
                file_idx = start.file_idx,
                generation = selection.generation,
                elapsed_ms = activation_started.elapsed().as_millis() as u64,
                source = start.source,
                "serving complete libtorrent file through paused local fast path"
            );
            return Ok(());
        }
        let priorities_changed = {
            let state = entry.state.lock().await;
            state.acknowledged_priorities.as_deref() != Some(desired.as_slice())
        };
        if priorities_changed {
            self.apply_watched_priorities(info_hash, entry, desired)
                .await?;
            if !self
                .selection_is_current(entry, start.file_idx, selection.generation)
                .await
            {
                tracing::info!(
                    info_hash = %info_hash,
                    file_idx = start.file_idx,
                    generation = selection.generation,
                    stage = "stale_operation_skipped",
                    "libtorrent playback startup stage"
                );
                return Err(anyhow!(
                    "Playback request was superseded during priority update"
                ));
            }
        }

        if complete {
            drop(operation);
            let pause = {
                let state = entry.state.lock().await;
                (!state.is_downloading()).then_some(state.generation)
            };
            if let Some(generation) = pause
                && !self.seeding_enabled.load(Ordering::Relaxed)
            {
                self.perform_pause(info_hash, entry, generation, false)
                    .await?;
            }
            tracing::debug!(
                info_hash = %info_hash,
                file_idx = start.file_idx,
                generation = selection.generation,
                complete,
                elapsed_ms = activation_started.elapsed().as_millis() as u64,
                source = start.source,
                "libtorrent complete file selected without resume"
            );
            return Ok(());
        }

        let first_piece = self
            .apply_hot_window(info_hash, entry, layout, start, selection.generation)
            .await?;
        {
            let mut state = entry.state.lock().await;
            let Some(file) = state
                .watched
                .get_mut(&start.file_idx)
                .filter(|file| file.generation == selection.generation)
            else {
                tracing::info!(
                    info_hash = %info_hash,
                    file_idx = start.file_idx,
                    generation = selection.generation,
                    stage = "stale_operation_skipped",
                    "libtorrent playback startup stage"
                );
                return Err(anyhow!(
                    "Playback request was superseded while applying its hot window"
                ));
            };
            file.first_piece = Some(first_piece);
        }
        let session = self.session.read().await;
        let mut native_handle = session
            .find_torrent(info_hash)
            .map_err(|error| anyhow!("Torrent not found: {error}"))?;
        let state = entry.state.lock().await;
        if !state.is_watched(start.file_idx, selection.generation) {
            tracing::info!(
                info_hash = %info_hash,
                file_idx = start.file_idx,
                generation = selection.generation,
                stage = "stale_operation_skipped",
                "libtorrent playback startup stage"
            );
            return Err(anyhow!("Playback request was superseded before resume"));
        }
        let status = native_handle.status();
        if status.num_peers > 0 {
            tracing::info!(
                info_hash = %info_hash,
                file_idx = start.file_idx,
                generation = selection.generation,
                peers = status.num_peers,
                elapsed_ms = activation_started.elapsed().as_millis() as u64,
                stage = "first_peer",
                "libtorrent playback startup stage"
            );
        }
        let first_piece_present = native_handle.have_piece(first_piece);
        if status.is_paused {
            native_handle.resume();
            tracing::info!(
                info_hash = %info_hash,
                file_idx = start.file_idx,
                generation = selection.generation,
                elapsed_ms = activation_started.elapsed().as_millis() as u64,
                stage = "resume_requested",
                "libtorrent playback startup stage"
            );
        }
        if selection.changed {
            native_handle.force_reannounce_with_flags(true, false);
            native_handle.force_dht_announce();
        }
        drop(state);
        drop(session);

        if first_piece_present {
            if let Some(file) = entry.state.lock().await.watched.get_mut(&start.file_idx) {
                file.first_piece = None;
            }
            tracing::info!(
                info_hash = %info_hash,
                file_idx = start.file_idx,
                generation = selection.generation,
                piece = first_piece,
                elapsed_ms = activation_started.elapsed().as_millis() as u64,
                stage = "first_piece_verified",
                "libtorrent playback startup stage"
            );
        }

        if selection.changed {
            self.schedule_emergency_reannounce(
                info_hash.to_string(),
                start.file_idx,
                first_piece,
                selection.generation,
                selection.cancellation.clone(),
            );
        }
        Ok(())
    }

    async fn selection_is_current(
        &self,
        entry: &TorrentPlaybackEntry,
        file_idx: usize,
        generation: u64,
    ) -> bool {
        entry
            .state
            .lock()
            .await
            .is_watched(file_idx, generation)
    }

    /// Sets the priorities of the watched files, and again the windows of who is reading them.
    async fn apply_watched_priorities(
        &self,
        info_hash: &str,
        entry: &TorrentPlaybackEntry,
        desired: Vec<i32>,
    ) -> Result<()> {
        self.apply_file_priorities(info_hash, &desired).await?;
        let windows = {
            let mut state = entry.state.lock().await;
            state.acknowledged_priorities = Some(desired);
            state.priority_windows.in_force()
        };
        self.apply_piece_priority_changes(info_hash, &[], &windows)
            .await
    }

    /// Stops the download of files nobody watches any more, while others go on.
    async fn stop_files_left(
        &self,
        info_hash: &str,
        entry: &TorrentPlaybackEntry,
        released: Vec<PiecePriorityChange>,
    ) -> Result<()> {
        let _operation = entry.operation.lock().await;
        let Some(layout) = entry.layout.get() else {
            return Ok(());
        };
        let (desired, unchanged, baselines) = {
            let state = entry.state.lock().await;
            if state.phase != LibtorrentNetworkPhase::Active {
                return Ok(());
            }
            let desired = state.file_priorities(layout.files.len())?;
            let unchanged = state.acknowledged_priorities.as_deref() == Some(desired.as_slice());
            (desired, unchanged, state.baselines(Some(layout)))
        };
        self.apply_piece_priority_changes(info_hash, &baselines, &released)
            .await?;
        if unchanged {
            return Ok(());
        }
        self.apply_watched_priorities(info_hash, entry, desired).await
    }

    async fn apply_file_priorities(&self, info_hash: &str, priorities: &[i32]) -> Result<()> {
        let submitted = Instant::now();
        {
            let session = self.session.read().await;
            let handle = session
                .find_torrent(info_hash)
                .map_err(|error| anyhow!("Torrent not found: {error}"))?;
            if handle.status().is_seeding {
                // Libtorrent documents file-priority changes as no-ops for a
                // seed. A normal pause still makes the torrent network-silent,
                // so avoid waiting two seconds for an alert that cannot exist.
                tracing::debug!(
                    info_hash = %info_hash,
                    file_count = priorities.len(),
                    stage = "bulk_priority_skipped_seed",
                    "Skipped file-priority update for complete torrent"
                );
                return Ok(());
            }
        }
        let mut receiver = self.alerts.subscribe(info_hash);
        {
            let session = self.session.read().await;
            let mut handle = session
                .find_torrent(info_hash)
                .map_err(|error| anyhow!("Torrent not found: {error}"))?;
            handle.set_file_priorities(priorities);
        }
        tracing::info!(
            info_hash = %info_hash,
            file_count = priorities.len(),
            elapsed_ms = submitted.elapsed().as_millis() as u64,
            stage = "bulk_priority_submitted",
            "libtorrent playback startup stage"
        );

        let deadline = Instant::now() + FILE_PRIORITY_ACK_TIMEOUT;
        let file_priority_alert_type = libtorrent_sys::get_file_prio_alert_type();
        let file_error_alert_type = libtorrent_sys::get_file_error_alert_type();
        loop {
            let alert = tokio::time::timeout_at(deadline, receiver.recv()).await;
            match alert {
                Ok(Ok(alert)) if alert.alert_type == file_error_alert_type => {
                    return Err(anyhow!("Libtorrent file priority error: {}", alert.message));
                }
                Ok(Ok(alert)) if alert.alert_type == file_priority_alert_type => {
                    if self.file_priorities_match(info_hash, priorities).await? {
                        tracing::info!(
                            info_hash = %info_hash,
                            elapsed_ms = submitted.elapsed().as_millis() as u64,
                            stage = "file_priority_acknowledged",
                            "libtorrent playback startup stage"
                        );
                        return Ok(());
                    }
                }
                Ok(Ok(_)) | Ok(Err(broadcast::error::RecvError::Lagged(_))) => {}
                Ok(Err(broadcast::error::RecvError::Closed)) => {
                    return Err(anyhow!("Libtorrent alert channel closed"));
                }
                Err(_) => {
                    if self.file_priorities_match(info_hash, priorities).await? {
                        tracing::warn!(
                            info_hash = %info_hash,
                            elapsed_ms = submitted.elapsed().as_millis() as u64,
                            stage = "file_priority_verified_after_alert_timeout",
                            "libtorrent playback startup stage"
                        );
                        return Ok(());
                    }
                    return Err(anyhow!(
                        "Libtorrent file priorities did not match after acknowledgement timeout"
                    ));
                }
            }
        }
    }

    async fn file_priorities_match(&self, info_hash: &str, expected: &[i32]) -> Result<bool> {
        let session = self.session.read().await;
        let handle = session
            .find_torrent(info_hash)
            .map_err(|error| anyhow!("Torrent not found: {error}"))?;
        Ok(handle.get_file_priorities() == expected)
    }

    async fn apply_hot_window(
        &self,
        info_hash: &str,
        entry: &TorrentPlaybackEntry,
        layout: &TorrentLayout,
        start: &LibtorrentPlaybackStart,
        generation: u64,
    ) -> Result<i32> {
        let file = layout
            .files
            .get(start.file_idx)
            .ok_or_else(|| anyhow!("File index {} out of range", start.file_idx))?;
        if layout.piece_length == 0 {
            return Err(anyhow!("Torrent piece length is zero"));
        }
        let file_offset = file.offset.max(0) as u64;
        let start_offset = start.start_offset.min(file.size.max(0) as u64);
        let first_piece = ((file_offset + start_offset) / layout.piece_length) as i32;

        let session = self.session.read().await;
        let mut handle = session
            .find_torrent(info_hash)
            .map_err(|error| anyhow!("Torrent not found: {error}"))?;
        handle.set_sequential_download(false);
        let status = handle.status();
        let native_memory = if matches!(self.storage_mode, LibtorrentStorageMode::MemoryOnly) {
            libtorrent_sys::memory_storage_stats().total_bytes
        } else {
            0
        };
        let memory_pressure = if self.config.cache.size > 0
            && native_memory >= self.config.cache.size.saturating_mul(80) / 100
        {
            MemoryPressure::High
        } else {
            MemoryPressure::Normal
        };
        let decision = PlaybackPriorityPolicy::decide(PriorityContext {
            intent: start.intent,
            current_piece: first_piece,
            first_piece: file.first_piece,
            last_piece: file.last_piece,
            piece_length: layout.piece_length,
            file_size: file.size.max(0) as u64,
            bitrate_bytes_per_sec: start.bitrate_bytes_per_sec,
            download_rate_bytes_per_sec: status.download_rate.max(0) as u64,
            peers: status.num_peers.max(0) as u64,
            cache_size_bytes: self.config.cache.size,
            memory_pressure,
            consecutive_waits: 0,
            first_byte_sent: false,
        });
        let assignments = decision
            .assignments
            .into_iter()
            .filter(|assignment| {
                assignment.piece_idx >= file.first_piece && assignment.piece_idx <= file.last_piece
            })
            .map(|assignment| LibtorrentPiecePriority {
                piece: assignment.piece_idx,
                priority: assignment.piece_priority,
                deadline_ms: if matches!(
                    start.intent,
                    PlaybackIntent::InternalProbe | PlaybackIntent::Background
                ) {
                    None
                } else {
                    Some(assignment.deadline)
                },
            })
            .collect::<Vec<_>>();
        drop(session);
        self.replace_priority_window_locked(
            info_hash,
            entry,
            start.file_idx,
            generation,
            start.stream_id,
            assignments,
        )
        .await?;
        tracing::info!(
            info_hash = %info_hash,
            file_idx = start.file_idx,
            generation,
            piece = first_piece,
            intent = ?start.intent,
            source = start.source,
            "libtorrent hot playback window applied"
        );
        Ok(first_piece)
    }

    async fn replace_priority_window_locked(
        &self,
        info_hash: &str,
        entry: &TorrentPlaybackEntry,
        file_idx: usize,
        generation: u64,
        stream_id: usize,
        assignments: Vec<LibtorrentPiecePriority>,
    ) -> Result<bool> {
        let (baselines, changes) = {
            let mut state = entry.state.lock().await;
            if !state.is_watched(file_idx, generation) {
                return Ok(false);
            }
            let baselines = state.baselines(entry.layout.get());
            let changes = state
                .priority_windows
                .replace((file_idx, stream_id), assignments);
            (baselines, changes)
        };
        self.apply_piece_priority_changes(info_hash, &baselines, &changes)
            .await?;
        Ok(true)
    }

    async fn apply_piece_priority_changes(
        &self,
        info_hash: &str,
        baselines: &[(i32, i32, i32)],
        changes: &[PiecePriorityChange],
    ) -> Result<()> {
        if changes.is_empty() {
            return Ok(());
        }

        let session = self.session.read().await;
        let mut handle = session
            .find_torrent(info_hash)
            .map_err(|error| anyhow!("Torrent not found: {error}"))?;
        for change in changes {
            match change {
                PiecePriorityChange::Reset(piece)
                | PiecePriorityChange::Apply(LibtorrentPiecePriority {
                    piece,
                    deadline_ms: None,
                    ..
                }) => handle.reset_piece_deadline(*piece),
                PiecePriorityChange::Apply(_) => {}
            }
        }
        handle.set_piece_priorities(changes.iter().map(|change| match change {
            PiecePriorityChange::Apply(assignment) => (assignment.piece, assignment.priority),
            PiecePriorityChange::Reset(piece) => (*piece, baseline_priority(baselines, *piece)),
        }));
        for change in changes {
            if let PiecePriorityChange::Apply(LibtorrentPiecePriority {
                piece,
                deadline_ms: Some(deadline_ms),
                ..
            }) = change
            {
                handle.set_piece_deadline(*piece, *deadline_ms);
            }
        }
        Ok(())
    }

    fn schedule_emergency_reannounce(
        self: &Arc<Self>,
        info_hash: String,
        file_idx: usize,
        piece: i32,
        generation: u64,
        cancellation: CancellationToken,
    ) {
        let coordinator = Arc::downgrade(self);
        tokio::spawn(async move {
            tokio::select! {
                _ = cancellation.cancelled() => return,
                _ = tokio::time::sleep(EMERGENCY_REANNOUNCE_DELAY) => {}
            }
            let Some(coordinator) = coordinator.upgrade() else {
                return;
            };
            let entry = coordinator.entry(&info_hash).await;
            if !coordinator
                .selection_is_current(&entry, file_idx, generation)
                .await
            {
                return;
            }

            let _operation = entry.operation.lock().await;
            let session = coordinator.session.read().await;
            let Ok(mut handle) = session.find_torrent(&info_hash) else {
                return;
            };
            let status = handle.status();
            if status.num_peers > 0 {
                tracing::info!(
                    info_hash = %info_hash,
                    file_idx,
                    generation,
                    peers = status.num_peers,
                    stage = "first_peer",
                    "libtorrent playback startup stage"
                );
                return;
            }
            if handle.have_piece(piece) {
                return;
            }

            let should_reannounce = {
                let mut state = entry.state.lock().await;
                let now = Instant::now();
                let allowed = state
                    .last_emergency_reannounce
                    .is_none_or(|last| now.duration_since(last) >= EMERGENCY_REANNOUNCE_COOLDOWN);
                if allowed {
                    state.last_emergency_reannounce = Some(now);
                }
                allowed
            };
            if should_reannounce {
                handle.force_reannounce_with_flags(true, true);
                tracing::warn!(
                    info_hash = %info_hash,
                    file_idx,
                    generation,
                    piece,
                    "Emergency tracker reannounce requested after zero-peer startup"
                );
            }
        });
    }

    async fn handle_command(self: &Arc<Self>, command: PlaybackCommand) {
        match command {
            PlaybackCommand::ReplacePriorityWindow {
                info_hash,
                file_idx,
                generation,
                stream_id,
                assignments,
            } => {
                let entry = self.entry(&info_hash).await;
                let _operation = entry.operation.lock().await;
                if let Err(error) = self
                    .replace_priority_window_locked(
                        &info_hash,
                        &entry,
                        file_idx,
                        generation,
                        stream_id,
                        assignments,
                    )
                    .await
                {
                    tracing::warn!(
                        info_hash = %info_hash,
                        file_idx,
                        generation,
                        stream_id,
                        %error,
                        "Failed to reconcile libtorrent playback priority window"
                    );
                }
            }
            PlaybackCommand::ReleasePlayback {
                info_hash,
                file_idx,
                generation,
                stream_id,
                foreground,
            } => {
                let entry = self.entry(&info_hash).await;
                let _operation = entry.operation.lock().await;
                let (baselines, changes, remaining_permits) = {
                    let mut state = entry.state.lock().await;
                    if let Some(count) = state.direct_permits.get_mut(&generation) {
                        *count = count.saturating_sub(1);
                        if *count == 0 {
                            state.direct_permits.remove(&generation);
                        }
                    }
                    if foreground && let Some(count) = state.foreground_permits.get_mut(&generation)
                    {
                        *count = count.saturating_sub(1);
                        if *count == 0 {
                            state.foreground_permits.remove(&generation);
                        }
                    }
                    let changes = if state.is_watched(file_idx, generation) {
                        state.priority_windows.release((file_idx, stream_id))
                    } else {
                        Vec::new()
                    };
                    state.schedule_idle_if_needed(Instant::now());
                    (
                        state.baselines(entry.layout.get()),
                        changes,
                        state.active_playback_permits(),
                    )
                };
                if let Err(error) = self
                    .apply_piece_priority_changes(&info_hash, &baselines, &changes)
                    .await
                {
                    tracing::warn!(
                        info_hash = %info_hash,
                        file_idx,
                        generation,
                        stream_id,
                        %error,
                        "Failed to retire released libtorrent priority window"
                    );
                }
                tracing::debug!(
                    info_hash = %info_hash,
                    file_idx,
                    generation,
                    stream_id,
                    remaining_permits,
                    "Libtorrent playback permit released"
                );
            }
            PlaybackCommand::ReleaseMetadata {
                info_hash,
                generation,
            } => {
                let entry = self.entry(&info_hash).await;
                let mut state = entry.state.lock().await;
                state.metadata_permits = state.metadata_permits.saturating_sub(1);
                state.schedule_idle_if_needed(Instant::now());
                tracing::debug!(
                    info_hash = %info_hash,
                    generation,
                    metadata_permits = state.metadata_permits,
                    "Libtorrent metadata permit released"
                );
            }
            PlaybackCommand::SeedingEnabled(enabled) => {
                if enabled {
                    self.resume_idle_torrents_for_seeding().await;
                } else {
                    let entries = self
                        .entries
                        .lock()
                        .await
                        .values()
                        .cloned()
                        .collect::<Vec<_>>();
                    for entry in entries {
                        entry
                            .state
                            .lock()
                            .await
                            .schedule_idle_if_needed(Instant::now());
                    }
                }
            }
            PlaybackCommand::PieceVerified { info_hash, piece } => {
                let entry = self.entries.lock().await.get(&info_hash).cloned();
                let Some(entry) = entry else {
                    return;
                };
                if let Some(layout) = entry.layout.get() {
                    let mut completion = layout.completion.write();
                    for (file_idx, file) in layout.files.iter().enumerate() {
                        if piece >= file.first_piece
                            && piece <= file.last_piece
                            && completion[file_idx] != Some(true)
                        {
                            completion[file_idx] = None;
                        }
                    }
                }
                let downloading = {
                    let mut guard = entry.state.lock().await;
                    let state = &mut *guard;
                    state.priority_windows.mark_piece_verified(piece);
                    for (file_idx, file) in &mut state.watched {
                        if file.first_piece == Some(piece) {
                            file.first_piece = None;
                            tracing::info!(
                                info_hash = %info_hash,
                                file_idx,
                                generation = file.generation,
                                piece,
                                stage = "first_piece_verified",
                                "libtorrent playback startup stage"
                            );
                        }
                    }
                    state
                        .watched
                        .iter()
                        .filter(|(_, file)| file.priority > 0)
                        .map(|(file_idx, file)| (*file_idx, file.generation))
                        .collect::<Vec<_>>()
                };
                self.finish_background(&info_hash, &entry).await;
                self.finish_watched(&info_hash, &entry, downloading, piece)
                    .await;
            }
            PlaybackCommand::PieceInvalidated { info_hash, piece } => {
                let entry = self.entries.lock().await.get(&info_hash).cloned();
                let Some(entry) = entry else {
                    return;
                };
                if let Some(layout) = entry.layout.get() {
                    let mut completion = layout.completion.write();
                    for (file_idx, file) in layout.files.iter().enumerate() {
                        if piece >= file.first_piece && piece <= file.last_piece {
                            completion[file_idx] = None;
                        }
                    }
                }
            }
        }
    }

    /// Notes the watched files this piece completed. Without any other still downloading, the
    /// torrent is paused and they go on being read from the disk.
    async fn finish_watched(
        self: &Arc<Self>,
        info_hash: &str,
        entry: &Arc<TorrentPlaybackEntry>,
        downloading: Vec<(usize, u64)>,
        piece: i32,
    ) {
        let Some(layout) = entry.layout.get() else {
            return;
        };
        let mut complete = Vec::new();
        for (file_idx, generation) in downloading {
            if layout
                .files
                .get(file_idx)
                .is_some_and(|file| piece >= file.first_piece && piece <= file.last_piece)
                && self
                    .file_is_complete_with_layout(info_hash, layout, file_idx)
                    .await
                    .unwrap_or(false)
            {
                complete.push((file_idx, generation));
            }
        }
        if complete.is_empty() {
            return;
        }
        let generation = {
            let mut state = entry.state.lock().await;
            for (file_idx, generation) in complete {
                if let Some(file) = state
                    .watched
                    .get_mut(&file_idx)
                    .filter(|file| file.generation == generation)
                {
                    file.priority = 0;
                }
            }
            if self.seeding_enabled.load(Ordering::Relaxed)
                || state.phase != LibtorrentNetworkPhase::Active
                || state.watched.is_empty()
                || state.is_downloading()
            {
                return;
            }
            state.phase = LibtorrentNetworkPhase::PausePending;
            state.generation
        };
        if let Err(error) = self
            .perform_pause(info_hash, entry, generation, false)
            .await
        {
            tracing::warn!(
                info_hash = %info_hash,
                generation,
                %error,
                "Failed to silence completed playback torrent"
            );
            let mut state = entry.state.lock().await;
            if state.generation == generation {
                state.phase = LibtorrentNetworkPhase::Active;
            }
        }
    }

    /// Pauses a torrent whose last file left half way was completed in the background.
    async fn finish_background(self: &Arc<Self>, info_hash: &str, entry: &Arc<TorrentPlaybackEntry>) {
        let generation = {
            let state = entry.state.lock().await;
            if state.phase != LibtorrentNetworkPhase::Background {
                return;
            }
            state.generation
        };
        let Some(layout) = entry.layout.get() else {
            return;
        };
        if !matches!(
            self.unfinished_background(info_hash, entry, layout, generation).await,
            Ok(Some(files)) if files.is_empty()
        ) {
            return;
        }
        let generation = {
            let mut state = entry.state.lock().await;
            if state.generation != generation {
                return;
            }
            state.background_asked = false;
            state.begin_pause()
        };
        tracing::info!(info_hash = %info_hash, "background download complete");
        if let Err(error) = self
            .perform_pause(info_hash, entry, generation, true)
            .await
        {
            tracing::warn!(info_hash = %info_hash, generation, %error, "Failed to pause a complete background download");
            entry.state.lock().await.idle_deadline = Some(Instant::now() + PAUSE_RETRY_DELAY);
        }
    }

    async fn pause_due_torrents(self: &Arc<Self>) {
        let seeding = self.seeding_enabled.load(Ordering::Relaxed);
        let entries = self
            .entries
            .lock()
            .await
            .iter()
            .map(|(hash, entry)| (hash.clone(), entry.clone()))
            .collect::<Vec<_>>();
        let now = Instant::now();
        let mut due_torrents = Vec::new();
        for (info_hash, entry) in entries {
            let mut released = Vec::new();
            let mut files_left = Vec::new();
            let generation = {
                let mut state = entry.state.lock().await;
                let mut hls_ended = false;
                for file in state.watched.values_mut() {
                    if file.hls_last_activity.is_some() && !file.hls_is_active(now) {
                        file.hls_last_activity = None;
                        file.idle_deadline = Some(now);
                        hls_ended = true;
                    }
                }
                if hls_ended {
                    state.idle_deadline = Some(now);
                }
                if state.has_activity(now) {
                    files_left = state.files_left(now);
                    for file_idx in &files_left {
                        released.extend(state.drop_file(*file_idx, now));
                    }
                    // Only complete files are still being watched, and those need no network.
                    if !files_left.is_empty()
                        && state.phase == LibtorrentNetworkPhase::Active
                        && !state.is_downloading()
                        && state.metadata_permits == 0
                    {
                        state.idle_deadline = Some(now);
                    }
                }
                let left = (!state.has_activity(now) || !files_left.is_empty())
                    && state.idle_deadline.is_some_and(|deadline| deadline <= now);
                match state.phase {
                    // Already going on by itself, unless the background speed was set to zero.
                    LibtorrentNetworkPhase::Background => {
                        if left {
                            state.idle_deadline = None;
                        }
                        (!self.goes_on_in_background(&state)).then(|| (state.begin_pause(), false))
                    }
                    _ if !left => None,
                    LibtorrentNetworkPhase::PausePending => {
                        state.idle_deadline = None;
                        (!seeding).then_some((state.generation, false))
                    }
                    LibtorrentNetworkPhase::PausedIdle => {
                        state.idle_deadline = None;
                        state.remember_unfinished(now);
                        self.goes_on_in_background(&state)
                            .then(|| (state.begin_background(), true))
                    }
                    LibtorrentNetworkPhase::Active => {
                        state.remember_unfinished(now);
                        if self.goes_on_in_background(&state) {
                            Some((state.begin_background(), true))
                        } else if seeding {
                            None
                        } else {
                            Some((state.begin_pause(), false))
                        }
                    }
                }
            };
            if let Some((generation, background)) = generation {
                due_torrents.push((info_hash, entry, generation, background));
            } else if !files_left.is_empty() {
                tracing::info!(info_hash = %info_hash, files = ?files_left, "files left while others of the torrent are watched");
                if let Err(error) = self.stop_files_left(&info_hash, &entry, released).await {
                    tracing::warn!(info_hash = %info_hash, %error, "Failed to stop the files left");
                }
            }
        }

        let attempts = due_torrents
            .into_iter()
            .map(|(info_hash, entry, generation, background)| {
                let coordinator = Arc::clone(self);
                async move {
                    let result = coordinator
                        .leave_playback(&info_hash, &entry, generation, background)
                        .await;
                    (info_hash, entry, generation, result)
                }
            });
        for (info_hash, entry, generation, result) in futures::future::join_all(attempts).await {
            if let Err(error) = result {
                tracing::warn!(
                    info_hash = %info_hash,
                    generation,
                    %error,
                    "Failed to confirm idle libtorrent pause"
                );
                let mut state = entry.state.lock().await;
                if state.generation == generation {
                    state.phase = LibtorrentNetworkPhase::PausePending;
                    state.idle_deadline = Some(Instant::now() + PAUSE_RETRY_DELAY);
                }
            }
        }
    }

    async fn perform_pause(
        &self,
        info_hash: &str,
        entry: &TorrentPlaybackEntry,
        generation: u64,
        clear_selection: bool,
    ) -> Result<()> {
        if self.seeding_enabled.load(Ordering::Relaxed) {
            // The session monitor lifts the limit of the torrent itself.
            self.download_limits.write().remove(info_hash);
            entry.state.lock().await.keep_active_for_seeding(generation);
            return Ok(());
        }
        let pause_started = Instant::now();
        let _operation = entry.operation.lock().await;
        {
            let state = entry.state.lock().await;
            if state.generation != generation {
                return Ok(());
            }
        }
        let mut receiver = self.alerts.subscribe(info_hash);
        {
            let session = self.session.read().await;
            let mut handle = session
                .find_torrent(info_hash)
                .map_err(|error| anyhow!("Torrent not found: {error}"))?;
            handle.clear_piece_deadlines();
            handle.set_sequential_download(false);
            if self.download_limits.write().remove(info_hash).is_some() {
                handle.set_download_limit(NO_DOWNLOAD_LIMIT);
            }
            if !handle.status().is_paused {
                handle.pause();
            }
        }
        tracing::info!(
            info_hash = %info_hash,
            generation,
            stage = "pause_requested",
            "libtorrent playback pause stage"
        );

        self.wait_for_pause_confirmation(info_hash, &mut receiver)
            .await?;
        {
            let state = entry.state.lock().await;
            if state.generation != generation {
                tracing::info!(
                    info_hash = %info_hash,
                    generation,
                    stage = "stale_operation_skipped",
                    operation = "pause-finalization",
                    "libtorrent playback pause stage"
                );
                return Ok(());
            }
        }
        let file_count = entry
            .layout
            .get()
            .map(|layout| layout.files.len())
            .unwrap_or(0);
        let zeros = vec![0; file_count];
        let priorities_changed = {
            let state = entry.state.lock().await;
            !zeros.is_empty() && state.acknowledged_priorities.as_deref() != Some(zeros.as_slice())
        };
        if priorities_changed {
            self.apply_file_priorities(info_hash, &zeros).await?;
        }

        let mut state = entry.state.lock().await;
        if state.generation == generation {
            state.phase = LibtorrentNetworkPhase::PausedIdle;
            state.acknowledged_priorities = (!zeros.is_empty()).then_some(zeros);
            if clear_selection {
                state.watched.clear();
            }
        }
        tracing::info!(
            info_hash = %info_hash,
            generation,
            elapsed_ms = pause_started.elapsed().as_millis() as u64,
            stage = "pause_confirmed",
            "libtorrent playback pause stage"
        );
        Ok(())
    }

    async fn wait_for_pause_confirmation(
        &self,
        info_hash: &str,
        receiver: &mut broadcast::Receiver<libtorrent_sys::AlertInfo>,
    ) -> Result<()> {
        let paused_alert_type = libtorrent_sys::get_torrent_paused_alert_type();
        let file_error_alert_type = libtorrent_sys::get_file_error_alert_type();
        let deadline = Instant::now() + PAUSE_CONFIRM_TIMEOUT;
        let mut paused_alert_seen = false;
        let mut silence = PauseSilenceTracker::default();
        loop {
            let status = self.pause_status(info_hash).await?;
            if silence.observe(status, Instant::now()) {
                tracing::info!(
                    info_hash = %info_hash,
                    stage = "peers_disconnected",
                    verification = if paused_alert_seen {
                        "alert-and-stable-counters"
                    } else {
                        "stable-counters"
                    },
                    download_rate = status.download_rate,
                    upload_rate = status.upload_rate,
                    "libtorrent playback pause stage"
                );
                return Ok(());
            }

            let now = Instant::now();
            if now >= deadline {
                return Err(anyhow!(
                    "Torrent pause was not silent after {}s (paused={}, peers={}, down={}, up={}, total_down={}, total_up={})",
                    PAUSE_CONFIRM_TIMEOUT.as_secs(),
                    status.is_paused,
                    status.num_peers,
                    status.download_rate,
                    status.upload_rate,
                    status.total_downloaded,
                    status.total_uploaded,
                ));
            }

            let poll_deadline = deadline.min(now + Duration::from_millis(50));
            match tokio::time::timeout_at(poll_deadline, receiver.recv()).await {
                Ok(Ok(alert)) if alert.alert_type == paused_alert_type => {
                    paused_alert_seen = true;
                }
                Ok(Ok(alert)) if alert.alert_type == file_error_alert_type => {
                    return Err(anyhow!(
                        "Libtorrent file error while pausing: {}",
                        alert.message
                    ));
                }
                Ok(Ok(_)) | Ok(Err(broadcast::error::RecvError::Lagged(_))) => {}
                Ok(Err(broadcast::error::RecvError::Closed)) => {
                    return Err(anyhow!("Libtorrent alert channel closed"));
                }
                Err(_) => {}
            }
        }
    }

    async fn pause_status(&self, info_hash: &str) -> Result<PauseStatusSnapshot> {
        let session = self.session.read().await;
        let handle = session
            .find_torrent(info_hash)
            .map_err(|error| anyhow!("Torrent not found: {error}"))?;
        let status = handle.status();
        Ok(PauseStatusSnapshot {
            is_paused: status.is_paused,
            num_peers: status.num_peers,
            total_downloaded: status.total_downloaded,
            total_uploaded: status.total_uploaded,
            download_rate: status.download_rate,
            upload_rate: status.upload_rate,
        })
    }

    async fn resume_idle_torrents_for_seeding(self: &Arc<Self>) {
        let entries = self
            .entries
            .lock()
            .await
            .iter()
            .map(|(hash, entry)| (hash.clone(), entry.clone()))
            .collect::<Vec<_>>();
        for (info_hash, entry) in entries {
            let _operation = entry.operation.lock().await;
            let should_resume = {
                let mut state = entry.state.lock().await;
                state.idle_deadline = None;
                matches!(
                    state.phase,
                    LibtorrentNetworkPhase::PausePending | LibtorrentNetworkPhase::PausedIdle
                )
            };
            if !should_resume {
                continue;
            }
            let session = self.session.read().await;
            if let Ok(mut handle) = session.find_torrent(&info_hash) {
                if handle.status().is_paused {
                    handle.resume();
                    handle.force_reannounce_with_flags(true, false);
                    handle.force_dht_announce();
                }
                entry.state.lock().await.phase = LibtorrentNetworkPhase::Active;
            }
        }
    }
}

/// Priority a piece goes back to: the highest of the watched files it belongs to.
fn baseline_priority(baselines: &[(i32, i32, i32)], piece: i32) -> i32 {
    baselines
        .iter()
        .filter(|(first, last, _)| piece >= *first && piece <= *last)
        .map(|(_, _, priority)| *priority)
        .max()
        .unwrap_or(0)
}

/// Bytes per second of a setting, as libtorrent takes them; 0 when it is not set.
fn speed_limit(bytes_per_sec: f64) -> i32 {
    if bytes_per_sec > 0.0 {
        bytes_per_sec.min(f64::from(i32::MAX)) as i32
    } else {
        0
    }
}

/// Speed of each background download. Without a background speed only what the user asked for
/// is there, and it has no limit of its own.
fn background_limit(speed: i32, downloads: usize, watching: bool) -> i32 {
    let share = if speed > 0 {
        (speed / downloads.max(1) as i32).max(1)
    } else {
        NO_DOWNLOAD_LIMIT
    };
    match (watching, share) {
        (false, share) => share,
        (true, NO_DOWNLOAD_LIMIT) => BACKGROUND_YIELD_BYTES,
        (true, share) => share.min(BACKGROUND_YIELD_BYTES),
    }
}

fn file_count_bucket(file_count: usize) -> &'static str {
    match file_count {
        0 | 1 => "1",
        2..=10 => "2-10",
        11..=100 => "11-100",
        _ => "101+",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn piece_priority(
        piece: i32,
        priority: i32,
        deadline_ms: Option<i32>,
    ) -> LibtorrentPiecePriority {
        LibtorrentPiecePriority {
            piece,
            priority,
            deadline_ms,
        }
    }

    #[test]
    fn priority_vector_size_is_constant_operation_for_large_torrent() {
        let mut state = TorrentPlaybackState::new();
        state.select(365, 1, true, false, true, true);
        let priorities = state.file_priorities(366).expect("valid file");
        assert_eq!(
            priorities.iter().filter(|&&priority| priority > 0).count(),
            1
        );
    }

    /// What the worker does when a reader closes.
    fn close_reader(state: &mut TorrentPlaybackState, selection: &Selection) {
        for permits in [&mut state.direct_permits, &mut state.foreground_permits] {
            permits.remove(&selection.generation);
        }
        state.schedule_idle_if_needed(Instant::now());
    }

    #[test]
    fn changing_episode_drops_the_one_left() {
        let mut state = TorrentPlaybackState::new();
        let first = state.select(1, 1, true, false, true, true);
        close_reader(&mut state, &first);
        let second = state.select(2, 1, true, false, true, true);

        assert!(first.cancellation.is_cancelled());
        assert!(!second.cancellation.is_cancelled());
        assert!(second.alone);
        assert_eq!(state.file_priorities(3).unwrap(), vec![0, 0, 1]);
    }

    #[test]
    fn two_people_watch_two_episodes_of_the_same_pack() {
        let mut state = TorrentPlaybackState::new();
        let first = state.select(1, 1, true, false, true, true);
        let second = state.select(2, 1, true, false, true, true);

        assert!(!first.cancellation.is_cancelled());
        assert!(!second.alone);
        assert!(state.is_watched(1, first.generation));
        assert!(state.is_watched(2, second.generation));
        assert_eq!(state.file_priorities(3).unwrap(), vec![0, 1, 1]);
    }

    #[test]
    fn an_episode_opened_does_not_stop_a_complete_one_being_watched() {
        let mut state = TorrentPlaybackState::new();
        let complete = state.select(1, 0, true, false, false, true);
        state.select(2, 1, true, false, true, true);

        assert!(!complete.cancellation.is_cancelled());
        state.begin_background();
        assert!(!complete.cancellation.is_cancelled());
    }

    #[test]
    fn a_file_completed_goes_on_being_read() {
        let mut state = TorrentPlaybackState::new();
        let first = state.select(1, 1, true, false, true, true);
        let range = state.select(1, 0, true, false, false, true);

        assert!(range.activate && !range.changed);
        assert_eq!(first.generation, range.generation);
        assert!(!first.cancellation.is_cancelled());
        assert!(!state.is_downloading());
    }

    #[tokio::test(start_paused = true)]
    async fn the_episode_one_person_leaves_stops_and_the_other_goes_on() {
        let mut state = TorrentPlaybackState::new();
        let first = state.select(1, 1, true, false, true, true);
        let second = state.select(2, 1, true, false, true, true);
        state
            .priority_windows
            .replace((1, 1), vec![piece_priority(10, 7, Some(0))]);
        state
            .priority_windows
            .replace((2, 2), vec![piece_priority(20, 7, Some(0))]);
        tokio::time::advance(Duration::from_secs(120)).await;
        close_reader(&mut state, &first);
        assert!(state.files_left(Instant::now()).is_empty());

        // A player closes and opens its reader all the time.
        tokio::time::advance(Duration::from_secs(10)).await;
        let again = state.select(1, 1, true, false, true, true);
        assert_eq!(again.generation, first.generation);
        assert!(state.files_left(Instant::now()).is_empty());
        close_reader(&mut state, &again);
        assert!(state.files_left(Instant::now()).is_empty());

        tokio::time::advance(IDLE_PAUSE_GRACE).await;
        assert_eq!(state.files_left(Instant::now()), vec![1]);
        assert_eq!(
            state.drop_file(1, Instant::now()),
            vec![PiecePriorityChange::Reset(10)]
        );
        assert!(first.cancellation.is_cancelled());
        assert!(!second.cancellation.is_cancelled());
        assert_eq!(state.background, BTreeSet::from([1]));
        assert_eq!(state.file_priorities(3).unwrap(), vec![0, 0, 1]);
        assert_eq!(
            state.priority_windows.in_force(),
            vec![PiecePriorityChange::Apply(piece_priority(20, 7, Some(0)))]
        );
    }

    #[test]
    fn a_piece_shared_by_two_files_keeps_the_highest_priority() {
        let baselines = [(0, 10, 0), (10, 20, 1)];
        assert_eq!(baseline_priority(&baselines, 5), 0);
        assert_eq!(baseline_priority(&baselines, 10), 1);
        assert_eq!(baseline_priority(&baselines, 30), 0);
    }

    #[test]
    fn same_file_range_reuses_generation() {
        let mut state = TorrentPlaybackState::new();
        let first = state.select(7, 1, true, false, true, true);
        let second = state.select(7, 1, true, false, true, true);

        assert_eq!(first.generation, second.generation);
    }

    #[test]
    fn same_file_probe_joins_foreground_without_changing_selection() {
        let mut state = TorrentPlaybackState::new();
        let foreground = state.select(7, 1, true, false, true, true);
        let probe = state.select(7, 1, true, false, true, false);

        assert_eq!(foreground.generation, probe.generation);
        assert!(!probe.changed);
        assert!(probe.subordinate);
        assert_eq!(state.foreground_permits_of(7), 1);
    }

    #[tokio::test(start_paused = true)]
    async fn a_file_watched_and_left_goes_on_in_the_background() {
        let mut state = TorrentPlaybackState::new();
        state.select(4, 1, false, true, true, false);
        tokio::time::advance(Duration::from_secs(300)).await;
        state.remember_unfinished(Instant::now());
        let generation = state.begin_background();

        assert_eq!(state.background, BTreeSet::from([4]));
        assert_eq!(state.phase, LibtorrentNetworkPhase::Background);
        assert_eq!(state.generation, generation);
        assert!(state.watched.is_empty());
    }

    #[tokio::test(start_paused = true)]
    async fn a_source_only_tried_does_not_go_on() {
        let mut state = TorrentPlaybackState::new();
        state.select(4, 1, false, true, true, false);
        tokio::time::advance(Duration::from_secs(20)).await;
        state.remember_unfinished(Instant::now());
        assert!(state.background.is_empty());
    }

    #[tokio::test(start_paused = true)]
    async fn the_episode_left_for_the_next_one_is_remembered() {
        let mut state = TorrentPlaybackState::new();
        state.select(0, 1, false, true, true, false);
        tokio::time::advance(Duration::from_secs(120)).await;
        state.select(1, 1, false, true, true, false);
        assert_eq!(state.background, BTreeSet::from([0]));
    }

    #[tokio::test(start_paused = true)]
    async fn a_complete_file_does_not_disturb_another_one_downloading() {
        let mut state = TorrentPlaybackState::new();
        assert!(!state.reads_only_the_disk(3, true));
        state.select(0, 1, false, true, true, false);
        assert!(state.reads_only_the_disk(3, true));
        assert!(!state.reads_only_the_disk(3, false));
        assert!(!state.reads_only_the_disk(0, true));
        state.begin_background();
        assert!(state.reads_only_the_disk(0, true));
    }

    #[test]
    fn background_downloads_share_the_speed_and_give_way() {
        assert_eq!(background_limit(1_048_576, 1, false), 1_048_576);
        assert_eq!(background_limit(1_048_576, 2, false), 524_288);
        assert_eq!(background_limit(1_048_576, 1, true), BACKGROUND_YIELD_BYTES);
        assert_eq!(background_limit(0, 1, false), NO_DOWNLOAD_LIMIT);
        assert_eq!(background_limit(0, 1, true), BACKGROUND_YIELD_BYTES);
        assert_eq!(speed_limit(-1.0), 0);
        assert_eq!(speed_limit(1e12), i32::MAX);
    }

    #[test]
    fn complete_file_uses_zero_priority_vector() {
        let mut state = TorrentPlaybackState::new();
        state.select(1, 0, true, false, false, true);
        let priorities = state.file_priorities(3).expect("valid file");
        assert_eq!(priorities, vec![0, 0, 0]);
    }

    #[tokio::test(start_paused = true)]
    async fn hls_activity_expires_after_fifteen_seconds() {
        let mut state = TorrentPlaybackState::new();
        state.select(2, 1, false, true, true, false);

        tokio::time::advance(Duration::from_secs(14)).await;
        assert!(state.hls_is_active(Instant::now()));

        tokio::time::advance(Duration::from_secs(2)).await;
        assert!(!state.hls_is_active(Instant::now()));
    }

    #[test]
    fn hls_destroy_does_not_leave_pause_pending_when_seeding() {
        let mut state = TorrentPlaybackState::new();
        state.select(2, 1, false, true, true, false);

        let generation = state.begin_pause();
        state.keep_active_for_seeding(generation);

        assert_eq!(state.phase, LibtorrentNetworkPhase::Active);
        assert!(state.watched.is_empty());
        assert!(!state.hls_is_active(Instant::now()));
    }

    #[test]
    fn complete_same_file_range_preserves_paused_idle_phase() {
        let mut state = TorrentPlaybackState::new();
        state.select(4, 0, false, false, false, true);

        let selection = state.select(4, 0, true, false, false, true);

        assert!(!selection.changed);
        assert_eq!(state.phase, LibtorrentNetworkPhase::PausedIdle);
        assert_eq!(state.active_playback_permits(), 1);
    }

    #[test]
    fn replacing_a_stream_window_resets_only_retired_pieces() {
        let mut windows = ActivePriorityWindows::default();
        windows.replace(
            (0, 1),
            vec![
                piece_priority(10, 7, Some(0)),
                piece_priority(11, 4, Some(500)),
            ],
        );

        let changes = windows.replace(
            (0, 1),
            vec![
                piece_priority(11, 4, Some(500)),
                piece_priority(12, 4, Some(1_000)),
            ],
        );

        assert_eq!(
            changes,
            vec![
                PiecePriorityChange::Reset(10),
                PiecePriorityChange::Apply(piece_priority(12, 4, Some(1_000))),
            ]
        );
    }

    #[test]
    fn overlapping_stream_keeps_piece_urgent_until_last_release() {
        let mut windows = ActivePriorityWindows::default();
        windows.replace((0, 1), vec![piece_priority(10, 7, Some(500))]);

        assert_eq!(
            windows.replace((0, 2), vec![piece_priority(10, 4, Some(100))]),
            vec![PiecePriorityChange::Apply(piece_priority(10, 7, Some(100)))]
        );
        assert_eq!(
            windows.release((0, 2)),
            vec![PiecePriorityChange::Apply(piece_priority(10, 7, Some(500)))]
        );
        assert_eq!(windows.release((0, 1)), vec![PiecePriorityChange::Reset(10)]);
    }

    #[test]
    fn background_lease_does_not_remove_foreground_deadline() {
        let mut windows = ActivePriorityWindows::default();
        windows.replace((0, 1), vec![piece_priority(20, 7, Some(0))]);

        assert!(
            windows
                .replace((0, 2), vec![piece_priority(20, 1, None)])
                .is_empty()
        );
        assert_eq!(windows.release((0, 2)), Vec::<PiecePriorityChange>::new());
        assert_eq!(windows.release((0, 1)), vec![PiecePriorityChange::Reset(20)]);
    }

    #[tokio::test(start_paused = true)]
    async fn pause_confirmation_ignores_decaying_rate_estimates() {
        let mut tracker = PauseSilenceTracker::default();
        let mut status = PauseStatusSnapshot {
            is_paused: true,
            num_peers: 0,
            total_downloaded: 10_000,
            total_uploaded: 200,
            download_rate: 4_000_000,
            upload_rate: 1_000,
        };
        assert!(!tracker.observe(status, Instant::now()));

        tokio::time::advance(PAUSE_QUIET_CONFIRMATION).await;
        status.download_rate = 10;
        status.upload_rate = 1;
        assert!(tracker.observe(status, Instant::now()));
    }

    #[tokio::test(start_paused = true)]
    async fn pause_confirmation_resets_when_transfer_totals_move() {
        let mut tracker = PauseSilenceTracker::default();
        let mut status = PauseStatusSnapshot {
            is_paused: true,
            num_peers: 0,
            total_downloaded: 10_000,
            total_uploaded: 200,
            download_rate: 0,
            upload_rate: 0,
        };
        assert!(!tracker.observe(status, Instant::now()));

        tokio::time::advance(PAUSE_QUIET_CONFIRMATION).await;
        status.total_downloaded += 1;
        assert!(!tracker.observe(status, Instant::now()));
        tokio::time::advance(PAUSE_QUIET_CONFIRMATION).await;
        assert!(tracker.observe(status, Instant::now()));
    }
}
