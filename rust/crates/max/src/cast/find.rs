//! Finds the TVs with Google Cast on the same network. It asks for them by multicast DNS and reads their answers.

use std::collections::BTreeMap;
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::sync::Arc;
use std::time::Duration;

use tokio::net::UdpSocket;
use tokio::sync::mpsc;

use super::Device;

const SERVICE: &str = "_googlecast._tcp.local";
const GROUP: (Ipv4Addr, u16) = (Ipv4Addr::new(224, 0, 0, 251), 5353);
/// So long after each other it asks. The last pause repeats.
const PAUSES: &[u64] = &[1, 2, 4, 8];

const A: u16 = 1;
const PTR: u16 = 12;
const TXT: u16 = 16;
const SRV: u16 = 33;

/// Calls `found` with all TVs whenever there is a new one. It goes on until it is dropped.
pub async fn search(found: impl Fn(Vec<Device>)) {
    let (heard, mut answers) = mpsc::channel(32);
    let mut tasks = tokio::task::JoinSet::new();
    for address in addresses() {
        let Ok(socket) = UdpSocket::bind((address, 0)).await else { continue };
        let socket = Arc::new(socket);
        let (asks, heard) = (socket.clone(), heard.clone());
        tasks.spawn(async move {
            for pause in PAUSES.iter().chain(std::iter::repeat(&PAUSES[PAUSES.len() - 1])) {
                let _ = asks.send_to(&question(), GROUP).await;
                tokio::time::sleep(Duration::from_secs(*pause)).await;
            }
        });
        tasks.spawn(async move {
            let mut packet = vec![0; 9000];
            loop {
                match socket.recv_from(&mut packet).await {
                    Ok((length, from)) => {
                        let devices = read(&packet[..length], from.ip());
                        if !devices.is_empty() && heard.send(devices).await.is_err() {
                            return;
                        }
                    }
                    // Windows tells here that nobody took a question.
                    Err(_) => tokio::time::sleep(Duration::from_millis(100)).await,
                }
            }
        });
    }
    drop(heard);
    let mut all = BTreeMap::new();
    while let Some(devices) = answers.recv().await {
        let mut new = false;
        for device in devices {
            let id = device.id.clone();
            new |= all.insert(id, device.clone()).as_ref() != Some(&device);
        }
        if new {
            let mut all: Vec<Device> = all.values().cloned().collect();
            all.sort_by_key(|device| device.name.to_lowercase());
            found(all);
        }
    }
}

/// Where this computer is on each of its networks.
fn addresses() -> Vec<Ipv4Addr> {
    use network_interface::{Addr, NetworkInterface, NetworkInterfaceConfig};
    let mut addresses: Vec<Ipv4Addr> = NetworkInterface::show()
        .unwrap_or_default()
        .iter()
        .flat_map(|network| &network.addr)
        .filter_map(|address| match address {
            Addr::V4(address) => Some(address.ip),
            Addr::V6(_) => None,
        })
        .filter(|address| !address.is_loopback())
        .collect();
    if addresses.is_empty() {
        addresses.push(Ipv4Addr::UNSPECIFIED);
    }
    addresses.sort();
    addresses.dedup();
    addresses
}

fn question() -> Vec<u8> {
    let mut packet = vec![0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0];
    for label in SERVICE.split('.') {
        packet.push(label.len() as u8);
        packet.extend(label.as_bytes());
    }
    // The class says that an answer to this computer alone is enough.
    packet.extend([0, 0, PTR as u8, 0x80, 1]);
    packet
}

struct Record {
    name: String,
    kind: u16,
    /// Where its data is in the packet.
    from: usize,
    to: usize,
}

/// The TVs an answer tells about. Speakers have no screen, so they are left out.
fn read(packet: &[u8], from: IpAddr) -> Vec<Device> {
    let records = records(packet).unwrap_or_default();
    let of = |kind: u16, name: &str| {
        records.iter().find(|record| record.kind == kind && record.name.eq_ignore_ascii_case(name))
    };
    let service = format!(".{SERVICE}");
    let mut devices = Vec::new();
    for record in records.iter().filter(|record| record.kind == SRV) {
        let long = record.name.len() > service.len();
        if !long || !record.name.to_ascii_lowercase().ends_with(&service) || record.to - record.from < 7 {
            continue;
        }
        let port = u16::from_be_bytes([packet[record.from + 4], packet[record.from + 5]]);
        let host = name(packet, record.from + 6).map(|(host, _)| host).unwrap_or_default();
        let address = of(A, &host)
            .and_then(|record| <[u8; 4]>::try_from(&packet[record.from..record.to]).ok())
            .map_or(from, |bytes| IpAddr::from(Ipv4Addr::from(bytes)));
        let facts = of(TXT, &record.name).map(|record| facts(&packet[record.from..record.to])).unwrap_or_default();
        let fact = |name: &str| facts.get(name).map(String::as_str).unwrap_or_default();
        if fact("ca").parse::<u32>().is_ok_and(|able| able & 1 == 0) {
            continue;
        }
        let own = &record.name[..record.name.len() - service.len()];
        let or_own = |text: &str| if text.is_empty() { own.to_owned() } else { text.to_owned() };
        devices.push(Device {
            id: or_own(fact("id")),
            name: or_own(fact("fn")),
            model: fact("md").to_owned(),
            address: SocketAddr::new(address, port),
        });
    }
    devices
}

fn records(packet: &[u8]) -> Option<Vec<Record>> {
    let number = |at: usize| Some(u16::from_be_bytes([*packet.get(at)?, *packet.get(at + 1)?]));
    // Only answers.
    if packet.get(2)? & 0x80 == 0 {
        return None;
    }
    let mut at = 12;
    for _ in 0..number(4)? {
        at = name(packet, at)?.1 + 4;
    }
    let count = usize::from(number(6)?) + usize::from(number(8)?) + usize::from(number(10)?);
    let mut records = Vec::new();
    for _ in 0..count {
        let Some((name, after)) = name(packet, at) else { break };
        let (Some(kind), Some(length)) = (number(after), number(after + 8)) else { break };
        let from = after + 10;
        let to = from + usize::from(length);
        if to > packet.len() {
            break;
        }
        records.push(Record { name, kind, from, to });
        at = to;
    }
    Some(records)
}

/// The name at a place in the packet, and what comes after it. Names point to earlier ones that end the same.
fn name(packet: &[u8], mut at: usize) -> Option<(String, usize)> {
    let mut labels: Vec<String> = Vec::new();
    let mut after = None;
    let mut jumps = 0;
    loop {
        let length = usize::from(*packet.get(at)?);
        if length >= 0xC0 {
            let to = (length & 0x3F) << 8 | usize::from(*packet.get(at + 1)?);
            after.get_or_insert(at + 2);
            jumps += 1;
            if jumps > 16 {
                return None;
            }
            at = to;
        } else if length == 0 {
            return Some((labels.join("."), after.unwrap_or(at + 1)));
        } else {
            labels.push(String::from_utf8_lossy(packet.get(at + 1..at + 1 + length)?).into_owned());
            if labels.len() > 32 {
                return None;
            }
            at += 1 + length;
        }
    }
}

/// Such as "fn=Living Room TV", each with its length in front.
fn facts(mut data: &[u8]) -> BTreeMap<String, String> {
    let mut facts = BTreeMap::new();
    while let Some((&length, rest)) = data.split_first() {
        let Some((fact, rest)) = rest.split_at_checked(usize::from(length)) else { break };
        if let Some((name, value)) = String::from_utf8_lossy(fact).split_once('=') {
            facts.insert(name.to_lowercase(), value.to_owned());
        }
        data = rest;
    }
    facts
}

#[cfg(test)]
mod tests {
    use super::*;

    /// What a Chromecast answers, with names that point back.
    fn answer(able: &str) -> Vec<u8> {
        let mut packet = vec![0, 0, 0x84, 0, 0, 0, 0, 1, 0, 0, 0, 3];
        let service = packet.len();
        for label in SERVICE.split('.') {
            packet.push(label.len() as u8);
            packet.extend(label.as_bytes());
        }
        packet.push(0);
        packet.extend([0, 12, 0, 1, 0, 0, 0, 120, 0, 8]);
        let instance = packet.len();
        packet.extend(b"\x05Cast1");
        packet.extend([0xC0, service as u8]);
        let mut text = Vec::new();
        for fact in ["id=abc", "fn=Living Room", "md=Chromecast", able] {
            text.push(fact.len() as u8);
            text.extend(fact.as_bytes());
        }
        packet.extend([0xC0, instance as u8, 0, 16, 0x80, 1, 0, 0, 0, 120, 0, text.len() as u8]);
        packet.extend(text);
        packet.extend([0xC0, instance as u8, 0, 33, 0x80, 1, 0, 0, 0, 120, 0, 11, 0, 0, 0, 0, 0x1F, 0x49]);
        let host = packet.len();
        packet.extend(b"\x02tv\x01x\0"[..5].iter());
        let end = packet.len();
        // The host's name ends in the middle of the service's.
        packet[end - 2..].copy_from_slice(&[0xC0, service as u8 + 17]);
        packet.extend([0xC0, host as u8, 0, 1, 0x80, 1, 0, 0, 0, 120, 0, 4, 192, 168, 1, 20]);
        packet
    }

    #[test]
    fn reads_what_a_tv_tells() {
        let device = Device {
            id: "abc".into(),
            name: "Living Room".into(),
            model: "Chromecast".into(),
            address: "192.168.1.20:8009".parse().unwrap(),
        };
        let from = IpAddr::from([10, 0, 0, 1]);
        assert_eq!(read(&answer("ca=4101"), from), [device]);
    }

    #[test]
    fn leaves_speakers_out() {
        assert_eq!(read(&answer("ca=2052"), IpAddr::from([10, 0, 0, 1])), []);
    }

    #[test]
    fn broken_answers_do_no_harm() {
        let packet = answer("ca=4101");
        for length in 0..packet.len() {
            read(&packet[..length], IpAddr::from([10, 0, 0, 1]));
        }
        // A name that points to itself.
        let mut circle = vec![0, 0, 0x84, 0, 0, 0, 0, 1, 0, 0, 0, 0];
        circle.extend([0xC0, 12, 0, 33, 0, 1, 0, 0, 0, 0, 0, 0]);
        assert_eq!(read(&circle, IpAddr::from([10, 0, 0, 1])), []);
    }

    #[test]
    fn asks_for_the_service() {
        let question = question();
        assert_eq!(name(&question, 12).unwrap().0, SERVICE);
        assert_eq!(records(&question).map(|records| records.len()), None);
    }
}
