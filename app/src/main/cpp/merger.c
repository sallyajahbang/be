// Gabungkan sentuhan asli + satu jari virtual lewat uinput
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <math.h>
#include <poll.h>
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
    if (write(out, &e, sizeof e) < 0) die("gagal menulis uinput");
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
    die("touchscreen tidak ditemukan / tidak bisa dibuka");
}
static void make_virtual(void) {
    unsigned char keys[KEY_CNT / 8 + 1] = {0}, abs[ABS_CNT / 8 + 1] = {0};
    out = open("/dev/uinput", O_WRONLY);
    if (out < 0) die("/dev/uinput ditolak");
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
        if (ioctl(out, UI_ABS_SETUP, &s) < 0) die("abs setup gagal");
    }
    struct uinput_setup u = {0};
    u.id.bustype = BUS_VIRTUAL;
    strcpy(u.name, "sally-macro-touch");
    if (ioctl(out, UI_DEV_SETUP, &u) < 0 || ioctl(out, UI_DEV_CREATE) < 0) die("uinput gagal dibuat");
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

int main(int argc, char **argv) {
    if (argc < 7) die("argumen kurang");
    double tx = atoi(argv[1]) / 100.0, ty = atoi(argv[2]) / 100.0;
    double px = atoi(argv[3]) / 100.0, py = atoi(argv[4]) / 100.0;
    double speed = 0.1 + atoi(argv[5]) / 100.0 * 1.5; // tinggi layar per detik
    flip = atoi(argv[6]);

    find_touch();
    struct input_absinfo ax, ay, as;
    ioctl(in, EVIOCGABS(ABS_MT_POSITION_X), &ax);
    ioctl(in, EVIOCGABS(ABS_MT_POSITION_Y), &ay);
    ioctl(in, EVIOCGABS(ABS_MT_SLOT), &as);
    maxx = ax.maximum; maxy = ay.maximum;
    int vslot = as.maximum < 31 ? as.maximum : 31;

    make_virtual();
    sleep(1); // tunggu jari terangkat sebelum grab
    if (ioctl(in, EVIOCGRAB, 1) < 0) die("grab gagal");
    puts("jalan"); fflush(stdout);

    int slot = as.value, n = 0, trig = -1, down = 0;
    int sx[32] = {0}, sy[32] = {0}, fresh[32] = {0};
    struct input_event frame[256];
    double last = now(), cur = py, wait = 0;
    struct pollfd pf[2] = {{in, POLLIN, 0}, {0, POLLIN, 0}}; // fd 0 putus = app mati

    for (;;) {
        int r = poll(pf, 2, 8);
        if (r > 0 && pf[1].revents) break;
        if (r > 0 && pf[0].revents) {
            struct input_event e;
            if (read(in, &e, sizeof e) != sizeof e) break;
            if (e.type == EV_ABS && e.code == ABS_MT_SLOT) slot = e.value & 31;
            if (e.type == EV_ABS && e.code == ABS_MT_POSITION_X) sx[slot] = e.value;
            if (e.type == EV_ABS && e.code == ABS_MT_POSITION_Y) sy[slot] = e.value;
            if (e.type == EV_ABS && e.code == ABS_MT_TRACKING_ID) {
                if (e.value >= 0) fresh[slot] = 1;
                else if (slot == trig) trig = -1;
            }
            if (n < 256) frame[n++] = e;
            if (!(e.type == EV_SYN && e.code == SYN_REPORT)) continue;
            for (int i = 0; i < n - 1; i++) emit(frame[i].type, frame[i].code, frame[i].value);
            n = 0;
            for (int i = 0; i < 32; i++) if (fresh[i]) {
                double lx, ly;
                to_land(sx[i], sy[i], &lx, &ly);
                if (trig < 0 && hypot((lx - tx) * 2, ly - ty) < 0.12) trig = i;
                fresh[i] = 0;
            }
            emit(EV_SYN, SYN_REPORT, 0);
        }
        if (n) continue; // jangan sisipkan di tengah frame
        double t = now(), dt = t - last;
        if (dt < 0.008) continue;
        last = t;
        int x, y;
        if (trig >= 0 && !down && t >= wait) {
            cur = py; to_raw(px, cur, &x, &y);
            emit(EV_ABS, ABS_MT_SLOT, vslot);
            emit(EV_ABS, ABS_MT_TRACKING_ID, 30000);
            emit(EV_ABS, ABS_MT_POSITION_X, x);
            emit(EV_ABS, ABS_MT_POSITION_Y, y);
            down = 1;
        } else if (down && (trig < 0 || cur - py > 0.25 || cur > 0.97)) {
            emit(EV_ABS, ABS_MT_SLOT, vslot);
            emit(EV_ABS, ABS_MT_TRACKING_ID, -1);
            down = 0; wait = t + 0.02;
        } else if (down) {
            cur += speed * dt; to_raw(px, cur, &x, &y);
            emit(EV_ABS, ABS_MT_SLOT, vslot);
            emit(EV_ABS, ABS_MT_POSITION_X, x);
            emit(EV_ABS, ABS_MT_POSITION_Y, y);
        } else continue;
        emit(EV_ABS, ABS_MT_SLOT, slot);
        emit(EV_SYN, SYN_REPORT, 0);
    }
    ioctl(in, EVIOCGRAB, 0);
    ioctl(out, UI_DEV_DESTROY);
    puts("selesai");
    return 0;
}
