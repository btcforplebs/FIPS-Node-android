//! What the Network Map draws: the mesh as this node knows it.
//!
//! [`read`] is read-only. It asks the running node what it already holds
//! (`show_peers`, `show_tree`, `show_sessions`, `show_cache` and
//! `show_identity_cache`) and keeps only what the map needs. Nothing is
//! dialled, looked up or sent, and no network address goes to the page: only
//! node addresses, npubs and what kind of link there is.
//!
//! [`probe_start`] and [`probe_poll`] check whether one of the user's own
//! devices answers. The core lets no other node through.
//!
//! The page asks every couple of seconds while it is open, off the main
//! thread. Nothing polls when it is closed.

use std::collections::{HashMap, HashSet};
use std::net::{IpAddr, SocketAddr};

use fips_host::control::{ControlClient, PeerView};
use serde_json::{json, Value};

use crate::config::{is_local, SavedPeer};
use crate::lanes::PUBLIC_UDP_INSTANCE;

/// Most routes handed over, the ones used last first: as many nodes as the
/// page draws (`GalaxyMap.MAX_FAR`). This keeps a long-running node on a big
/// mesh from building megabytes of JSON every two seconds; `more` says how
/// many nodes were left out.
const MAX_ROUTES: usize = 3000;

/// What carries a direct link: `udp` and `tcp` over the internet, `lan`,
/// `aware`, `ble` and `usb` for the lanes that need none.
fn link_kind(p: &PeerView) -> &str {
    let (transport, instance) = match p.paths.iter().find(|path| path.active) {
        Some(path) => (path.transport_type.as_str(), path.instance.as_str()),
        None => (p.transport.as_str(), ""),
    };
    match transport {
        "udp" if instance.starts_with("aware") => "aware",
        "udp" if instance == PUBLIC_UDP_INSTANCE => "udp",
        // The LAN lane, or no path reported yet: the address tells.
        "udp" if instance == "lan" || on_this_network(&p.transport_addr) => "lan",
        other => other,
    }
}

/// Whether a link's address is one a router doesn't pass on.
fn on_this_network(addr: &str) -> bool {
    match addr.parse::<SocketAddr>() {
        Ok(sa) => is_local(match sa.ip() {
            IpAddr::V6(v6) => v6.to_ipv4_mapped().map_or(IpAddr::V6(v6), IpAddr::V4),
            v4 => v4,
        }),
        // "[fe80::1%wlan0]:4871" does not parse as a SocketAddr.
        Err(_) => addr.to_ascii_lowercase().starts_with("[fe80:"),
    }
}

fn links(peers: &[PeerView]) -> Vec<Value> {
    peers
        .iter()
        .filter(|p| p.connected && !p.node_addr_hex.is_empty())
        .map(|p| {
            json!({
                "node": p.node_addr_hex,
                "npub": p.npub,
                "kind": link_kind(p),
                "rtt_ms": p.srtt_ms,
                "last_seen_ms": p.last_seen_ms,
            })
        })
        .collect()
}

fn rows<'a>(reply: &'a Value, key: &str) -> &'a [Value] {
    reply.get(key).and_then(Value::as_array).map_or(&[], |a| a)
}

/// The spanning tree as we hold it. Every list runs from a node to the root. A
/// peer still under another root has no place in ours: its list is left out.
fn tree(reply: &Value) -> Value {
    json!({
        "root": reply["root"],
        "root_npub": reply["root_npub"],
        "mine": reply["my_coords"],
        "peers": rows(reply, "peers")
            .iter()
            .filter(|p| p["coords"].as_array().and_then(|c| c.last()) == Some(&reply["root"]))
            .map(|p| p["coords"].clone())
            .collect::<Vec<_>>(),
    })
}

/// Sessions that are up. One still shaking hands isn't a session yet.
fn sessions(reply: &Value) -> Vec<Value> {
    rows(reply, "sessions")
        .iter()
        .filter(|s| s["state"] == "established")
        .map(|s| {
            json!({
                "node": s["remote_addr"],
                "npub": s["npub"],
                "rtt_ms": s["mmp"]["srtt_ms"],
                // This node opened it.
                "ours": s["is_initiator"],
            })
        })
        .collect()
}

/// The routes we hold that end at our own root, and how many more nodes we
/// know of than were handed over. One that ends at another root is stale, or
/// from a mesh split in two: it would hang a node in the wrong place, so its
/// nodes are only counted.
///
/// A route stops where the rest of it was already said, by `tree` or a route
/// before it: on a big mesh that is most of it.
fn routes(reply: &Value, tree: &Value, linked: &[Value]) -> (Vec<Value>, usize) {
    let hops = |coords: &'_ Value| -> Vec<String> {
        let list = coords.as_array().map_or(&[][..], |c| c);
        list.iter()
            .filter_map(|a| a.as_str().map(str::to_string))
            .collect()
    };
    let (mut entries, elsewhere): (Vec<&Value>, Vec<&Value>) = rows(reply, "entries")
        .iter()
        .partition(|e| e["coords"].as_array().and_then(|c| c.last()) == Some(&tree["root"]));
    entries.sort_by_key(|e| std::cmp::Reverse(e["last_used_ms"].as_u64()));

    let mut said: HashSet<String> = nodes_of(linked);
    let mut up: HashMap<String, String> = HashMap::new();
    // Notes a way to the root, and gives the part of it that is new.
    let mut say = |mut way: Vec<String>| {
        let new = (0..way.len())
            .rev()
            .take_while(|&i| match way.get(i + 1) {
                Some(next) => up.get(&way[i]) == Some(next),
                None => true,
            })
            .last()
            .unwrap_or(0);
        for pair in way.windows(2) {
            up.entry(pair[0].clone()).or_insert(pair[1].clone());
        }
        said.extend(way.iter().cloned());
        way.truncate(new + 1);
        way
    };
    for coords in [&tree["mine"]].into_iter().chain(rows(tree, "peers")) {
        say(hops(coords));
    }
    let (kept, left) = entries.split_at(entries.len().min(MAX_ROUTES));
    let routes = kept
        .iter()
        .map(|e| say(hops(&e["coords"])))
        .filter(|way| way.len() > 1)
        .map(|way| json!(way))
        .collect();
    let more: HashSet<String> = left
        .iter()
        .chain(&elsewhere)
        .flat_map(|e| hops(&e["coords"]))
        .filter(|node| !said.contains(node))
        .collect();
    (routes, more.len())
}

fn nodes_of(rows: &[Value]) -> HashSet<String> {
    rows.iter()
        .filter_map(|r| r["node"].as_str().map(str::to_string))
        .collect()
}

fn node_of(npub: &str) -> Option<String> {
    let peer = fips::fips_core::identity::PeerIdentity::from_npub(npub).ok()?;
    Some(
        peer.node_addr()
            .as_bytes()
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect(),
    )
}

/// The npubs we hold for the nodes in `known`; the rest of the identity cache
/// (names once looked up) has no place on the map.
fn npubs(reply: &Value, known: &HashSet<String>) -> Vec<Value> {
    rows(reply, "entries")
        .iter()
        .filter(|e| e["node_addr"].as_str().is_some_and(|a| known.contains(a)))
        .map(|e| json!({"node": e["node_addr"], "npub": e["npub"]}))
        .collect()
}

/// Ask the node for the map. A part that couldn't be read is left out and
/// said so in `error`, so the page never draws an old answer as if it held.
pub async fn read(control: &ControlClient, own_npub: &str, saved: &[SavedPeer]) -> Value {
    let (peers, tree_reply, session_reply, cache, identities) = tokio::join!(
        control.show_peers(),
        control.request("show_tree", None),
        control.request("show_sessions", None),
        control.request("show_cache", None),
        control.request("show_identity_cache", None),
    );
    let error = [
        peers.as_ref().err(),
        tree_reply.as_ref().err(),
        session_reply.as_ref().err(),
        cache.as_ref().err(),
        identities.as_ref().err(),
    ]
    .into_iter()
    .flatten()
    .next()
    .cloned();
    let tree = tree_reply.as_ref().map(tree).unwrap_or(Value::Null);
    let links = links(&peers.unwrap_or_default());
    let (routes, more) = cache.map(|c| routes(&c, &tree, &links)).unwrap_or_default();
    let known: HashSet<String> = routes
        .iter()
        .chain(rows(&tree, "peers"))
        .chain([&tree["mine"]])
        .filter_map(Value::as_array)
        .flatten()
        .filter_map(|a| a.as_str().map(str::to_string))
        .collect();
    json!({
        "running": true,
        "error": error,
        "node": node_of(own_npub),
        "npub": own_npub,
        "links": links,
        "tree": tree,
        "sessions": session_reply.map(|s| sessions(&s)).unwrap_or_default(),
        "routes": routes,
        // Nodes it knows of that are not in this read.
        "more": more,
        "npubs": identities.map(|i| npubs(&i, &known)).unwrap_or_default(),
        "public": crate::bootstrap::RECOMMENDED
            .iter()
            .map(|r| json!({"node": node_of(r.npub), "npub": r.npub}))
            .collect::<Vec<_>>(),
        "saved": saved
            .iter()
            .map(|p| {
                json!({
                    "node": node_of(&p.npub),
                    "npub": p.npub,
                    "alias": p.alias,
                    // May open connections to this phone.
                    "device": p.device,
                })
            })
            .collect::<Vec<_>>(),
    })
}

/// Start a check of whether `npub` answers. Its id, for [`probe_poll`].
pub async fn probe_start(control: &ControlClient, npub: &str) -> Option<u64> {
    let reply = control
        .request("probe_start", Some(json!({"npub": npub})))
        .await;
    reply.ok()?["probe_id"].as_u64()
}

/// How a check stands: `running`, or what it found (see [`answer`]).
pub async fn probe_poll(control: &ControlClient, id: u64) -> String {
    match control
        .request("probe_poll", Some(json!({"probe_id": id})))
        .await
    {
        Ok(reply) if reply["state"] == "done" => answer(&reply["report"]),
        Ok(_) => "running".into(),
        Err(_) => "none".into(),
    }
}

/// Did the device itself answer: it was found just now, it shook hands, or
/// its own report came back. A place or a session known before proves nothing.
///
/// `reached 3` (`reached` when the hops aren't known), `missed`, `unsure` when
/// nothing came back over a session that was open already, `none` for no
/// answer at all.
fn answer(report: &Value) -> String {
    let ok = |stage: &str| report[stage]["verdict"] == "ok";
    let reached = ok("rtt")
        || report["rtt"]["reports_seen"].as_u64().unwrap_or(0) > 0
        || ok("session") && report["session"]["preexisting"] != true
        || ok("discovery") && report["discovery"]["source"] == "lookup";
    if reached {
        return match report["path"]["tree_distance"].as_u64() {
            Some(hops) if hops > 0 => format!("reached {hops}"),
            _ => "reached".into(),
        };
    }
    match report["overall"].as_str() {
        Some("failed") => "missed",
        Some("ok" | "partial") => "unsure",
        _ => "none",
    }
    .into()
}

#[cfg(test)]
mod tests {
    use super::*;
    use fips_host::control::PeerPath;

    fn peer(transport: &str, instance: &str, addr: &str) -> PeerView {
        PeerView {
            node_addr_hex: "aa".into(),
            connected: true,
            transport: transport.into(),
            transport_addr: addr.into(),
            paths: if instance.is_empty() {
                Vec::new()
            } else {
                vec![PeerPath {
                    transport_type: transport.into(),
                    instance: instance.into(),
                    active: true,
                    ..Default::default()
                }]
            },
            ..Default::default()
        }
    }

    #[test]
    fn a_link_is_named_by_what_carries_it() {
        let of = |t, i, a| link_kind(&peer(t, i, a)).to_string();
        assert_eq!(of("udp", "public", "203.0.113.7:2121"), "udp");
        assert_eq!(of("tcp", "tcp", "203.0.113.7:443"), "tcp");
        assert_eq!(of("udp", "lan", "[fe80::1%3]:4871"), "lan");
        assert_eq!(of("udp", "aware2", "[fe80::1%5]:4874"), "aware");
        assert_eq!(of("ble", "ble", "hci0/AA:BB:CC:DD:EE:FF"), "ble");
        assert_eq!(of("usb", "", "usb0"), "usb");
        // No path reported yet: the address tells Wi-Fi from the internet.
        assert_eq!(of("udp", "", "[::ffff:192.168.8.2]:4871"), "lan");
        assert_eq!(of("udp", "", "[fe80::1%wlan0]:4871"), "lan");
        assert_eq!(of("udp", "", "[::ffff:203.0.113.7]:2121"), "udp");
    }

    #[test]
    fn a_peer_that_dropped_is_not_a_link() {
        let gone = PeerView {
            connected: false,
            ..peer("udp", "public", "203.0.113.7:2121")
        };
        assert!(links(&[gone]).is_empty());
    }

    #[test]
    fn a_link_gives_no_network_address_away() {
        let out = json!(links(&[peer("udp", "public", "203.0.113.7:2121")])).to_string();
        assert!(!out.contains("203.0.113.7"), "{out}");
    }

    #[test]
    fn only_sessions_that_are_up_count() {
        let reply = json!({"sessions": [
            {"remote_addr": "01", "state": "established", "npub": "npub1x", "is_initiator": false, "mmp": {"srtt_ms": 41.5}},
            {"remote_addr": "02", "state": "initiating"},
        ]});
        assert_eq!(
            json!(sessions(&reply)),
            json!([{"node": "01", "npub": "npub1x", "rtt_ms": 41.5, "ours": false}])
        );
    }

    #[test]
    fn a_peer_under_another_root_has_no_place_in_our_tree() {
        let reply = json!({"root": "0f", "my_coords": ["me", "0f"], "peers": [
            {"coords": ["01", "02", "0e"]},
            {"coords": ["03", "0f"]},
            {"coords": []},
            {"coords": null},
        ]});
        assert_eq!(tree(&reply)["peers"], json!([["03", "0f"]]));
    }

    #[test]
    fn a_route_to_another_root_is_left_out() {
        let reply = json!({"entries": [
            {"node_addr": "01", "coords": ["01", "0f"], "last_used_ms": 1},
            {"node_addr": "02", "coords": ["02", "0e"], "last_used_ms": 2},
            {"node_addr": "03", "coords": ["03", "0f"], "last_used_ms": 3},
            {"node_addr": "04", "coords": [], "last_used_ms": 4},
        ]});
        assert_eq!(
            json!(routes(&reply, &json!({"root": "0f"}), &[])),
            json!([[["03", "0f"], ["01", "0f"]], 2]),
            "its nodes are counted"
        );
    }

    #[test]
    fn past_the_limit_each_node_is_counted_once() {
        let mut entries: Vec<Value> = (0..MAX_ROUTES)
            .map(|i| json!({"node_addr": format!("n{i}"), "coords": [format!("n{i}"), "up", "0f"], "last_used_ms": 9}))
            .collect();
        // Used longest ago, so left out: two new nodes, one of them on both
        // ways; then a linked one, a peer's, and one under another root.
        for coords in [
            json!(["x", "y", "up", "0f"]),
            json!(["y", "up", "0f"]),
            json!(["linked", "up", "0f"]),
            json!(["peer", "0f"]),
            json!(["z", "0e"]),
        ] {
            entries.push(json!({"node_addr": coords[0], "coords": coords, "last_used_ms": 1}));
        }
        let tree = json!({"root": "0f", "mine": ["me", "0f"], "peers": [["peer", "0f"]]});
        let (kept, more) = routes(
            &json!({"entries": entries}),
            &tree,
            &[json!({"node": "linked"})],
        );
        assert_eq!(kept.len(), MAX_ROUTES);
        assert_eq!(more, 4, "x and y, z and its root");
        // The way up is said once; after that a route stops at it.
        assert_eq!(kept[0], json!(["n0", "up", "0f"]));
        assert_eq!(kept[1], json!(["n1", "up"]));
    }

    #[test]
    fn npubs_of_nodes_off_the_map_stay_out() {
        let reply = json!({"entries": [
            {"node_addr": "01", "npub": "npub1on"},
            {"node_addr": "02", "npub": "npub1off"},
        ]});
        let known = HashSet::from(["01".to_string()]);
        assert_eq!(
            json!(npubs(&reply, &known)),
            json!([{"node": "01", "npub": "npub1on"}])
        );
    }

    #[test]
    fn only_the_device_itself_counts_as_an_answer() {
        let of = |report: Value| answer(&report);
        let known = json!({"verdict": "ok", "source": "cache"});
        let old = json!({"verdict": "ok", "preexisting": true});
        assert_eq!(
            of(json!({"overall": "ok", "rtt": {"verdict": "ok"}, "path": {"tree_distance": 4}})),
            "reached 4"
        );
        assert_eq!(
            of(json!({"overall": "partial", "session": {"verdict": "ok", "preexisting": false}})),
            "reached"
        );
        assert_eq!(
            of(
                json!({"overall": "failed", "discovery": {"verdict": "ok", "source": "lookup"},
                "session": {"verdict": "failed"}})
            ),
            "reached",
            "it answered the lookup just now"
        );
        assert_eq!(
            of(json!({"overall": "partial", "discovery": known, "session": old})),
            "unsure",
            "an old session proves nothing"
        );
        assert_eq!(
            of(json!({"overall": "failed", "discovery": known, "session": {"verdict": "failed"}})),
            "missed"
        );
        assert_eq!(of(json!({})), "none");
    }
}
