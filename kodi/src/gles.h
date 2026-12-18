// Paints a [Batch] with OpenGL ES 2.0 into the current viewport, the layout ([width] × [height]
// units) filling it. Leaves the GL state as it found it (Kodi draws on after it).
#pragma once

#include "batch.h"

namespace atv {

class Gles {
public:
    bool init();
    void release();
    void draw(const Batch &batch, float width, float height);

private:
    unsigned program_ = 0, font_ = 0;
    int aPos_ = -1, aUv_ = -1, aColour_ = -1, uScale_ = -1, uText_ = -1, uFont_ = -1;
};

}  // namespace atv
