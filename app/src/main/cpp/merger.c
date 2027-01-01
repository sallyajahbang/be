// Gabungkan sentuhan asli + satu jari virtual lewat uinput
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <math.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <time.h>
#include <unistd.h>

#define BIT_ON(a, b) ((a)[(b) / 8] & (1 << ((b) % 8)))
static int in, out, maxx, maxy, flip;

static void die(const char *m) { puts(m); fflush(stdout); exit(1); }
static double now(void) {
    struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec + t.tv_nsec / 1e9;
}
static void emit(int type, int code, int val) {
    struct input_event e = {0};
    e.type = type; e.code = code; e.value = val;
    if (write(out, &e, sizeof e) < 0) die("uinput write failed");
}
static void find_touch(void) {
    for (int i = 0; i < 32; i++) {
        char path[32]; unsigned char abs[ABS_CNT / 8 + 1] = {0}, prop[8] = {0};
        snprintf(path, sizeof path, "/dev/input/event%d", i);
        int fd = open(path, O_RDONLY);
        if (fd < 0) continue;
        ioctl(fd, EVIOCGBIT(EV_ABS, sizeof abs), abs);
        ioctl(fd, EVIOCGPROP(sizeof prop), prop);
        if (BIT_ON(abs, ABS_MT_SLOT) && BIT_ON(abs, ABS_MT_POSITION_X) && BIT_ON(prop, INPUT_PROP_DIRECT)) {
            in = fd; return;
        }
        close(fd);
    }
    die("touchscreen not found");
}
// tombol power dibaca langsung dari kernel: jalan keluar walau app dan Shizuku mati
static int find_power(struct pollfd *pf, int max) {
    int n = 0;
    for (int i = 0; i < 32 && n < max; i++) {
        char path[32]; unsigned char keys[KEY_CNT / 8 + 1] = {0};
        snprintf(path, sizeof path, "/dev/input/event%d", i);
        int fd = open(path, O_RDONLY);
        if (fd < 0) continue;
        ioctl(fd, EVIOCGBIT(EV_KEY, sizeof keys), keys);
        if (BIT_ON(keys, KEY_POWER)) { pf[n].fd = fd; pf[n].events = POLLIN; n++; }
        else close(fd);
    }
    return n;
}
static void make_virtual(void) {
    unsigned char keys[KEY_CNT / 8 + 1] = {0}, abs[ABS_CNT / 8 + 1] = {0};
    out = open("/dev/uinput", O_WRONLY);
    if (out < 0) die("/dev/uinput denied");
    ioctl(in, EVIOCGBIT(EV_KEY, sizeof keys), keys);
    ioctl(in, EVIOCGBIT(EV_ABS, sizeof abs), abs);
    ioctl(out, UI_SET_EVBIT, EV_KEY);
    ioctl(out, UI_SET_EVBIT, EV_ABS);
    ioctl(out, UI_SET_PROPBIT, INPUT_PROP_DIRECT);
    for (int k = 0; k < KEY_CNT; k++) if (BIT_ON(keys, k)) ioctl(out, UI_SET_KEYBIT, k);
    for (int a = 0; a < ABS_CNT; a++) if (BIT_ON(abs, a)) {
        struct uinput_abs_setup s = {0};
        s.code = a;
        ioctl(in, EVIOCGABS(a), &s.absinfo);
        s.absinfo.value = 0;
        if (ioctl(out, UI_ABS_SETUP, &s) < 0) die("abs setup failed");
    }
    struct uinput_setup u = {0};
    u.id.bustype = BUS_VIRTUAL;
    strcpy(u.name, "sally-macro-touch");
    if (ioctl(out, UI_DEV_SETUP, &u) < 0 || ioctl(out, UI_DEV_CREATE) < 0) die("uinput create failed");
}
// koordinat landscape (0..1) <-> koordinat mentah panel (portrait)
static void to_raw(double lx, double ly, int *x, int *y) {
    *x = (int)((flip ? ly : 1 - ly) * maxx);
    *y = (int)((flip ? 1 - lx : lx) * maxy);
}
static void to_land(int x, int y, double *lx, double *ly) {
    double u = (double)x / maxx, v = (double)y / maxy;
    *lx = flip ? 1 - v : v;
    *ly = flip ? u : 1 - u;
}

struct trig { int mode, slot, down, was, pending, block, grp; double base0; double tx, ty, r, px, py, val, cur, next, fire, start, cycle, period; };
struct button { int parent, block, grp; double x, y, r, *val; };
static double aspect;
static struct trig *tr;
static struct button *bt, *sw; // sw = tombol ganti senjata

// area bulat: r = jari-jari
static int near(double x, double y, double a, double b, double r) { return hypot((x - a) * aspect, y - b) < r; }
// tekanan/ukuran sentuh: tanpa ini tekanan 0 dianggap hover
static const int contact[] = {ABS_MT_PRESSURE, ABS_MT_TOUCH_MAJOR, ABS_MT_WIDTH_MAJOR};
static int contact_val[3], next_id;
static void read_contact(void) {
    unsigned char abs[ABS_CNT / 8 + 1] = {0};
    ioctl(in, EVIOCGBIT(EV_ABS, sizeof abs), abs);
    for (int i = 0; i < 3; i++) {
        struct input_absinfo a;
        if (!BIT_ON(abs, contact[i]) || ioctl(in, EVIOCGABS(contact[i]), &a) < 0) continue;
        contact_val[i] = a.minimum + (a.maximum - a.minimum) / 8;
        if (contact_val[i] < 1) contact_val[i] = 1;
    }
}
static void vmove(int slot, double lx, double ly, int id) {
    int x, y; to_raw(lx, ly, &x, &y);
    emit(EV_ABS, ABS_MT_SLOT, slot);
    if (id) {
        emit(EV_ABS, ABS_MT_TRACKING_ID, id);
        for (int i = 0; i < 3; i++) if (contact_val[i]) emit(EV_ABS, contact[i], contact_val[i]);
    }
    emit(EV_ABS, ABS_MT_POSITION_X, x);
    emit(EV_ABS, ABS_MT_POSITION_Y, y);
}

// argumen: flip aspek { T mode tx ty r px py nilai }... { P x y r nilai... | C induk x y r nilai... }...
static double num(const char *a, double d) { return atoi(a) / d; }
int main(int argc, char **argv) {
    if (argc < 3) die("missing arguments");
    flip = atoi(argv[1]); aspect = num(argv[2], 1000);
    int nb = 0, nt = 0, ip = -1, is = -1;
    tr = calloc(argc, sizeof *tr); bt = calloc(argc, sizeof *bt);
    int *parent_at = calloc(argc, sizeof *parent_at), *first = calloc(argc, sizeof *first);
    sw = calloc(argc, sizeof *sw);
    int ng = 0, gr = 0;
    for (int i = 3; i < argc;) {
        if (argv[i][0] == 'W' && i + 4 < argc) {
            struct button *w = &sw[ng];
            w->x = num(argv[i + 1], 1000); w->y = num(argv[i + 2], 1000); w->r = num(argv[i + 3], 1000);
            w->block = atoi(argv[i + 4]); first[ng++] = nt; i += 5;
        } else if (argv[i][0] == 'T' && i + 8 < argc && ng) {
            struct trig *t = &tr[nt];
            nt++; t->mode = atoi(argv[i + 1]);
            t->tx = num(argv[i + 2], 1000); t->ty = num(argv[i + 3], 1000); t->r = num(argv[i + 4], 1000);
            t->px = num(argv[i + 5], 1000); t->py = num(argv[i + 6], 1000); t->val = num(argv[i + 7], 1); t->block = atoi(argv[i + 8]); t->grp = ng - 1; t->base0 = t->val;
            i += 9;
        } else if ((argv[i][0] == 'P' || argv[i][0] == 'C') && ng && i + 4 + nt - first[ng - 1] + (argv[i][0] == 'C') < argc) {
            struct button *b = &bt[nb++];
            b->grp = ng - 1; b->parent = -1; b->val = calloc(argc, sizeof *b->val);
            if (argv[i][0] == 'C') b->parent = atoi(argv[++i]);
            b->x = num(argv[i + 1], 1000); b->y = num(argv[i + 2], 1000); b->r = num(argv[i + 3], 1000);
            int from = first[b->grp], count = nt - from;
            for (int k = 0; k < count; k++) b->val[from + k] = num(argv[i + 5 + k], 1);
            b->block = atoi(argv[i + 4]);
            i += 5 + count;
        } else if (argv[i][0] == 'I' && i + 3 < argc) {
            gr = atoi(argv[i + 1]); ip = atoi(argv[i + 2]); is = atoi(argv[i + 3]); i += 4;
        } else die("bad argument");
    }

    find_touch();
    struct input_absinfo ax, ay, as;
    ioctl(in, EVIOCGABS(ABS_MT_POSITION_X), &ax);
    ioctl(in, EVIOCGABS(ABS_MT_POSITION_Y), &ay);
    ioctl(in, EVIOCGABS(ABS_MT_SLOT), &as);
    maxx = ax.maximum; maxy = ay.maximum;
    int top = as.maximum < 31 ? as.maximum : 31;

    read_contact();
    make_virtual();
    sleep(1);
    // tunggu semua jari diangkat supaya tidak ada sentuhan nyangkut
    unsigned char state[KEY_CNT / 8 + 1] = {0};
    while (ioctl(in, EVIOCGKEY(sizeof state), state) >= 0 && BIT_ON(state, BTN_TOUCH)) usleep(50000);
    if (ioctl(in, EVIOCGRAB, 1) < 0) die("grab failed");
    struct pollfd old = {in, POLLIN, 0};
    struct input_event skip;
    while (poll(&old, 1, 0) > 0 && read(in, &skip, sizeof skip) == sizeof skip) {}
    ioctl(in, EVIOCGABS(ABS_MT_SLOT), &as);
    emit(EV_ABS, ABS_MT_SLOT, as.value);
    emit(EV_SYN, SYN_REPORT, 0);

    int slot = as.value, n = 0, cp = -1, cs = -1, np = 0;
    unsigned used = 0;
    int nslot = top < 6 ? top : 6; // sisakan slot untuk jari asli
    if (gr < 0 || gr >= ng) gr = 0;
    for (int p = 0; p < nb; p++) if (bt[p].grp == gr && bt[p].parent < 0) parent_at[np++] = p;
    // pulihkan preset terakhir
    if (ip >= 0 && ip < np) {
        int set = parent_at[ip], order = 0;
        cp = ip;
        for (int q = 0; q < nb; q++)
            if (bt[q].grp == gr && bt[q].parent == ip && order++ == is) { set = q; cs = is; }
        for (int k = 0; k < nt; k++) if (tr[k].grp == gr) tr[k].val = bt[set].val[k];
    }
    printf("jalan %d %d %d \n", gr + 1, cp + 1, cs + 1); fflush(stdout);
    // putaran = langkah terakhir + jeda sebelum langkah pertama (minimal 70 ms)
    for (int a = 0; a < nt; a++) {
        double first = tr[a].val, last = tr[a].val;
        for (int b = 0; b < nt; b++)
            if (tr[b].mode == 5 && tr[b].grp == tr[a].grp && tr[b].tx == tr[a].tx && tr[b].ty == tr[a].ty) {
                if (tr[b].val < first) first = tr[b].val;
                if (tr[b].val > last) last = tr[b].val;
            }
        tr[a].period = (last - first + (first > 70 ? first : 70)) / 1000;
    }
    int sx[32] = {0}, sy[32] = {0}, fresh[32] = {0}, held[32];
    double lx[32], ly[32];
    memset(held, 0, sizeof held);
    int fslot[256], blocked[32] = {0}, gone[32] = {0};
    char sent[512] = "";
    struct input_event frame[256];
    double last = now(), beat = last;
    struct pollfd pf[6] = {{in, POLLIN, 0}, {0, POLLIN, 0}};
    int nfd = 2 + find_power(pf + 2, 4), power = 0;
    // timer kernel: kalau loop macet atau detak berhenti, proses dimatikan dan layar lepas
    signal(SIGALRM, SIG_DFL);
    sigset_t alrm; sigemptyset(&alrm); sigaddset(&alrm, SIGALRM); sigprocmask(SIG_UNBLOCK, &alrm, NULL);
    alarm(3);

    for (;;) {
        int r = poll(pf, nfd, 8);
        for (int k = 2; r > 0 && k < nfd; k++) {
            struct input_event key;
            if (!(pf[k].revents & POLLIN)) { if (pf[k].revents) pf[k].fd = -1; continue; }
            if (read(pf[k].fd, &key, sizeof key) == sizeof key
                && key.type == EV_KEY && key.code == KEY_POWER && key.value == 1) power = 1;
        }
        if (power) break;
        if (r > 0 && pf[1].revents) {
            char hb[64];
            if (read(0, hb, sizeof hb) <= 0) break; // app mati
            beat = now();
            alarm(3);
        }
        if (now() - beat > 2) break; // app atau Shizuku macet: lepas layar
        if (r > 0 && pf[0].revents) {
            struct input_event e;
            if (read(in, &e, sizeof e) != sizeof e) break;
            if (e.type == EV_ABS && e.code == ABS_MT_SLOT) slot = e.value & 31;
            if (e.type == EV_ABS && e.code == ABS_MT_POSITION_X) sx[slot] = e.value;
            if (e.type == EV_ABS && e.code == ABS_MT_POSITION_Y) sy[slot] = e.value;
            if (e.type == EV_ABS && e.code == ABS_MT_TRACKING_ID) {
                fresh[slot] = e.value >= 0; held[slot] = 0;
            }
            if (e.type == EV_ABS && e.code == ABS_MT_TRACKING_ID && e.value < 0) gone[slot] = 1;
            if (n < 256) { fslot[n] = slot; frame[n++] = e; }
            if (!(e.type == EV_SYN && e.code == SYN_REPORT)) continue;
            // tentukan dulu sentuhan baru mana yang tidak diteruskan ke game
            for (int i = 0; i < 32; i++) if (fresh[i]) {
                to_land(sx[i], sy[i], &lx[i], &ly[i]); // posisi awal sentuhan
                blocked[i] = 0;
                if (now() - beat >= 0.5) continue;
                for (int k = 0; k < nt; k++)
                    if (tr[k].grp == gr && tr[k].block && near(lx[i], ly[i], tr[k].tx, tr[k].ty, tr[k].r)) blocked[i] = 1;
                for (int w = 0; w < ng; w++)
                    if (sw[w].block && near(lx[i], ly[i], sw[w].x, sw[w].y, sw[w].r)) blocked[i] = 1;
                int pn = 0;
                for (int p = 0; p < nb; p++) {
                    int top_button = bt[p].parent < 0, idx = top_button ? pn++ : bt[p].parent;
                    if (bt[p].grp != gr) { if (top_button) pn--; continue; }
                    if ((top_button || idx == cp) && bt[p].block
                        && near(lx[i], ly[i], bt[p].x, bt[p].y, bt[p].r)) blocked[i] = 1;
                }
            }
            for (int i = 0; i < n; i++) {
                struct input_event *f = &frame[i];
                if (f->type == EV_SYN && f->code == SYN_REPORT) continue;
                if (f->type == EV_ABS && f->code >= ABS_MT_SLOT && f->code <= ABS_MT_TOOL_Y) {
                    if (f->code == ABS_MT_SLOT || blocked[fslot[i]]) continue;
                    emit(EV_ABS, ABS_MT_SLOT, fslot[i]);
                }
                emit(f->type, f->code, f->value);
            }
            // posisi ditulis ulang: perangkat virtual bisa menyimpan nilai lama di slot ini
            for (int i = 0; i < 32; i++) if (fresh[i] && !blocked[i]) {
                emit(EV_ABS, ABS_MT_SLOT, i);
                emit(EV_ABS, ABS_MT_POSITION_X, sx[i]);
                emit(EV_ABS, ABS_MT_POSITION_Y, sy[i]);
            }
            emit(EV_ABS, ABS_MT_SLOT, slot);
            emit(EV_SYN, SYN_REPORT, 0);
            n = 0;
            for (int i = 0; i < 32; i++) if (gone[i]) { gone[i] = 0; if (!fresh[i]) blocked[i] = 0; }
            for (int i = 0; i < 32; i++) if (fresh[i]) {
                fresh[i] = 0; held[i] = 1;
                int pn = 0, hit = -1, set = -1, weapon = -1;
                for (int w = 0; w < ng; w++)
                    if (near(lx[i], ly[i], sw[w].x, sw[w].y, sw[w].r)) weapon = w;
                if (weapon >= 0) {
                    if (weapon != gr) {
                        gr = weapon; cp = cs = -1; np = 0;
                        for (int p = 0; p < nb; p++) if (bt[p].grp == gr && bt[p].parent < 0) parent_at[np++] = p;
                        for (int k = 0; k < nt; k++) tr[k].val = tr[k].base0;
                    }
                    continue;
                }
                for (int p = 0; p < nb; p++) {
                    if (bt[p].grp != gr) continue;
                    int top_button = bt[p].parent < 0, idx = top_button ? pn++ : bt[p].parent;
                    if (!top_button && idx != cp) continue;
                    if (near(lx[i], ly[i], bt[p].x, bt[p].y, bt[p].r)) { hit = p; break; }
                }
                if (hit < 0) continue;
                if (bt[hit].parent < 0) {
                    for (int q = 0; q < np; q++) if (parent_at[q] == hit) cp = q;
                    cs = -1; set = hit;
                } else {
                    int order = 0;
                    for (int q = 0; q < hit; q++) if (bt[q].grp == gr && bt[q].parent == cp) order++;
                    // ketuk lagi = kembali berdiri (nilai preset induk)
                    if (cs == order) { cs = -1; set = parent_at[cp]; } else { cs = order; set = hit; }
                }
                for (int k = 0; k < nt; k++) if (tr[k].grp == gr) tr[k].val = bt[set].val[k];
            }
            // laporkan preset aktif + titik jari yang sedang menekan (untuk warna tombol)
            char msg[512];
            int len = snprintf(msg, sizeof msg, "jalan %d %d %d ", gr + 1, cp + 1, cs + 1);
            for (int i = 0; i < 32 && len < 480; i++) if (held[i])
                len += snprintf(msg + len, sizeof msg - len, "%d,%d;", (int)(lx[i] * 1000), (int)(ly[i] * 1000));
            if (strcmp(msg, sent)) { strcpy(sent, msg); puts(msg); fflush(stdout); }
        }
        if (n) continue;
        double t = now(), dt = t - last;
        if (dt < 0.008) continue;
        last = t;
        int wrote = 0;
        unsigned freed = 0;
        int live = t - beat < 0.5; // app diam (hang): lepas jari virtual, hanya teruskan sentuhan asli
        for (int k = 0; k < nt; k++) {
            struct trig *g = &tr[k];
            int on = 0;
            if (!live || g->grp != gr) { g->pending = 0; g->fire = 0; g->cycle = 0; }
            for (int i = 0; i < 32; i++) if (live && g->grp == gr && held[i] && near(lx[i], ly[i], g->tx, g->ty, g->r)) on = 1;
            // 0 geser, 1 rapid, 2 tap, 3 tahan, 4 tap saat tekan dan lepas, 5 tap berurutan
            int tap = g->mode == 2 || g->mode >= 4, edge = on && !g->was, fall = !on && g->was;
            g->was = on;
            if (edge && (g->mode == 2 || g->mode == 4)) g->pending++;
            if (fall && g->mode == 4) g->pending++;
            if (edge && g->mode == 5) { g->start = t; g->fire = t + g->val / 1000; g->cycle = t + g->period; }
            if (g->fire > 0 && t >= g->fire) { g->pending = g->mode == 5 ? 1 : g->pending + 1; g->fire = 0; }
            // urutan: diulang selama ditahan, klik sekali cukup satu putaran penuh
            if (g->cycle > 0 && t >= g->cycle) {
                if (on && t - g->start >= 0.2) { g->fire = g->cycle + g->val / 1000; g->cycle += g->period; }
                else if (!on) g->cycle = 0;
            }
            double half = 0.5 / (g->val < 1 ? 1 : g->val);
            // jadwal berbasis waktu sebelumnya agar kecepatan rata-rata sesuai label
            double base = t - g->next > half ? t : g->next;
            if (!g->down && (tap ? g->pending > 0 : on) && t >= g->next) {
                int s = 0;
                while (s < nslot && (used >> s & 1)) s++;
                if (s == nslot) continue;
                used |= 1u << s; g->slot = s;
                g->cur = g->py; g->down = 1;
                if (tap) g->pending--;
                g->next = tap ? t + 0.04 : base + half;
                next_id = next_id % 30000 + 1;
                vmove(top - s, g->px, g->py, 30000 + next_id); wrote = 1;
            } else if (g->down && (tap ? t >= g->next : !on
                       || (g->mode == 1 && t >= g->next)
                       || (g->mode == 0 && (g->cur - g->py > 0.25 || g->cur > 0.97)))) {
                emit(EV_ABS, ABS_MT_SLOT, top - g->slot);
                emit(EV_ABS, ABS_MT_TRACKING_ID, -1);
                freed |= 1u << g->slot; g->down = 0; wrote = 1;
                g->next = g->mode == 1 ? base + half : t + (tap ? 0.03 : 0.02);
            } else if (g->down && g->mode == 0) {
                g->cur += g->val * 0.005 * dt;
                vmove(top - g->slot, g->px, g->cur, 0); wrote = 1;
            }
        }
        used &= ~freed;
        if (wrote) {
            emit(EV_ABS, ABS_MT_SLOT, slot);
            emit(EV_SYN, SYN_REPORT, 0);
        }
    }
    ioctl(in, EVIOCGRAB, 0);
    ioctl(out, UI_DEV_DESTROY);
    return 0;
}
