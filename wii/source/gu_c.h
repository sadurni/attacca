/* The matrix and vector helpers in plain floating point (libogc's C ones), not the paired-single
   ones gu.h picks: with those, while other threads ran (the network, the SD card), matrices now and
   then came out wrong, and the scenery and the monsters with them (stretched, huge, or gone). Both
   Wii programs include this after <gccore.h> (atv.h, and Attacca'em'up's emup.h). */
#ifndef GU_C_H
#define GU_C_H
#include <gccore.h>
#undef guVecAdd
#define guVecAdd c_guVecAdd
#undef guVecSub
#define guVecSub c_guVecSub
#undef guVecScale
#define guVecScale c_guVecScale
#undef guVecNormalize
#define guVecNormalize c_guVecNormalize
#undef guVecMultiply
#define guVecMultiply c_guVecMultiply
#undef guVecCross
#define guVecCross c_guVecCross
#undef guVecMultiplySR
#define guVecMultiplySR c_guVecMultiplySR
#undef guVecDotProduct
#define guVecDotProduct c_guVecDotProduct
#undef guQuatAdd
#define guQuatAdd c_guQuatAdd
#undef guQuatSub
#define guQuatSub c_guQuatSub
#undef guQuatMultiply
#define guQuatMultiply c_guQuatMultiply
#undef guQuatNoramlize
#define guQuatNoramlize c_guQuatNormalize
#undef guQuatInverse
#define guQuatInverse c_guQuatInverse
#undef guQuatMtx
#define guQuatMtx c_guQuatMtx
#undef guMtxIdentity
#define guMtxIdentity c_guMtxIdentity
#undef guMtxCopy
#define guMtxCopy c_guMtxCopy
#undef guMtxConcat
#define guMtxConcat c_guMtxConcat
#undef guMtxScale
#define guMtxScale c_guMtxScale
#undef guMtxScaleApply
#define guMtxScaleApply c_guMtxScaleApply
#undef guMtxApplyScale
#define guMtxApplyScale c_guMtxApplyScale
#undef guMtxTrans
#define guMtxTrans c_guMtxTrans
#undef guMtxTransApply
#define guMtxTransApply c_guMtxTransApply
#undef guMtxApplyTrans
#define guMtxApplyTrans c_guMtxApplyTrans
#undef guMtxInverse
#define guMtxInverse c_guMtxInverse
#undef guMtxTranspose
#define guMtxTranspose c_guMtxTranspose
#undef guMtxInvXpose
#define guMtxInvXpose c_guMtxInvXpose
#undef guMtxRotRad
#define guMtxRotRad c_guMtxRotRad
#undef guMtxRotTrig
#define guMtxRotTrig c_guMtxRotTrig
#undef guMtxRotAxisRad
#define guMtxRotAxisRad c_guMtxRotAxisRad
#undef guMtxReflect
#define guMtxReflect c_guMtxReflect
#undef guMtxQuat
#define guMtxQuat c_guMtxQuat
#undef guMtx44Concat
#define guMtx44Concat c_guMtx44Concat
#endif
