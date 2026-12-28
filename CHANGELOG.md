# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

The first release.

### Added

- **One FIPS node for the whole phone.** The app runs the node in the
  foreground with one switch, without a VPN, and brings it back after a
  reboot or an app update.
- **Phones and computers nearby**, each way with its own switch: the local
  network, Bluetooth LE, Wi-Fi Aware, and a USB cable.
- **Public nodes.** Two of the FIPS project's recommended nodes, picked per
  phone, link it to the wider mesh.
- **Devices added by npub**, typed, pasted or scanned from a QR code. FIPS finds
  the device by the address it publishes on Nostr, nearby, or through the mesh.
  An address (`host:port`) is optional, and dialled at every start.
  Its npub can be copied from the list.
- **Add a device** is the first thing on Peers, and on Home until one is added.
- **Show QR** on Home: this phone's npub as a QR code, for another device to
  scan.
- **Settings**: help route for others (off by default), the most peers at once,
  the log detail, and a reset that keeps the node's key and the devices you
  added.
- **Nicknames for devices you add.** `homelab.fips` reaches the device from this
  phone. The nickname stays on the phone, and a name already taken gets a number.
- **Devices you add can open connections to the phone** while the VPN is on.
  Nobody else can, the public nodes included. Peers saved by an earlier build
  are not let in until they are added again.
- **A Network Map.** This phone with its apps, its direct links and the devices
  you added, and every node it knows a path to. A line means connected; a link
  that is silent after a change of network says "Reconnecting…" instead. A node
  on the map can be added from there, but not a public one, and its npub copied.
  The phone checks whether it can reach the devices you added while the map is
  open. It keeps the addresses of nodes on the way for 7 days, in no backup.
- **Other apps can use the node**, with the user's permission, through the
  client library in `android/client`.
- **A VPN for apps that don't know FIPS**, off by default.
- **Links follow the phone between networks.** When Wi-Fi comes or goes,
  Android tells the node at once, and linked peers move to the new network
  without waiting for the node's next check, which Doze can delay. A peer
  that was lost is dialled again within 30 s rather than up to five
  minutes. ([#13](https://github.com/Origami74/fips-android/pull/13))
- A test that reads the node's privacy settings back, so a fips update can't
  change them unnoticed. ([#6](https://github.com/Origami74/fips-android/pull/6))
- **Bluetooth reaches iPhones and Macs.** Their adverts can't carry the
  listening PSM, so the app reads it over GATT, the way fips on macOS does.

### Changed

- **Peers found on the local network are dialled only at local addresses.**
  A name found nearby can no longer make the app dial out to the internet:
  it dials link-local, private and unique-local addresses, and ones inside
  the Wi-Fi's own subnets (no wider than /16 or /48). Refused addresses are
  logged at debug level. ([#9](https://github.com/Origami74/fips-android/pull/9))

### Fixed

- **A device added with a local IPv4 address** (`192.168.1.20:2121`) is dialled.
  The node took it for an address it had no way to reach.
- **A linked iPhone no longer loses its Bluetooth link after two minutes.** An
  iPhone can stop advertising once it is linked. The app took that silence for
  a broken scanner and restarted Bluetooth, which closed the link.
  ([#8](https://github.com/Origami74/fips-android/pull/8))
- **A busy or hostile Wi-Fi can't fill the app's memory.** It now follows at
  most 16 names found on the local network, and keeps the peers it is
  connected to. ([#10](https://github.com/Origami74/fips-android/pull/10))
- **An internal error no longer closes the app.** The node stops instead, and
  the app and its notification say why; the next start builds a fresh node.
  ([#11](https://github.com/Origami74/fips-android/pull/11))
- **Large packets reach apps on the VPN over a narrow path.** When a link on the
  way couldn't carry a packet of 1204 to 1280 bytes whole, it came in pieces
  and the VPN's firewall dropped them all. The node now puts the pieces back
  together first, and the firewall judges the whole packet.
  ([#21](https://github.com/Origami74/fips-android/issues/21))
