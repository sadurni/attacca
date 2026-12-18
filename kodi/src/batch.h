// What a frame paints, ready for the screen: coloured triangles, and words (textured from the font),
// in the order they are drawn. Layout units: the width and height asked of Attacca (480 high).
#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

namespace atv {

struct Rgba {
    uint8_t r, g, b, a;
};

struct Vertex {
    float x, y;   // layout units
    float u, v;   // font texture (text only)
    Rgba c;
};

// A run of triangles, plain or textured from the font.
struct Run {
    bool text;
    size_t first;  // first vertex
    size_t count;  // vertices (a multiple of 3)
};

class Batch {
public:
    std::vector<Vertex> vertices;
    std::vector<Run> runs;

    void clear() {
        vertices.clear();
        runs.clear();
    }

    // Starts (or goes on with) a run of the given kind.
    void kind(bool text) {
        if (runs.empty() || runs.back().text != text) runs.push_back(Run{text, vertices.size(), 0});
    }

    void tri(const Vertex &a, const Vertex &b, const Vertex &c) {
        kind(false);
        push(a, b, c);
    }

    void textTri(const Vertex &a, const Vertex &b, const Vertex &c) {
        kind(true);
        push(a, b, c);
    }

private:
    void push(const Vertex &a, const Vertex &b, const Vertex &c) {
        vertices.push_back(a);
        vertices.push_back(b);
        vertices.push_back(c);
        runs.back().count += 3;
    }
};

}  // namespace atv
