use crate::fs::{Fs, NAME, R, ROOT};
use crate::gfx::*;
use crate::{reboot, Key};

const MAX: usize = 200;
const HIST: usize = 16;
const CMDS: [&[u8]; 13] = [b"cat", b"cd", b"clear", b"cp", b"echo", b"help", b"ls", b"mkdir", b"mv", b"pwd", b"reboot", b"rm", b"touch"];
const HELP: &[u8] = b"ls [dir]\tlihat isi\ncd [dir]\tpindah folder\npwd\tfolder sekarang\nmkdir [-p] dir...\tbuat folder\ntouch file...\tbuat file\ncat file...\tbaca file\necho teks > file\ttulis (>> tambah)\ncp [-r] asal tujuan\tsalin\nmv asal tujuan\tpindah / ganti nama\nrm [-r] nama...\thapus\nclear, reboot\nTab lengkapi, panah kanan terima saran, panah atas/bawah riwayat\n";

#[derive(Clone, Copy)]
struct Line { b: [u8; MAX], n: usize }
impl Line {
    const NEW: Line = Line { b: [0; MAX], n: 0 };
    fn s(&self) -> &[u8] { &self.b[..self.n] }
    fn insert(&mut self, at: usize, c: u8) -> bool {
        if self.n == MAX { return false }
        self.b.copy_within(at..self.n, at + 1);
        self.b[at] = c;
        self.n += 1;
        true
    }
    fn remove(&mut self, at: usize) {
        if at >= self.n { return }
        self.b.copy_within(at + 1..self.n, at);
        self.n -= 1;
    }
}

/// Token berikutnya: (awal, akhir). Tanda kutip menyatukan spasi; `>` berdiri sendiri.
fn token(s: &[u8], mut i: usize) -> Option<(usize, usize)> {
    while i < s.len() && s[i] == b' ' { i += 1 }
    if i == s.len() { return None }
    let start = i;
    if s[i] == b'>' {
        while i < s.len() && s[i] == b'>' { i += 1 }
    } else if s[i] == b'"' || s[i] == b'\'' {
        let q = s[i];
        i += 1;
        while i < s.len() && s[i] != q { i += 1 }
        i = (i + 1).min(s.len());
    } else {
        while i < s.len() && s[i] != b' ' && s[i] != b'>' { i += 1 }
    }
    Some((start, i))
}

fn unquote(t: &[u8]) -> &[u8] {
    match t.first() {
        Some(&q) if q == b'"' || q == b'\'' => {
            let t = &t[1..];
            if t.last() == Some(&q) { &t[..t.len() - 1] } else { t }
        }
        _ => t,
    }
}

pub struct Shell {
    pub fs: &'static mut Fs,
    cwd: usize,
    line: Line,
    cur: usize,
    hist: [Line; HIST],
    count: usize,
    browse: usize,
    mark: (usize, usize),
}

impl Shell {
    pub fn new(fs: &'static mut Fs) -> Shell {
        fs.init();
        let home = fs.create(ROOT, b"home", true).unwrap_or(ROOT);
        if let Ok(f) = fs.create(home, b"readme.txt", false) {
            let _ = fs.write(f, b"Selamat datang di SallyOS. Ketik help.", false);
        }
        Shell { fs, cwd: home, line: Line::NEW, cur: 0, hist: [Line::NEW; HIST], count: 0, browse: 0, mark: (0, 0) }
    }

    pub fn prompt(&mut self, t: &mut Term) {
        let mut p = [0; 256];
        let n = self.fs.path(self.cwd, &mut p);
        t.print(&p[..n], BLUE);
        t.put(b' ', TEXT);
        t.put(127, GREEN); // glyph panah
        t.put(b' ', TEXT);
        self.mark = t.mark();
        self.line.n = 0;
        self.cur = 0;
        self.browse = self.count;
        self.draw(t, true);
    }

    fn suggestion(&self) -> &[u8] {
        if self.line.n == 0 || self.cur != self.line.n { return b"" }
        for k in (self.count.saturating_sub(HIST)..self.count).rev() {
            let h = self.hist[k % HIST].s();
            if h.len() > self.line.n && h.starts_with(self.line.s()) { return &h[self.line.n..] }
        }
        b""
    }

    fn color(&self, tok: &[u8], first: bool) -> u8 {
        if first { return if CMDS.contains(&tok) { GREEN } else { RED } }
        match tok[0] {
            b'>' => PURPLE,
            b'"' | b'\'' => ORANGE,
            b'-' => YELLOW,
            _ => match self.fs.resolve(self.cwd, tok) {
                Some(i) if self.fs.n[i].dir => BLUE,
                Some(_) => CYAN,
                None => TEXT,
            },
        }
    }

    fn draw(&mut self, t: &mut Term, active: bool) {
        let ghost_len = if active { self.suggestion().len() } else { 0 };
        t.set_cursor(false);
        t.rewind(self.mark);
        t.reserve(&mut self.mark, self.line.n + ghost_len);
        let mut colors = [TEXT; MAX];
        let (mut i, mut first) = (0, true);
        while let Some((a, b)) = token(self.line.s(), i) {
            colors[a..b].fill(self.color(&self.line.b[a..b], first));
            first = false;
            i = b;
        }
        for k in 0..=self.line.n {
            if k == self.cur && active { t.set_cursor(true) }
            if k < self.line.n { t.put(self.line.b[k], colors[k]) }
        }
        if active { t.print(self.suggestion(), DIM) }
    }

    pub fn key(&mut self, k: Key, t: &mut Term) {
        match k {
            Key::Char(c) => if self.line.insert(self.cur, c) { self.cur += 1 },
            Key::Back => if self.cur > 0 { self.cur -= 1; self.line.remove(self.cur) },
            Key::Del => self.line.remove(self.cur),
            Key::Left => self.cur = self.cur.saturating_sub(1),
            Key::Right if self.cur < self.line.n => self.cur += 1,
            Key::Right => {
                let mut g = Line::NEW;
                let s = self.suggestion();
                g.n = s.len();
                g.b[..g.n].copy_from_slice(s);
                for &c in g.s() { if self.line.insert(self.cur, c) { self.cur += 1 } }
            }
            Key::Home => self.cur = 0,
            Key::End => self.cur = self.line.n,
            Key::Up | Key::Down => {
                if matches!(k, Key::Up) {
                    if self.browse > self.count.saturating_sub(HIST) { self.browse -= 1 }
                } else if self.browse < self.count {
                    self.browse += 1;
                }
                self.line = if self.browse < self.count { self.hist[self.browse % HIST] } else { Line::NEW };
                self.cur = self.line.n;
            }
            Key::Tab => self.complete(t),
            Key::ClearScreen => { t.clear(); let l = self.line; let c = self.cur; self.prompt(t); self.line = l; self.cur = c; }
            Key::Cancel => { self.draw(t, false); t.print(b"^C\n", DIM); return self.prompt(t) }
            Key::Enter => {
                self.draw(t, false);
                t.newline();
                let l = self.line;
                if l.n > 0 {
                    self.hist[self.count % HIST] = l;
                    self.count += 1;
                    self.run(l.s(), t);
                }
                return self.prompt(t);
            }
        }
        self.draw(t, true);
    }

    fn complete(&mut self, t: &mut Term) {
        let before = self.line;
        let head = &before.b[..self.cur];
        let start = head.iter().rposition(|&c| c == b' ' || c == b'>').map_or(0, |i| i + 1);
        let word = &head[start..];
        let is_cmd = head[..start].iter().all(|&c| c == b' ');
        let slash = word.iter().rposition(|&c| c == b'/').map_or(0, |i| i + 1);
        let (dir, prefix) = (&word[..slash], &word[slash..]);
        let base = if dir.is_empty() { Some(self.cwd) } else { self.fs.resolve(self.cwd, dir) };

        // (nama, panjang, folder?) disalin supaya tidak meminjam fs saat menggambar ulang.
        let mut found = [([0u8; NAME], 0usize, false); 128];
        let mut n = 0;
        let mut add_found = |name: &[u8], d: bool| {
            found[n].0[..name.len()].copy_from_slice(name);
            found[n].1 = name.len();
            found[n].2 = d;
            n += 1;
        };
        if is_cmd {
            for c in CMDS { if c.starts_with(word) { add_found(c, false) } }
        } else if let Some(d) = base {
            for i in self.fs.children(d) {
                if self.fs.name(i).starts_with(prefix) { add_found(self.fs.name(i), self.fs.n[i].dir) }
            }
        }
        if n == 0 { return }
        let first = &found[0].0[..found[0].1];
        let mut common = first.len();
        for f in &found[1..n] {
            common = common.min(f.0[..f.1].iter().zip(first).take_while(|(a, b)| a == b).count());
        }
        let typed = if is_cmd { word.len() } else { prefix.len() };
        let mut add = [0u8; NAME + 1];
        let mut len = 0;
        for &c in &first[typed..common] { add[len] = c; len += 1 }
        if n == 1 { add[len] = if found[0].2 { b'/' } else { b' ' }; len += 1 }
        if len == 0 {
            let cursor = self.cur;
            self.cur = self.line.n;
            self.draw(t, false);
            t.newline();
            for f in &found[..n] {
                t.print(&f.0[..f.1], if is_cmd { GREEN } else if f.2 { BLUE } else { TEXT });
                t.print(b"   ", TEXT);
            }
            t.newline();
            let l = self.line;
            self.prompt(t);
            self.line = l;
            self.cur = cursor;
            return;
        }
        for &c in &add[..len] { if self.line.insert(self.cur, c) { self.cur += 1 } }
    }

    fn run(&mut self, line: &[u8], t: &mut Term) {
        let mut args = [&b""[..]; 32];
        let (mut n, mut i) = (0, 0);
        let mut redirect = None;
        let mut cmd: &[u8] = b"";
        while let Some((a, b)) = token(line, i) {
            i = b;
            let tok = &line[a..b];
            if tok == b">" || tok == b">>" {
                let Some((x, y)) = token(line, i) else { return t.print(b"nama file setelah > belum ada\n", RED) };
                redirect = Some((unquote(&line[x..y]), tok == b">>"));
                i = y;
            } else if cmd.is_empty() {
                cmd = tok;
            } else if n < args.len() {
                args[n] = unquote(tok);
                n += 1;
            }
        }
        if redirect.is_some() && cmd != b"echo" { return t.print(b"> hanya untuk echo\n", RED) }
        let mut flag = false;
        if matches!(cmd, b"rm" | b"cp" | b"mkdir") && n > 0 && args[0].starts_with(b"-") {
            let ok: &[&[u8]] = if cmd == b"mkdir" { &[b"-p"] } else { &[b"-r", b"-rf"] };
            if !ok.contains(&args[0]) { return t.print(b"opsi tidak dikenal\n", RED) }
            flag = true;
            args.copy_within(1..n, 0);
            n -= 1;
        }
        let args = &args[..n];
        if args.is_empty() && matches!(cmd, b"mkdir" | b"touch" | b"cat" | b"rm" | b"cp" | b"mv") {
            return t.print(b"kurang argumen, lihat help\n", RED);
        }
        match cmd {
            b"help" => t.print(HELP, TEXT),
            b"clear" => t.clear(),
            b"reboot" => reboot(),
            b"pwd" => {
                let mut p = [0; 256];
                let l = self.fs.path(self.cwd, &mut p);
                t.print(&p[..l], TEXT);
                t.newline();
            }
            b"cd" => {
                let path: &[u8] = args.first().copied().unwrap_or(b"/home");
                match self.fs.resolve(self.cwd, path) {
                    Some(d) if self.fs.n[d].dir => self.cwd = d,
                    _ => self.report(t, path, Err("folder tidak ditemukan")),
                }
            }
            b"ls" => {
                let path: &[u8] = args.first().copied().unwrap_or(b".");
                match self.fs.resolve(self.cwd, path) {
                    None => self.report(t, path, Err("tidak ditemukan")),
                    Some(d) if !self.fs.n[d].dir => { t.print(path, TEXT); t.newline() }
                    Some(d) => {
                        for i in self.fs.children(d) {
                            let dir = self.fs.n[i].dir;
                            t.print(self.fs.name(i), if dir { BLUE } else { TEXT });
                            if dir { t.put(b'/', BLUE) }
                            t.print(b"   ", TEXT);
                        }
                        t.newline();
                    }
                }
            }
            b"echo" => {
                let mut out = Line::NEW;
                for (k, a) in args.iter().enumerate() {
                    if k > 0 { out.insert(out.n, b' '); }
                    for &c in *a { out.insert(out.n, c); }
                }
                match redirect {
                    None => { t.print(out.s(), TEXT); t.newline() }
                    Some((path, append)) => {
                        let r = match self.fs.resolve(self.cwd, path) {
                            Some(f) => Ok(f),
                            None => self.fs.split(self.cwd, path).and_then(|(d, name)| self.fs.create(d, name, false)),
                        };
                        let r = r.and_then(|f| self.fs.write(f, out.s(), append));
                        self.report(t, path, r);
                    }
                }
            }
            b"mkdir" | b"touch" => {
                for &a in args {
                    let r = self.make(a, cmd == b"mkdir", flag);
                    self.report(t, a, r);
                }
            }
            b"cat" => {
                for &a in args {
                    match self.fs.resolve(self.cwd, a) {
                        Some(f) if !self.fs.n[f].dir => t.print(&self.fs.n[f].data[..self.fs.n[f].len], TEXT),
                        _ => self.report(t, a, Err("bukan file")),
                    }
                }
            }
            b"rm" => {
                for &a in args {
                    let r = match self.fs.resolve(self.cwd, a) {
                        None => Err("tidak ditemukan"),
                        Some(i) if self.fs.inside(self.cwd, i) => Err("sedang dipakai"),
                        Some(i) if self.fs.n[i].dir && !flag => Err("folder, pakai rm -r"),
                        Some(i) => { self.fs.remove(i); Ok(()) }
                    };
                    self.report(t, a, r);
                }
            }
            b"cp" | b"mv" => {
                if n < 2 { return t.print(b"butuh asal dan tujuan\n", RED) }
                let dst = args[n - 1];
                if n > 2 && !self.fs.resolve(self.cwd, dst).is_some_and(|d| self.fs.n[d].dir) {
                    return t.print(b"tujuan harus folder\n", RED);
                }
                for &a in &args[..n - 1] {
                    let copy = cmd == b"cp";
                    let r = match self.fs.resolve(self.cwd, a) {
                        None => Err("tidak ditemukan"),
                        Some(i) if copy && self.fs.n[i].dir && !flag => Err("folder, pakai cp -r"),
                        Some(i) => self.fs.transfer(self.cwd, i, dst, copy),
                    };
                    self.report(t, a, r);
                }
            }
            _ => self.report(t, cmd, Err("perintah tidak dikenal")),
        }
    }

    fn make(&mut self, path: &[u8], dir: bool, parents: bool) -> R<()> {
        if parents {
            for end in 1..path.len() {
                if path[end] == b'/' && self.fs.resolve(self.cwd, &path[..end]).is_none() {
                    let (d, name) = self.fs.split(self.cwd, &path[..end])?;
                    self.fs.create(d, name, true)?;
                }
            }
        }
        if let Some(i) = self.fs.resolve(self.cwd, path) {
            return if !dir || (parents && self.fs.n[i].dir) { Ok(()) } else { Err("sudah ada") };
        }
        let (d, name) = self.fs.split(self.cwd, path)?;
        self.fs.create(d, name, dir).map(|_| ())
    }

    fn report(&self, t: &mut Term, what: &[u8], r: R<()>) {
        if let Err(e) = r {
            t.print(what, YELLOW);
            t.print(b": ", RED);
            t.print(e.as_bytes(), RED);
            t.newline();
        }
    }
}
