/* Raw deflate data unpacked (inflate.c). */
#ifndef ATV_INFLATE_H
#define ATV_INFLATE_H

/* Unpacks [in] into [out]: the bytes made, or below 0 when the data is broken or does not fit. */
int inflateRaw(const unsigned char *in, int inLength, unsigned char *out, int outLength);

#endif
