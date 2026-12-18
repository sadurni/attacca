#include "show.h"

#include "gles.h"
#include "painter.h"

#include <GLES2/gl2.h>

#include <cmath>
#include <cstdio>

namespace atv {

static constexpr uint64_t STALE_MS = 3000;
static constexpr uint64_t FRAME_STALE_MS = 1500;

static Rgba rgba(float r, float g, float b, float a) {
    auto c = [](float v) { return uint8_t(fminf(fmaxf(v, 0.0f), 1.0f) * 255); };
    return Rgba{c(r), c(g), c(b), c(a)};
}

static std::string clock(long ms) {
    if (ms < 0) ms = 0;
    long s = ms / 1000;
    char t[24];
    snprintf(t, sizeof t, "%ld:%02ld", s / 60, s % 60);
    return t;
}

void layout(int v, Box all, Box &o, Box &w, Box &a) {
    o = w = a = Box();
    int n = !!(v & ORAMA) + !!(v & WORLD) + !!(v & ART);
    if (n == 1) {
        if (v & ORAMA) o = all;
        if (v & WORLD) w = all;
        if (v & ART) a = all;
    } else if (n == 2) {
        Box left{all.x, all.y, all.w / 2, all.h}, right{all.x + all.w / 2, all.y, all.w / 2, all.h};
        if (v & ART) {
            a = left;
            if (v & WORLD) w = right;
            else o = right;
        } else {
            w = left;
            o = right;
        }
    } else if (n == 3) {
        a = Box{all.x, all.y, all.w / 3, all.h};
        w = Box{all.x + all.w / 3, all.y, all.w * 2 / 3, all.h / 2};
        o = Box{all.x + all.w / 3, all.y + all.h / 2, all.w * 2 / 3, all.h / 2};
    }
}

void Show::start() {
    link_.start();
    if (view_ & (WORLD | ART)) world_.start();
}

void Show::stop() {
    world_.stop();
    link_.stop();
}

std::string Show::viewName() const {
    switch (view_) {
    case ORAMA: return "O'rama";
    case WORLD: return "World";
    case ART: return "Art-tacca";
    case ORAMA | WORLD: return "O'rama + World";
    case WORLD | ART: return "World + Art-tacca";
    case ORAMA | ART: return "O'rama + Art-tacca";
    default: return say("All three", "Las tres");
    }
}

void Show::artPixels(float w, float h, int &pw, int &ph) {
    // At most 1024 × 576 (what Attacca paints for a TV, and the Wii takes), in squares of 32.
    float k = fminf(1.0f, fminf(1024.0f / fmaxf(w, 1), 576.0f / fmaxf(h, 1)));
    pw = int(ceilf(w * k / 32)) * 32;
    ph = int(ceilf(h * k / 32)) * 32;
    if (pw < 32) pw = 32;
    if (ph < 32) ph = 32;
}

void Show::begin(int pixelW, int pixelH, float &W, float &H, Box parts[3]) {
    pixelW_ = pixelW;
    pixelH_ = pixelH;
    H = 480;
    W = pixelH > 0 ? roundf(480.0f * pixelW / pixelH) : 854;
    Box o, w, a;
    layout(view_, Box{0, 0, W, H}, o, w, a);
    parts[0] = a;
    parts[1] = w;
    parts[2] = o;
    uint64_t now = nowMs(), at = 0;
    state_ = link_.state(at);
    known_ = at != 0 && now - at < STALE_MS;
    pos_ = state_.positionMs + (state_.playing && known_ ? long(now - at) : 0);
    if (state_.durationMs > 0 && pos_ > state_.durationMs) pos_ = state_.durationMs;
    if (known_ && state_.title != shownTitle_) {
        shownTitle_ = state_.title;
        panelUntil_ = now + 7000;
    }
    // O'rama asked for at its part's size; the World and Art-tacca over a connection to the sender.
    link_.want(o.w > 0, int(o.w + 0.5f), int(o.h + 0.5f));
    if (view_ & (WORLD | ART)) {
        int pw = 0, ph = 0;
        if (a.w > 0) artPixels(a.w * pixelW / W, a.h * pixelH / H, pw, ph);
        world_.want(w.w > 0, a.w > 0, link_.sender(), int(w.w + 0.5f), int(w.h + 0.5f), pw, ph);
    }
}

bool Show::orama(Batch &out, const Box &b) {
    link_.frames().newest(frame_);
    uint64_t now = nowMs(), whole = link_.frames().lastWholeMs();
    if (!(known_ && frame_.count > 0 && whole != 0 && now - whole < FRAME_STALE_MS)) return false;
    Painter p(out);
    p.frame(frame_, b.x, b.y);
    return true;
}

// The song's words, its time line, mood and place, in a white box at the foot (as on the Wii).
void Show::panel(Painter &p, const State &s, long pos, float W, float H) {
    const Rgba white = rgba(1, 1, 1, 0.86f), ink = rgba(0.16f, 0.18f, 0.22f, 1), soft = rgba(0.38f, 0.42f, 0.48f, 1);
    const Rgba blue = rgba(0.20f, 0.74f, 0.93f, 1);
    float x0 = 36, x1 = W - 36, y0 = H - 168, y1 = H - 28;
    p.box(x0, y0, x1, y1, 22, white);
    float inner = x1 - x0 - 48;
    p.text(x0 + 24, y0 + 16, 32, ink, s.title, inner - (s.favourite ? 40 : 0));
    if (s.favourite) p.text(x1 - 50, y0 + 16, 32, rgba(0.93f, 0.3f, 0.4f, 1), "*");
    std::string line = s.artist + (!s.artist.empty() && !s.album.empty() ? " - " : "") + s.album;
    p.text(x0 + 24, y0 + 54, 20, soft, line, inner);
    float bx0 = x0 + 24, bx1 = x1 - 24, by = y0 + 98;
    p.box(bx0, by, bx1, by + 10, 5, rgba(0.85f, 0.88f, 0.92f, 1));
    float f = s.durationMs > 0 ? float(pos) / s.durationMs : 0;
    if (f > 1) f = 1;
    if (f > 0.01f) p.box(bx0, by, bx0 + (bx1 - bx0) * f, by + 10, 5, blue);
    p.text(bx0, by + 16, 16, soft, clock(pos) + " / " + clock(s.durationMs));
    std::string info = std::string(s.playing ? "" : say("Paused  ", "En pausa  ")) + s.mood + (!s.mood.empty() && !s.place.empty() ? "  " : "") + s.place;
    p.text(bx1 - Painter::textWidth(info, 16), by + 16, 16, soft, info);
}

void Show::waiting(Painter &p, float W, float H) {
    (void)H;
    const Rgba ink = rgba(0.16f, 0.18f, 0.22f, 1), soft = rgba(0.30f, 0.34f, 0.40f, 1);
    p.box(W / 2 - 290, 120, W / 2 + 290, 330, 26, rgba(1, 1, 1, 0.86f));
    p.textCentred(W / 2, 140, 48, ink, "Attacca TV");
    if (link_.status() < 0) {
        p.textCentred(W / 2, 210, 20, soft, say("No network yet.", "Sin red todavia."), 540);
        return;
    }
    p.textCentred(W / 2, 196, 20, soft, say("Waiting for Attacca on this network.", "Esperando a Attacca en esta red."), 540);
    std::string ip = link_.address();
    if (!ip.empty()) p.textCentred(W / 2, 226, 20, ink, std::string(say("This device: ", "Este aparato: ")) + ip, 540);
    p.textCentred(W / 2, 262, 16, soft, say("Attacca Desktop: Settings > Playback > TV;", "Attacca Desktop: Ajustes > Reproduccion > tele;"), 540);
    p.textCentred(W / 2, 282, 16, soft, say("on the phone: the Attacca TV app.", "en el movil: la app Attacca TV."), 540);
}

void Show::over(Batch &out, float W, float H, const Box parts[3], const bool painted[3]) {
    Painter p(out);
    uint64_t now = nowMs();
    bool any = painted[0] || painted[1] || painted[2];
    if (!any) {
        // None coming: a quiet sky of the song's colours, and what plays (or how to start).
        float v = known_ && state_.positivity >= 0 ? state_.positivity : 0.6f;
        p.rect(0, 0, W, H, rgba(0.36f + 0.06f * (1 - v), 0.55f + 0.13f * v, 0.80f + 0.16f * v, 1), rgba(0.90f, 0.86f + 0.04f * v, 0.80f, 1));
        p.text(16, 12, 16, rgba(0.2f, 0.25f, 0.3f, 0.7f), "Attacca TV");
        if (known_) {
            panel(p, state_, pos_, W, H);
            std::string w = viewName() + say(": waiting for Attacca...", ": esperando a Attacca...");
            p.text(W - 16 - Painter::textWidth(w, 16), 12, 16, rgba(0.2f, 0.25f, 0.3f, 0.7f), w);
        } else {
            waiting(p, W, H);
        }
        return;
    }
    // The parts still awaited, dark with a word; a thin line between the parts.
    static const char *NAMES[3] = {"Art-tacca", "World", "O'rama"};
    for (int i = 0; i < 3; i++) {
        const Box &b = parts[i];
        if (b.w <= 0 || painted[i]) continue;
        Rgba dark = rgba(0.12f, 0.14f, 0.18f, 1);
        p.rect(b.x, b.y, b.x + b.w, b.y + b.h, dark, dark);
        std::string w = std::string(NAMES[i]) + say(": waiting...", ": esperando...");
        p.textCentred(b.x + b.w / 2, b.y + b.h / 2 - 8, 16, rgba(1, 1, 1, 0.6f), w, b.w - 16);
    }
    if (view_ & (view_ - 1)) {
        Rgba edge = rgba(0.05f, 0.06f, 0.08f, 1);
        for (int i = 0; i < 3; i++) {
            const Box &b = parts[i];
            if (b.w <= 0) continue;
            if (b.x > 0.5f) p.rect(b.x - 1, b.y, b.x + 1, b.y + b.h, edge, edge);
            if (b.y > 0.5f) p.rect(b.x, b.y - 1, b.x + b.w, b.y + 1, edge, edge);
        }
    }
    if (known_ && now < panelUntil_) panel(p, state_, pos_, W, H);
}

void paintScreen(Show &show, Gles &gl, Batch &batch, int X, int Y, int Width, int Height) {
    float W = 0, H = 0;
    Box parts[3];
    show.begin(Width, Height, W, H, parts);
    GLint old[4], oldScissor[4];
    glGetIntegerv(GL_VIEWPORT, old);
    glGetIntegerv(GL_SCISSOR_BOX, oldScissor);
    GLboolean scissor = glIsEnabled(GL_SCISSOR_TEST);
    glViewport(X, Y, Width, Height);
    // A part in the viewport's pixels (GL counts from the bottom).
    auto pixels = [&](const Box &b) {
        PixelBox p;
        p.x = X + int(lroundf(b.x * Width / W));
        p.w = X + int(lroundf((b.x + b.w) * Width / W)) - p.x;
        p.y = Y + int(lroundf((H - b.y - b.h) * Height / H));
        p.h = Y + int(lroundf((H - b.y) * Height / H)) - p.y;
        return p;
    };
    bool painted[3] = {false, false, false};
    if (parts[0].w > 0) painted[0] = show.world().paintArt(pixels(parts[0]));
    if (parts[1].w > 0) painted[1] = show.world().paintWorld(pixels(parts[1]));
    if (parts[2].w > 0) {
        batch.clear();
        if (show.orama(batch, parts[2])) {
            painted[2] = true;
            PixelBox p = pixels(parts[2]);
            glEnable(GL_SCISSOR_TEST);
            glScissor(p.x, p.y, p.w, p.h);
            gl.draw(batch, W, H);
            glScissor(oldScissor[0], oldScissor[1], oldScissor[2], oldScissor[3]);
            if (!scissor) glDisable(GL_SCISSOR_TEST);
        }
    }
    batch.clear();
    show.over(batch, W, H, parts, painted);
    gl.draw(batch, W, H);
    glViewport(old[0], old[1], old[2], old[3]);
}

}  // namespace atv
