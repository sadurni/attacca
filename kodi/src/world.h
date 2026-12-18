// Attacca World in 3D and Art-tacca's painting on the TV, as Attacca TV for the Wii shows them
// (wii/source/world.c and art.c): Attacca works the World out (core tv/TvWorld.kt) and sends the land
// and figures once, then each frame's camera, light, sky and where each part is; Art-tacca's painting
// comes as squares of 32 × 32 pixels, only those that changed (core tv/TvArt.kt). Both come over one
// TCP connection (port 4792) to the one that sends what plays, kept while either shows; this side says
// what it wants in a line ("ATVW <world width> <height> 2 <W, A or WA> <picture width> <height>"), said
// again whenever that changes.
//
// The network's thread only reads and keeps; the drawing (render thread, with Kodi's GL context) makes
// the GL buffers it needs and draws: the World into a picture of its own (with its own depth, smaller
// than the screen when the screen is large, so that a Raspberry Pi 1 keeps up), then that picture and
// the painting into their places on the screen.
#pragma once

#include <atomic>
#include <cstdint>
#include <map>
#include <memory>
#include <mutex>
#include <pthread.h>
#include <string>
#include <vector>

namespace atv {

// A part of the screen in pixels of the GL viewport (x, y from its bottom left, as GL counts).
struct PixelBox {
    int x = 0, y = 0, w = 0, h = 0;
};

class World {
public:
    ~World() { stop(); }
    void start();
    void stop();

    // What shows: the World ([worldW] × [worldH] layout units), Art-tacca ([artW] × [artH] pixels,
    // multiples of 32), from the one at [ip] (network order). Nothing wanted: the connection closes.
    void want(bool world, bool art, uint32_t ip, int worldW, int worldH, int artW, int artH);

    // (Render thread, GL context current.) The World into [box]; false while it has not come.
    bool paintWorld(const PixelBox &box);
    // Art-tacca's painting into [box]; false while it has not come (or has stopped coming).
    bool paintArt(const PixelBox &box);
    // The GL objects let go (before the context goes).
    void releaseGl();

    // Told of what went wrong (the network's thread goes on); set before start().
    void (*onError)(const char *what) = nullptr;
    // For tests: what came (messages, frames, meshes).
    std::string stats();

private:
    struct Mesh;
    struct Placed {
        uint32_t id;
        float alpha;
        float place[12];
    };
    struct Frame {
        double t = 0;
        uint64_t came = 0;
        float f[36] = {};
        std::vector<uint32_t> pieces;
        std::vector<Placed> parts;
    };

    void run();
    void connectAndRead(uint32_t ip);
    bool readAll(int s, uint8_t *buf, int n);
    void sayWhatShows(int s);
    void handle(const uint8_t *msg, int length);
    void readLand(const uint8_t *p, const uint8_t *end);
    void readFigure(const uint8_t *p, const uint8_t *end);
    void readFrame(const uint8_t *msg, int length);
    void readArt(const uint8_t *p, const uint8_t *end);
    void forgetAll();
    void report(const char *what);

    bool ensureGl();
    void upload(Mesh &m);
    void freeGl(Mesh &m);
    void drawFlat(const std::vector<float> &xyrgba, unsigned mode);

    // The network.
    pthread_t thread_{};
    bool running_ = false;
    std::atomic<bool> quit_{false};
    std::atomic<bool> wanted_{false};
    std::atomic<uint32_t> ip_{0};
    std::atomic<int> conn_{-1};
    std::mutex lineLock_;
    std::string line_;
    std::atomic<bool> lineChanged_{false};
    std::vector<uint8_t> joined_;
    int joinedLength_ = 0;

    // What came (under lock_).
    std::mutex lock_;
    std::map<uint32_t, std::shared_ptr<Mesh>> meshes_;
    std::vector<std::shared_ptr<Mesh>> dropped_;
    std::vector<std::unique_ptr<Frame>> kept_;
    double clockGap_ = 0;
    bool clockKnown_ = false;
    float rain_ = 0, snow_ = 0, starX_ = -1, starY_ = -1;
    int show_ = 0;
    uint64_t skyCame_ = 0;
    std::atomic<uint32_t> messages_{0};

    // Art-tacca's picture (under artLock_): RGB565, row after row.
    std::mutex artLock_;
    std::vector<uint16_t> art_;
    int artW_ = 0, artH_ = 0, artPieces_ = 0;
    bool artFresh_ = false;
    uint64_t artCame_ = 0;

    // GL (render thread only).
    bool glReady_ = false, glBroken_ = false;
    unsigned landProgram_ = 0, figureProgram_ = 0, flatProgram_ = 0, imageProgram_ = 0;
    unsigned fbo_ = 0, fboTexture_ = 0, fboDepth_ = 0, artTexture_ = 0;
    int fboW_ = 0, fboH_ = 0, artTexW_ = 0, artTexH_ = 0;
    uint64_t begun_ = 0;
};

}  // namespace atv
