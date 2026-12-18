// The link with Attacca over the home network, as Attacca TV for the Wii speaks it (see
// core/.../tv/TvProtocol.kt and TvDraw.kt): what plays comes to UDP 4790 a few times a second
// ("ATV1" then key=value lines); while O'rama is wanted, "ATV1 WANT orama <w> <h>" goes to the
// sender's port 4791 every half second, and its frames come back to 4790 as "ATVD" datagrams.
#pragma once

#include <atomic>
#include <functional>
#include <cstdint>
#include <mutex>
#include <string>
#include <pthread.h>
#include <vector>

namespace atv {

constexpr int STATE_PORT = 4790;
constexpr int COMMAND_PORT = 4791;

struct State {
    std::string title, artist, album, mood, place;
    long positionMs = 0, durationMs = 0;
    bool playing = false, favourite = false;
    int volume = 0;
    float energy = -1, positivity = -1, bpm = 0;
};

// What plays, from an "ATV1\n…" datagram's text (after the first line).
State parseState(const char *text, size_t length);

// One frame of O'rama: its datagrams, whole.
struct Frame {
    uint32_t number = 0;
    int count = 0, have = 0;
    std::vector<uint8_t> got;
    std::vector<std::vector<uint8_t>> parts;
};

// Frames put together from their datagrams; the newest whole one is kept to paint.
class Frames {
public:
    Frames();
    // A datagram ("ATVD…"); true when it made a frame whole.
    bool receive(const uint8_t *data, size_t length, uint64_t nowMs);
    // The newest whole frame into [out] if there is a newer one than it holds; when it came (ms).
    bool newest(Frame &out);
    uint64_t lastWholeMs() const { return lastWhole_; }

private:
    std::mutex lock_;
    Frame building_, ready_;
    bool fresh_ = false;
    std::atomic<uint64_t> lastWhole_{0};
};

class Link {
public:
    ~Link() { stop(); }
    void start();
    void stop();

    // What plays (and when it came, ms; 0 if never).
    State state(uint64_t &atMs);
    // While true (and the size given), O'rama is asked for.
    void want(bool on, int width, int height);
    Frames &frames() { return frames_; }
    // This device's address on the home network ("" until known).
    std::string address();
    // Who sends what plays (network order; 0 until heard).
    uint32_t sender() {
        std::lock_guard<std::mutex> g(lock_);
        return sender_;
    }
    // -1 no network yet, 1 listening.
    int status() const { return status_; }
    // Told of what went wrong in the link's own thread (it goes on); set before start().
    std::function<void(const std::string &)> onError;

private:
    void run();
    void step(std::vector<uint8_t> &buf, uint64_t &lastWant, uint64_t &lastHello);
    void report(const std::string &what);
    void sendTo(uint32_t ip, const std::string &text);

    // A plain thread of the system's (no C++ thread machinery in Kodi's process).
    pthread_t thread_{};
    bool running_ = false;
    std::atomic<bool> quit_{false};
    std::atomic<int> status_{-1};
    int recvSock_ = -1, sendSock_ = -1;
    std::mutex lock_;
    State state_;
    uint64_t stateAt_ = 0;
    uint32_t sender_ = 0;  // network order
    std::atomic<bool> want_{false};
    std::atomic<int> wantW_{854}, wantH_{480};
    Frames frames_;
};

uint64_t nowMs();

}  // namespace atv
