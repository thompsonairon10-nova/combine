---
name: master-terminal
description: Master the computer terminal — macOS/zsh + Linux command line, navigation, files, processes, networking, scripting. Use when the user wants to learn or operate the terminal like a pro.
license: MIT
compatibility: Works on macOS (zsh) and Linux (bash/zsh). Commands are copy-paste ready.
metadata: {"openclaw": {"requires": {"env": []}}}
---

# Master the Terminal

## Mindset
- Terminal = you talk to the computer directly. Every GUI action has a command. Learn the command once, use it forever.
- Type, Enter, read the output. Errors tell you what's wrong — read them.
- `man <command>` = manual. `--help` = quick help. Use them constantly.

## Survival commands
```bash
pwd; ls -la; cd <dir>; cd ..; cd ~; cd -
clear; history; !!; Ctrl+R  # search history
```
## Files
```bash
cat file; head -20 file; tail -20 file; tail -f logfile
less file; wc -l file; file file; du -sh dir; df -h
cp src dst; mv src dst; rm file; rm -rf dir  # careful!
mkdir -p a/b/c; touch newfile; ln -s target link
find . -name "*.md"; find . -type f -mtime -7
chmod +x script.sh; ls -l
```
## Search text
```bash
grep "text" file; grep -rn "text" .; grep -i "text" file
sort file; uniq -c file; cut -d: -f1 file; awk '{print $1}' file
sed 's/old/new/g' file; sed -n '10,20p' file
```
## Processes & system
```bash
ps aux | grep name; top; htop
kill <pid>; kill -9 <pid>; jobs; fg; bg
whoami; hostname; uname -a; uptime; date
systemctl status service  # Linux
launchctl list  # macOS
```
## Networking
```bash
ping host; curl -I url; curl url -o file; wget url
ssh user@host; scp file user@host:/path/
ss -tulpn; netstat -anv | head  # ports
ip a; ifconfig; dig example.com; nslookup host
```
## Pipes & redirection (the superpower)
```bash
ls | grep txt; cat file | sort | uniq -c
cmd > out.txt; cmd >> out.txt; cmd 2> err.txt; cmd &>/dev/null
xargs; tee file; echo "text" | tr a-z A-Z
```
## Scripting basics
```bash
#!/usr/bin/env zsh
set -euo pipefail
NAME="world"
echo "Hello $NAME"
for f in *.md; do echo "$f"; done
if [ -f file ]; then echo yes; fi
chmod +x script.sh && ./script.sh
```
## Productivity
```bash
alias ll='ls -la'; alias gs='git status'
# zsh: z, fzf, exa/eza, bat, ripgrep (rg), fd
rg "pattern" .  # faster grep
fd -e md  # faster find
bat file  # pretty cat
```
## Safety rules
1. `rm -rf` — double-check the path. One space kills everything.
2. Read before you run: `man`, `--help`, or `echo` the command.
3. Backup first: `cp file file.bak` before editing.
4. Never run pasted commands blind — read each flag.

## Practice ladder
1. Navigate: pwd/ls/cd without getting lost.
2. Read: cat/head/tail/less/grep 10 files.
3. Pipe: combine 3 commands with | and >.
4. Script: write a 10-line .sh and run it.
5. Automate: alias + function your daily tasks.
