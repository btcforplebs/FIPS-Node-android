//! The settings on the app's Settings page: `settings.json` beside the key
//! and the saved peers, and in neither of them, so [`reset`] can't touch
//! those. The node takes them when it is built, the log level at once.

use std::path::Path;

use serde_json::{json, Value};

const FILE: &str = "settings.json";

/// The log levels to pick from, quietest first.
pub const LOG_LEVELS: [&str; 5] = ["error", "warn", "info", "debug", "trace"];

/// How many peers can be picked. fips's own default is 128.
const MAX_PEERS: std::ops::RangeInclusive<usize> = 1..=128;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Settings {
    /// Pass other people's traffic on (the opposite of fips's `leaf_only`).
    pub help_route: bool,
    /// Most peers linked at once.
    pub max_peers: usize,
    pub log_level: String,
}

impl Default for Settings {
    fn default() -> Self {
        Settings {
            help_route: false,
            max_peers: 128,
            log_level: "info".into(),
        }
    }
}

impl Settings {
    pub fn json(&self) -> Value {
        json!({
            "help_route": self.help_route,
            "max_peers": self.max_peers,
            "log_level": self.log_level,
        })
    }

    /// What `text` says; anything missing or not allowed is the default.
    pub fn parse(text: &str) -> Settings {
        let row: Value = serde_json::from_str(text).unwrap_or_default();
        let default = Settings::default();
        Settings {
            help_route: row["help_route"].as_bool().unwrap_or(default.help_route),
            max_peers: row["max_peers"]
                .as_u64()
                .and_then(|n| usize::try_from(n).ok())
                .filter(|n| MAX_PEERS.contains(n))
                .unwrap_or(default.max_peers),
            log_level: row["log_level"]
                .as_str()
                .filter(|l| LOG_LEVELS.contains(l))
                .map(str::to_string)
                .unwrap_or(default.log_level),
        }
    }
}

/// The saved settings, or the defaults.
pub fn load(data_dir: &Path) -> Settings {
    match std::fs::read_to_string(data_dir.join(FILE)) {
        Ok(text) => Settings::parse(&text),
        Err(_) => Settings::default(),
    }
}

/// Store the settings, replacing the file atomically.
pub fn save(data_dir: &Path, settings: &Settings) -> std::io::Result<()> {
    let path = data_dir.join(FILE);
    let tmp = path.with_extension("tmp");
    std::fs::write(&tmp, serde_json::to_vec_pretty(&settings.json())?)?;
    std::fs::rename(tmp, path)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_new_phone_helps_nobody_route() {
        let dir = tempfile::tempdir().unwrap();
        assert_eq!(load(dir.path()), Settings::default());
        assert!(!load(dir.path()).help_route);
    }

    #[test]
    fn what_is_saved_comes_back() {
        let dir = tempfile::tempdir().unwrap();
        let settings = Settings {
            help_route: true,
            max_peers: 8,
            log_level: "debug".into(),
        };
        save(dir.path(), &settings).unwrap();
        assert_eq!(load(dir.path()), settings);
    }

    #[test]
    fn a_damaged_file_is_the_defaults_and_never_turns_routing_on() {
        for text in [
            "",
            "nonsense",
            "[]",
            r#"{"help_route":"yes","max_peers":0,"log_level":"loud"}"#,
            r#"{"max_peers":100000}"#,
        ] {
            assert_eq!(Settings::parse(text), Settings::default(), "{text}");
        }
    }
}
