//! How many public FIPS nodes are up worldwide, for one quiet line on the
//! Network Map.
//!
//! A public node puts a signed note on Nostr (kind 37195, `d` =
//! `fips-overlay-v1`) that is good for an hour. This reads those from three
//! relays and counts them. Only the count leaves this file: no key, address or
//! name. Nothing about this phone is published; the relays see its IP address,
//! as they do when the node looks up a peer.

use std::collections::HashSet;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use futures_util::{SinkExt as _, StreamExt as _};
use nostr::prelude::*;
use serde_json::{json, Value};
use tokio_tungstenite::tungstenite::protocol::WebSocketConfig;
use tokio_tungstenite::tungstenite::Message;

const RELAYS: [&str; 3] = [
    "wss://relay.ditto.pub",
    "wss://temp.iris.to",
    "wss://relay.btcforplebs.com",
];
const KIND: u64 = 37195;
const OVERLAY: &str = "fips-overlay-v1";
const TIMEOUT: Duration = Duration::from_secs(8);

/// The most notes from one relay, and the most bytes in one (they have about
/// 700), so no relay can fill the memory.
const MOST: usize = 3000;
const LARGEST: usize = 8192;

/// `None` when no relay answered to the end.
pub async fn count() -> Option<usize> {
    let now = SystemTime::now().duration_since(UNIX_EPOCH).ok()?.as_secs();
    let [a, b, c] = RELAYS.map(|relay| tokio::time::timeout(TIMEOUT, notes(relay, now)));
    let (a, b, c) = tokio::join!(a, b, c);
    let answers: Vec<Vec<Value>> = [a, b, c].into_iter().flatten().flatten().collect();
    if answers.is_empty() {
        return None;
    }
    // Hundreds of signatures.
    tokio::task::spawn_blocking(move || live(answers.into_iter().flatten(), now, signed))
        .await
        .ok()
}

/// The notes one relay holds. `None` unless it said that was all of them.
async fn notes(relay: &str, now: u64) -> Option<Vec<Value>> {
    let config = WebSocketConfig::default()
        .max_message_size(Some(LARGEST))
        .max_frame_size(Some(LARGEST));
    let (mut socket, _) = tokio_tungstenite::connect_async_with_config(relay, Some(config), false)
        .await
        .ok()?;
    let ask = json!(["REQ", "n", {
        "kinds": [KIND], "#d": [OVERLAY], "since": now.saturating_sub(3600), "limit": 2000,
    }]);
    socket
        .send(Message::Text(ask.to_string().into()))
        .await
        .ok()?;
    let mut out = Vec::new();
    while let Some(message) = socket.next().await {
        let Message::Text(text) = message.ok()? else {
            continue;
        };
        let Ok(mut row) = serde_json::from_str::<Value>(&text) else {
            continue;
        };
        match row[0].as_str() {
            Some("EVENT") if out.len() < MOST => out.push(row[2].take()),
            Some("EVENT" | "EOSE") => {
                let _ = socket.close(None).await;
                return Some(out);
            }
            Some("CLOSED") => return None,
            _ => {}
        }
    }
    None
}

fn signed(note: &Value) -> bool {
    Event::from_json(note.to_string()).is_ok_and(|e| e.verify().is_ok())
}

/// How many nodes have a note that holds now, each once. The signature is
/// checked last, and only on a note that would count.
fn live(notes: impl Iterator<Item = Value>, now: u64, signed: impl Fn(&Value) -> bool) -> usize {
    let mut nodes = HashSet::new();
    for note in notes {
        let Some(key) = holds(&note, now) else {
            continue;
        };
        if !nodes.contains(key) && signed(&note) {
            nodes.insert(key.to_string());
        }
    }
    nodes.len()
}

/// The key of a live note of this mesh that has an address a node can dial.
fn holds(note: &Value, now: u64) -> Option<&str> {
    let tag = |name: &str| {
        let tags = note["tags"].as_array()?;
        tags.iter().find(|t| t[0] == name)?[1].as_str()
    };
    let key = note["pubkey"].as_str()?;
    let hex = |b: u8| b.is_ascii_digit() || (b'a'..=b'f').contains(&b);
    let content: Value = serde_json::from_str(note["content"].as_str()?).ok()?;
    let ways = content["endpoints"].as_array()?;
    (note["kind"] == KIND
        && tag("d") == Some(OVERLAY)
        && tag("protocol") == Some(OVERLAY)
        && key.len() == 64
        && key.bytes().all(hex)
        && note["created_at"].as_u64()? <= now + 600
        && tag("expiration")?.parse::<u64>().ok()? > now
        && ways
            .iter()
            .any(|w| matches!(w["transport"].as_str(), Some("udp" | "tcp" | "tor"))))
    .then_some(key)
}

#[cfg(test)]
mod tests {
    use super::*;

    const NOW: u64 = 1_766_500_000;

    fn note(node: u64) -> Value {
        json!({
            "id": "00", "sig": "00", "pubkey": format!("{node:064x}"), "kind": KIND,
            "created_at": NOW - 60,
            "tags": [["d", OVERLAY], ["protocol", OVERLAY], ["expiration", (NOW + 2940).to_string()]],
            "content": r#"{"endpoints":[{"transport":"udp","addr":"198.51.100.1:2121"}]}"#,
        })
    }

    #[test]
    fn only_live_notes_count_and_each_node_once() {
        let yes = |_: &Value| true;
        let twice = (0..700).map(note).chain((0..300).map(note));
        assert_eq!(live(twice, NOW, yes), 700);

        let with = |key: &str, value: Value| {
            let mut n = note(1);
            n[key] = value;
            n
        };
        let tag = |at: usize, value: String| {
            let mut n = note(1);
            n["tags"][at][1] = json!(value);
            n
        };
        for (what, bad) in [
            ("run out", tag(2, NOW.to_string())),
            ("no end", tag(2, "soon".into())),
            ("another mesh", tag(1, "other".into())),
            ("another kind", with("kind", json!(1))),
            ("from the future", with("created_at", json!(NOW + 4000))),
            ("a short key", with("pubkey", json!("ab"))),
            (
                "no way in",
                with("content", json!(r#"{"endpoints":[{"transport":"ble"}]}"#)),
            ),
            ("nonsense", json!("{")),
            ("nothing", Value::Null),
        ] {
            assert_eq!(live([bad, note(2)].into_iter(), NOW, yes), 1, "{what}");
        }
        assert_eq!(live([note(1)].into_iter(), NOW, signed), 0, "not signed");
    }

    #[test]
    fn a_signature_is_checked() {
        let keys = Keys::generate();
        let event = EventBuilder::new(Kind::from(37195), "x")
            .finalize(&keys)
            .unwrap();
        let mut note: Value = serde_json::from_str(&event.as_json()).unwrap();
        assert!(signed(&note));
        note["content"] = json!("y");
        assert!(!signed(&note));
    }

    /// The real list, from the relays themselves: only on ask.
    #[tokio::test]
    #[ignore = "asks real relays"]
    async fn the_real_list() {
        let n = count().await;
        println!("{n:?} public nodes");
        assert!(n.unwrap() > 100);
    }
}
