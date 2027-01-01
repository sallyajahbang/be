//! Shell ala SallyOS: warna sintaks, saran abu-abu, Tab, riwayat, path, -r.
use crate::{inb, outb, Fs, Term, BLUE, FG, GREEN, RED, YELLOW};
use core::arch::asm;

const CMDS: [&str; 17] = ["help","ls","cd","pwd","mkdir","touch","cat","write","echo","rm","cp","mv","clear","history","about","reboot","panic"];
const KINDS: [&str; 4] = ["test", "ud", "pf", "gp"];
const GRAY: u32 = 0x6c7086;
const MAUVE: u32 = 0xcba6f7;
const TEAL: u32 = 0x94e2d5;
const PEACH: u32 = 0xfab387;
pub const MAX: usize = 62;
const HIST: usize = 16;

#[derive(Clone, Copy)]
pub struct Sh { pub line: [u8; 64], pub len: usize, hist: [[u8; 64]; HIST], hlen: [usize; HIST], count: usize, pos: usize }

/// sengaja bikin kernel panic untuk mengetes layar panic
pub fn crash(kind: usize) -> ! {
    unsafe {
        match kind {
            1 => asm!("ud2"),
            2 => asm!("mov al, [{}]", in(reg) 1u64 << 40, out("al") _),
            3 => asm!("mov al, [{}]", in(reg) 1u64 << 63, out("al") _),
            _ => {}
        }
    }
    panic!("manual panic test")
}

fn words(s: &[u8]) -> impl Iterator<Item = &[u8]> { s.split(|&c| c == b' ').filter(|w| !w.is_empty()) }

fn child(fs: &Fs, dir: usize, name: &[u8]) -> Option<usize> {
    match name {
        b"." => Some(dir),
        b".." => Some(fs.n[dir].parent),
        _ => (1..64).find(|&i| fs.n[i].used && fs.n[i].parent == dir && fs.name(i) == name),
    }
}
fn resolve(fs: &Fs, p: &[u8]) -> Option<usize> {
    let (mut at, rest) = if p.first() == Some(&b'/') { (0, &p[1..]) }
        else if p == b"~" || p.starts_with(b"~/") { (child(fs, 0, b"home")?, &p[1..]) }
        else { (fs.cwd, p) };
    for part in rest.split(|&c| c == b'/').filter(|s| !s.is_empty()) {
        if at != 0 && !fs.n[at].dir { return None; }
        at = child(fs, at, part)?;
    }
    Some(at)
}
/// pisah jadi (folder induk, nama terakhir)
fn split_path<'a>(fs: &Fs, p: &'a [u8]) -> Option<(usize, &'a [u8])> {
    let p = p.strip_suffix(b"/").unwrap_or(p);
    let (dir, name) = match p.iter().rposition(|&c| c == b'/') {
        Some(0) => (0, &p[1..]),
        Some(i) => (resolve(fs, &p[..i])?, &p[i + 1..]),
        None => (fs.cwd, p),
    };
    if dir != 0 && !fs.n[dir].dir { return None; }
    Some((dir, name))
}
fn create(fs: &mut Fs, path: &[u8], dir: bool) -> Option<usize> {
    let (at, name) = split_path(fs, path)?;
    let old = fs.cwd;
    fs.cwd = at;
    let r = fs.create(name, dir);
    fs.cwd = old;
    r
}
fn inside(fs: &Fs, mut i: usize, root: usize) -> bool {
    loop {
        if i == root { return true; }
        if i == 0 { return false; }
        i = fs.n[i].parent;
    }
}
fn copy_tree(fs: &mut Fs, src: usize, dir: usize, name: &[u8]) -> bool {
    // daftar anak diambil sebelum membuat salinan
    let mut kids = [false; 64];
    for i in 1..64 { kids[i] = fs.n[i].used && fs.n[i].parent == src; }
    let old = fs.cwd;
    fs.cwd = dir;
    let made = fs.create(name, fs.n[src].dir);
    fs.cwd = old;
    let Some(new) = made else { return false };
    fs.n[new].data = fs.n[src].data;
    fs.n[new].len = fs.n[src].len;
    for i in 1..64 {
        if !kids[i] { continue; }
        let (n, l) = (fs.n[i].name, fs.n[i].nlen);
        if !copy_tree(fs, i, new, &n[..l]) { return false; }
    }
    true
}
fn copy_or_move(fs: &mut Fs, src: &[u8], dst: &[u8], copy: bool, rec: bool) -> bool {
    let Some(s) = resolve(fs, src) else { return false };
    if s == 0 || copy && fs.n[s].dir && !rec { return false; }
    let mut name = [0u8; 24];
    let (dir, l) = match resolve(fs, dst) {
        Some(d) if d == 0 || fs.n[d].dir => { let l = fs.n[s].nlen; name = fs.n[s].name; (d, l) }
        Some(_) => return false, // tidak menimpa file
        None => match split_path(fs, dst) {
            Some((d, n)) if n.len() <= 24 => { name[..n.len()].copy_from_slice(n); (d, n.len()) }
            _ => return false,
        },
    };
    if inside(fs, dir, s) { return false; }
    if copy { copy_tree(fs, s, dir, &name[..l]) } else { fs.transfer(s, dir, &name[..l], false) }
}
fn remove(fs: &mut Fs, i: usize, rec: bool) -> bool {
    if i == 0 { return false; }
    let up = if inside(fs, fs.cwd, i) { Some(fs.n[i].parent) } else { None };
    if !rec {
        if !fs.remove(i) { return false; }
    } else {
        let mut dead = [false; 64];
        for k in 1..64 { dead[k] = fs.n[k].used && inside(fs, k, i); }
        for k in 1..64 { if dead[k] { fs.n[k].used = false; } }
    }
    if let Some(p) = up { fs.cwd = p; }
    true
}

impl Sh {
    pub const NEW: Sh = Sh { line: [0; 64], len: 0, hist: [[0; 64]; HIST], hlen: [0; HIST], count: 0, pos: 0 };
    fn entry(&self, i: usize) -> &[u8] { &self.hist[i % HIST][..self.hlen[i % HIST]] }
    fn oldest(&self) -> usize { self.count.saturating_sub(HIST) }

    /// kandidat untuk kata terakhir: (awal kata, panjang yang sudah diketik, folder)
    fn context(&self, fs: &Fs) -> Option<(usize, usize, Option<usize>)> {
        let line = &self.line[..self.len];
        let start = line.iter().rposition(|&c| c == b' ').map_or(0, |i| i + 1);
        if start == 0 { return Some((0, self.len, None)); }
        let slash = line[start..].iter().rposition(|&c| c == b'/').map(|i| start + i + 1);
        let dir = match slash { Some(e) => resolve(fs, &line[start..e])?, None => fs.cwd };
        let at = slash.unwrap_or(start);
        Some((at, self.len - at, Some(dir)))
    }
    fn candidates<'a>(&self, fs: &'a Fs, dir: Option<usize>) -> impl Iterator<Item = &'a [u8]> {
        let first = words(&self.line[..self.len]).next();
        let panic = first == Some(b"panic");
        CMDS.iter().map(|c| c.as_bytes()).filter(move |_| dir.is_none())
            .chain(KINDS.iter().map(|c| c.as_bytes()).filter(move |_| dir.is_some() && panic))
            .chain((1..64).filter(move |&i| !panic && fs.n[i].used && Some(fs.n[i].parent) == dir).map(move |i| fs.name(i)))
    }
    pub fn complete(&mut self, t: &mut Term, fs: &Fs) {
        let Some((at, wl, dir)) = self.context(fs) else { return };
        let word = self.line;
        let word = &word[at..at + wl];
        let list = || self.candidates(fs, dir).filter(|n| n.starts_with(word));
        let Some(first) = list().next() else { return };
        let common = list().fold(first.len(), |m, n| first.iter().zip(n).take(m).take_while(|(a, b)| a == b).count());
        let many = list().count() > 1;
        if common == wl && many {
            for n in list() { t.print(n, FG); t.print(b"  ", FG); }
            t.newline();
            return;
        }
        let mut new = [0u8; 24];
        new[..common].copy_from_slice(&first[..common]);
        let is_dir = !many && dir.and_then(|d| child(fs, d, first)).map_or(false, |i| fs.n[i].dir);
        if at + common < MAX {
            self.line[at..at + common].copy_from_slice(&new[..common]);
            self.len = at + common;
            if !many { self.push(if is_dir { b'/' } else { b' ' }); }
        }
    }
    /// saran abu-abu: riwayat terbaru dulu, lalu kandidat Tab
    fn suggestion<'a>(&'a self, fs: &'a Fs) -> &'a [u8] {
        let line = &self.line[..self.len];
        if line.is_empty() { return b""; }
        if let Some(h) = (self.oldest()..self.count).rev().map(|i| self.entry(i)).find(|h| h.len() > line.len() && h.starts_with(line)) {
            return &h[line.len()..];
        }
        match self.context(fs) {
            Some((at, wl, dir)) if wl > 0 => self.candidates(fs, dir).find(|n| n.starts_with(&line[at..])).map_or(b"", |n| &n[wl..]),
            _ => b"",
        }
    }
    pub fn push(&mut self, c: u8) { if self.len < MAX { self.line[self.len] = c; self.len += 1; } }
    pub fn key(&mut self, t: &mut Term, fs: &mut Fs, c: u8) {
        match c {
            b'\n' => {
                let (line, len) = (self.line, self.len);
                crate::prompt(t, fs);
                for (i, col) in colors(fs, &line[..len]).iter().enumerate().take(len) { t.put(line[i], *col); }
                t.newline();
                self.len = 0;
                if len > 0 {
                    self.hist[self.count % HIST] = line;
                    self.hlen[self.count % HIST] = len;
                    self.count += 1;
                }
                self.pos = self.count;
                self.run(t, fs, &line[..len]);
            }
            8 => self.len = self.len.saturating_sub(1),
            b'\t' => self.complete(t, fs),
            0x11 | 0x12 => {
                if c == 0x11 && self.pos > self.oldest() { self.pos -= 1 } else if c == 0x12 && self.pos < self.count { self.pos += 1 } else { return }
                if self.pos == self.count { self.len = 0 } else { self.line = self.hist[self.pos % HIST]; self.len = self.hlen[self.pos % HIST]; }
            }
            0x19 => {
                let mut s = [0u8; 64];
                let g = self.suggestion(fs);
                let n = g.len().min(64);
                s[..n].copy_from_slice(&g[..n]);
                for &b in &s[..n] { self.push(b) }
            }
            32..=126 => self.push(c),
            _ => {}
        }
    }
    /// baris yang sedang diketik, kursor, lalu saran
    pub fn render(&self, v: &mut Term, fs: &Fs) {
        let col = colors(fs, &self.line[..self.len]);
        for i in 0..self.len { v.put(self.line[i], col[i]); }
        let g = self.suggestion(fs);
        if g.is_empty() { v.put(b'_', FG) } else { for &c in g { v.put(c, GRAY) } }
    }

    fn run(&self, t: &mut Term, fs: &mut Fs, line: &[u8]) {
        let cmd = words(line).next().unwrap_or(b"");
        let at = line.iter().position(|&c| c != b' ').unwrap_or(0) + cmd.len();
        let rest = line.get(at + 1..).unwrap_or(b"");
        let rec = words(rest).next() == Some(b"-r");
        let mut args = words(rest).skip(rec as usize);
        let a = args.next().unwrap_or(b"");
        let b = args.next().unwrap_or(b"");
        let ok = match cmd {
            b"" => true,
            b"help" => { t.print(b"ls cd pwd mkdir touch cat write echo rm cp mv\nclear history about reboot panic   (rm -r, cp -r for folders)\nTab complete, Right accept hint, Up/Down history\nF1 Terminal F2 Settings F3 Tasks F4 Files\n", FG); true }
            b"ls" => match if a.is_empty() { Some(fs.cwd) } else { resolve(fs, a) } {
                Some(d) if d == 0 || fs.n[d].dir => {
                    for i in 1..64 { if fs.n[i].used && fs.n[i].parent == d {
                        let dir = fs.n[i].dir;
                        t.print(fs.name(i), if dir { BLUE } else { FG });
                        t.print(if dir { b"/  " } else { b"  " }, BLUE);
                    }}
                    t.newline(); true
                }
                _ => false,
            },
            b"pwd" => { if fs.cwd == 0 { t.put(b'/', BLUE) } crate::path(t, fs, fs.cwd); t.newline(); true }
            b"cd" => match resolve(fs, if a.is_empty() { b"/" } else { a }) {
                Some(d) if d == 0 || fs.n[d].dir => { fs.cwd = d; true }
                _ => false,
            },
            b"mkdir" | b"touch" => {
                let dir = cmd == b"mkdir";
                !a.is_empty() && words(rest).fold(true, |ok, p| create(fs, p, dir).is_some() && ok)
            }
            b"cat" => match resolve(fs, a) {
                Some(i) if i != 0 && !fs.n[i].dir => { t.print(&fs.n[i].data[..fs.n[i].len], FG); t.newline(); true }
                _ => false,
            },
            b"write" | b"echo" => {
                // write file teks  |  echo teks > file
                let (file, text) = if cmd == b"write" { (a, rest.get(a.len() + 1..).unwrap_or(b"")) }
                    else { match rest.iter().rposition(|&c| c == b'>') {
                        Some(i) => (words(&rest[i + 1..]).next().unwrap_or(b""), rest[..i].strip_suffix(b" ").unwrap_or(&rest[..i])),
                        None => (&b""[..], rest),
                    }};
                if cmd == b"echo" && !rest.contains(&b'>') { t.print(text, FG); t.newline(); true }
                else { match resolve(fs, file).or_else(|| create(fs, file, false)) {
                    Some(i) if i != 0 && !fs.n[i].dir => { fs.n[i].data[..text.len()].copy_from_slice(text); fs.n[i].len = text.len(); true }
                    _ => false,
                }}
            }
            b"rm" => match resolve(fs, a) {
                Some(i) => remove(fs, i, rec),
                None => false,
            },
            b"cp" | b"mv" => !b.is_empty() && copy_or_move(fs, a, b, cmd == b"cp", rec),
            b"history" => { for i in self.oldest()..self.count { t.print(self.entry(i), FG); t.newline(); } true }
            b"clear" => { t.clear(); true }
            b"about" => { t.print(b"Kontol OS 0.3 - a Rust kernel for the Asus X200CA\n", GREEN); true }
            b"reboot" => { outb(0x64, 0xfe); outb(0xcf9, 6); let _ = inb(0x64); true }
            b"panic" => match KINDS.iter().position(|k| k.as_bytes() == a) {
                Some(k) => crash(k),
                None => { t.print(b"usage: panic test|ud|pf|gp  (crashes on purpose)\n", YELLOW); true }
            },
            _ => false,
        };
        if !ok { t.print(b"error: invalid command, path or name\n", RED); }
    }
}

/// warna per karakter: perintah, opsi, folder, file, angka, operator
fn colors(fs: &Fs, line: &[u8]) -> [u32; 64] {
    let mut out = [FG; 64];
    let mut i = 0;
    let mut first = true;
    while i < line.len() {
        if line[i] == b' ' { i += 1; continue; }
        let end = line[i..].iter().position(|&c| c == b' ').map_or(line.len(), |n| i + n);
        let w = &line[i..end];
        let col = if first { if CMDS.iter().any(|c| c.as_bytes() == w) { GREEN } else { RED } }
            else if w[0] == b'-' { MAUVE }
            else if w == b">" { 0xf5c2e7 }
            else if w.iter().all(|c| c.is_ascii_digit()) { PEACH }
            else { match resolve(fs, w) { Some(n) if n == 0 || fs.n[n].dir => BLUE, Some(_) => TEAL, None => YELLOW } };
        out[i..end].fill(col);
        first = false;
        i = end;
    }
    out
}
