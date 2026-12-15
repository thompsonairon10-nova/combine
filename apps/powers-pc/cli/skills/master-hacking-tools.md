---
name: master-hacking-tools
description: Master hacking tools — authorized pentest lab workflow (recon, network, web, wireless, forensics). Use for learning/using Kali tools in labs you own or are authorized to test.
license: MIT
compatibility: Requires authorization for any target; default scope is local labs only (localhost, 127.0.0.1, lab VMs, CTF/lab ranges).
metadata: {"openclaw": {"requires": {"env": []}}}
---

# Master Hacking Tools — Authorized Lab Skill

Learned from YouTube pentest courses + official docs. Default to LOCAL LABS ONLY: localhost, 127.0.0.1, your own VMs/docker, CTF/lab ranges. Never scan/test a system without explicit written authorization. No production, cloud metadata (169.254.169.254), or third-party targets without paper + scope.txt.

## Guardrails (always)
1. Authorization gate: confirm owner/authorized in writing before any active scan; record in engagement/authorization.md.
2. Scope allowlist: engagement/scope.txt — one host/CIDR per line. Every nmap/curl/payload must be in scope. Stop on off-scope redirect.
3. Destructive payloads (DROP/DELETE, rm, writes) need approval first.
4. Rate-limit ~200ms+ between active requests to a host; evidence to engagement/evidence/, redact creds/tokens (last 6 chars in chat).
5. Report language: "no exploitable issues FOUND in scope X within time T using methods Y" — never "secure".

## Tool Map (Kali core)
- **Recon/OSINT:** nmap, masscan, whois, dig, nslookup, theHarvester, Shodan (API), recon-ng, SpiderFoot
- **Network:** nmap (-sV -sC --script vuln only in lab), netcat, socat, tcpdump, Wireshark, Ettercap (lab only)
- **Web:** Burp Suite (proxy), OWASP ZAP, Nikto, sqlmap (lab DBs only), Hydra (lab auth only), WPScan, dirb/gobuster/ffuf, WhatWeb, Wappalyzer
- **Wireless:** aircrack-ng suite, airmon-ng, airodump-ng, wifite, reaver, hashcat (own hashes only)
- **Password/crypto:** hashcat, John the Ripper, Hydra, Metasploit (authorized lab modules), searchsploit
- **Forensics:** Autopsy, Volatility, Sleuth Kit (fls/icat), strings, binwalk, foremost/scalpel
- **Exploit dev / reverse:** Metasploit, GDB, radare2, Ghidra, binwalk, python3, nc
- **Reporting:** Dradis, Faraday, custom markdown reports
- **Advanced (2026 Kali):** AI-assisted exploitation frameworks, Wi-Fi auditing suites, modern proxy/API fuzzers, cloud security (Prowler, ScoutSuite, Trivy), container security (Trivy, Clair), secret scanning (TruffleHog, Gitleaks), subdomain takeover checks, Nuclei template scans (your lab only), BloodHound (AD lab only), Sliver / Mythic C2 (lab only), Wireshark + Zeek, YARA rules
- **Recon (full Kali list):** Amass, AutoRecon, DMitry, Legion, Nmap/Zenmap, theHarvester, Unicornscan, dnsmap, dnsrecon, dnsenum, massdns, assetfinder, arjun, dirb/dirbuster/dirsearch, feroxbuster, ffuf, gobuster, gospider, subfinder, sublist3r, recon-ng, SpiderFoot, Sherlock, photon, Maltego, urlcrazy, wfuzz
- **Web vuln:** Burp Suite, Caido, Nikto, Nuclei, Wapiti, Skipfish, WhatWeb, WPScan, ZAP, SSTIMap, SJoomScan, wafw00f
- **AD / lateral (lab only):** Impacket, CrackMapExec/NetExec, Evil-WinRM, Mimikatz, Rubeus, BloodHound/AzureHound, Kerberoast, SMBMap, enum4linux, hashcat, Hydra, John, Medusa, Ncrack, Patator
- **C2 / tunneling (lab only):** Metasploit, Sliver, Havoc, Adaptix, PowerShell Empire, Villain, Ligolo-ng, Chisel, iodine, proxychains, socat/netcat, ncat
- **Forensics (full):** dc3dd, foremost, scalpel, photorec, testdisk, Autopsy, Volatility, Sleuth Kit, hexwalk, pdfid, regripper, binwalk, strings

## Phased Workflow
### Phase 0 — Setup
```bash
ENGAGEMENT=engagement-$(date +%Y%m%d-%H%M%S)
mkdir -p "$ENGAGEMENT"/{evidence,findings,reports}
cd "$ENGAGEMENT"
# write authorization.md + scope.txt (lab hosts only) BEFORE scanning
```
### Phase 1 — Recon (read-only, in scope)
```bash
nmap -sT -T3 --top-ports 100 -oN evidence/nmap.txt $TARGET   # lab target only
whatweb -v $TARGET_URL > evidence/whatweb.txt
curl -sIk $TARGET_URL > evidence/headers.txt
gobuster dir -u $TARGET_URL -w /usr/share/wordlists/dirb/common.txt -o evidence/gobuster.txt
```
### Phase 2 — Web
- Proxy through Burp/ZAP, map params, test OWASP Top 10 one at a time with proof (screenshot/curl output).
- sqlmap: `sqlmap -u "$TARGET_URL?id=1" --batch --dump` ONLY against lab DB you control.
### Phase 3 — Network services
- `nmap -sV -sC -p <ports> $TARGET` (lab), then test each service with the least invasive check; save proof.
### Phase 4 — Wireless (own lab AP only)
- `airmon-ng`, `airodump-ng` monitor, `aireplay-ng` deauth only your own lab AP, `aircrack-ng` on your own capture. Never deauth others.
### Phase 5 — Report
- findings/<id>.md per vuln: title, scope, steps, evidence, severity, remediation proof.
- reports/summary.md with honest authority language.

## YouTube learning sources
- Kali Linux Full Course | Ethical Hacking & Pentesting (6.5h): https://www.youtube.com/watch?v=bohoiaP31nw
- Penetration Testing Using Kali Linux 2026: https://www.youtube.com/watch?v=j--LNicwXZU
- Kali Linux Security Tools playlist: https://www.youtube.com/playlist?list=PLlDcvddOAkIC3-wIhtW_DgqXXz7u5exil
- End-to-End Pentest with Kali playlist: https://www.youtube.com/playlist?list=PLTgRMOcmRb3NayWOBA1-GxM2mBp3ioeKm

## Commands quick ref
- Port scan: nmap -sV -sC --top-ports 1000 $TARGET
- Dir brute: ffuf -u $TARGET_URL/FUZZ -w wordlist.txt
- Banner grab: nc -v -w 3 $TARGET 80
- Packet capture: tcpdump -i any -w evidence/capture.pcap 'host $TARGET'
- Hash crack (own hash): hashcat -m 0 hash.txt rockyou.txt
