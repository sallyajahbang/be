//! RAM filesystem. Node 0 is "/". Contents are lost on restart.
pub const NODES: usize = 128;
pub const NAME: usize = 32;
pub const DATA: usize = 4096;
pub const ROOT: usize = 0;

#[derive(Clone, Copy)]
pub struct Node {
    pub used: bool, pub dir: bool, pub parent: usize,
    /// Changes every time the slot is reused, so old references can be detected.
    pub gen: u32,
    nlen: usize, name: [u8; NAME],
    pub len: usize, pub data: [u8; DATA],
}
const FREE: Node = Node { used: false, dir: false, parent: 0, gen: 0, nlen: 0, name: [0; NAME], len: 0, data: [0; DATA] };

pub struct Fs { pub n: [Node; NODES] }

pub type R<T> = Result<T, &'static str>;

/// A node slot plus its generation.
#[derive(Clone, Copy, PartialEq)]
pub struct Ref(pub usize, pub u32);

impl Fs {
    pub const fn new() -> Fs { Fs { n: [FREE; NODES] } }

    pub fn init(&mut self) {
        self.n[ROOT].used = true;
        self.n[ROOT].dir = true;
    }

    pub fn handle(&self, i: usize) -> Ref { Ref(i, self.n[i].gen) }

    /// The node index, if the referenced file or folder still exists.
    pub fn get(&self, r: Ref) -> Option<usize> { (self.n[r.0].used && self.n[r.0].gen == r.1).then_some(r.0) }

    pub fn child(&self, dir: usize, name: &[u8]) -> Option<usize> { self.children(dir).find(|&i| self.name(i) == name) }

    pub fn name(&self, i: usize) -> &[u8] { &self.n[i].name[..self.n[i].nlen] }

    pub fn children(&self, dir: usize) -> impl Iterator<Item = usize> + '_ {
        (1..NODES).filter(move |&i| self.n[i].used && self.n[i].parent == dir)
    }

    pub fn resolve(&self, cwd: usize, path: &[u8]) -> Option<usize> {
        let mut at = if path.first() == Some(&b'/') { ROOT } else { cwd };
        for part in path.split(|&c| c == b'/') {
            if part.is_empty() { continue }
            if !self.n[at].dir { return None }
            at = match part {
                b"." => at,
                b".." => self.n[at].parent,
                _ => self.children(at).find(|&i| self.name(i) == part)?,
            };
        }
        Some(at)
    }

    /// Splits a path into (parent folder, last name).
    pub fn split<'a>(&self, cwd: usize, path: &'a [u8]) -> R<(usize, &'a [u8])> {
        let mut p = path;
        while p.len() > 1 && p.ends_with(b"/") { p = &p[..p.len() - 1] }
        let (dir, name) = match p.iter().rposition(|&c| c == b'/') {
            Some(i) => (self.resolve(cwd, &p[..i + 1]), &p[i + 1..]),
            None => (Some(cwd), p),
        };
        let dir = dir.filter(|&d| self.n[d].dir).ok_or("folder not found")?;
        Ok((dir, name))
    }

    fn valid(name: &[u8]) -> R<()> {
        if name.is_empty() || name == b"." || name == b".." || name.iter().any(|c| b" /\"'>".contains(c)) {
            Err("invalid name")
        } else if name.len() > NAME {
            Err("name too long")
        } else {
            Ok(())
        }
    }

    fn set_name(&mut self, i: usize, name: &[u8]) {
        self.n[i].name[..name.len()].copy_from_slice(name);
        self.n[i].nlen = name.len();
    }

    pub fn create(&mut self, parent: usize, name: &[u8], dir: bool) -> R<usize> {
        Self::valid(name)?;
        if self.children(parent).any(|i| self.name(i) == name) { return Err("already exists") }
        let i = (1..NODES).find(|&i| !self.n[i].used).ok_or("filesystem full")?;
        self.n[i].used = true;
        self.n[i].gen = self.n[i].gen.wrapping_add(1);
        self.n[i].dir = dir;
        self.n[i].parent = parent;
        self.n[i].len = 0;
        self.set_name(i, name);
        Ok(i)
    }

    /// Whether `i` is `top` or inside it.
    pub fn inside(&self, mut i: usize, top: usize) -> bool {
        loop {
            if i == top { return true }
            if i == ROOT { return false }
            i = self.n[i].parent;
        }
    }

    pub fn remove(&mut self, top: usize) {
        let mut dead = [false; NODES];
        for i in 1..NODES { dead[i] = self.n[i].used && self.inside(i, top) }
        for i in 1..NODES { if dead[i] { self.n[i].used = false } }
    }

    /// cp/mv destination: a folder means "into it".
    fn target<'a>(&'a self, cwd: usize, src: usize, dst: &'a [u8], buf: &'a mut [u8; NAME]) -> R<(usize, &'a [u8])> {
        match self.resolve(cwd, dst) {
            Some(d) if self.n[d].dir => {
                let l = self.n[src].nlen;
                buf[..l].copy_from_slice(self.name(src));
                Ok((d, &buf[..l]))
            }
            _ => self.split(cwd, dst),
        }
    }

    pub fn transfer(&mut self, cwd: usize, src: usize, dst: &[u8], copy: bool) -> R<()> {
        if src == ROOT { return Err("not allowed on /") }
        let mut buf = [0; NAME];
        let mut name = [0; NAME];
        let (parent, len) = {
            let (p, n) = self.target(cwd, src, dst, &mut buf)?;
            Self::valid(n)?;
            name[..n.len()].copy_from_slice(n);
            (p, n.len())
        };
        let name = &name[..len];
        if self.inside(parent, src) { return Err("destination is inside source") }
        let old = self.children(parent).find(|&i| self.name(i) == name);
        if let Some(old) = old {
            if old == src { return Err("source and destination are the same") }
            if self.n[old].dir || self.n[src].dir { return Err("destination exists") }
            self.n[old].used = false;
        }
        if copy {
            self.copy(src, parent, name)
        } else {
            self.n[src].parent = parent;
            self.set_name(src, name);
            Ok(())
        }
    }

    fn copy(&mut self, src: usize, parent: usize, name: &[u8]) -> R<()> {
        let mut count = 0;
        for i in 1..NODES { if self.n[i].used && self.inside(i, src) { count += 1 } }
        if count > (1..NODES).filter(|&i| !self.n[i].used).count() { return Err("filesystem full") }
        let top = self.create(parent, name, self.n[src].dir)?;
        self.copy_into(src, top)
    }

    fn copy_into(&mut self, src: usize, dst: usize) -> R<()> {
        let len = self.n[src].len;
        // Byte by byte: a 4 KB temporary per level would eat the stack on deep folders.
        for k in 0..len { self.n[dst].data[k] = self.n[src].data[k] }
        self.n[dst].len = len;
        for c in 1..NODES {
            if self.n[c].used && self.n[c].parent == src {
                let mut name = [0; NAME];
                let l = self.n[c].nlen;
                name[..l].copy_from_slice(self.name(c));
                let new = self.create(dst, &name[..l], self.n[c].dir)?;
                self.copy_into(c, new)?;
            }
        }
        Ok(())
    }

    pub fn write(&mut self, i: usize, text: &[u8], append: bool) -> R<()> {
        if self.n[i].dir { return Err("is a folder") }
        let start = if append { self.n[i].len } else { 0 };
        if start + text.len() + 1 > DATA { return Err("file full (max 4 KB)") }
        self.n[i].data[start..start + text.len()].copy_from_slice(text);
        self.n[i].data[start + text.len()] = b'\n';
        self.n[i].len = start + text.len() + 1;
        Ok(())
    }

    pub fn path(&self, i: usize, out: &mut [u8; 256]) -> usize {
        if i == ROOT {
            out[0] = b'/';
            return 1;
        }
        // Built backwards; very deep paths are cut at the front.
        let mut at = 256;
        let mut n = i;
        while n != ROOT {
            let name = self.name(n);
            if name.len() + 1 > at { break }
            at -= name.len() + 1;
            out[at] = b'/';
            out[at + 1..at + 1 + name.len()].copy_from_slice(name);
            n = self.n[n].parent;
        }
        out.copy_within(at.., 0);
        256 - at
    }
}
