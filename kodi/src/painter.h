// Shapes into triangles: an O'rama frame as it comes (TvDraw.kt in Attacca's core), and the plain
// shapes and words of Attacca TV's own screens. The same as the Wii's painter (wii/source/orama.c).
#pragma once

#include "batch.h"
#include "link.h"

#include <string>

namespace atv {

// The font texture: printable ASCII (32 … 126), 16 glyphs a row, each CELL_W × CELL_H texels.
constexpr int FONT_COLUMNS = 16;
constexpr int FONT_ROWS = 6;
constexpr int CELL_W = 16;
constexpr int CELL_H = 32;
constexpr int FONT_W = FONT_COLUMNS * CELL_W;
constexpr int FONT_H = FONT_ROWS * CELL_H;

class Painter {
public:
    explicit Painter(Batch &out) : out_(out) {}

    // A frame of O'rama (all its datagrams), through its camera, its top left at (x, y).
    void frame(const Frame &f, float x = 0, float y = 0);

    // Attacca TV's own screens (layout units, no camera).
    void rect(float x0, float y0, float x1, float y1, Rgba top, Rgba bottom);
    void box(float x0, float y0, float x1, float y1, float r, Rgba c);
    void disc(float cx, float cy, float r, Rgba c);
    // Words from (x, y) (top left), [height] high; cut with dots to [maxW] when longer (0: no limit).
    void text(float x, float y, float height, Rgba c, const std::string &s, float maxW = 0);
    void textCentred(float cx, float y, float height, Rgba c, const std::string &s, float maxW = 0);
    static float textWidth(const std::string &s, float height) { return s.size() * height / 2; }

private:
    void shapes(const uint8_t *p, const uint8_t *end);
    Vertex at(float x, float y, Rgba c) const;
    void fan(float cx, float cy, float r, Rgba c);
    void ring(float cx, float cy, float r, float w, Rgba c);
    void quad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, Rgba a, Rgba b);
    void polygon(int n, Rgba c);
    void line(int n, float w, Rgba c);
    void words(const char *s, int n, float x, float y, float height, float angle, Rgba c);

    Batch &out_;
    // The frame's camera: scaled around a pivot, then moved.
    float zoom_ = 1, pivotX_ = 0, pivotY_ = 0, shiftX_ = 0, shiftY_ = 0;
    float originX_ = 0, originY_ = 0;
};

}  // namespace atv
