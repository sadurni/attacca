/*
 * Raw deflate data (RFC 1951) unpacked: what Attacca packs the World's land and figures with (Java's
 * Deflater without its wrapper). Small and plain: canonical Huffman codes decoded bit by bit.
 */
#include "inflate.h"
#include <string.h>

typedef struct {
    const unsigned char *in;
    int inLength, inAt;
    unsigned long held;
    int heldBits;
    unsigned char *out;
    int outLength, outAt;
    int broken;
} Inflate;

typedef struct {
    short count[16];   /* codes of each length */
    short symbol[320]; /* symbols in code order */
} Huffman;

static int bits(Inflate *s, int need) {
    unsigned long v = s->held;
    while (s->heldBits < need) {
        if (s->inAt >= s->inLength) { s->broken = 1; return 0; }
        v |= (unsigned long)s->in[s->inAt++] << s->heldBits;
        s->heldBits += 8;
    }
    s->held = v >> need;
    s->heldBits -= need;
    return (int)(v & ((1UL << need) - 1));
}

static int decode(Inflate *s, const Huffman *h) {
    int code = 0, first = 0, index = 0;
    for (int length = 1; length < 16; length++) {
        code |= bits(s, 1);
        if (s->broken) return -1;
        int count = h->count[length];
        if (code - count < first) return h->symbol[index + (code - first)];
        index += count;
        first += count;
        first <<= 1;
        code <<= 1;
    }
    return -1;
}

/* The codes from their lengths; nonzero when they do not make a whole set (allowed only for one code). */
static int build(Huffman *h, const short *length, int n) {
    short offset[16];
    for (int l = 0; l < 16; l++) h->count[l] = 0;
    for (int i = 0; i < n; i++) h->count[length[i]]++;
    if (h->count[0] == n) return 0;
    int left = 1;
    for (int l = 1; l < 16; l++) {
        left <<= 1;
        left -= h->count[l];
        if (left < 0) return left;
    }
    offset[1] = 0;
    for (int l = 1; l < 15; l++) offset[l + 1] = offset[l] + h->count[l];
    for (int i = 0; i < n; i++) if (length[i]) h->symbol[offset[length[i]]++] = (short)i;
    return left;
}

static const short LENGTH_BASE[29] = { 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258 };
static const short LENGTH_EXTRA[29] = { 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0 };
static const short DISTANCE_BASE[30] = { 1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577 };
static const short DISTANCE_EXTRA[30] = { 0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13 };

static int codes(Inflate *s, const Huffman *lengths, const Huffman *distances) {
    for (;;) {
        int symbol = decode(s, lengths);
        if (symbol < 0) return -1;
        if (symbol < 256) {
            if (s->outAt >= s->outLength) return -2;
            s->out[s->outAt++] = (unsigned char)symbol;
        } else if (symbol == 256) {
            return 0;
        } else {
            symbol -= 257;
            if (symbol >= 29) return -3;
            int length = LENGTH_BASE[symbol] + bits(s, LENGTH_EXTRA[symbol]);
            int d = decode(s, distances);
            if (d < 0 || d >= 30) return -3;
            int distance = DISTANCE_BASE[d] + bits(s, DISTANCE_EXTRA[d]);
            if (s->broken) return -1;
            if (distance > s->outAt) return -4;
            if (s->outAt + length > s->outLength) return -2;
            for (int i = 0; i < length; i++, s->outAt++) s->out[s->outAt] = s->out[s->outAt - distance];
        }
    }
}

static int stored(Inflate *s) {
    s->held = 0;
    s->heldBits = 0;
    if (s->inAt + 4 > s->inLength) return -1;
    int length = s->in[s->inAt] | (s->in[s->inAt + 1] << 8);
    int check = s->in[s->inAt + 2] | (s->in[s->inAt + 3] << 8);
    s->inAt += 4;
    if (length != (~check & 0xFFFF)) return -5;
    if (s->inAt + length > s->inLength) return -1;
    if (s->outAt + length > s->outLength) return -2;
    memcpy(s->out + s->outAt, s->in + s->inAt, length);
    s->inAt += length;
    s->outAt += length;
    return 0;
}

static int fixed(Inflate *s) {
    static Huffman lengths, distances;
    static int ready = 0;
    if (!ready) {
        short l[288];
        int i = 0;
        for (; i < 144; i++) l[i] = 8;
        for (; i < 256; i++) l[i] = 9;
        for (; i < 280; i++) l[i] = 7;
        for (; i < 288; i++) l[i] = 8;
        build(&lengths, l, 288);
        for (i = 0; i < 30; i++) l[i] = 5;
        build(&distances, l, 30);
        ready = 1;
    }
    return codes(s, &lengths, &distances);
}

static int dynamic(Inflate *s) {
    static const short ORDER[19] = { 16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15 };
    short length[320];
    Huffman lengths, distances;
    int nLengths = bits(s, 5) + 257;
    int nDistances = bits(s, 5) + 1;
    int nCodes = bits(s, 4) + 4;
    if (s->broken) return -1;
    if (nLengths > 286 || nDistances > 30) return -6;
    int i = 0;
    for (; i < nCodes; i++) length[ORDER[i]] = (short)bits(s, 3);
    for (; i < 19; i++) length[ORDER[i]] = 0;
    if (build(&lengths, length, 19) != 0) return -7;
    for (i = 0; i < nLengths + nDistances;) {
        int symbol = decode(s, &lengths);
        if (symbol < 0) return -1;
        if (symbol < 16) {
            length[i++] = (short)symbol;
        } else {
            int repeat;
            short value = 0;
            if (symbol == 16) {
                if (i == 0) return -8;
                value = length[i - 1];
                repeat = 3 + bits(s, 2);
            } else if (symbol == 17) {
                repeat = 3 + bits(s, 3);
            } else {
                repeat = 11 + bits(s, 7);
            }
            if (i + repeat > nLengths + nDistances) return -8;
            while (repeat--) length[i++] = value;
        }
    }
    if (s->broken) return -1;
    if (length[256] == 0) return -9;
    int left = build(&lengths, length, nLengths);
    if (left < 0 || (left > 0 && nLengths - lengths.count[0] != 1)) return -7;
    left = build(&distances, length + nLengths, nDistances);
    if (left < 0 || (left > 0 && nDistances - distances.count[0] != 1)) return -7;
    return codes(s, &lengths, &distances);
}

int inflateRaw(const unsigned char *in, int inLength, unsigned char *out, int outLength) {
    Inflate s;
    memset(&s, 0, sizeof s);
    s.in = in;
    s.inLength = inLength;
    s.out = out;
    s.outLength = outLength;
    int last;
    do {
        last = bits(&s, 1);
        int type = bits(&s, 2);
        if (s.broken) return -1;
        int r = type == 0 ? stored(&s) : type == 1 ? fixed(&s) : type == 2 ? dynamic(&s) : -10;
        if (r != 0) return r;
    } while (!last);
    return s.outAt;
}
