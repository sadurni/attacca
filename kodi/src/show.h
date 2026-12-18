// What the TV shows, moment by moment, as Attacca TV for the Wii shows it: any of Attacca O'rama,
// Attacca World and Art-tacca, alone or side by side (chosen in the screensaver's settings); the
// song's words over them a while when the song changes; Attacca TV's own screen while none comes.
#pragma once

#include "batch.h"
#include "link.h"
#include "world.h"

namespace atv {

// What shows: these together.
enum View { ORAMA = 1, WORLD = 2, ART = 4 };

// A part of the screen in layout units (480 high, as wide as the screen's shape; top left 0, 0).
struct Box {
    float x, y, w, h;  // (Box() is all 0)
};

// Where each shows in [all]: one alone fills it; two side by side (Art-tacca on the left when it
// shows, else the World); three: Art-tacca in the left third, the World above O'rama on the right.
void layout(int view, Box all, Box &orama, Box &world, Box &art);

class Gles;

class Show {
public:
    Show(bool spanish, int view) : spanish_(spanish), view_(view & 7 ? view & 7 : ORAMA) {}

    void start();
    void stop();

    // This moment's parts for a screen [pixelW] × [pixelH]: the layout's size ([layoutW] × [layoutH]),
    // and where Art-tacca, the World and O'rama go ([parts], none when not shown); asks for them.
    void begin(int pixelW, int pixelH, float &layoutW, float &layoutH, Box parts[3]);
    // The newest O'rama into [out] in [b]; false while it does not come.
    bool orama(Batch &out, const Box &b);
    // What goes over the parts ([painted]: which came): the song's words a while, the parts still
    // awaited, the lines between them; or, while none comes, Attacca TV's own screen.
    void over(Batch &out, float W, float H, const Box parts[3], const bool painted[3]);
    // The art's picture size asked for a part of [w] × [h] pixels.
    static void artPixels(float w, float h, int &pw, int &ph);

    Link &link() { return link_; }
    World &world() { return world_; }
    int view() const { return view_; }
    // The newest whole frame of O'rama taken (number 0: none yet).
    const Frame &frame() const { return frame_; }

private:
    void panel(class Painter &p, const State &s, long pos, float W, float H);
    void waiting(class Painter &p, float W, float H);
    const char *say(const char *en, const char *es) const { return spanish_ ? es : en; }
    std::string viewName() const;

    bool spanish_;
    int view_;
    Link link_;
    World world_;
    Frame frame_;
    State state_;
    bool known_ = false;
    long pos_ = 0;
    int pixelW_ = 0, pixelH_ = 0;
    std::string shownTitle_;
    uint64_t panelUntil_ = 0;
};

// The whole screensaver's picture into the viewport [x], [y], [width] × [height] (GL's pixels): each
// part that shows into its place, then what goes over them. Leaves the GL state as it found it.
void paintScreen(Show &show, Gles &gl, Batch &batch, int x, int y, int width, int height);

}  // namespace atv
