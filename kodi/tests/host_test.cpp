// Development: the add-on's painting and link on a computer, without Kodi. An offscreen OpenGL ES
// 2.0 context (EGL, Mesa); Attacca TV's link listening on UDP 4790 as on the TV; this test plays
// Attacca: it sends what plays and replays recorded O'rama datagrams (desktop's tvOramaFrames,
// .atvd), and listens on 4791 for the asks. Writes PPM pictures:
//   waiting.ppm            the screen before anything comes
//   <name>-<n>.ppm          frame n of O'rama alone (to set beside the desktop's own picture)
//   <name>-<n>-shown.ppm    what the TV shows then (with the song's words over it)
//
//   host_test <file.atvd> <frame number> <out folder> [width height]
//
// Live: with Attacca itself sending (desktop's tvOramaLive on this computer), each view in turn a
// while (O'rama, World, Art-tacca, side by side, all three), a picture of each: live-<view>.ppm
//   host_test live <seconds per view> <out folder> [width height]
#include "../src/gles.h"
#include "../src/link.h"
#include "../src/painter.h"
#include "../src/show.h"

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>

#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>
#include <thread>
#include <vector>

using namespace atv;

static void save(const std::string &path, int w, int h) {
    std::vector<uint8_t> px(size_t(w) * h * 4);
    glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, px.data());
    FILE *f = fopen(path.c_str(), "wb");
    fprintf(f, "P6\n%d %d\n255\n", w, h);
    for (int y = h - 1; y >= 0; y--)
        for (int x = 0; x < w; x++) fwrite(&px[(size_t(y) * w + x) * 4], 1, 3, f);
    fclose(f);
    printf("wrote %s\n", path.c_str());
}

static bool context(int w, int h) {
    auto getPlatformDisplay = (PFNEGLGETPLATFORMDISPLAYEXTPROC)eglGetProcAddress("eglGetPlatformDisplayEXT");
    EGLDisplay d = getPlatformDisplay ? getPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr) : EGL_NO_DISPLAY;
    if (d == EGL_NO_DISPLAY || !eglInitialize(d, nullptr, nullptr)) return false;
    const EGLint cfgAttr[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    EGLConfig cfg;
    EGLint n = 0;
    eglBindAPI(EGL_OPENGL_ES_API);
    if (!eglChooseConfig(d, cfgAttr, &cfg, 1, &n) || n == 0) return false;
    const EGLint ctxAttr[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    EGLContext c = eglCreateContext(d, cfg, EGL_NO_CONTEXT, ctxAttr);
    const EGLint pbAttr[] = {EGL_WIDTH, w, EGL_HEIGHT, h, EGL_NONE};
    EGLSurface s = eglCreatePbufferSurface(d, cfg, pbAttr);
    if (c == EGL_NO_CONTEXT || s == EGL_NO_SURFACE) return false;
    return eglMakeCurrent(d, s, s, c);
}

struct Datagram {
    uint32_t waitMs;
    std::vector<uint8_t> bytes;
};

static std::vector<Datagram> load(const char *path) {
    std::vector<Datagram> all;
    std::ifstream in(path, std::ios::binary);
    uint8_t h[6];
    while (in.read((char *)h, 6)) {
        Datagram d;
        d.waitMs = (uint32_t(h[0]) << 24) | (uint32_t(h[1]) << 16) | (uint32_t(h[2]) << 8) | h[3];
        d.bytes.resize((size_t(h[4]) << 8) | h[5]);
        in.read((char *)d.bytes.data(), d.bytes.size());
        all.push_back(std::move(d));
    }
    return all;
}

static void paint(Show &show, Gles &gl, Batch &batch, int w, int h) {
    glViewport(0, 0, w, h);
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    paintScreen(show, gl, batch, 0, 0, w, h);
}

static void logError(const std::string &what) { printf("error: %s\n", what.c_str()); }
static void logWorld(const char *what) { printf("world: %s\n", what); }

static int live(int seconds, const std::string &out, int w, int h) {
    if (!context(w, h)) {
        fprintf(stderr, "no EGL context\n");
        return 1;
    }
    Gles gl;
    if (!gl.init()) return 1;
    Batch batch;
    static const int VIEWS[7] = {ORAMA, WORLD, ART, ORAMA | WORLD, WORLD | ART, ORAMA | ART, ORAMA | WORLD | ART};
    static const char *NAMES[7] = {"orama", "world", "art", "orama-world", "world-art", "orama-art", "all"};
    int good = 0;
    for (int v = 0; v < 7; v++) {
        Show show(false, VIEWS[v]);
        show.link().onError = logError;
        show.world().onError = logWorld;
        show.start();
        uint64_t began = nowMs(), worst = 0, sum = 0;
        int n = 0;
        while (nowMs() - began < uint64_t(seconds) * 1000) {
            uint64_t t0 = nowMs();
            paint(show, gl, batch, w, h);
            glFinish();
            uint64_t took = nowMs() - t0;
            sum += took;
            n++;
            if (took > worst && nowMs() - began > 3000) worst = took;
            usleep(20000);
        }
        save(out + "/live-" + NAMES[v] + ".ppm", w, h);
        printf("%s: %d pictures, %.1f ms each, worst %llu ms; %s\n", NAMES[v], n, n ? double(sum) / n : 0.0, (unsigned long long)worst, show.world().stats().c_str());
        show.world().releaseGl();
        show.stop();
        good++;
    }
    return good == 7 ? 0 : 1;
}

int main(int argc, char **argv) {
    if (argc >= 4 && std::string(argv[1]) == "live")
        return live(atoi(argv[2]), argv[3], argc > 5 ? atoi(argv[4]) : 854, argc > 5 ? atoi(argv[5]) : 480);
    if (argc < 4) {
        fprintf(stderr, "host_test <file.atvd> <frame> <out> [w h]\n");
        return 2;
    }
    std::string file = argv[1], out = argv[3];
    uint32_t wanted = uint32_t(atoi(argv[2]));
    int w = argc > 5 ? atoi(argv[4]) : 854, h = argc > 5 ? atoi(argv[5]) : 480;
    std::string name = file.substr(file.find_last_of('/') + 1);
    name = name.substr(0, name.find('.'));
    if (!context(w, h)) {
        fprintf(stderr, "no EGL context\n");
        return 1;
    }
    Gles gl;
    if (!gl.init()) {
        fprintf(stderr, "shaders failed\n");
        return 1;
    }
    Batch batch;

    Show show(false, ORAMA);
    show.start();
    // The asks for O'rama, as Attacca hears them.
    std::atomic<int> asks{0};
    std::atomic<bool> done{false};
    int listen = socket(AF_INET, SOCK_DGRAM, 0);
    int one = 1;
    setsockopt(listen, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one);
    timeval tv{0, 200000};
    setsockopt(listen, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv);
    sockaddr_in a{};
    a.sin_family = AF_INET;
    a.sin_port = htons(COMMAND_PORT);
    a.sin_addr.s_addr = htonl(INADDR_ANY);
    bind(listen, (sockaddr *)&a, sizeof a);
    std::string lastAsk;
    std::thread ear([&] {
        char b[256];
        while (!done) {
            ssize_t n = recv(listen, b, sizeof b - 1, 0);
            if (n <= 0) continue;
            b[n] = 0;
            if (strncmp(b, "ATV1 WANT", 9) == 0) {
                asks++;
                lastAsk = b;
            }
        }
    });

    // Before anything comes.
    paint(show, gl, batch, w, h);
    save(out + "/waiting.ppm", w, h);

    // Attacca: what plays a few times a second, and the frames as recorded.
    std::vector<Datagram> all = load(file.c_str());
    printf("%zu datagrams in %s\n", all.size(), file.c_str());
    int sock = socket(AF_INET, SOCK_DGRAM, 0);
    sockaddr_in to{};
    to.sin_family = AF_INET;
    to.sin_port = htons(STATE_PORT);
    to.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    std::thread attacca([&] {
        uint64_t lastState = 0;
        for (const Datagram &d : all) {
            if (done) break;
            // Up to the frame wanted, so that it is the last one the TV has.
            uint32_t number = d.bytes.size() >= 8 ? (uint32_t(d.bytes[4]) << 24) | (uint32_t(d.bytes[5]) << 16) | (uint32_t(d.bytes[6]) << 8) | d.bytes[7] : 0;
            if (number > wanted) break;
            if (d.waitMs) usleep(d.waitMs * 1000);
            uint64_t now = nowMs();
            if (now - lastState > 250) {
                lastState = now;
                const char *st = "ATV1\nt=Pitch the Baby\na=Cocteau Twins\nl=Heaven or Las Vegas\np=61000\nd=194000\ns=1\ne=0.6\nv=0.7\nb=118\nm=Happy\nn=1/3\nf=1\no=80\n";
                sendto(sock, st, strlen(st), 0, (sockaddr *)&to, sizeof to);
            }
            sendto(sock, d.bytes.data(), d.bytes.size(), 0, (sockaddr *)&to, sizeof to);
        }
    });

    // The TV: about 25 pictures a second until frame [wanted] is in.
    bool savedShown = false;
    uint64_t began = nowMs();
    for (int k = 0; k < 3000 && !savedShown; k++) {
        usleep(15000);
        uint64_t t0 = nowMs();
        paint(show, gl, batch, w, h);
        glFinish();
        if (k % 50 == 0) printf("t=%llu ms: frame %u, %zu triangles, %llu ms to compose and draw\n", (unsigned long long)(nowMs() - began), show.frame().number, batch.vertices.size() / 3, (unsigned long long)(nowMs() - t0));
        const Frame &f = show.frame();
        if (f.number < wanted) continue;
        // What the TV shows (the song's words over it, it being new), then O'rama alone, as the desktop paints it.
        save(out + "/" + name + "-" + std::to_string(f.number) + "-shown.ppm", w, h);
        glClear(GL_COLOR_BUFFER_BIT);
        Batch only;
        Painter p(only);
        p.frame(f);
        gl.draw(only, roundf(480.0f * w / h), 480);
        save(out + "/" + name + "-" + std::to_string(f.number) + ".ppm", w, h);
        printf("frame %u: %zu triangles\n", f.number, only.vertices.size() / 3);
        savedShown = true;
    }
    done = true;
    attacca.join();
    ear.join();
    show.stop();
    printf("asks heard: %d (last: %s)\n", asks.load(), lastAsk.c_str());
    return savedShown && asks > 0 ? 0 : 1;
}
