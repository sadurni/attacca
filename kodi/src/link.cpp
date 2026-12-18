#include "link.h"

#include <arpa/inet.h>
#include <cstring>
#include <cxxabi.h>
#include <exception>
#include <ifaddrs.h>
#include <net/if.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>

namespace atv {

uint64_t nowMs() {
    timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return uint64_t(t.tv_sec) * 1000 + t.tv_nsec / 1000000;
}

static uint32_t be32(const uint8_t *p) { return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | p[3]; }

State parseState(const char *text, size_t length) {
    State s;
    std::string all(text, length);
    size_t at = 0;
    while (at < all.size()) {
        size_t end = all.find('\n', at);
        if (end == std::string::npos) end = all.size();
        std::string line = all.substr(at, end - at);
        at = end + 1;
        if (line.size() < 2 || line[1] != '=') continue;
        std::string v = line.substr(2);
        switch (line[0]) {
        case 't': s.title = v; break;
        case 'a': s.artist = v; break;
        case 'l': s.album = v; break;
        case 'm': s.mood = v; break;
        case 'n': s.place = v; break;
        case 'p': s.positionMs = atol(v.c_str()); break;
        case 'd': s.durationMs = atol(v.c_str()); break;
        case 's': s.playing = atoi(v.c_str()) != 0; break;
        case 'f': s.favourite = atoi(v.c_str()) != 0; break;
        case 'o': s.volume = atoi(v.c_str()); break;
        case 'e': s.energy = float(atof(v.c_str())); break;
        case 'v': s.positivity = float(atof(v.c_str())); break;
        case 'b': s.bpm = float(atof(v.c_str())); break;
        }
    }
    return s;
}

// ---------- Frames ----------

static constexpr int PARTS = 64;

Frames::Frames() {
    building_.got.assign(PARTS, 0);
    building_.parts.resize(PARTS);
    ready_.got.assign(PARTS, 0);
    ready_.parts.resize(PARTS);
}

bool Frames::receive(const uint8_t *data, size_t length, uint64_t now) {
    if (length < 12 || memcmp(data, "ATVD", 4) != 0) return false;
    uint32_t number = be32(data + 4);
    int index = data[8], count = data[9];
    if (count <= 0 || count > PARTS || index >= count) return false;
    std::lock_guard<std::mutex> g(lock_);
    // A newer frame starts (or the sender started counting again).
    if (number != building_.number) {
        if (number > building_.number || building_.number - number > 1000) {
            building_.number = number;
            building_.count = count;
            building_.have = 0;
            std::fill(building_.got.begin(), building_.got.end(), 0);
        } else {
            return false;
        }
    }
    if (building_.got[index]) return false;
    building_.parts[index].assign(data, data + length);
    building_.got[index] = 1;
    if (++building_.have < building_.count) return false;
    std::swap(building_, ready_);
    building_.number = ready_.number;
    building_.count = 0;
    building_.have = 0;
    std::fill(building_.got.begin(), building_.got.end(), 0);
    fresh_ = true;
    lastWhole_ = now;
    return true;
}

bool Frames::newest(Frame &out) {
    std::lock_guard<std::mutex> g(lock_);
    if (!fresh_) return false;
    fresh_ = false;
    out.number = ready_.number;
    out.count = ready_.count;
    out.have = ready_.have;
    out.parts.resize(ready_.count);
    for (int i = 0; i < ready_.count; i++) out.parts[i] = ready_.parts[i];
    return true;
}

// ---------- The link ----------

void Link::start() {
    if (running_) return;
    quit_ = false;
    recvSock_ = socket(AF_INET, SOCK_DGRAM, 0);
    sendSock_ = socket(AF_INET, SOCK_DGRAM, 0);
    if (recvSock_ < 0 || sendSock_ < 0) return;
    int one = 1;
    setsockopt(recvSock_, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one);
    setsockopt(sendSock_, SOL_SOCKET, SO_BROADCAST, &one, sizeof one);
    // Room for a frame of O'rama coming in a burst.
    int room = 512 * 1024;
    setsockopt(recvSock_, SOL_SOCKET, SO_RCVBUF, &room, sizeof room);
    timeval tv{0, 200000};
    setsockopt(recvSock_, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv);
    sockaddr_in a{};
    a.sin_family = AF_INET;
    a.sin_port = htons(STATE_PORT);
    a.sin_addr.s_addr = htonl(INADDR_ANY);
    if (bind(recvSock_, (sockaddr *)&a, sizeof a) < 0) return;
    status_ = 1;
    int e = pthread_create(&thread_, nullptr, [](void *self) -> void * {
        static_cast<Link *>(self)->run();
        return nullptr;
    }, this);
    if (e != 0) {
        status_ = -1;
        report("no thread: " + std::to_string(e));
        return;
    }
    running_ = true;
}

void Link::report(const std::string &what) {
    if (!onError) return;
    try {
        onError(what);
    } catch (...) {
    }
}

void Link::stop() {
    quit_ = true;
    if (running_) pthread_join(thread_, nullptr);
    running_ = false;
    if (recvSock_ >= 0) close(recvSock_);
    if (sendSock_ >= 0) close(sendSock_);
    recvSock_ = sendSock_ = -1;
    status_ = -1;
}

void Link::sendTo(uint32_t ip, const std::string &text) {
    sockaddr_in to{};
    to.sin_family = AF_INET;
    to.sin_port = htons(COMMAND_PORT);
    to.sin_addr.s_addr = ip;
    sendto(sendSock_, text.data(), text.size(), 0, (sockaddr *)&to, sizeof to);
}

void Link::run() {
    // Nothing here may ever end the TV's program: whatever goes wrong is told and the link goes on.
    std::vector<uint8_t> buf;
    uint64_t lastWant = 0, lastHello = 0;
    int errors = 0;
    while (!quit_) {
        try {
            if (buf.empty()) buf.resize(64 * 1024);
            step(buf, lastWant, lastHello);
        } catch (abi::__forced_unwind &) {
            throw;  // (the thread being ended: let it)
        } catch (const std::exception &e) {
            if (errors++ < 20) report(std::string("link: ") + e.what());
            usleep(200000);
        } catch (...) {
            if (errors++ < 20) report("link: unknown error");
            usleep(200000);
        }
    }
}

void Link::step(std::vector<uint8_t> &buf, uint64_t &lastWant, uint64_t &lastHello) {
    {
        sockaddr_in from{};
        socklen_t fromLen = sizeof from;
        ssize_t n = recvfrom(recvSock_, buf.data(), buf.size(), 0, (sockaddr *)&from, &fromLen);
        uint64_t now = nowMs();
        if (n > 5) {
            if (memcmp(buf.data(), "ATVD", 4) == 0) {
                frames_.receive(buf.data(), size_t(n), now);
            } else if (memcmp(buf.data(), "ATV1\n", 5) == 0) {
                State s = parseState((const char *)buf.data() + 5, size_t(n) - 5);
                std::lock_guard<std::mutex> g(lock_);
                state_ = s;
                stateAt_ = now;
                if (from.sin_addr.s_addr != 0 && from.sin_addr.s_addr != 0xFFFFFFFFu) sender_ = from.sin_addr.s_addr;
            }
        }
        uint32_t sender;
        uint64_t at;
        {
            std::lock_guard<std::mutex> g(lock_);
            sender = sender_;
            at = stateAt_;
        }
        // Here I am, now and then, while nobody sends.
        if ((at == 0 || now - at > 3000) && now - lastHello > 2000) {
            lastHello = now;
            sendTo(0xFFFFFFFFu, "ATV1 HELLO");
        }
        if (want_ && now - lastWant > 500) {
            lastWant = now;
            std::string ask = "ATV1 WANT orama " + std::to_string(wantW_.load()) + " " + std::to_string(wantH_.load());
            sendTo(sender ? sender : 0xFFFFFFFFu, ask);
        }
    }
}

State Link::state(uint64_t &atMs) {
    std::lock_guard<std::mutex> g(lock_);
    atMs = stateAt_;
    return state_;
}

void Link::want(bool on, int width, int height) {
    wantW_ = width;
    wantH_ = height;
    want_ = on;
}

std::string Link::address() {
    std::string found;
    ifaddrs *list = nullptr;
    if (getifaddrs(&list) != 0) return found;
    for (ifaddrs *i = list; i; i = i->ifa_next) {
        if (!i->ifa_addr || i->ifa_addr->sa_family != AF_INET || (i->ifa_flags & IFF_LOOPBACK)) continue;
        char text[INET_ADDRSTRLEN];
        inet_ntop(AF_INET, &((sockaddr_in *)i->ifa_addr)->sin_addr, text, sizeof text);
        found = text;
        break;
    }
    freeifaddrs(list);
    return found;
}

}  // namespace atv
