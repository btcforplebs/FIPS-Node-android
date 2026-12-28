//! "Help route for others", against real nodes: two strangers whose only way
//! to each other is through this app's node.
//!
//! Off, not one of their packets passes, while both still reach the phone
//! and the phone reaches them. On, they reach each other through it, which
//! shows the test would notice traffic.
//!
//! Binds the LAN lane's fixed port (4871), as `lifecycle.rs` does.

use std::path::Path;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use fips_android::core::{self, Core, Phase};
use fips_android::lanes::LAN_UDP_PORT;
use fips_host::control::{socket_path, ControlClient};
use fips_host::node::NodeHost;
use serde_json::{json, Value};
use tokio::runtime::Runtime;

struct NoHooks;
impl fips_host::node::Hooks for NoHooks {}

/// A node whose one peer is the phone.
struct Stranger {
    npub: String,
    host: NodeHost,
    control: ControlClient,
}

impl Stranger {
    fn start(dir: &Path, phone: &str, rt: &Runtime) -> Stranger {
        let mut config = fips::Config::new();
        config.transports.udp = fips::config::TransportInstances::Single(fips::config::UdpConfig {
            bind_addr: Some("127.0.0.1:0".into()),
            ..Default::default()
        });
        let phone = json!({
            "npub": phone,
            "addresses": [{"transport": "udp", "addr": format!("127.0.0.1:{LAN_UDP_PORT}")}],
        });
        config.peers.push(serde_json::from_value(phone).unwrap());
        let socket = socket_path(&dir.to_string_lossy());
        fips_host::node::prepare(&mut config, Path::new(&socket));
        let node = fips::Node::with_identity(fips::Identity::generate(), config).unwrap();
        let npub = node.npub();
        let mut host = NodeHost::new(Arc::new(NoHooks));
        host.set_node(node);
        host.start(rt.handle()).unwrap();
        Stranger {
            npub,
            host,
            control: ControlClient::new(socket),
        }
    }

    /// Whether `npub` answers this node, asked over and over for `within`.
    fn reaches(&self, npub: &str, within: Duration, rt: &Runtime) -> bool {
        let deadline = Instant::now() + within;
        while Instant::now() < deadline {
            let started = rt.block_on(
                self.control
                    .request("probe_start", Some(json!({"npub": npub}))),
            );
            let Some(id) = started.ok().and_then(|r| r["probe_id"].as_u64()) else {
                std::thread::sleep(Duration::from_millis(200));
                continue;
            };
            loop {
                let poll = rt.block_on(
                    self.control
                        .request("probe_poll", Some(json!({"probe_id": id}))),
                );
                let Ok(poll) = poll else { break };
                if poll["state"] == "done" {
                    // A round trip, or a session made just now: `npub` answered.
                    let report = &poll["report"];
                    if report["rtt"]["verdict"] == "ok"
                        || report["session"]["verdict"] == "ok"
                            && report["session"]["preexisting"] != true
                    {
                        return true;
                    }
                    break;
                }
                std::thread::sleep(Duration::from_millis(200));
            }
        }
        false
    }
}

fn forwarded(control: &ControlClient, rt: &Runtime) -> u64 {
    let status = rt.block_on(control.request("show_status", None)).unwrap();
    status["forwarding"]["forwarded_packets"].as_u64().unwrap()
}

fn phone_reaches(core: &Mutex<Core>, npub: &str) -> bool {
    let deadline = Instant::now() + Duration::from_secs(30);
    while Instant::now() < deadline {
        if let Some(id) = core::probe_start(core, npub) {
            loop {
                match core::probe_poll(core, id).as_str() {
                    "running" => std::thread::sleep(Duration::from_millis(200)),
                    found if found.starts_with("reached") => return true,
                    _ => break,
                }
            }
        }
        std::thread::sleep(Duration::from_millis(200));
    }
    false
}

fn dir() -> tempfile::TempDir {
    // Short path: a Unix socket path holds about 104 bytes on macOS.
    tempfile::Builder::new()
        .prefix("fr")
        .tempdir_in("/tmp")
        .unwrap()
}

/// Whether the strangers reach each other, and how many packets the phone
/// passed on.
fn run(help_route: bool) -> (bool, u64) {
    let rt = Runtime::new().unwrap();
    let (phone_dir, a_dir, b_dir) = (dir(), dir(), dir());
    let core = Core::new(phone_dir.path()).unwrap();
    let phone = {
        let mut core = core.lock().unwrap();
        let mut settings = core.settings();
        assert!(!settings.help_route, "off until someone turns it on");
        settings.help_route = help_route;
        core.set_settings(&settings).unwrap();
        core.identity().npub().to_string()
    };
    let mut a = Stranger::start(a_dir.path(), &phone, &rt);
    let mut b = Stranger::start(b_dir.path(), &phone, &rt);
    core.lock().unwrap().add_peer(&a.npub, "", "").unwrap();
    core.lock().unwrap().start();

    let long = Duration::from_secs(30);
    assert!(a.reaches(&phone, long, &rt), "a can't reach the phone");
    assert!(b.reaches(&phone, long, &rt), "b can't reach the phone");
    assert!(phone_reaches(&core, &a.npub), "the phone can't reach a");

    let there = a.reaches(&b.npub, Duration::from_secs(20), &rt);
    let control = ControlClient::new(socket_path(&phone_dir.path().to_string_lossy()));
    let status: Value = rt.block_on(control.request("show_status", None)).unwrap();
    assert_eq!(status["is_leaf_only"], !help_route);
    let passed = forwarded(&control, &rt);

    a.host.stop();
    b.host.stop();
    core.lock().unwrap().stop();
    let deadline = Instant::now() + long;
    while core.lock().unwrap().phase() != Phase::Off {
        assert!(Instant::now() < deadline, "the node didn't stop");
        std::thread::sleep(Duration::from_millis(100));
    }
    (there, passed)
}

#[test]
fn off_carries_nothing_for_others_and_on_does() {
    let (there, passed) = run(true);
    assert!(there && passed > 0, "on: reached {there}, passed {passed}");
    let (there, passed) = run(false);
    assert!(
        !there && passed == 0,
        "off: reached {there}, passed {passed}"
    );
}
