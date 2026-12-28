//! The Network Map's read, against real nodes: this app's node linked to a
//! second one on loopback. Pins the fips replies `mesh.rs` reads, so a fips
//! update that renames one fails here and not as an empty map.
//!
//! Binds the LAN lane's fixed port (4871), as `lifecycle.rs` does.

use std::time::{Duration, Instant};

use fips_android::core::{self, Core};
use fips_android::lanes::LAN_UDP_PORT;
use serde_json::{json, Value};

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

#[test]
fn the_map_shows_a_real_link_and_the_tree() {
    let dir = |p| {
        tempfile::Builder::new()
            .prefix(p)
            .tempdir_in("/tmp")
            .unwrap()
    };
    let (ours, theirs) = (dir("fm"), dir("fn"));

    let core = Core::new(ours.path()).unwrap();
    let own_npub = core.lock().unwrap().identity().npub().to_string();
    // The other node's only way is this one: it takes a place in our tree only
    // while we route for others.
    let mut settings = core.lock().unwrap().settings();
    settings.help_route = true;
    core.lock().unwrap().set_settings(&settings).unwrap();

    // The second node: one UDP socket on loopback, dialling ours on the LAN
    // lane, as a neighbour on the same Wi-Fi does.
    let mut config = fips::Config::new();
    config.transports.udp = fips::config::TransportInstances::Single(fips::config::UdpConfig {
        bind_addr: Some("127.0.0.1:0".into()),
        ..Default::default()
    });
    let us = json!({
        "npub": own_npub,
        "addresses": [{"transport": "udp", "addr": format!("127.0.0.1:{LAN_UDP_PORT}")}],
    });
    config.peers.push(serde_json::from_value(us).unwrap());
    fips_host::node::prepare(&mut config, &theirs.path().join("c.sock"));
    let other = fips::Node::with_identity(fips::Identity::generate(), config).unwrap();
    let (npub, addr) = (other.npub(), hex(other.node_addr().as_bytes()));

    core.lock().unwrap().start();
    let rt = tokio::runtime::Runtime::new().unwrap();
    let mut host = fips_host::node::NodeHost::new(std::sync::Arc::new(NoHooks));
    host.set_node(other);
    host.start(rt.handle()).unwrap();

    let deadline = Instant::now() + Duration::from_secs(20);
    let mesh = loop {
        let mesh: Value = serde_json::from_str(&core::mesh(&core)).unwrap();
        let linked = mesh["links"]
            .as_array()
            .is_some_and(|l| l.iter().any(|l| l["node"] == addr.as_str()));
        let placed = mesh["tree"]["peers"].as_array().is_some_and(|p| {
            p.iter().any(|c| {
                c[0] == addr.as_str() && c.as_array().unwrap().last() == Some(&mesh["tree"]["root"])
            })
        });
        if linked && placed {
            break mesh;
        }
        assert!(Instant::now() < deadline, "no link on the map: {mesh}");
        std::thread::sleep(Duration::from_millis(200));
    };

    assert_eq!(mesh["running"], true);
    assert!(mesh["error"].is_null(), "{}", mesh["error"]);
    assert_eq!(mesh["tree"]["mine"][0], mesh["node"]);
    let link = mesh["links"]
        .as_array()
        .unwrap()
        .iter()
        .find(|l| l["node"] == addr.as_str())
        .unwrap();
    assert_eq!(link["npub"], npub.as_str());
    assert_eq!(link["kind"], "lan");
    assert!(link["last_seen_ms"].as_u64().unwrap() > 1_700_000_000_000);
    assert!(!mesh.to_string().contains("127.0.0.1"), "an IP on the map");

    // A check goes to a device of the user's, and to nobody else.
    assert_eq!(core::probe_start(&core, &npub), None, "a stranger");
    core.lock().unwrap().add_peer(&npub, "", "").unwrap();
    let id = core::probe_start(&core, &npub).expect("a device is checked");
    let found = loop {
        match core::probe_poll(&core, id).as_str() {
            "running" => std::thread::sleep(Duration::from_millis(200)),
            found => break found.to_string(),
        }
        assert!(Instant::now() < deadline + Duration::from_secs(40));
    };
    assert!(found.starts_with("reached"), "{found}");

    core.lock().unwrap().stop();
    host.stop();
}

struct NoHooks;
impl fips_host::node::Hooks for NoHooks {}
