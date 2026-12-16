#!/usr/bin/env python3
#
# Copyright 2026 AdNotFound
#
# This file is part of EhViewer
#
# EhViewer is free software: you can redistribute it and/or
# modify it under the terms of the GNU General Public License as
# published by the Free Software Foundation, either version 3 of the
# License, or (at your option) any later version.
#
# EhViewer is distributed in the hope that it will be useful, but
# WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
# or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License along with EhViewer.
# If not, see <https://www.gnu.org/licenses/>.
#

"""Sync hosts.json with public DNS.

Resolves A and AAAA records for every tracked host through two independent
DoH providers (Cloudflare and Google), merges the answers, and rewrites
config/hosts.json in the repository. Run by .github/workflows/update-hosts.yml;
can also be run by hand.

Safety rules:
- Curated anchor IPs (such as Cloudflare front IPs for API, and direct origin
  IPs for ExHentai) are preserved across updates.
- Invalid, loopback, private, or bogon IPs are strictly discarded.
- A host that resolves to nothing on all providers keeps its previous
  entries, so a transient resolver failure can never wipe the table.
- IPv4 and IPv6 families are tracked independently; resolver errors preserve the
  previous family untouched, while authoritative misses require consecutive
  failures (when state tracking is enabled) before removing stale IPs.
- If no host has any IP changes, hosts.json is left untouched (no empty commit).
"""
import argparse
import ipaddress
import json
import sys
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

HOSTS = [
    "e-hentai.org",
    "forums.e-hentai.org",
    "repo.e-hentai.org",
    "api.e-hentai.org",
    "ehgt.org",
    "gt0.ehgt.org",
    "gt1.ehgt.org",
    "gt2.ehgt.org",
    "gt3.ehgt.org",
    "ul.ehgt.org",
    "exhentai.org",
    "s.exhentai.org",
    "raw.githubusercontent.com",
]

PROVIDERS = [
    "https://cloudflare-dns.com/dns-query?name={name}&type={rtype}",
    "https://dns.google/resolve?name={name}&type={rtype}",
]

TYPE_CODES = {"A": 1, "AAAA": 28}

# Curated anchor IPs to preserve:
# - exhentai.org: origin IPs directly
# - api.e-hentai.org: Cloudflare front IPs as fallback
CURATED_ANCHORS = {
    "exhentai.org": [
        "178.175.128.251", "178.175.128.252", "178.175.128.253", "178.175.128.254",
        "178.175.129.251", "178.175.129.252", "178.175.129.253", "178.175.129.254",
        "178.175.132.19", "178.175.132.20", "178.175.132.21", "178.175.132.22",
    ],
    "api.e-hentai.org": [
        "172.66.132.196", "172.66.140.62",
    ],
}

PINNED = {"exhentai.org"}

ROOT = Path(__file__).resolve().parent.parent
TARGET = ROOT / "config" / "hosts.json"


def normalize_public_ip(ip_str: str, expected_version: int | None = None) -> str | None:
    """Validate and canonicalize a public IP address, returning None if unsafe."""
    try:
        addr = ipaddress.ip_address(ip_str)
    except ValueError:
        return None
    if expected_version is not None and addr.version != expected_version:
        return None
    if addr.version == 6 and addr.ipv4_mapped is not None:
        return None
    if not (addr.is_global and not addr.is_loopback and not addr.is_multicast and not addr.is_unspecified):
        return None
    return str(addr)


def is_safe_public_ip(ip_str: str) -> bool:
    return normalize_public_ip(ip_str) is not None


def query(provider: str, name: str, rtype: str) -> set[str]:
    url = provider.format(name=name, rtype=rtype)
    request = urllib.request.Request(
        url,
        headers={"accept": "application/dns-json", "User-Agent": "hosts-sync"},
    )
    with urllib.request.urlopen(request, timeout=20) as response:
        payload = json.load(response)
    status = payload.get("Status")
    if status != 0:
        raise RuntimeError(f"DNS status {status}")
    wanted = TYPE_CODES[rtype]
    expected_version = 4 if rtype == "A" else 6
    ips: set[str] = set()
    for answer in payload.get("Answer", []):
        if answer.get("type") != wanted:
            continue
        normalized = normalize_public_ip(str(answer.get("data", "")), expected_version)
        if normalized is not None:
            ips.add(normalized)
    return ips


def resolve(name: str, rtype: str) -> tuple[set[str], bool]:
    merged: set[str] = set()
    resolved_ok = False
    for provider in PROVIDERS:
        try:
            merged |= query(provider, name, rtype)
            resolved_ok = True
        except Exception as exc:  # one provider down must not fail the sync
            print(f"warn: {provider.split('/')[2]} {name} {rtype}: {exc}", file=sys.stderr)
    return merged, resolved_ok


def sort_ips(ips: set[str]) -> list[str]:
    def key(ip: str):
        addr = ipaddress.ip_address(ip)
        return (addr.version, int(addr))

    return sorted(ips, key=key)


def split_families(ips: set[str]) -> tuple[set[str], set[str]]:
    v4 = {ip for ip in ips if ":" not in ip}
    v6 = {ip for ip in ips if ":" in ip}
    return v4, v6


def reconcile_family(
    prev_ips: set[str],
    resolved_ips: set[str],
    resolved_ok: bool,
    anchors: set[str],
    miss_counts: dict[str, int],
    miss_threshold: int,
) -> tuple[set[str], dict[str, int]]:
    """Merge previous and resolved IPs for one address family with miss-threshold grace."""
    if not resolved_ok:
        preserved_misses = {
            ip: miss_counts[ip]
            for ip in prev_ips
            if ip in miss_counts and ip not in anchors
        }
        return set(prev_ips), preserved_misses

    effective = set(resolved_ips)
    updated_misses: dict[str, int] = {}
    for ip in prev_ips:
        if ip in anchors or ip in resolved_ips:
            continue
        count = miss_counts.get(ip, 0) + 1
        if count < miss_threshold:
            effective.add(ip)
            updated_misses[ip] = count
    return effective, updated_misses


def load_previous(target: Path) -> tuple[dict[str, list[str]], int]:
    if not target.exists():
        return {}, 0
    doc = json.loads(target.read_text(encoding="utf-8"))
    raw_hosts = doc.get("hosts", {})
    hosts = raw_hosts if isinstance(raw_hosts, dict) else {}
    raw_version = doc.get("version", 0)
    version = raw_version if isinstance(raw_version, int) and not isinstance(raw_version, bool) and raw_version >= 0 else 0
    return hosts, version


def load_miss_state(state_file: Path | None) -> dict[str, dict[str, int]]:
    if state_file is None or not state_file.exists():
        return {}
    try:
        payload = json.loads(state_file.read_text(encoding="utf-8"))
        raw_misses = payload.get("misses", {})
        if not isinstance(raw_misses, dict):
            return {}
        cleaned: dict[str, dict[str, int]] = {}
        for host, entries in raw_misses.items():
            if not isinstance(host, str) or not isinstance(entries, dict):
                continue
            host_map = {
                ip: count
                for ip, count in entries.items()
                if isinstance(ip, str) and isinstance(count, int) and not isinstance(count, bool) and count > 0
            }
            if host_map:
                cleaned[host] = host_map
        return cleaned
    except Exception as exc:
        print(f"warn: failed to load miss state {state_file}: {exc}", file=sys.stderr)
        return {}


def write_json_atomically(path: Path, document: object) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = path.with_name(f"{path.name}.tmp")
    content = json.dumps(document, indent=2, sort_keys=True) + "\n"
    try:
        tmp_path.write_text(content, encoding="utf-8")
        tmp_path.replace(path)
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Sync hosts.json with public DNS.")
    parser.add_argument(
        "--state-file",
        type=Path,
        default=None,
        help="Optional JSON file persisting consecutive miss counts across runs.",
    )
    parser.add_argument(
        "--miss-threshold",
        type=int,
        default=None,
        help="Consecutive authoritative misses required before dropping an IP (default: 2 with --state-file, 1 otherwise).",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Resolve and report changes without modifying hosts.json or state file.",
    )
    return parser.parse_args(argv)


def sync_hosts(
    target: Path = TARGET,
    state_file: Path | None = None,
    miss_threshold: int | None = None,
    dry_run: bool = False,
    updated_date: str | None = None,
) -> int:
    if miss_threshold is None:
        effective_threshold = 2 if state_file is not None else 1
    else:
        effective_threshold = max(1, miss_threshold)

    previous, prev_version = load_previous(target)
    prev_misses = load_miss_state(state_file)
    next_misses: dict[str, dict[str, int]] = {}
    hosts: dict[str, list[str]] = {}

    for name in HOSTS:
        raw_anchors = {
            norm
            for ip in CURATED_ANCHORS.get(name, [])
            if (norm := normalize_public_ip(ip)) is not None
        }
        prev_ips = {
            norm
            for ip in previous.get(name, [])
            if (norm := normalize_public_ip(ip)) is not None
        }
        if name in PINNED:
            hosts[name] = sort_ips(prev_ips | raw_anchors)
            continue

        prev_v4, prev_v6 = split_families(prev_ips)
        anchors_v4, anchors_v6 = split_families(raw_anchors)
        host_misses = prev_misses.get(name, {})
        misses_v4 = {ip: c for ip, c in host_misses.items() if ":" not in ip}
        misses_v6 = {ip: c for ip, c in host_misses.items() if ":" in ip}

        res_v4, ok_v4 = resolve(name, "A")
        res_v6, ok_v6 = resolve(name, "AAAA")

        effective_v4, next_v4_misses = reconcile_family(
            prev_v4, res_v4, ok_v4, anchors_v4, misses_v4, effective_threshold,
        )
        effective_v6, next_v6_misses = reconcile_family(
            prev_v6, res_v6, ok_v6, anchors_v6, misses_v6, effective_threshold,
        )

        fresh = effective_v4 | effective_v6 | raw_anchors
        merged_host_misses = {**next_v4_misses, **next_v6_misses}
        if not fresh:
            print(f"warn: {name} resolved nowhere, keeping previous entries", file=sys.stderr)
            fresh = prev_ips | raw_anchors
            merged_host_misses = dict(host_misses)

        if merged_host_misses:
            next_misses[name] = merged_host_misses
        hosts[name] = sort_ips(fresh)

    if state_file is not None and not dry_run:
        write_json_atomically(state_file, {"misses": next_misses})

    changed = [
        name for name in HOSTS
        if set(hosts.get(name, [])) != set(previous.get(name, []))
    ]
    if not changed and set(hosts.keys()) == set(previous.keys()):
        print("hosts.json already up to date (no IP changes)")
        return 0

    document = {
        "version": prev_version + 1,
        "updated": updated_date or datetime.now(timezone.utc).date().isoformat(),
        "hosts": hosts,
    }
    if not dry_run:
        write_json_atomically(target, document)
    print(f"hosts.json updated (v{document['version']}): {', '.join(changed)}")
    return 0


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    return sync_hosts(
        target=TARGET,
        state_file=args.state_file,
        miss_threshold=args.miss_threshold,
        dry_run=args.dry_run,
    )


if __name__ == "__main__":
    sys.exit(main())
