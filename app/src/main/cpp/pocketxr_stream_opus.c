#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include "opus.h"

JNIEXPORT jlong JNICALL
Java_com_hayeco_flipspaces_streamlink_StreamOpus_nativeCreateEncoder(
    JNIEnv *env, jclass clazz, jint sampleRate, jint channels, jint bitrateBps) {
    (void)env;
    (void)clazz;
    int err = 0;
    OpusEncoder *enc = opus_encoder_create(sampleRate, channels, OPUS_APPLICATION_RESTRICTED_LOWDELAY, &err);
    if (!enc || err != OPUS_OK) {
        if (enc) opus_encoder_destroy(enc);
        return 0L;
    }
    opus_encoder_ctl(enc, OPUS_SET_BITRATE(bitrateBps));
    opus_encoder_ctl(enc, OPUS_SET_SIGNAL(OPUS_SIGNAL_MUSIC));
    opus_encoder_ctl(enc, OPUS_SET_COMPLEXITY(5));
    opus_encoder_ctl(enc, OPUS_SET_INBAND_FEC(1));
    opus_encoder_ctl(enc, OPUS_SET_PACKET_LOSS_PERC(5));
    return (jlong)(intptr_t)enc;
}

JNIEXPORT jint JNICALL
Java_com_hayeco_flipspaces_streamlink_StreamOpus_nativeEncode(
    JNIEnv *env, jclass clazz, jlong handle,
    jbyteArray pcmBytes, jint pcmOffset, jint frameSamples, jint channels,
    jbyteArray outBytes, jint outMaxBytes) {
    (void)clazz;
    OpusEncoder *enc = (OpusEncoder *)(intptr_t)handle;
    if (!enc || !pcmBytes || !outBytes || frameSamples <= 0 || channels <= 0 || outMaxBytes <= 0) {
        return -1;
    }
    const int pcmByteLen = frameSamples * channels * 2;
    const jsize pcmArrLen = (*env)->GetArrayLength(env, pcmBytes);
    const jsize outArrLen = (*env)->GetArrayLength(env, outBytes);
    if (pcmOffset < 0 || pcmOffset + pcmByteLen > pcmArrLen || outMaxBytes > outArrLen) {
        return -2;
    }
    int16_t pcmStack[2880 * 2];
    if (frameSamples * channels > (int)(sizeof(pcmStack) / sizeof(pcmStack[0]))) {
        return -3;
    }
    (*env)->GetByteArrayRegion(env, pcmBytes, pcmOffset, pcmByteLen, (jbyte *)pcmStack);

    uint8_t outStack[1500];
    const int cap = outMaxBytes < (int)sizeof(outStack) ? outMaxBytes : (int)sizeof(outStack);
    const int encoded = opus_encode(enc, (const opus_int16 *)pcmStack, frameSamples, outStack, cap);
    if (encoded <= 0) {
        return encoded;
    }
    (*env)->SetByteArrayRegion(env, outBytes, 0, encoded, (const jbyte *)outStack);
    return encoded;
}

JNIEXPORT void JNICALL
Java_com_hayeco_flipspaces_streamlink_StreamOpus_nativeDestroyEncoder(
    JNIEnv *env, jclass clazz, jlong handle) {
    (void)env;
    (void)clazz;
    OpusEncoder *enc = (OpusEncoder *)(intptr_t)handle;
    if (enc) {
        opus_encoder_destroy(enc);
    }
}

JNIEXPORT jlong JNICALL
Java_com_hayeco_flipspaces_streamlink_StreamOpus_nativeCreateDecoder(
    JNIEnv *env, jclass clazz, jint sampleRate, jint channels) {
    (void)env;
    (void)clazz;
    int err = 0;
    OpusDecoder *dec = opus_decoder_create(sampleRate, channels, &err);
    if (!dec || err != OPUS_OK) {
        if (dec) opus_decoder_destroy(dec);
        return 0L;
    }
    return (jlong)(intptr_t)dec;
}

JNIEXPORT jint JNICALL
Java_com_hayeco_flipspaces_streamlink_StreamOpus_nativeDecode(
    JNIEnv *env, jclass clazz, jlong handle,
    jbyteArray opusBytesOrNull, jint opusOffset, jint opusLen,
    jbyteArray outPcmBytes, jint frameSamples, jint channels, jboolean decodeFec) {
    (void)clazz;
    OpusDecoder *dec = (OpusDecoder *)(intptr_t)handle;
    if (!dec || !outPcmBytes || frameSamples <= 0 || channels <= 0) {
        return -1;
    }
    const int outNeedBytes = frameSamples * channels * 2;
    if ((*env)->GetArrayLength(env, outPcmBytes) < outNeedBytes) {
        return -2;
    }
    int16_t pcmStack[2880 * 2];
    if (frameSamples * channels > (int)(sizeof(pcmStack) / sizeof(pcmStack[0]))) {
        return -3;
    }

    int decodedSamples = 0;
    if (opusBytesOrNull == NULL || opusLen <= 0) {
        decodedSamples = opus_decode(dec, NULL, 0, (opus_int16 *)pcmStack, frameSamples, 0);
    } else {
        const jsize opusArrLen = (*env)->GetArrayLength(env, opusBytesOrNull);
        uint8_t opusStack[1500];
        if (opusOffset < 0 || opusOffset + opusLen > opusArrLen || opusLen > (int)sizeof(opusStack)) {
            return -4;
        }
        (*env)->GetByteArrayRegion(env, opusBytesOrNull, opusOffset, opusLen, (jbyte *)opusStack);
        decodedSamples = opus_decode(dec, opusStack, opusLen, (opus_int16 *)pcmStack, frameSamples, decodeFec ? 1 : 0);
    }
    if (decodedSamples <= 0) {
        return decodedSamples;
    }
    (*env)->SetByteArrayRegion(env, outPcmBytes, 0, decodedSamples * channels * 2, (const jbyte *)pcmStack);
    return decodedSamples;
}

JNIEXPORT void JNICALL
Java_com_hayeco_flipspaces_streamlink_StreamOpus_nativeDestroyDecoder(
    JNIEnv *env, jclass clazz, jlong handle) {
    (void)env;
    (void)clazz;
    OpusDecoder *dec = (OpusDecoder *)(intptr_t)handle;
    if (dec) {
        opus_decoder_destroy(dec);
    }
}
