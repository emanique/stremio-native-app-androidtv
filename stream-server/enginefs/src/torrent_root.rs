//! Where the files of each torrent are kept. Two sources of one film often have the same name, so
//! every torrent saves under a folder named by its hash. Films from before that stay where they are.

use std::path::{Path, PathBuf};

/// The folder of a torrent's files: its own one, or the shared cache folder for an older film.
pub fn of(base: &Path, info_hash: &str) -> PathBuf {
    let own = base.join(info_hash.to_lowercase());
    if own.is_dir() { own } else { base.to_path_buf() }
}

/// Called when a torrent is added: creates its own folder, unless its files are already in the
/// shared one and no other torrent writes there too.
pub fn prepare(base: &Path, info_hash: &str) -> std::io::Result<PathBuf> {
    let hash = info_hash.to_lowercase();
    let own = base.join(&hash);
    if !own.is_dir() {
        if keeps_shared_folder(base, &hash) {
            return Ok(base.to_path_buf());
        }
        std::fs::create_dir_all(&own)?;
    }
    Ok(own)
}

/// True for the folder of one torrent, which stays while the torrent is in the cache.
pub fn is_torrent_folder(base: &Path, dir: &Path) -> bool {
    dir.parent() == Some(base)
        && dir.file_name().and_then(|n| n.to_str()).is_some_and(|n| n.len() == 40 && n.bytes().all(|b| b.is_ascii_hexdigit()))
}

fn keeps_shared_folder(base: &Path, hash: &str) -> bool {
    let Ok(entries) = std::fs::read_dir(base.join(".metadata")) else { return false };
    let torrents: Vec<(String, String)> = entries
        .flatten()
        .filter(|e| e.path().extension().is_some_and(|x| x == "torrent"))
        .filter_map(|e| std::fs::read(e.path()).ok())
        .filter_map(|data| libtorrent_sys::torrent_data_summary(&data))
        .collect();
    let Some((_, name)) = torrents.iter().find(|(h, _)| h == hash) else { return false };
    base.join(name).exists() && !torrents.iter().any(|(h, n)| h != hash && n == name && !base.join(h).is_dir())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn torrent(name: &str, piece: u8) -> Vec<u8> {
        let mut data = format!("d4:infod6:lengthi1e4:name{}:{name}12:piece lengthi16384e6:pieces20:", name.len()).into_bytes();
        data.extend([piece; 20]);
        data.extend(b"ee");
        data
    }

    fn save(base: &Path, data: &[u8]) -> String {
        let (hash, _) = libtorrent_sys::torrent_data_summary(data).expect("valid torrent");
        std::fs::write(base.join(".metadata").join(format!("{hash}.torrent")), data).unwrap();
        hash
    }

    #[test]
    fn same_name_never_shares_a_file() {
        let base = std::env::temp_dir().join(format!("torrent-root-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&base);
        std::fs::create_dir_all(base.join(".metadata")).unwrap();

        // An older film alone stays where it is.
        let old = save(&base, &torrent("film.mkv", 1));
        std::fs::write(base.join("film.mkv"), b"x").unwrap();
        assert_eq!(prepare(&base, &old).unwrap(), base);

        // A new source of the same name gets its own folder, before and after its metadata.
        let other = libtorrent_sys::torrent_data_summary(&torrent("film.mkv", 2)).unwrap().0;
        assert_eq!(prepare(&base, &other).unwrap(), base.join(&other));
        save(&base, &torrent("film.mkv", 2));
        assert_eq!(prepare(&base, &other).unwrap(), base.join(&other));
        assert_eq!(prepare(&base, &old).unwrap(), base);

        // Two older ones that already write to one file are separated.
        let third = save(&base, &torrent("film.mkv", 3));
        assert_eq!(prepare(&base, &old).unwrap(), base.join(&old));
        assert_eq!(of(&base, &third), base);
        std::fs::remove_dir_all(&base).unwrap();
    }
}
