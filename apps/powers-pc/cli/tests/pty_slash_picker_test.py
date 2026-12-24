#!/usr/bin/env python3
"""PTY regression test: slash-command picker repaint must not ghost.

Drives the real Nova-Powers CLI in a narrow (60-col) pseudo-terminal,
opens the slash picker with '/', presses arrows, types a filter, and
reconstructs the visible screen with a minimal terminal emulator
(replayed over the complete raw stream, so chunk boundaries cannot
flake the result). The bug: unwrapped long lines + bare-\\n writes made
the cursor-up repaint math wrong, so every frame left ghost copies
behind (stacked "Slash commands" headers, as in the owner screenshot).

Run: python3 tests/pty_slash_picker_test.py   (exit 0 = pass)
"""
import codecs
import fcntl
import os
import pty
import select
import signal
import struct
import subprocess
import sys
import tempfile
import termios
import time

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
COLS, ROWS = 60, 30


class Screen:
    def __init__(self, cols):
        self.cols = cols
        self.rows = {}
        self.r = 0
        self.c = 0

    def _line(self, r):
        return self.rows.setdefault(r, [])

    def putch(self, ch):
        if self.c >= self.cols:
            self.r += 1
            self.c = 0
        line = self._line(self.r)
        while len(line) <= self.c:
            line.append(' ')
        line[self.c] = ch
        self.c += 1

    def feed(self, text):
        i = 0
        while i < len(text):
            ch = text[i]
            if ch == '\x1b' and i + 1 < len(text) and text[i + 1] == '7':
                self._saved = (self.r, self.c)
                i += 2
                continue
            if ch == '\x1b' and i + 1 < len(text) and text[i + 1] == '8':
                if getattr(self, '_saved', None) is not None:
                    self.r, self.c = self._saved
                i += 2
                continue
            if ch == '\x1b' and i + 1 < len(text) and text[i + 1] == '[':
                j = i + 2
                while j < len(text) and not ('@' <= text[j] <= '~'):
                    j += 1
                if j >= len(text):
                    break
                self._csi(text[i + 2:j], text[j])
                i = j + 1
                continue
            if ch == '\r':
                self.c = 0
            elif ch == '\n':
                self.r += 1
            elif ch in ('\b', '\x7f'):
                self.c = max(0, self.c - 1)
            elif ch >= ' ':
                self.putch(ch)
            i += 1

    def _csi(self, params, final):
        nums = [int(p) if p.isdigit() else 0 for p in params.split(';')] if params else []
        n = nums[0] if nums and nums[0] else 1
        if final == 'A':
            self.r = max(0, self.r - n)
        elif final == 'B':
            self.r += n
        elif final == 'C':
            self.c += n
        elif final == 'D':
            self.c = max(0, self.c - n)
        elif final == 'G':
            self.c = max(0, n - 1)
        elif final == 'J':
            mode = nums[0] if nums else 0
            if mode == 2:
                self.rows.clear()
            elif mode == 0:
                line = self._line(self.r)
                del line[self.c:]
                for r in [r for r in self.rows if r > self.r]:
                    del self.rows[r]
        elif final == 'K':
            mode = nums[0] if nums else 0
            if mode == 2:
                self.rows[self.r] = []
            elif mode == 0:
                line = self._line(self.r)
                del line[self.c:]

    def text(self):
        if not self.rows:
            return ''
        return '\n'.join(''.join(self.rows.get(r, [])).rstrip()
                          for r in range(0, max(self.rows) + 1))


def snapshot(raw_text):
    s = Screen(COLS)
    s.feed(raw_text)
    return s.text()


def main():
    master, slave = pty.openpty()
    fcntl.ioctl(slave, termios.TIOCSWINSZ, struct.pack('HHHH', ROWS, COLS, 0, 0))

    tmp = tempfile.mkdtemp(prefix='nova-pty-test-')
    env = dict(os.environ)
    env['NOVA_LINK_HOME'] = tmp
    env['NOVA_STORE'] = tmp
    env['TERM'] = 'xterm-256color'
    env.pop('NOVA_POWERS_TERMINAL_ECHO', None)

    proc = subprocess.Popen(
        ['node', 'nova-powers.mjs'],
        cwd=REPO, stdin=slave, stdout=slave, stderr=slave,
        env=env, preexec_fn=os.setsid, close_fds=True,
    )
    os.close(slave)
    decoder = codecs.getincrementaldecoder('utf-8')(errors='replace')
    raw_parts = []

    def drain_until_quiet(max_seconds=25, quiet=0.7):
        end = time.time() + max_seconds
        last_rx = time.time()
        while time.time() < end:
            ready, _, _ = select.select([master], [], [], 0.15)
            if ready:
                try:
                    chunk = os.read(master, 65536)
                except OSError:
                    break
                if not chunk:
                    break
                raw_parts.append(decoder.decode(chunk))
                last_rx = time.time()
            elif raw_parts and time.time() - last_rx > quiet:
                break

    failures = []
    try:
        # Boot to prompt (bounded), then open the slash picker.
        deadline = time.time() + 30
        while time.time() < deadline:
            drain_until_quiet(max_seconds=5)
            if '>' in ''.join(raw_parts):
                break
        os.write(master, b'/')
        deadline = time.time() + 10
        while time.time() < deadline:
            drain_until_quiet(max_seconds=3)
            if 'Slash commands' in snapshot(''.join(raw_parts)):
                break

        for seq in [b'\x1b[B', b'\x1b[B', b'\x1b[B', b'\x1b[A', b'm', b'\x1b[B', b'\x1b[B', b'\x7f', b'\x1b[B']:
            os.write(master, seq)
            drain_until_quiet(max_seconds=3)

        open_text = snapshot(''.join(raw_parts))
        headers = open_text.count('Slash commands')
        markers = open_text.count('▸')
        print('--- menu-open screen (last 25 lines) ---')
        print('\n'.join(open_text.split('\n')[-25:]))
        print('--- assertions (menu open) ---')
        print(f'headers={headers} selection-markers={markers}')
        if headers != 1:
            failures.append(f'expected exactly 1 "Slash commands" header, found {headers} (ghost frames survived repaint)')
        if markers != 1:
            failures.append(f'expected exactly 1 selection marker, found {markers}')

        os.write(master, b'\x1b')  # Esc closes the picker
        drain_until_quiet(max_seconds=4)
        final = snapshot(''.join(raw_parts))
        print('--- after Esc (last 10 lines) ---')
        print('\n'.join(final.split('\n')[-10:]))
        if final.count('Slash commands') != 0:
            failures.append(f'expected menu fully cleared after Esc, found {final.count("Slash commands")} header(s) remaining')
        if '> ' not in final and not final.rstrip().endswith('>'):
            failures.append('prompt did not return after Esc')

        # Phase 2: typed commands must do what they say.
        def typed(cmd_text, expect_any, reject_any=(), max_seconds=15):
            for bad in reject_any:
                if bad in ''.join(raw_parts):
                    failures.append(f'"{cmd_text}" already shows forbidden "{bad}" before it ran')
            os.write(master, cmd_text.encode() + b'\r')
            # Wait for the expected output itself (long backends run
            # silently for seconds; quiet-based draining would stop early).
            deadline = time.time() + max_seconds
            while time.time() < deadline:
                drain_until_quiet(max_seconds=4)
                if expect_any and any(x in snapshot(''.join(raw_parts)) for x in expect_any):
                    break
            screen_now = snapshot(''.join(raw_parts))
            if expect_any and not any(x in screen_now for x in expect_any):
                failures.append(f'"{cmd_text}" did not produce expected output {expect_any}')

        typed('/agent', ['Agent mode — always on'], reject_any=['Pick a model'])
        typed('/mode review', ['request review'])
        typed('/mode auto', ['AUTO-APPROVAL'])
        typed('/reverse_identify /bin/ls', ['Mach-O', 'detect-it-easy'], max_seconds=90)
    finally:
        try:
            os.killpg(proc.pid, signal.SIGKILL)
        except Exception:
            pass
        try:
            os.close(master)
        except Exception:
            pass
        proc.wait(timeout=10)

    if failures:
        print('PTY SLASH PICKER TEST: FAIL')
        for f in failures:
            print(' -', f)
        stream = ''.join(raw_parts)
        at = stream.find('Slash commands')
        if at >= 0:
            print('--- raw stream from first header ---')
            print(repr(stream[max(0, at - 200):at + 3500]))
        return 1
    print('PTY SLASH PICKER TEST: PASS')
    return 0


if __name__ == '__main__':
    sys.exit(main())
